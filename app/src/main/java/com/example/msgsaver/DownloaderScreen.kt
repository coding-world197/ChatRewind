package com.example.msgsaver

import android.content.Intent
import android.widget.Toast
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.foundation.text.KeyboardOptions
import coil.compose.AsyncImage
import kotlinx.coroutines.launch

@Composable
fun DownloaderScreen() {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val clipboard = LocalClipboardManager.current
    LaunchedEffect(Unit) { Downloader.warmUp(ctx) }
    var link by remember { mutableStateOf("") }
    var info by remember { mutableStateOf<MediaInfo?>(null) }
    var error by remember { mutableStateOf("") }
    var fetching by remember { mutableStateOf(false) }
    var saving by remember { mutableStateOf(false) }
    var progress by remember { mutableStateOf(0f) }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp)) {
        Text("Paste a public video link", fontWeight = FontWeight.Bold, style = MaterialTheme.typography.titleMedium)
        Text(
            "Facebook, TikTok, YouTube and more. Instagram is coming soon.",
            color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium
        )
        Spacer(Modifier.height(12.dp))
        OutlinedTextField(
            value = link, onValueChange = { link = it; error = "" },
            modifier = Modifier.fillMaxWidth(), singleLine = true,
            placeholder = { Text("https://www.instagram.com/reel/...") },
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
            trailingIcon = { TextButton(onClick = { link = clipboard.getText()?.text.orEmpty() }) { Text("Paste") } }
        )
        Spacer(Modifier.height(10.dp))
        Button(
            onClick = {
                val l = link.trim()
                if (l.isEmpty()) { error = "Paste a link first."; return@Button }
                if (l.contains("instagram.com", true)) { error = "Instagram support is coming soon."; return@Button }
                scope.launch {
                    fetching = true; info = null; error = ""
                    Downloader.info(ctx, l).onSuccess { info = it }.onFailure { error = it.message.orEmpty() }
                    fetching = false
                }
            },
            enabled = !fetching && !saving, modifier = Modifier.fillMaxWidth()
        ) {
            if (fetching) {
                CircularProgressIndicator(
                    modifier = Modifier.size(18.dp), strokeWidth = 2.dp, color = LocalContentColor.current
                )
                Spacer(Modifier.width(10.dp))
            }
            Text(if (fetching) "Looking for the video..." else "Fetch video")
        }

        if (error.isNotEmpty()) {
            Spacer(Modifier.height(10.dp))
            Text(error, color = MaterialTheme.colorScheme.error)
        }

        info?.let { v ->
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
                            onClick = {
                                scope.launch {
                                    saving = true; error = ""; progress = 0f
                                    Downloader.save(ctx, link.trim()) { progress = it }
                                        .onSuccess {
                                            Toast.makeText(ctx, "Saved in Movies/ChatRewind", Toast.LENGTH_LONG).show()
                                        }
                                        .onFailure { error = it.message.orEmpty() }
                                    saving = false
                                }
                            },
                            enabled = !saving, modifier = Modifier.fillMaxWidth()
                        ) { Text(if (saving) "Downloading... ${(progress * 100).toInt()}%" else "Save video") }
                        if (saving) {
                            Spacer(Modifier.height(8.dp))
                            LinearProgressIndicator(progress = { progress }, modifier = Modifier.fillMaxWidth())
                        }
                    }
                }
            }
        }
    }
}
