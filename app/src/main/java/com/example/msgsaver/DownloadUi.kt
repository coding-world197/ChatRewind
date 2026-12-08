package com.example.msgsaver

import android.content.Context
import android.widget.Toast
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * State of the Download tab lives here (not inside the screen), so switching to another tab and coming back
 * keeps the link, the preview and a running download. The work runs in an app-wide scope for the same reason.
 */
object DownloadUi {
    var link by mutableStateOf("")
    var fetchedLink by mutableStateOf("")
    var info by mutableStateOf<MediaInfo?>(null)
    var error by mutableStateOf("")
    var fetching by mutableStateOf(false)
    var saving by mutableStateOf(false)
    var progress by mutableStateOf(0f)

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    fun fetch(ctx: Context) {
        if (fetching || saving) return
        val l = link.trim()
        if (l.isEmpty()) { error = "Paste a link first."; return }
        if (l.contains("instagram.com", true)) { error = "Instagram support is coming soon."; return }
        val app = ctx.applicationContext
        scope.launch {
            fetching = true; info = null; error = ""
            Downloader.info(app, l)
                .onSuccess { info = it; fetchedLink = l }
                .onFailure { error = it.message.orEmpty() }
            fetching = false
        }
    }

    fun save(ctx: Context) {
        if (saving || fetching || info == null) return
        val l = fetchedLink
        val app = ctx.applicationContext
        scope.launch {
            saving = true; error = ""; progress = 0f
            Downloader.save(app, l) { progress = it }
                .onSuccess { Toast.makeText(app, "Saved in Movies/ChatRewind", Toast.LENGTH_LONG).show() }
                .onFailure { error = it.message.orEmpty() }
            saving = false
        }
    }
}
