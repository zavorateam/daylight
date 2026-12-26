package com.example

import com.example.feature.update.UpdateCheckResult
import com.example.feature.update.UpdateRelease
import com.example.feature.update.UpdateUiEvent
import com.example.feature.update.UpdateUiState
import com.example.feature.update.UpdateUiStateMachine
import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.File

class UpdateUiStateMachineTest {
    private val release = UpdateRelease(
        releaseId = 7L,
        tag = "v0.913.2026",
        versionName = "0.913.2026",
        versionCode = 3L,
        releaseUrl = "https://github.com/zavorateam/daylight/releases/tag/v0.913.2026",
        publishedAt = "2026-12-24T10:00:00Z",
        releaseNotes = "Notes",
        apkUrl = "https://github.com/zavorateam/daylight/releases/download/v0.913.2026/app-release.apk",
        apkSizeBytes = 100L,
        apkSha256 = "a".repeat(64)
    )

    @Test
    fun availableDownloadAndInstallerTransitionsPreserveReleaseAndFile() {
        val file = File("/internal/updates/v0.913.2026.apk")
        var state: UpdateUiState = UpdateUiState.NotChecked
        state = UpdateUiStateMachine.transition(state, UpdateUiEvent.CheckStarted)
        assertEquals(UpdateUiState.Checking, state)
        state = UpdateUiStateMachine.transition(state, UpdateUiEvent.CheckCompleted(UpdateCheckResult.Available(release)))
        assertEquals(UpdateUiState.Available(release), state)
        state = UpdateUiStateMachine.transition(state, UpdateUiEvent.DownloadStarted)
        assertEquals(UpdateUiState.Downloading(release), state)
        state = UpdateUiStateMachine.transition(state, UpdateUiEvent.DownloadCompleted(file))
        assertEquals(UpdateUiState.Downloaded(release, file), state)
        state = UpdateUiStateMachine.transition(state, UpdateUiEvent.InstallStarted)
        assertEquals(UpdateUiState.VerifyingInstall(release, file), state)
        state = UpdateUiStateMachine.transition(state, UpdateUiEvent.InstallerLaunched)
        assertEquals(UpdateUiState.InstallPending(release, file), state)
        state = UpdateUiStateMachine.transition(state, UpdateUiEvent.InstallerLaunched)
        assertEquals(UpdateUiState.InstallPending(release, file), state)
    }

    @Test
    fun upToDateFailureAndInvalidEventsHaveStableTransitions() {
        assertEquals(
            UpdateUiState.UpToDate,
            UpdateUiStateMachine.transition(UpdateUiState.Checking, UpdateUiEvent.CheckCompleted(UpdateCheckResult.UpToDate))
        )
        assertEquals(
            UpdateUiState.Failed("offline"),
            UpdateUiStateMachine.transition(UpdateUiState.Checking, UpdateUiEvent.Failed("offline"))
        )
        assertEquals(
            UpdateUiState.NotChecked,
            UpdateUiStateMachine.transition(UpdateUiState.NotChecked, UpdateUiEvent.DownloadCompleted(File("missing.apk")))
        )
        assertEquals(
            UpdateUiState.Downloaded(release, File("verified.apk")),
            UpdateUiStateMachine.transition(
                UpdateUiState.VerifyingInstall(release, File("verified.apk")),
                UpdateUiEvent.InstallerPermissionRequired
            )
        )
    }

    @Test
    fun installationConfirmedTransitionsToDistinctInstalledState() {
        assertEquals(
            UpdateUiState.Installed(3L, "v0.913.2026"),
            UpdateUiStateMachine.transition(
                UpdateUiState.InstallPending(release, File("pending.apk")),
                UpdateUiEvent.InstallationConfirmed(3L, "v0.913.2026")
            )
        )
    }

    @Test
    fun invalidInstallationConfirmationDoesNotClaimSuccess() {
        val state = UpdateUiState.InstallPending(release, File("pending.apk"))
        assertEquals(state, UpdateUiStateMachine.transition(state, UpdateUiEvent.InstallationConfirmed(0L, "v0.913.2026")))
        assertEquals(state, UpdateUiStateMachine.transition(state, UpdateUiEvent.InstallationConfirmed(3L, "")))
    }
}
