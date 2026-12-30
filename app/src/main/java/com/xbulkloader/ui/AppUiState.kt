package com.xbulkloader.ui

import com.xbulkloader.core.ScanNotice

sealed interface Screen {
    data object Login : Screen
    data object Start : Screen
    data class Mode(val handle: String) : Screen
    data class Progress(val runId: Long, val handle: String) : Screen
    data class Finished(val runId: Long) : Screen
}

data class UiState(
    val screen: Screen = Screen.Start,
    val loggedIn: Boolean = false,
    val linkInput: String = "",
    val linkError: String? = null,
    val scanNotice: ScanNotice? = null,
    val showXPage: Boolean = false,
    val scanDone: Boolean = false,
    val reloadToken: Int = 0,
    val busyStarting: Boolean = false,
)
