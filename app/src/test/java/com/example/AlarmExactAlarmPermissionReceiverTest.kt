package com.example

import android.app.AlarmManager
import android.content.ComponentName
import android.content.Intent
import android.content.pm.PackageManager
import androidx.test.core.app.ApplicationProvider
import com.example.platform.SystemTimeReceiver
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class AlarmExactAlarmPermissionReceiverTest {

    @Test
    fun exactAlarmPermissionGrantBroadcastIsAcceptedForResynchronization() {
        assertTrue(
            SystemTimeReceiver.isSupportedAction(
                AlarmManager.ACTION_SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED
            )
        )
    }

    @Test
    fun manifestRegistersSystemTimeReceiverForExactAlarmPermissionGrant() {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val action = AlarmManager.ACTION_SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED
        val receivers = context.packageManager.queryBroadcastReceivers(
            Intent(action),
            PackageManager.MATCH_ALL
        )

        assertTrue(
            "SystemTimeReceiver must receive the platform permission-granted broadcast",
            receivers.any {
                it.activityInfo?.name == ComponentName(context, SystemTimeReceiver::class.java).className
            }
        )
    }
}
