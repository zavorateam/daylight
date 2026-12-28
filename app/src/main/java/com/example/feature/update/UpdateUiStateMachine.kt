package com.example.feature.update

import java.io.File

internal sealed interface UpdateUiState {
    data object NotChecked : UpdateUiState
    data object Checking : UpdateUiState
    data object UpToDate : UpdateUiState
    data class Available(val release: UpdateRelease) : UpdateUiState
    data class Downloading(val release: UpdateRelease) : UpdateUiState
    data class Downloaded(val release: UpdateRelease, val file: File) : UpdateUiState
    data class VerifyingInstall(val release: UpdateRelease, val file: File) : UpdateUiState
    data class InstallPending(val release: UpdateRelease, val file: File) : UpdateUiState
    data class Installed(val versionCode: Long, val tag: String) : UpdateUiState
    data class Failed(val reason: String) : UpdateUiState
}

internal sealed interface UpdateUiEvent {
    data object CheckStarted : UpdateUiEvent
    data class CheckCompleted(val result: UpdateCheckResult) : UpdateUiEvent
    data object DownloadStarted : UpdateUiEvent
    data class DownloadCompleted(val file: File) : UpdateUiEvent
    data class DownloadedFileFound(val file: File) : UpdateUiEvent
    data object InstallStarted : UpdateUiEvent
    data object InstallerLaunched : UpdateUiEvent
    data object InstallerPermissionRequired : UpdateUiEvent
    data class InstallationConfirmed(val versionCode: Long, val tag: String) : UpdateUiEvent
    data class Failed(val reason: String) : UpdateUiEvent
}

internal object UpdateUiStateMachine {
    fun transition(state: UpdateUiState, event: UpdateUiEvent): UpdateUiState = when (event) {
        UpdateUiEvent.CheckStarted -> UpdateUiState.Checking
        is UpdateUiEvent.CheckCompleted -> when (val result = event.result) {
            is UpdateCheckResult.Available -> UpdateUiState.Available(result.release)
            UpdateCheckResult.UpToDate -> UpdateUiState.UpToDate
            is UpdateCheckResult.Failed -> UpdateUiState.Failed(result.reason)
        }
        UpdateUiEvent.DownloadStarted -> if (state is UpdateUiState.Available) {
            UpdateUiState.Downloading(state.release)
        } else state
        is UpdateUiEvent.DownloadCompleted -> if (state is UpdateUiState.Downloading) {
            UpdateUiState.Downloaded(state.release, event.file)
        } else state
        is UpdateUiEvent.DownloadedFileFound -> if (state is UpdateUiState.Available) {
            UpdateUiState.Downloaded(state.release, event.file)
        } else state
        UpdateUiEvent.InstallStarted -> when (state) {
            is UpdateUiState.Downloaded -> UpdateUiState.VerifyingInstall(state.release, state.file)
            is UpdateUiState.InstallPending -> UpdateUiState.VerifyingInstall(state.release, state.file)
            else -> state
        }
        UpdateUiEvent.InstallerLaunched -> when (state) {
            is UpdateUiState.VerifyingInstall -> UpdateUiState.InstallPending(state.release, state.file)
            is UpdateUiState.InstallPending -> state
            else -> state
        }
        UpdateUiEvent.InstallerPermissionRequired -> if (state is UpdateUiState.VerifyingInstall) {
            UpdateUiState.Downloaded(state.release, state.file)
        } else state
        is UpdateUiEvent.InstallationConfirmed -> if (event.versionCode > 0L && event.tag.isNotBlank()) {
            UpdateUiState.Installed(event.versionCode, event.tag)
        } else state
        is UpdateUiEvent.Failed -> UpdateUiState.Failed(event.reason)
    }
}
