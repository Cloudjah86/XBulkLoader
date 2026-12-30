package com.xbulkloader.ui

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.xbulkloader.ui.theme.XBulkLoaderTheme

@Composable
fun XBulkLoaderRoot(viewModel: MainViewModel) {
    XBulkLoaderTheme {
        val ui by viewModel.ui.collectAsStateWithLifecycle()
        Surface(
            modifier = Modifier.fillMaxSize(),
            color = MaterialTheme.colorScheme.background,
        ) {
            when (val screen = ui.screen) {
                Screen.Login -> LoginScreen(viewModel)
                Screen.Start -> StartScreen(viewModel, ui)
                is Screen.Mode -> ModeScreen(viewModel, screen.handle)
                is Screen.Progress -> key(screen.runId) {
                    val run by viewModel.currentRun.collectAsStateWithLifecycle()
                    ProgressScreen(
                        viewModel = viewModel,
                        ui = ui,
                        screen = screen,
                        run = run,
                        onCancelRun = viewModel::cancelActiveRun,
                    )
                }

                is Screen.Finished -> key(screen.runId) {
                    val run by viewModel.currentRun.collectAsStateWithLifecycle()
                    val items by viewModel.currentItems.collectAsStateWithLifecycle()
                    FinishedScreen(
                        viewModel = viewModel,
                        run = run,
                        items = items,
                        busy = ui.busyStarting,
                    )
                }
            }
        }
    }
}
