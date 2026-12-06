package com.example.msgsaver

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.provider.MediaStore
import android.util.Log
import com.yausername.ffmpeg.FFmpeg
import com.yausername.youtubedl_android.YoutubeDL
import com.yausername.youtubedl_android.YoutubeDLRequest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File

data class MediaInfo(val title: String, val thumbnail: String?, val uploader: String?, val duration: Int?)

/** Runs yt-dlp directly inside the app (youtubedl-android). No server needed. */
object Downloader {
    private var ready = false
    @Volatile private var insecure = false  // set to true only if HTTPS certificate checks fail on this phone

    private fun isSsl(e: Throwable): Boolean {
        val m = (e.message ?: "").lowercase()
        return "ssl" in m || "certificate" in m
    }
    private var engineUpdated = false
    private var updateAttempts = 0
    private val updateLock = Mutex()

    /**
     * Facebook/TikTok/etc. change often, so the yt-dlp bundled in the APK gets outdated.
     * This downloads the newest yt-dlp (nightly build) once per app run, so downloads keep working
     * without releasing a new APK. If the phone is offline it silently skips and tries again later.
     */
    private suspend fun updateEngineOnce(ctx: Context) {
      updateLock.withLock {
        if (engineUpdated || updateAttempts >= 2) return@withLock
        updateAttempts++
        try {
            YoutubeDL.getInstance().updateYoutubeDL(ctx.applicationContext, YoutubeDL.UpdateChannel.NIGHTLY)
            engineUpdated = true
        } catch (e: Exception) {
            Log.e("Downloader", "engine update failed", e)
        }
      }
    }

    @Synchronized
    private fun ensureInit(ctx: Context) {
        if (ready) return
        val app = ctx.applicationContext
        YoutubeDL.getInstance().init(app)
        try { FFmpeg.getInstance().init(app) } catch (e: Exception) { /* merging may be unavailable */ }
        ready = true
    }

    private fun friendly(e: Throwable): String {
        val raw = e.message ?: ""
        val m = raw.lowercase()
        val line = raw.lines().lastOrNull { it.contains("ERROR", true) } ?: raw.lines().lastOrNull { it.isNotBlank() } ?: ""
        val detail = if (line.isBlank()) "" else "\n\nDetails: " + line.take(180)
        return when {
            "ssl" in m || "certificate" in m -> "Secure connection failed. Check your phone’s date and time, then try again."
            "private" in m -> "This video is private."
            "login" in m || "cookies" in m || "sign in" in m -> "This site needs login for this video."
            "unsupported url" in m -> "This link is not supported."
            "cannot parse data" in m || "please report" in m -> "This site changed recently. Connect to the internet, close the app, open it again and retry so the downloader can update itself.$detail"
            "unable to resolve" in m || "network" in m || "timed out" in m -> "No internet connection."
            else -> "Could not get this video. Make sure the link is public.$detail"
        }
    }

    suspend fun info(ctx: Context, link: String): Result<MediaInfo> = withContext(Dispatchers.IO) {
        try {
            ensureInit(ctx)
            updateEngineOnce(ctx)
            fun request() = YoutubeDLRequest(link).apply {
                addOption("--no-playlist")
                if (insecure) addOption("--no-check-certificates")
            }
            val i = try {
                YoutubeDL.getInstance().getInfo(request())
            } catch (e: Exception) {
                if (!insecure && isSsl(e)) { insecure = true; YoutubeDL.getInstance().getInfo(request()) } else throw e
            }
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
                // 1st try: best video+audio merged. 2nd try: a single ready-made file (no merging needed).
                val formats = listOf("bv*[ext=mp4]+ba[ext=m4a]/b[ext=mp4]/bv*+ba/b", "b[ext=mp4]/b")
                var file: File? = null
                var lastErr: Throwable? = null
                for (round in 0..1) {
                for (f in formats) {
                    dir.listFiles()?.forEach { it.delete() }
                    try {
                        val req = YoutubeDLRequest(link).apply {
                            addOption("--no-playlist")
                            if (insecure) addOption("--no-check-certificates")
                            addOption("-f", f)
                            addOption("--merge-output-format", "mp4")
                            addOption("-o", File(dir, "%(id)s.%(ext)s").absolutePath)
                        }
                        YoutubeDL.getInstance().execute(req, null) { p, _, _ -> onProgress((p / 100f).coerceIn(0f, 1f)) }
                        file = dir.listFiles()
                            ?.filter { it.isFile && it.length() > 0 && !it.name.endsWith(".part") && !it.name.endsWith(".ytdl") }
                            ?.maxByOrNull { it.length() }
                        if (file != null) break
                        lastErr = Exception("ERROR: no file was produced")
                    } catch (e: Exception) {
                        lastErr = e
                        Log.e("Downloader", "attempt with format $f failed", e)
                    }
                }
                if (file != null || insecure || lastErr?.let { isSsl(it) } != true) break
                insecure = true
                }
                if (file == null) throw lastErr ?: Exception("download failed")

                val values = ContentValues().apply {
                    put(MediaStore.Video.Media.DISPLAY_NAME, "ChatRewind_${System.currentTimeMillis()}.mp4")
                    put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
                    put(MediaStore.Video.Media.RELATIVE_PATH, "Movies/ChatRewind")
                    put(MediaStore.Video.Media.IS_PENDING, 1)
                }
                val resolver = ctx.contentResolver
                uri = resolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, values)
                    ?: throw Exception("ERROR: could not create the file in gallery")
                resolver.openOutputStream(uri)!!.use { out -> file.inputStream().use { it.copyTo(out) } }
                resolver.update(uri, ContentValues().apply { put(MediaStore.Video.Media.IS_PENDING, 0) }, null, null)
                Result.success(uri)
            } catch (e: Exception) {
                uri?.let { ctx.contentResolver.delete(it, null, null) }
                Result.failure(Exception(friendly(e).replace("Could not get this video. Make sure the link is public.", "Could not download this video.")))
            } finally {
                dir.deleteRecursively()
            }
        }
}
