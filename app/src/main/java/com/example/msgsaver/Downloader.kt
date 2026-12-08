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
import org.json.JSONObject
import java.io.File

data class MediaInfo(val title: String, val thumbnail: String?, val uploader: String?, val duration: Int?)

/** Runs yt-dlp directly inside the app (youtubedl-android). No server needed. */
object Downloader {
    private var ready = false
    @Volatile private var insecure = false  // true only if HTTPS certificate checks fail on this phone
    private var engineChecked = false
    private val updateLock = Mutex()

    // The page is read only once: Fetch saves the video info, Save reuses it (no second extraction).
    private var cachedLink: String? = null
    private var cachedFile: File? = null
    private var cachedAt = 0L

    private const val DAY_MS = 24L * 60 * 60 * 1000
    private const val INFO_MAX_AGE_MS = 8L * 60 * 1000
    // 1) a ready single file of 720p+ (fastest, no merging) 2) best video up to 1080p + audio 3) anything
    private const val FORMAT = "b[ext=mp4][height>=720]/bv*[height<=1080]+ba/b[ext=mp4]/b"
    private const val FORMAT_SIMPLE = "b[ext=mp4]/b"

    private fun isSsl(e: Throwable): Boolean {
        val m = (e.message ?: "").lowercase()
        return "ssl" in m || "certificate" in m
    }

    @Synchronized
    private fun ensureInit(ctx: Context) {
        if (ready) return
        val app = ctx.applicationContext
        YoutubeDL.getInstance().init(app)
        try { FFmpeg.getInstance().init(app) } catch (e: Exception) { /* merging may be unavailable */ }
        ready = true
    }

    /**
     * Newest yt-dlp (nightly) keeps Facebook, TikTok, Snapchat etc. working without a new APK.
     * It runs in the background when the Download tab opens, and at most once per day.
     */
    private suspend fun updateEngineIfDue(ctx: Context) {
        updateLock.withLock {
            if (engineChecked) return@withLock
            val prefs = ctx.applicationContext.getSharedPreferences("downloader", Context.MODE_PRIVATE)
            if (System.currentTimeMillis() - prefs.getLong("last_update", 0L) < DAY_MS) {
                engineChecked = true
                return@withLock
            }
            try {
                YoutubeDL.getInstance().updateYoutubeDL(ctx.applicationContext, YoutubeDL.UpdateChannel.NIGHTLY)
                prefs.edit().putLong("last_update", System.currentTimeMillis()).apply()
                engineChecked = true
            } catch (e: Exception) {
                Log.e("Downloader", "engine update failed", e)
            }
        }
    }

    /** Call when the Download tab opens, so the slow parts are ready before the user taps Fetch. */
    suspend fun warmUp(ctx: Context) {
        withContext(Dispatchers.IO) {
            try {
                ensureInit(ctx)
                updateEngineIfDue(ctx)
            } catch (e: Exception) {
                Log.e("Downloader", "warm-up failed", e)
            }
        }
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
            "cannot parse data" in m -> "This site changed recently. Connect to the internet, close the app, open it again and retry so the downloader can update itself.$detail"
            "unable to resolve" in m || "network" in m || "timed out" in m -> "No internet connection."
            else -> "Could not get this video. Make sure the link is public.$detail"
        }
    }

    private fun YoutubeDLRequest.common(): YoutubeDLRequest {
        addOption("--no-playlist")
        addOption("--no-warnings")
        addOption("--socket-timeout", 20)
        // Some sites (e.g. Snapchat) report an odd file extension, which yt-dlp blocks by default.
        // We name the output file ourselves (.mp4) and never open or run it, so this is safe here.
        addOption("--compat-options", "allow-unsafe-ext")
        if (insecure) addOption("--no-check-certificates")
        return this
    }

    private fun fetchJson(link: String): String {
        fun run(): String {
            val req = YoutubeDLRequest(link).common().apply { addOption("-J") }
            return YoutubeDL.getInstance().execute(req, null, null).out
        }
        return try {
            run()
        } catch (e: Exception) {
            if (!insecure && isSsl(e)) { insecure = true; run() } else throw e
        }
    }

    suspend fun info(ctx: Context, link: String): Result<MediaInfo> = withContext(Dispatchers.IO) {
        try {
            ensureInit(ctx)
            updateLock.withLock { }  // wait only if the engine update is running right now
            val raw = fetchJson(link)
            val start = raw.indexOf('{')
            val end = raw.lastIndexOf('}')
            if (start < 0 || end <= start) throw Exception("ERROR: could not read the video information")
            val clean = raw.substring(start, end + 1)
            val j = JSONObject(clean)
            val f = File(ctx.cacheDir, "info.json").apply { writeText(clean) }
            cachedLink = link; cachedFile = f; cachedAt = System.currentTimeMillis()
            Result.success(MediaInfo(
                j.optString("title").ifBlank { "Video" },
                j.optString("thumbnail").takeIf { it.isNotBlank() && it != "null" },
                j.optString("uploader").takeIf { it.isNotBlank() && it != "null" },
                if (j.has("duration") && !j.isNull("duration")) j.optDouble("duration").toInt().takeIf { it > 0 } else null
            ))
        } catch (e: Exception) {
            Log.e("Downloader", "info failed", e)
            Result.failure(Exception(friendly(e)))
        }
    }

    private fun usableInfo(link: String): File? =
        cachedFile?.takeIf { cachedLink == link && it.exists() && System.currentTimeMillis() - cachedAt < INFO_MAX_AGE_MS }

    /** Downloads to the app cache, then saves into Movies/ChatRewind (no storage permission needed). */
    suspend fun save(ctx: Context, link: String, onProgress: (Float) -> Unit): Result<Uri> =
        withContext(Dispatchers.IO) {
            val dir = File(ctx.cacheDir, "dl_${System.currentTimeMillis()}").apply { mkdirs() }
            var uri: Uri? = null
            try {
                ensureInit(ctx)
                val infoFile = usableInfo(link)
                val modes = if (infoFile != null) listOf(true, false) else listOf(false)
                var file: File? = null
                var lastErr: Throwable? = null
                outer@ for (round in 0..1) {
                    for (f in listOf(FORMAT, FORMAT_SIMPLE)) {
                        for (useInfo in modes) {
                            dir.listFiles()?.forEach { it.delete() }
                            try {
                                val req = if (useInfo && infoFile != null)
                                    YoutubeDLRequest(emptyList<String>()).apply { addOption("--load-info-json", infoFile.absolutePath) }
                                else YoutubeDLRequest(link)
                                req.common().apply {
                                    addOption("-f", f)
                                    addOption("--merge-output-format", "mp4")
                                    addOption("-N", 4)  // download fragments in parallel (faster for HLS/DASH)
                                    addOption("--no-mtime")
                                    addOption("-o", File(dir, "%(id)s.mp4").absolutePath)
                                }
                                YoutubeDL.getInstance().execute(req, null) { p, _, _ -> onProgress((p / 100f).coerceIn(0f, 1f)) }
                                file = dir.listFiles()
                                    ?.filter { it.isFile && it.length() > 0 && !it.name.endsWith(".part") && !it.name.endsWith(".ytdl") }
                                    ?.maxByOrNull { it.length() }
                                if (file != null) break@outer
                                lastErr = Exception("ERROR: no file was produced")
                            } catch (e: Exception) {
                                lastErr = e
                                Log.e("Downloader", "attempt failed (format=$f, fromInfo=$useInfo)", e)
                            }
                        }
                    }
                    if (insecure || lastErr?.let { isSsl(it) } != true) break
                    insecure = true
                }
                val saved = file ?: throw (lastErr ?: Exception("download failed"))

                val values = ContentValues().apply {
                    put(MediaStore.Video.Media.DISPLAY_NAME, "ChatRewind_${System.currentTimeMillis()}.mp4")
                    put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
                    put(MediaStore.Video.Media.RELATIVE_PATH, "Movies/ChatRewind")
                    put(MediaStore.Video.Media.IS_PENDING, 1)
                }
                val resolver = ctx.contentResolver
                uri = resolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, values)
                    ?: throw Exception("ERROR: could not create the file in gallery")
                resolver.openOutputStream(uri)!!.use { out -> saved.inputStream().use { it.copyTo(out, 256 * 1024) } }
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
