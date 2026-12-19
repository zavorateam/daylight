package com.example

import androidx.health.connect.client.permission.HealthPermission
import androidx.health.connect.client.records.HeartRateRecord
import androidx.health.connect.client.records.OxygenSaturationRecord
import androidx.health.connect.client.records.RespiratoryRateRecord
import androidx.health.connect.client.records.SleepSessionRecord
import com.example.data.integrations.HealthConnectIntegrationStatus
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HealthConnectSleepRepositoryTest {

    @Test
    fun requestingSleepPermissionAloneDoesNotHideMissingOptionalPermissions() {
        val sleep = HealthPermission.getReadPermission(SleepSessionRecord::class)
        val status = HealthConnectIntegrationStatus(grantedPermissions = setOf(sleep))

        assertTrue(status.canReadSleep)
        assertFalse(status.canReadAllRequestedData)
    }

    @Test
    fun allRequestedPermissionsEnableReadRefreshState() {
        val all = setOf(
            HealthPermission.getReadPermission(SleepSessionRecord::class),
            HealthPermission.getReadPermission(HeartRateRecord::class),
            HealthPermission.getReadPermission(OxygenSaturationRecord::class),
            HealthPermission.getReadPermission(RespiratoryRateRecord::class)
        )

        assertTrue(HealthConnectIntegrationStatus(grantedPermissions = all).canReadAllRequestedData)
    }
}
