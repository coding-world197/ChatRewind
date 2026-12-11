package com.example.msgsaver

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage

@Composable
fun DownloaderScreen() {
    if (SnapUi.open) SnapRecoveryScreen() else VideoLinkContent()
}

@Composable
private fun VideoLinkContent() {
    val ctx = LocalContext.current
    val clipboard = LocalClipboardManager.current
    val ui = DownloadUi
    LaunchedEffect(Unit) { Downloader.warmUp(ctx) }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp)) {
        Text("Paste a public video link", fontWeight = FontWeight.Bold, style = MaterialTheme.typography.titleMedium)
        Text(
            "Facebook, TikTok, YouTube, Snapchat Spotlight and more. Instagram is coming soon.",
            color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium
        )
        Spacer(Modifier.height(12.dp))
        OutlinedTextField(
            value = ui.link, onValueChange = { ui.link = it; ui.error = "" },
            modifier = Modifier.fillMaxWidth(), singleLine = true,
            placeholder = { Text("https://www.facebook.com/reel/...") },
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
            trailingIcon = { TextButton(onClick = { ui.link = clipboard.getText()?.text.orEmpty(); ui.error = "" }) { Text("Paste") } }
        )
        Spacer(Modifier.height(10.dp))
        Button(
            onClick = { ui.fetch(ctx) },
            enabled = !ui.fetching && !ui.saving, modifier = Modifier.fillMaxWidth()
        ) {
            if (ui.fetching) {
                CircularProgressIndicator(
                    modifier = Modifier.size(18.dp), strokeWidth = 2.dp, color = LocalContentColor.current
                )
                Spacer(Modifier.width(10.dp))
            }
            Text(if (ui.fetching) "Looking for the video..." else "Fetch video")
        }

        if (ui.error.isNotEmpty()) {
            Spacer(Modifier.height(10.dp))
            Text(ui.error, color = MaterialTheme.colorScheme.error)
        }

        val v = ui.info
        if (v != null && ui.link.trim() == ui.fetchedLink) {
            Spacer(Modifier.height(16.dp))
            Card(
                shape = RoundedCornerShape(16.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
            ) {
                Column {
                    if (v.thumbnail != null) {
                        AsyncImage(
                            model = v.thumbnail, contentDescription = null,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.fillMaxWidth().height(200.dp).clip(RoundedCornerShape(topStart = 16.dp, topEnd = 16.dp))
                        )
                    }
                    Column(Modifier.padding(14.dp)) {
                        Text(v.title, fontWeight = FontWeight.Bold, maxLines = 2)
                        Text(
                            listOfNotNull(v.uploader, v.duration?.let { "$it sec" }).joinToString("  •  "),
                            color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall
                        )
                        Spacer(Modifier.height(12.dp))
                        Button(
                            onClick = { ui.save(ctx) },
                            enabled = !ui.saving, modifier = Modifier.fillMaxWidth()
                        ) { Text(if (ui.saving) "Downloading... ${(ui.progress * 100).toInt()}%" else "Save video") }
                        if (ui.saving) {
                            Spacer(Modifier.height(8.dp))
                            LinearProgressIndicator(progress = { ui.progress }, modifier = Modifier.fillMaxWidth())
                            Spacer(Modifier.height(6.dp))
                            Text(
                                "You can switch tabs. The download keeps running.",
                                color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall
                            )
                        }
                    }
                }
            }
        }

        Spacer(Modifier.height(20.dp))
        Card(
            shape = RoundedCornerShape(16.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
        ) {
            Column(Modifier.padding(14.dp)) {
                Text("Snapchat Memories recovery", fontWeight = FontWeight.Bold)
                Text(
                    "Import your Snapchat My Data export and restore dates, GPS and captions.",
                    color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall
                )
                Spacer(Modifier.height(10.dp))
                OutlinedButton(onClick = { SnapUi.open = true }, modifier = Modifier.fillMaxWidth()) { Text("Open") }
            }
        }
    }
}
