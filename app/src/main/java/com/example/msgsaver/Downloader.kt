package com.example.msgsaver

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.provider.MediaStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

data class VideoInfo(val title: String, val thumbnail: String?, val uploader: String?, val duration: Int?)

/** Talks to the downloader backend (see /backend). yt-dlp runs on the server, never inside the app. */
object Downloader {
    // Emulator: 10.0.2.2 = your computer. Real phone on same Wi-Fi: http://<PC-IP>:5000
    // Production: your https:// server URL.
    const val BASE_URL = "http://10.0.2.2:5000"

    private fun errorText(c: HttpURLConnection): String {
        val body = try { c.errorStream?.bufferedReader()?.readText().orEmpty() } catch (e: Exception) { "" }
        return try { JSONObject(body).optString("error") } catch (e: Exception) { body }
            .ifBlank { "Server error (${c.responseCode})" }
    }

    suspend fun info(link: String): Result<VideoInfo> = withContext(Dispatchers.IO) {
        try {
            val c = URL("$BASE_URL/api/info").openConnection() as HttpURLConnection
            c.requestMethod = "POST"
            c.doOutput = true
            c.connectTimeout = 10000
            c.readTimeout = 70000
            c.setRequestProperty("Content-Type", "application/json")
            c.outputStream.use { it.write(JSONObject().put("url", link).toString().toByteArray()) }
            if (c.responseCode != 200) return@withContext Result.failure(Exception(errorText(c)))
            val j = JSONObject(c.inputStream.bufferedReader().readText())
            Result.success(VideoInfo(
                j.optString("title", "Video"),
                j.optString("thumbnail").takeIf { it.isNotBlank() && it != "null" },
                j.optString("uploader").takeIf { it.isNotBlank() && it != "null" },
                if (j.has("duration") && !j.isNull("duration")) j.optDouble("duration").toInt() else null
            ))
        } catch (e: Exception) {
            Result.failure(Exception("Could not reach the server. Check your internet."))
        }
    }

    /** Downloads the video and saves it to Movies/ChatRewind. No storage permission needed (Android 10+). */
    suspend fun save(ctx: Context, link: String): Result<Uri> = withContext(Dispatchers.IO) {
        var uri: Uri? = null
        try {
            val c = URL("$BASE_URL/api/download?url=" + URLEncoder.encode(link, "UTF-8"))
                .openConnection() as HttpURLConnection
            c.connectTimeout = 10000
            c.readTimeout = 300000
            if (c.responseCode != 200) return@withContext Result.failure(Exception(errorText(c)))

            val values = ContentValues().apply {
                put(MediaStore.Video.Media.DISPLAY_NAME, "ChatRewind_${System.currentTimeMillis()}.mp4")
                put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
                put(MediaStore.Video.Media.RELATIVE_PATH, "Movies/ChatRewind")
                put(MediaStore.Video.Media.IS_PENDING, 1)
            }
            val resolver = ctx.contentResolver
            uri = resolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, values)
                ?: return@withContext Result.failure(Exception("Could not create the file."))
            var bytes = 0L
            resolver.openOutputStream(uri)!!.use { out -> bytes = c.inputStream.use { it.copyTo(out) } }
            if (bytes == 0L) throw Exception("Downloaded file is empty.")
            resolver.update(uri, ContentValues().apply { put(MediaStore.Video.Media.IS_PENDING, 0) }, null, null)
            Result.success(uri)
        } catch (e: Exception) {
            uri?.let { ctx.contentResolver.delete(it, null, null) }
            Result.failure(Exception(e.message ?: "Download failed."))
        }
    }
}
