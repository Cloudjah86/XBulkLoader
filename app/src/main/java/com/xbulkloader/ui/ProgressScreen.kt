package com.xbulkloader.ui

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.webkit.WebView
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.OpenInNew
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.xbulkloader.core.ScanNotice
import com.xbulkloader.data.db.RunEntity
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlin.random.Random

@Composable
fun ProgressScreen(
    viewModel: MainViewModel,
    ui: UiState,
    screen: Screen.Progress,
    run: RunEntity?,
    onCancelRun: () -> Unit,
) {
    val context = LocalContext.current
    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { }
    LaunchedEffect(Unit) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            runCatching { permissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS) }
        }
    }

    var scanWebView by remember(screen.runId) { mutableStateOf<WebView?>(null) }
    var confirmCancel by remember { mutableStateOf(false) }
    BackHandler { confirmCancel = true }

    val lifecycleOwner = LocalLifecycleOwner.current
    var isResumed by remember {
        mutableStateOf(lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED))
    }
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, _ ->
            isResumed = lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val scanning = !ui.scanDone && ui.scanNotice == null && !ui.showXPage
    LaunchedEffect(scanning, isResumed, scanWebView, screen.runId) {
        val webView = scanWebView
        if (!scanning || !isResumed || webView == null) return@LaunchedEffect
        while (isActive) {
            delay(1_500L + Random.nextLong(0L, 1_000L))
            webView.evaluateJavascript(SCROLL_SCRIPT, null)
            delay(1_200L)
            viewModel.onScanScrollSettled()
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background),
    ) {
        ScanWebView(
            handle = screen.handle,
            reloadToken = ui.reloadToken,
            showPage = ui.showXPage,
            onBridgeMessage = viewModel::onBridgeMessage,
            onPageFinished = viewModel::onScanPageFinished,
            onMainFrameError = viewModel::onScanPageError,
            onWebViewChanged = { scanWebView = it },
            modifier = Modifier
                .fillMaxSize()
                .systemBarsPadding()
                .alpha(if (ui.showXPage) 1f else 0f),
        )

        if (ui.showXPage) {
            OverlayBanner(
                notice = ui.scanNotice,
                onResume = viewModel::resumeScanAfterOverlay,
                onCancel = { confirmCancel = true },
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .navigationBarsPadding()
                    .padding(12.dp),
            )
        } else {
            ProgressContent(
                ui = ui,
                run = run,
                onOpenXPage = viewModel::openXPage,
                onRetry = viewModel::resumeScanAfterOverlay,
                onCancelClick = { confirmCancel = true },
                modifier = Modifier.fillMaxSize(),
            )
        }
    }

    if (confirmCancel) {
        AlertDialog(
            onDismissRequest = { confirmCancel = false },
            icon = { Icon(Icons.Default.Warning, contentDescription = null) },
            title = { Text("Lauf abbrechen?") },
            text = {
                Text("Bereits gespeicherte Dateien bleiben in der Galerie. Der Lauf wird als abgebrochen markiert.")
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        confirmCancel = false
                        onCancelRun()
                    },
                ) {
                    Text("Lauf abbrechen", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { confirmCancel = false }) {
                    Text("Weiterlaufen")
                }
            },
        )
    }
}

@Composable
private fun OverlayBanner(
    notice: ScanNotice?,
    onResume: () -> Unit,
    onCancel: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.surface,
        tonalElevation = 8.dp,
        shadowElevation = 8.dp,
    ) {
        Column(Modifier.padding(16.dp)) {
            Text(
                text = if (notice != null) noticeTitle(notice) else "X-Seite",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
            )
            Spacer(Modifier.height(4.dp))
            Text(
                text = if (notice != null) {
                    noticeMessage(notice)
                } else {
                    "Du kannst dich hier anmelden oder eine Bestätigung abschließen. Mit „Weiter scannen“ wird die Medienerfassung neu gestartet."
                },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(12.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                TextButton(onClick = onCancel) {
                    Text("Abbrechen")
                }
                Spacer(Modifier.width(8.dp))
                Button(onClick = onResume) {
                    Icon(Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Weiter scannen")
                }
            }
        }
    }
}

@Composable
private fun ProgressContent(
    ui: UiState,
    run: RunEntity?,
    onOpenXPage: () -> Unit,
    onRetry: () -> Unit,
    onCancelClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(modifier = modifier, color = MaterialTheme.colorScheme.background) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .systemBarsPadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 16.dp),
        ) {
            if (run == null) {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator()
                }
                return@Column
            }

            val processed = (run.completedCount + run.skippedCount + run.failedCount)
                .coerceAtMost(run.totalCount)
            val notice = ui.scanNotice

            Text(
                text = if (ui.scanDone) "Downloads" else "Erfassung läuft",
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.Bold,
            )
            Spacer(Modifier.height(2.dp))
            val accountLine = buildString {
                append('@').append(run.displayHandle)
                run.displayName?.takeIf { it.isNotBlank() }?.let { append(" · ").append(it) }
            }
            Text(
                text = accountLine,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(16.dp))

            if (!ui.scanDone) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = if (notice != null) {
                            "Erfassung pausiert"
                        } else {
                            "XBulkLoader erfasst die Medienseite von X …"
                        },
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
            } else {
                Text(
                    text = "Erfassung abgeschlossen. Die Downloads laufen weiter.",
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
            Spacer(Modifier.height(12.dp))

            if (ui.scanDone && run.totalCount > 0) {
                LinearProgressIndicator(
                    progress = { processed.toFloat() / run.totalCount.coerceAtLeast(1) },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(8.dp)
                        .clip(RoundedCornerShape(4.dp)),
                )
            } else {
                LinearProgressIndicator(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(8.dp)
                        .clip(RoundedCornerShape(4.dp)),
                )
            }
            Spacer(Modifier.height(16.dp))

            if (notice != null) {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.errorContainer,
                    ),
                ) {
                    Column(Modifier.padding(16.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                imageVector = Icons.Default.Warning,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onErrorContainer,
                                modifier = Modifier.size(20.dp),
                            )
                            Spacer(Modifier.width(8.dp))
                            Text(
                                text = noticeTitle(notice),
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.onErrorContainer,
                            )
                        }
                        Spacer(Modifier.height(8.dp))
                        Text(
                            text = noticeMessage(notice),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onErrorContainer,
                        )
                        if (notice != ScanNotice.ACCOUNT_UNAVAILABLE) {
                            Spacer(Modifier.height(12.dp))
                            Button(onClick = onRetry) {
                                Icon(Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("Erneut versuchen")
                            }
                        }
                    }
                }
                Spacer(Modifier.height(16.dp))
            }

            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                StatTile("Gesamt", run.totalCount.toString(), Modifier.weight(1f))
                StatTile("Geladen", run.completedCount.toString(), Modifier.weight(1f))
            }
            Spacer(Modifier.height(10.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                StatTile("Vorhanden", run.skippedCount.toString(), Modifier.weight(1f))
                StatTile(
                    label = "Fehler",
                    value = run.failedCount.toString(),
                    modifier = Modifier.weight(1f),
                    isError = run.failedCount > 0,
                )
            }
            Spacer(Modifier.height(16.dp))

            Text(
                text = if (ui.scanDone) {
                    "Du kannst die App jetzt in den Hintergrund schicken. Der Downloaddienst läuft weiter, bis alle Medien gespeichert sind."
                } else {
                    "Lass diesen Bildschirm geöffnet, solange die Erfassung läuft. XBulkLoader scrollt die Medienseite langsam nach unten und sammelt alle sichtbaren Beiträge. Downloads starten parallel."
                },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(20.dp))

            if (!ui.scanDone && notice == null) {
                OutlinedButton(
                    onClick = onOpenXPage,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(50.dp),
                ) {
                    Icon(Icons.Default.OpenInNew, contentDescription = null)
                    Spacer(Modifier.width(8.dp))
                    Text("X-Seite anzeigen")
                }
                Spacer(Modifier.height(10.dp))
            }

            OutlinedButton(
                onClick = onCancelClick,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(50.dp),
                colors = ButtonDefaults.outlinedButtonColors(
                    contentColor = MaterialTheme.colorScheme.error,
                ),
            ) {
                Icon(Icons.Default.Close, contentDescription = null)
                Spacer(Modifier.width(8.dp))
                Text("Abbrechen")
            }
        }
    }
}

@Composable
private fun StatTile(
    label: String,
    value: String,
    modifier: Modifier = Modifier,
    isError: Boolean = false,
) {
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
    ) {
        Column(Modifier.padding(14.dp)) {
            Text(
                text = value,
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.Bold,
                color = if (isError) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
            )
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

private const val SCROLL_SCRIPT = """
(function () {
  try {
    var el = window.__xbBulkScroller;
    if (!el || !el.isConnected) {
      el = document.scrollingElement || document.documentElement;
      if (!el || el.scrollHeight <= el.clientHeight + 20) {
        var best = null, bestHeight = 0;
        var nodes = document.querySelectorAll('main, [role="main"], [data-testid="primaryColumn"], body > div, div');
        for (var i = 0; i < nodes.length; i++) {
          var node = nodes[i];
          var style = getComputedStyle(node);
          var overflow = style.overflowY;
          if ((overflow === 'auto' || overflow === 'scroll') && node.scrollHeight > node.clientHeight + 100) {
            if (node.clientHeight > bestHeight) { best = node; bestHeight = node.clientHeight; }
          }
        }
        if (best) el = best;
      }
      window.__xbBulkScroller = el;
    }
    var step = Math.max(400, Math.round((el.clientHeight || window.innerHeight) * 0.8));
    var next = Math.min(el.scrollHeight, (el.scrollTop || 0) + step);
    el.scrollTop = next;
    if (el === document.scrollingElement || el === document.documentElement || el === document.body) {
      window.scrollTo(0, next);
    }
    window.dispatchEvent(new Event('scroll'));
    if (el !== document.body && el !== document.documentElement) el.dispatchEvent(new Event('scroll'));
    return JSON.stringify({ y: el.scrollTop, max: el.scrollHeight });
  } catch (e) {
    return '{}';
  }
})();
"""
