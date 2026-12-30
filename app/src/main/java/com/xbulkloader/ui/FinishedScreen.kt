package com.xbulkloader.ui

import android.content.Context
import android.content.Intent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.xbulkloader.core.FileNames
import com.xbulkloader.data.db.ItemStatus
import com.xbulkloader.data.db.RunEntity
import com.xbulkloader.data.db.RunItemEntity
import com.xbulkloader.data.db.RunStatus

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FinishedScreen(
    viewModel: MainViewModel,
    run: RunEntity?,
    items: List<RunItemEntity>,
    busy: Boolean,
) {
    val context = LocalContext.current
    Scaffold(
        modifier = Modifier.fillMaxSize(),
        topBar = { TopAppBar(title = { Text(titleFor(run?.status)) }) },
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 16.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            if (run == null) {
                Text("Lade Zusammenfassung …", style = MaterialTheme.typography.bodyMedium)
                return@Column
            }

            val success = run.status.isSuccess
            Icon(
                imageVector = if (success) Icons.Default.CheckCircle else Icons.Default.Warning,
                contentDescription = null,
                tint = if (run.status == RunStatus.COMPLETED) {
                    MaterialTheme.colorScheme.primary
                } else if (success) {
                    MaterialTheme.colorScheme.error
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                },
                modifier = Modifier.size(64.dp),
            )
            Spacer(Modifier.height(10.dp))
            Text(
                text = titleFor(run.status),
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.Bold,
                textAlign = TextAlign.Center,
            )
            Spacer(Modifier.height(6.dp))
            Text(
                text = subtitleFor(run),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )

            Spacer(Modifier.height(20.dp))
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp)) {
                    SummaryRow("Konto", "@${run.displayHandle}")
                    run.displayName?.let { SummaryRow("Anzeigename", it) }
                    SummaryRow("Modus", selectionLabel(run.selection))
                    SummaryRow("Gefunden", run.totalCount.toString())
                    SummaryRow("Geladen", run.completedCount.toString())
                    SummaryRow("Bereits vorhanden", run.skippedCount.toString())
                    SummaryRow("Fehlgeschlagen", run.failedCount.toString())
                }
            }

            val failedItems = items.filter { it.status == ItemStatus.FAILED }
            if (failedItems.isNotEmpty()) {
                Spacer(Modifier.height(16.dp))
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.errorContainer,
                    ),
                ) {
                    Column(Modifier.padding(16.dp)) {
                        Text(
                            text = "Fehlgeschlagene Dateien",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onErrorContainer,
                        )
                        Spacer(Modifier.height(6.dp))
                        failedItems.take(8).forEach { item ->
                            val name = runCatching {
                                FileNames.baseName(item.createdAtEpochSeconds, item.tweetId, item.mediaIndex)
                            }.getOrDefault(item.mediaKey)
                            Text(
                                text = "$name · ${item.error ?: "Unbekannter Fehler"}",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onErrorContainer,
                            )
                        }
                        if (failedItems.size > 8) {
                            Text(
                                text = "… und ${failedItems.size - 8} weitere",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onErrorContainer,
                            )
                        }
                    }
                }
            }

            Spacer(Modifier.height(24.dp))
            val stored = run.completedCount + run.skippedCount
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                when (run.status) {
                    RunStatus.COMPLETED -> {
                        if (stored > 0) {
                            Button(
                                onClick = { openGallery(context) },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(52.dp),
                            ) {
                                Icon(Icons.Default.Image, contentDescription = null)
                                Spacer(Modifier.width(8.dp))
                                Text("Galerie öffnen")
                            }
                        }
                        OutlinedButton(
                            onClick = { viewModel.goToStart() },
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text("Neuer Lauf")
                        }
                    }

                    RunStatus.COMPLETED_WITH_ERRORS -> {
                        Button(
                            onClick = { viewModel.retryRun(run) },
                            enabled = !busy,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text("Fehlgeschlagene erneut versuchen")
                        }
                        if (stored > 0) {
                            OutlinedButton(
                                onClick = { openGallery(context) },
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Text("Galerie öffnen")
                            }
                        }
                        TextButton(onClick = { viewModel.goToStart() }) {
                            Text("Neuer Lauf")
                        }
                    }

                    RunStatus.INTERRUPTED -> {
                        Button(
                            onClick = { viewModel.retryRun(run) },
                            enabled = !busy,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text("Fortsetzen")
                        }
                        OutlinedButton(
                            onClick = { viewModel.goToStart() },
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text("Zurück zum Start")
                        }
                    }

                    RunStatus.FAILED -> {
                        OutlinedButton(
                            onClick = { viewModel.retryRun(run) },
                            enabled = !busy,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text("Erneut versuchen")
                        }
                        Button(
                            onClick = { viewModel.goToStart() },
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text("Zurück zum Start")
                        }
                    }

                    else -> {
                        Button(
                            onClick = { viewModel.goToStart() },
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text("Zurück zum Start")
                        }
                    }
                }
            }
        }
    }
}

private fun titleFor(status: RunStatus?): String = when (status) {
    RunStatus.COMPLETED -> "Fertig"
    RunStatus.COMPLETED_WITH_ERRORS -> "Fertig mit Fehlern"
    RunStatus.INTERRUPTED -> "Unterbrochen"
    RunStatus.FAILED -> "Fehlgeschlagen"
    RunStatus.CANCELED -> "Abgebrochen"
    else -> "Läuft"
}

private fun subtitleFor(run: RunEntity): String = when (run.status) {
    RunStatus.COMPLETED -> {
        if (run.completedCount + run.skippedCount == 0) {
            "Keine passenden Medien gefunden. Möglicherweise enthält das Konto keine Medien für diesen Modus."
        } else {
            "${run.completedCount} Medien gespeichert" +
                if (run.skippedCount > 0) ", ${run.skippedCount} waren bereits vorhanden." else "."
        }
    }

    RunStatus.COMPLETED_WITH_ERRORS ->
        "${run.completedCount + run.skippedCount} Medien gespeichert, ${run.failedCount} fehlgeschlagen. Du kannst es erneut versuchen – vorhandene Dateien werden übersprungen."

    RunStatus.INTERRUPTED ->
        "Der Lauf wurde unterbrochen. Bereits gespeicherte Dateien bleiben in der Galerie. Beim Fortsetzen wird neu erfasst und Vorhandenes übersprungen."

    RunStatus.FAILED ->
        run.message ?: "Der Lauf konnte nicht abgeschlossen werden."

    RunStatus.CANCELED ->
        "Der Lauf wurde abgebrochen. Bereits gespeicherte Dateien bleiben in der Galerie."

    else -> ""
}

@Composable
private fun SummaryRow(label: String, value: String) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp),
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.width(16.dp))
        Text(
            text = value,
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.SemiBold,
            textAlign = TextAlign.End,
            modifier = Modifier.weight(1f),
        )
    }
}

private fun openGallery(context: Context) {
    val intent = Intent(Intent.ACTION_VIEW).apply {
        type = "*/*"
        putExtra(Intent.EXTRA_MIME_TYPES, arrayOf("image/*", "video/*"))
        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
    runCatching { context.startActivity(Intent.createChooser(intent, "Galerie öffnen")) }
}
