package com.example.data.integrations

import android.Manifest
import android.content.ContentUris
import android.content.Context
import android.content.pm.PackageManager
import android.os.CancellationSignal
import android.provider.CalendarContract
import androidx.core.content.ContextCompat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlin.coroutines.resume

/**
 * Reads user calendars and upcoming events from Android CalendarContract ONLY
 * after explicit opt-in and granted READ_CALENDAR runtime permission.
 */
class CalendarIntegrationRepository(private val context: Context) {

    fun hasReadCalendarPermission(): Boolean {
        return ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.READ_CALENDAR
        ) == PackageManager.PERMISSION_GRANTED
    }

    suspend fun loadSummary(optIn: Boolean, nowEpochMs: Long = System.currentTimeMillis()): CalendarIntegrationStatus =
        withContext(Dispatchers.IO) {
            if (!optIn) return@withContext CalendarIntegrationStatus(state = IntegrationState.DISABLED)
            if (!hasReadCalendarPermission()) {
                return@withContext CalendarIntegrationStatus(state = IntegrationState.PERMISSION_REQUIRED)
            }
            runCatching {
                val calendars = queryCalendars()
                val events = queryUpcomingEvents(nowEpochMs, Math.addExact(nowEpochMs, QUERY_WINDOW_MS))
                currentCoroutineContext().ensureActive()
                if (!hasReadCalendarPermission()) {
                    return@withContext CalendarIntegrationStatus(state = IntegrationState.PERMISSION_REQUIRED)
                }
                CalendarIntegrationStatus(
                    state = IntegrationState.CONNECTED,
                    calendars = calendars,
                    upcomingEvents = events,
                    lastSyncEpochMs = System.currentTimeMillis()
                )
            }.getOrElse { err ->
                if (err is CancellationException) throw err
                if (err is SecurityException || !hasReadCalendarPermission()) {
                    return@withContext CalendarIntegrationStatus(state = IntegrationState.PERMISSION_REQUIRED)
                }
                CalendarIntegrationStatus(
                    state = IntegrationState.ERROR,
                    errorDetail = err.message ?: err.javaClass.simpleName
                )
            }
        }

    private suspend fun queryCalendars(): List<CalendarSummary> = queryWithCancellation { signal, isActive ->
        val result = mutableListOf<CalendarSummary>()
        val projection = arrayOf(
            CalendarContract.Calendars._ID,
            CalendarContract.Calendars.CALENDAR_DISPLAY_NAME,
            CalendarContract.Calendars.ACCOUNT_NAME
        )
        context.contentResolver.query(
            CalendarContract.Calendars.CONTENT_URI,
            projection,
            null,
            null,
            null,
            signal
        )?.use { cursor ->
            val idIdx = cursor.getColumnIndexOrThrow(CalendarContract.Calendars._ID)
            val nameIdx = cursor.getColumnIndexOrThrow(CalendarContract.Calendars.CALENDAR_DISPLAY_NAME)
            val acctIdx = cursor.getColumnIndexOrThrow(CalendarContract.Calendars.ACCOUNT_NAME)
            while (isActive() && cursor.moveToNext() && result.size < 20) {
                result.add(
                    CalendarSummary(
                        id = cursor.getLong(idIdx),
                        displayName = cursor.getString(nameIdx) ?: "",
                        accountName = cursor.getString(acctIdx) ?: ""
                    )
                )
            }
        }
        result
    }

    private suspend fun queryUpcomingEvents(startMs: Long, endMs: Long): List<UpcomingCalendarEvent> =
        queryWithCancellation { signal, isActive ->
            val result = mutableListOf<UpcomingCalendarEvent>()
            val builder = CalendarContract.Instances.CONTENT_URI.buildUpon()
            ContentUris.appendId(builder, startMs)
            ContentUris.appendId(builder, endMs)
            val projection = arrayOf(
                CalendarContract.Instances.EVENT_ID,
                CalendarContract.Instances.TITLE,
                CalendarContract.Instances.BEGIN,
                CalendarContract.Instances.END,
                CalendarContract.Instances.CALENDAR_DISPLAY_NAME
            )
            context.contentResolver.query(
                builder.build(),
                projection,
                null,
                null,
                "${CalendarContract.Instances.BEGIN} ASC",
                signal
            )?.use { cursor ->
                val idIdx = cursor.getColumnIndexOrThrow(CalendarContract.Instances.EVENT_ID)
                val titleIdx = cursor.getColumnIndexOrThrow(CalendarContract.Instances.TITLE)
                val beginIdx = cursor.getColumnIndexOrThrow(CalendarContract.Instances.BEGIN)
                val endIdx = cursor.getColumnIndexOrThrow(CalendarContract.Instances.END)
                val calIdx = cursor.getColumnIndexOrThrow(CalendarContract.Instances.CALENDAR_DISPLAY_NAME)
                var scannedRows = 0
                while (isActive() && cursor.moveToNext() && result.size < 10 && scannedRows < MAX_EVENT_ROWS_SCANNED) {
                    scannedRows++
                    val begin = cursor.getLong(beginIdx)
                    val end = cursor.getLong(endIdx)
                    if (begin in startMs until endMs && end >= begin) {
                        result.add(
                            UpcomingCalendarEvent(
                                id = cursor.getLong(idIdx),
                                title = cursor.getString(titleIdx) ?: "",
                                startEpochMs = begin,
                                endEpochMs = end,
                                calendarName = cursor.getString(calIdx) ?: ""
                            )
                        )
                    }
                }
            }
            result
        }

    private suspend fun <T> queryWithCancellation(
        query: (CancellationSignal, () -> Boolean) -> T
    ): T = suspendCancellableCoroutine { continuation ->
        val signal = CancellationSignal()
        continuation.invokeOnCancellation { signal.cancel() }
        try {
            val result = query(signal) { continuation.isActive }
            if (continuation.isActive) continuation.resume(result)
        } catch (error: Exception) {
            if (continuation.isActive) continuation.resumeWith(Result.failure(error))
        }
    }

    private companion object {
        const val QUERY_WINDOW_MS = 48L * 60L * 60L * 1_000L
        const val MAX_EVENT_ROWS_SCANNED = 1_000
    }
}
