package com.example.platform

import android.app.Activity
import android.content.Intent
import android.os.Build
import android.view.WindowManager

/** Applies keyguard/screen-on window behavior only for the exact active alarm generation. */
internal object AlarmWindowPresentation {

    fun apply(
        activity: Activity,
        launchIntent: Intent?,
        activeAlarm: ActiveAlarmRecord,
        fullScreenPresentationAllowed: Boolean
    ): Boolean {
        val alarmId = launchIntent?.getLongExtra(AlarmReceiver.EXTRA_OPEN_ALARM_ID, -1L) ?: -1L
        val generationToken = if (launchIntent?.hasExtra(AlarmReceiver.EXTRA_GENERATION_TOKEN) == true) {
            launchIntent.getLongExtra(AlarmReceiver.EXTRA_GENERATION_TOKEN, 0L)
        } else {
            0L
        }
        val isCurrentGeneration = fullScreenPresentationAllowed && activeAlarm.isRinging &&
            alarmId > 0L && generationToken > 0L &&
            ActiveAlarmStateStore.matchesOwner(activeAlarm, alarmId, generationToken)

        if (!isCurrentGeneration) {
            clear(activity)
            return false
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
            activity.setShowWhenLocked(true)
            activity.setTurnScreenOn(true)
        } else {
            activity.window.addFlags(
                WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED or
                    WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON
            )
        }
        return true
    }

    fun clear(activity: Activity) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
            activity.setShowWhenLocked(false)
            activity.setTurnScreenOn(false)
        }
        activity.window.clearFlags(
            WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED or
                WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON
        )
    }
}
