package com.example.msgsaver

import android.content.Intent
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage

/** Snapchat Memories recovery. Opened from the Download tab and styled like the rest of the app. */
@Composable
fun SnapRecoveryScreen() {
    val ctx = LocalContext.current
    val ui = SnapUi
    BackHandler(enabled = true) { ui.open = false }

    val zipPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isNotEmpty()) ui.pickZips(ctx, uris)
    }
    val dirPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) ui.pickOutput(ctx, uri)
    }
    val card = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
    val muted = MaterialTheme.colorScheme.onSurfaceVariant

    LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = { ui.open = false }) { Text("← Back") }
            }
            Text("Snapchat Memories recovery", fontWeight = FontWeight.Bold, style = MaterialTheme.typography.titleMedium)
            Text(
                "Import your official Snapchat My Data export. ChatRewind restores the capture date and GPS where the export has them, " +
                    "and merges captions and stickers into photos. Everything is processed on this phone. Nothing is uploaded.",
                color = muted, style = MaterialTheme.typography.bodyMedium
            )
        }

        item {
            Card(shape = RoundedCornerShape(16.dp), colors = card) {
                Column(Modifier.padding(14.dp)) {
                    Text("Before you start", fontWeight = FontWeight.Bold)
                    Spacer(Modifier.height(4.dp))
                    Text(
                        "1. On accounts.snapchat.com open My Data, turn on \"Export your Memories\" and \"Export JSON files\", then request the export.\n" +
                            "2. Download every ZIP Snapchat gives you. Only the first one (without a number) contains the dates and GPS file.\n" +
                            "3. Select all of the ZIP files below.",
                        color = muted, style = MaterialTheme.typography.bodySmall
                    )
                }
            }
        }

        item {
            Card(shape = RoundedCornerShape(16.dp), colors = card) {
                Column(Modifier.padding(14.dp)) {
                    Text("1. Snapchat ZIP files", fontWeight = FontWeight.Bold)
                    if (ui.zipNames.isNotEmpty()) {
                        Spacer(Modifier.height(4.dp))
                        Text(ui.zipNames.joinToString("\n"), color = muted, style = MaterialTheme.typography.bodySmall)
                    }
                    Spacer(Modifier.height(8.dp))
                    OutlinedButton(
                        onClick = { zipPicker.launch(arrayOf("application/zip", "application/x-zip-compressed", "application/octet-stream")) },
                        enabled = !ui.running, modifier = Modifier.fillMaxWidth()
                    ) { Text(if (ui.zips.isEmpty()) "Select ZIP files" else "Change ZIP files") }

                    Spacer(Modifier.height(14.dp))
                    Text("2. Output folder", fontWeight = FontWeight.Bold)
                    if (ui.outName.isNotEmpty()) {
                        Spacer(Modifier.height(4.dp))
                        Text(ui.outName, color = muted, style = MaterialTheme.typography.bodySmall)
                    }
                    Spacer(Modifier.height(8.dp))
                    OutlinedButton(
                        onClick = { dirPicker.launch(null) },
                        enabled = !ui.running, modifier = Modifier.fillMaxWidth()
                    ) { Text(if (ui.outTree == null) "Select output folder" else "Change output folder") }

                    Spacer(Modifier.height(14.dp))
                    if (ui.running) {
                        Button(onClick = { ui.cancel() }, modifier = Modifier.fillMaxWidth()) { Text("Cancel") }
                    } else {
                        Button(
                            onClick = { ui.start(ctx) },
                            enabled = ui.zips.isNotEmpty() && ui.outTree != null, modifier = Modifier.fillMaxWidth()
                        ) { Text("Start recovery") }
                    }
                }
            }
        }

        if (ui.running || ui.phase.isNotEmpty()) {
            item {
                Column {
                    Text(ui.phase, color = muted, style = MaterialTheme.typography.bodySmall)
                    Spacer(Modifier.height(6.dp))
                    if (ui.running && ui.indeterminate) LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                    else if (ui.running || ui.finished) LinearProgressIndicator(progress = { ui.progress }, modifier = Modifier.fillMaxWidth())
                    if (ui.running) {
                        Spacer(Modifier.height(6.dp))
                        Text("Large exports take a while. You can switch tabs, but keep the app open.", color = muted, style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
        }

        if (ui.fatal.isNotEmpty()) {
            item { Text(ui.fatal, color = MaterialTheme.colorScheme.error) }
        }

        if (ui.finished || ui.stats.found > 0) {
            item {
                val s = ui.stats
                Card(shape = RoundedCornerShape(16.dp), colors = card) {
                    Column(Modifier.padding(14.dp)) {
                        Text("Results", fontWeight = FontWeight.Bold)
                        Spacer(Modifier.height(6.dp))
                        StatLine("Total files found", s.found)
                        StatLine("Recovered", s.recovered)
                        StatLine("Images", s.images)
                        StatLine("Videos", s.videos)
                        StatLine("Matched with a date", s.matched)
                        StatLine("Dates written into photos", s.datesRestored)
                        StatLine("GPS written into photos", s.gpsRestored)
                        StatLine("Overlays merged", s.overlaysMerged)
                        StatLine("  of which approximate", s.overlaysApprox)
                        StatLine("Skipped", s.skipped)
                        StatLine("Errors", s.errors)
                        Spacer(Modifier.height(8.dp))
                        Text(
                            "Photos with a date and GPS carry them inside the file. Videos are kept unchanged; their dates are in recovery_report.csv. " +
                                "Originals are never changed. A missing date or GPS means the export did not contain it.",
                            color = muted, style = MaterialTheme.typography.bodySmall
                        )
                    }
                }
            }
        }

        if (ui.messages.isNotEmpty()) {
            item {
                Card(shape = RoundedCornerShape(16.dp), colors = card) {
                    Column(Modifier.padding(14.dp)) {
                        Text("Notes (${ui.messages.size})", fontWeight = FontWeight.Bold)
                        Spacer(Modifier.height(4.dp))
                        Text(
                            ui.messages.take(25).joinToString("\n\n") +
                                (if (ui.messages.size > 25) "\n\n+ ${ui.messages.size - 25} more" else ""),
                            color = muted, style = MaterialTheme.typography.bodySmall
                        )
                    }
                }
            }
        }

        if (ui.items.isNotEmpty()) {
            item { Text("Recovered files", fontWeight = FontWeight.Bold) }
            items(ui.items.take(300)) { item ->
                Card(
                    shape = RoundedCornerShape(14.dp), colors = card,
                    modifier = Modifier.fillMaxWidth().clickable {
                        val i = Intent(Intent.ACTION_VIEW)
                            .setDataAndType(item.uri, item.mime)
                            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
                        try { ctx.startActivity(i) } catch (e: Exception) {
                            Toast.makeText(ctx, "No app found to open this file.", Toast.LENGTH_SHORT).show()
                        }
                    }
                ) {
                    Row(Modifier.padding(10.dp), verticalAlignment = Alignment.CenterVertically) {
                        if (!item.isVideo) {
                            AsyncImage(
                                model = item.uri, contentDescription = null, contentScale = ContentScale.Crop,
                                modifier = Modifier.size(56.dp).clip(RoundedCornerShape(10.dp))
                            )
                        } else {
                            Text("🎬", modifier = Modifier.size(56.dp).wrapContentSize(Alignment.Center))
                        }
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f)) {
                            Text(item.name, maxLines = 1, fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.bodyMedium)
                            Text(
                                listOfNotNull(item.dateUtc?.replace("T", " ")?.removeSuffix("Z")?.plus(" UTC"), if (item.hasGps) "GPS" else null)
                                    .joinToString("  •  ").ifEmpty { "No date in export" },
                                color = muted, style = MaterialTheme.typography.bodySmall
                            )
                            if (item.note.isNotEmpty()) Text(item.note, color = muted, style = MaterialTheme.typography.bodySmall, maxLines = 2)
                        }
                    }
                }
            }
            if (ui.items.size > 300) item { Text("Showing 300 of ${ui.items.size}. All files are in the output folder.", color = muted, style = MaterialTheme.typography.bodySmall) }
        }
    }
}

@Composable
private fun StatLine(label: String, value: Int) {
    Row(Modifier.fillMaxWidth().padding(vertical = 2.dp), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(label, style = MaterialTheme.typography.bodyMedium)
        Text(value.toString(), fontWeight = FontWeight.Bold, style = MaterialTheme.typography.bodyMedium)
    }
}
