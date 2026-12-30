package com.xbulkloader.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.xbulkloader.data.db.RunEntity

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun StartScreen(viewModel: MainViewModel, ui: UiState) {
    val interrupted by viewModel.latestInterrupted.collectAsStateWithLifecycle()
    val clipboard = LocalClipboardManager.current

    Scaffold(
        modifier = Modifier.fillMaxSize(),
        topBar = {
            TopAppBar(
                title = { Text("XBulkLoader", fontWeight = FontWeight.Bold) },
                actions = {
                    TextButton(onClick = { viewModel.logout() }) {
                        Text("Abmelden")
                    }
                },
            )
        },
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 16.dp),
        ) {
            Text(
                text = "X-Konto eingeben",
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.SemiBold,
            )
            Spacer(Modifier.height(8.dp))
            Text(
                text = "Füge einen Link zu einem X-Konto ein, zum Beispiel https://x.com/kontoname. Erfasst werden nur Medien, die dein angemeldetes Konto sehen kann.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(16.dp))
            OutlinedTextField(
                value = ui.linkInput,
                onValueChange = viewModel::onLinkInputChange,
                modifier = Modifier.fillMaxWidth(),
                label = { Text("Kontolink oder @Name") },
                placeholder = { Text("https://x.com/kontoname") },
                singleLine = true,
                isError = ui.linkError != null,
                supportingText = ui.linkError?.let { message -> { Text(message) } },
                trailingIcon = {
                    TextButton(
                        onClick = {
                            val pasted = clipboard.getText()?.text?.trim().orEmpty()
                            if (pasted.isNotEmpty()) viewModel.onLinkInputChange(pasted)
                        },
                    ) {
                        Text("Einfügen")
                    }
                },
                keyboardOptions = KeyboardOptions(
                    keyboardType = KeyboardType.Uri,
                    imeAction = ImeAction.Go,
                ),
                keyboardActions = KeyboardActions(onGo = { viewModel.submitLink() }),
            )
            Spacer(Modifier.height(12.dp))
            Button(
                onClick = viewModel::submitLink,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(52.dp),
            ) {
                Icon(Icons.Default.Search, contentDescription = null)
                Spacer(Modifier.width(8.dp))
                Text("Konto auflösen")
            }

            if (interrupted != null) {
                Spacer(Modifier.height(24.dp))
                InterruptedCard(
                    run = interrupted!!,
                    onResume = { viewModel.resumeInterrupted(it) },
                    onDismiss = { viewModel.dismissInterrupted(it.id) },
                )
            }

            Spacer(Modifier.height(24.dp))
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f),
                ),
            ) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = "So funktioniert’s",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                    )
                    InfoLine("Bilder in Originalgröße, Videos in bester MP4-Qualität, GIFs als MP4")
                    InfoLine("Nur Beiträge des Kontos inklusive Antworten – keine Retweets, keine Zitate")
                    InfoLine("Galerie: Pictures/XBulkLoader/<Konto> und Movies/XBulkLoader/<Konto>")
                    InfoLine("Bereits vorhandene Dateien werden bei einem neuen Lauf übersprungen")
                }
            }
        }
    }
}

@Composable
private fun InfoLine(text: String) {
    Row {
        Text(
            text = "•",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.primary,
        )
        Spacer(Modifier.width(8.dp))
        Text(
            text = text,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun InterruptedCard(
    run: RunEntity,
    onResume: (RunEntity) -> Unit,
    onDismiss: (RunEntity) -> Unit,
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.secondaryContainer,
        ),
    ) {
        Column(Modifier.padding(16.dp)) {
            Text(
                text = "Unvollständiger Lauf",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSecondaryContainer,
            )
            Spacer(Modifier.height(4.dp))
            Text(
                text = "@${run.displayHandle} · ${selectionLabel(run.selection)} · " +
                    "${run.completedCount + run.skippedCount} gespeichert, ${run.failedCount} Fehler",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSecondaryContainer,
            )
            Spacer(Modifier.height(6.dp))
            Text(
                text = "Beim Fortsetzen wird das Konto neu erfasst. Bereits gespeicherte Dateien werden übersprungen.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSecondaryContainer,
            )
            Spacer(Modifier.height(12.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = { onResume(run) }) {
                    Text("Fortsetzen")
                }
                OutlinedButton(onClick = { onDismiss(run) }) {
                    Text("Verwerfen")
                }
            }
        }
    }
}
