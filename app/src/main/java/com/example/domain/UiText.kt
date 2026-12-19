package com.example.domain

import android.content.Context
import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.ui.res.stringResource

/**
 * Locale-independent representation of UI text emitted by ViewModels and pure domain calculators.
 * Keeps ViewModels testable in pure JVM without Android Context while rendering translated strings in UI.
 */
@Immutable
sealed interface UiText {
    data class Dynamic(val value: String) : UiText

    data class Resource(
        @StringRes val resId: Int,
        val args: List<Any> = emptyList()
    ) : UiText {
        constructor(@StringRes resId: Int, vararg formatArgs: Any) : this(resId, formatArgs.toList())
    }

    data class AlarmScheduled(
        val lessThanMinute: Boolean,
        val days: Long,
        val hours: Long,
        val minutes: Long,
        val exact: Boolean
    ) : UiText

    fun resolve(context: Context): String = when (this) {
        is Dynamic -> value
        is Resource -> if (args.isEmpty()) {
            context.getString(resId)
        } else {
            context.getString(resId, *args.toTypedArray())
        }
        is AlarmScheduled -> formatAlarmScheduled(context)
    }

    @Composable
    fun asString(): String = when (this) {
        is Dynamic -> value
        is Resource -> if (args.isEmpty()) {
            stringResource(resId)
        } else {
            stringResource(resId, *args.toTypedArray())
        }
        is AlarmScheduled -> {
            val ctx = androidx.compose.ui.platform.LocalContext.current
            formatAlarmScheduled(ctx)
        }
    }

    private fun AlarmScheduled.formatAlarmScheduled(context: Context): String {
        val rel = when {
            lessThanMinute -> context.getString(com.example.R.string.countdown_less_than_min)
            days > 0L -> context.getString(com.example.R.string.countdown_days_hours_mins, days, hours, minutes)
            hours > 0L -> context.getString(com.example.R.string.countdown_hours_mins, hours, minutes)
            else -> context.getString(com.example.R.string.countdown_mins, minutes)
        }
        return if (exact) {
            context.getString(com.example.R.string.alarm_scheduled_toast, rel)
        } else {
            context.getString(com.example.R.string.alarm_scheduled_fallback_toast, rel)
        }
    }
}
