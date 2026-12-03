package com.example.msgsaver

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.provider.MediaStore
import com.yausername.ffmpeg.FFmpeg
import com.yausername.youtubedl_android.YoutubeDL
import com.yausername.youtubedl_android.YoutubeDLRequest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

data class MediaInfo(val title: String, val thumbnail: String?, val uploader: String?, val duration: Int?)

/** Runs yt-dlp directly inside the app (youtubedl-android). No server needed. */
object Downloader {
    private var ready = false

    @Synchronized
    private fun ensureInit(ctx: Context) {
        if (ready) return
        val app = ctx.applicationContext
        YoutubeDL.getInstance().init(app)
        try { FFmpeg.getInstance().init(app) } catch (e: Exception) { /* merging may be unavailable */ }
        ready = true
    }

    private fun friendly(e: Throwable): String {
        val m = (e.message ?: "").lowercase()
        return when {
            "private" in m -> "This video is private."
            "login" in m || "cookies" in m || "sign in" in m -> "This site needs login for this video."
            "unsupported url" in m -> "This link is not supported."
            "unable to resolve" in m || "network" in m || "timed out" in m -> "No internet connection."
            else -> "Could not get this video. Make sure the link is public."
        }
    }

    suspend fun info(ctx: Context, link: String): Result<MediaInfo> = withContext(Dispatchers.IO) {
        try {
            ensureInit(ctx)
            val req = YoutubeDLRequest(link).apply { addOption("--no-playlist") }
            val i = YoutubeDL.getInstance().getInfo(req)
            Result.success(MediaInfo(i.title ?: "Video", i.thumbnail, i.uploader, i.duration.takeIf { it > 0 }))
        } catch (e: Exception) {
            Result.failure(Exception(friendly(e)))
        }
    }

    /** Downloads to the app cache, then saves into Movies/ChatRewind (no storage permission needed). */
    suspend fun save(ctx: Context, link: String, onProgress: (Float) -> Unit): Result<Uri> =
        withContext(Dispatchers.IO) {
            val dir = File(ctx.cacheDir, "dl_${System.currentTimeMillis()}").apply { mkdirs() }
            var uri: Uri? = null
            try {
                ensureInit(ctx)
                val req = YoutubeDLRequest(link).apply {
                    addOption("--no-playlist")
                    addOption("-f", "bv*[ext=mp4]+ba[ext=m4a]/b[ext=mp4]/bv*+ba/b")
                    addOption("--merge-output-format", "mp4")
                    addOption("-o", File(dir, "%(id)s.%(ext)s").absolutePath)
                }
                YoutubeDL.getInstance().execute(req, null) { p, _, _ -> onProgress((p / 100f).coerceIn(0f, 1f)) }

                val file = dir.listFiles()?.filter { it.isFile && it.length() > 0 && !it.name.endsWith(".part") }
                    ?.maxByOrNull { it.length() }
                    ?: throw Exception("empty")

                val values = ContentValues().apply {
                    put(MediaStore.Video.Media.DISPLAY_NAME, "ChatRewind_${System.currentTimeMillis()}.mp4")
                    put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
                    put(MediaStore.Video.Media.RELATIVE_PATH, "Movies/ChatRewind")
                    put(MediaStore.Video.Media.IS_PENDING, 1)
                }
                val resolver = ctx.contentResolver
                uri = resolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, values)
                    ?: throw Exception("Could not create the file.")
                resolver.openOutputStream(uri)!!.use { out -> file.inputStream().use { it.copyTo(out) } }
                resolver.update(uri, ContentValues().apply { put(MediaStore.Video.Media.IS_PENDING, 0) }, null, null)
                Result.success(uri)
            } catch (e: Exception) {
                uri?.let { ctx.contentResolver.delete(it, null, null) }
                Result.failure(Exception(friendly(e)))
            } finally {
                dir.deleteRecursively()
            }
        }
}
