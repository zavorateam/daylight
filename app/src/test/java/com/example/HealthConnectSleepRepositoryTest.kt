package com.example

import androidx.health.connect.client.permission.HealthPermission
import androidx.health.connect.client.records.HeartRateRecord
import androidx.health.connect.client.records.OxygenSaturationRecord
import androidx.health.connect.client.records.RespiratoryRateRecord
import androidx.health.connect.client.records.SleepSessionRecord
import com.example.data.integrations.HealthConnectIntegrationStatus
import com.example.data.integrations.HealthConnectPageGuard
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.assertThrows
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

    @Test
    fun pageGuardRejectsEmptyPageToken() {
        val guard = HealthConnectPageGuard()

        val error = assertThrows(IllegalStateException::class.java) {
            guard.onPage("")
        }

        assertTrue(error.message.orEmpty().contains("empty_page_token"))
    }

    @Test
    fun pageGuardRejectsRepeatedPageToken() {
        val guard = HealthConnectPageGuard()
        guard.onPage("next")

        val error = assertThrows(IllegalStateException::class.java) {
            guard.onPage("next")
        }

        assertTrue(error.message.orEmpty().contains("repeated_page_token"))
    }

    @Test
    fun pageGuardEnforcesMaximumPageCount() {
        val guard = HealthConnectPageGuard(maxPages = 2)
        guard.onPage("page-2")
        guard.onPage("page-3")

        val error = assertThrows(IllegalStateException::class.java) {
            guard.onPage(null)
        }

        assertTrue(error.message.orEmpty().contains("page_limit_exceeded"))
    }
}
