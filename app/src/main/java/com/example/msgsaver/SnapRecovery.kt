package com.example.msgsaver

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RectF
import android.media.ExifInterface
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.os.StatFs
import android.provider.OpenableColumns
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.documentfile.provider.DocumentFile
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import java.io.Closeable
import java.io.File
import java.io.IOException
import java.io.OutputStream
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.util.zip.ZipEntry
import java.util.zip.ZipException
import java.util.zip.ZipFile
import kotlin.math.abs
import kotlin.math.max

/** Numbers shown on the results card. */
data class SnapStats(
    val found: Int = 0,            // memories (photo/video files) found in the ZIPs
    val recovered: Int = 0,
    val images: Int = 0,
    val videos: Int = 0,
    val matched: Int = 0,          // memories matched to an entry of memories_history.json
    val datesRestored: Int = 0,    // date written into the image file (EXIF)
    val gpsRestored: Int = 0,      // GPS written into the image file (EXIF)
    val overlaysMerged: Int = 0,
    val overlaysApprox: Int = 0,   // merged, but the position is approximate
    val skipped: Int = 0,
    val errors: Int = 0
)

data class SnapItem(val name: String, val uri: Uri, val isVideo: Boolean, val mime: String, val dateUtc: String?, val hasGps: Boolean, val note: String)

class SnapException(message: String) : Exception(message)

/**
 * State of the Snapchat recovery screen. It lives here (not inside the screen) so the work keeps running and the
 * results stay visible if the user switches tabs, like the video downloader.
 */
object SnapUi {
    var open by mutableStateOf(false)
    var zips by mutableStateOf<List<Uri>>(emptyList())
    var zipNames by mutableStateOf<List<String>>(emptyList())
    var outTree by mutableStateOf<Uri?>(null)
    var outName by mutableStateOf("")
    var running by mutableStateOf(false)
    var finished by mutableStateOf(false)
    var phase by mutableStateOf("")
    var progress by mutableStateOf(0f)
    var indeterminate by mutableStateOf(false)
    var stats by mutableStateOf(SnapStats())
    var items by mutableStateOf<List<SnapItem>>(emptyList())
    var messages by mutableStateOf<List<String>>(emptyList())
    var fatal by mutableStateOf("")

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var job: Job? = null

    private fun displayName(ctx: Context, uri: Uri): String {
        return try {
            ctx.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
                if (it.moveToFirst()) it.getString(0) else null
            } ?: (uri.lastPathSegment ?: "file")
        } catch (e: Exception) { uri.lastPathSegment ?: "file" }
    }

    fun pickZips(ctx: Context, uris: List<Uri>) {
        if (running) return
        for (u in uris) {
            try { ctx.contentResolver.takePersistableUriPermission(u, android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION) } catch (e: Exception) { /* temporary access is enough */ }
        }
        zips = uris
        zipNames = uris.map { displayName(ctx, it) }
        resetResults()
    }

    fun pickOutput(ctx: Context, uri: Uri) {
        if (running) return
        try {
            ctx.contentResolver.takePersistableUriPermission(
                uri, android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION or android.content.Intent.FLAG_GRANT_WRITE_URI_PERMISSION
            )
        } catch (e: Exception) { /* temporary access is enough */ }
        outTree = uri
        outName = DocumentFile.fromTreeUri(ctx, uri)?.name ?: "selected folder"
        resetResults()
    }

    private fun resetResults() {
        finished = false; fatal = ""; stats = SnapStats(); items = emptyList(); messages = emptyList()
        phase = ""; progress = 0f; indeterminate = false
    }

    fun start(ctx: Context) {
        if (running) return
        val tree = outTree ?: return
        if (zips.isEmpty()) return
        val app = ctx.applicationContext
        val files = zips
        resetResults()
        running = true
        job = scope.launch {
            try {
                SnapEngine.run(app, files, tree)
            } catch (e: CancellationException) {
                fatal = "Recovery was cancelled. Files that were already recovered are kept."
            } catch (e: Exception) {
                fatal = SnapEngine.friendly(e)
            } finally {
                running = false
                finished = true
                indeterminate = false
            }
        }
    }

    fun cancel() { job?.cancel() }
}

/** Reads an official Snapchat "My Data" export (memories_history.json + memories/ folder) and recovers it. */
object SnapEngine {
    private val MEDIA_EXT = setOf("jpg", "jpeg", "png", "webp", "gif", "heic", "mp4", "mov", "m4v", "3gp")
    private val VIDEO_EXT = setOf("mp4", "mov", "m4v", "3gp")
    private val MERGE_EXT = setOf("jpg", "jpeg", "png", "webp")
    private val NAME_RE = Regex("""^(\d{4}-\d{2}-\d{2})_(.+)-(main|overlay)\.([A-Za-z0-9]+)$""")
    private val DATE_PREFIX = Regex("""^(\d{4}-\d{2}-\d{2})""")
    private val DATE_RE = Regex("""(\d{4})-(\d{2})-(\d{2})[ T](\d{2}):(\d{2}):(\d{2})""")
    private val LOC_RE = Regex("""(-?\d+(?:\.\d+)?)\s*,\s*(-?\d+(?:\.\d+)?)""")

    private class Entry(val zip: ZipFile, val ze: ZipEntry, val base: String, val ext: String)
    private class Group(val key: String, val dateStr: String?) {
        var main: Entry? = null
        var overlay: Entry? = null
        var meta: JsonMemory? = null
    }
    private class JsonMemory(val epoch: Long, val isVideo: Boolean, val lat: Double?, val lon: Double?) { var used = false }
    private class OpenZip(val zip: ZipFile, private val pfd: ParcelFileDescriptor?, private val tmp: File?) : Closeable {
        override fun close() {
            try { zip.close() } catch (e: Exception) { /* ignore */ }
            try { pfd?.close() } catch (e: Exception) { /* ignore */ }
            tmp?.delete()
        }
    }
    private class MergeResult(val ok: Boolean, val approximate: Boolean, val reason: String)

    fun friendly(e: Throwable): String {
        val m = (e.message ?: "").lowercase()
        return when {
            "no space" in m || "enospc" in m -> "Not enough storage space. Free some space or choose another output folder, then try again."
            e is SnapException -> e.message ?: "Recovery failed."
            e is ZipException -> "This file is not a valid ZIP archive, or it is damaged."
            e is SecurityException -> "Permission denied. Select the ZIP files and the output folder again."
            else -> "Recovery failed: ${e.message ?: "unknown error"}"
        }
    }

    private fun mimeFor(ext: String): String = when (ext.lowercase()) {
        "jpg", "jpeg" -> "image/jpeg"
        "png" -> "image/png"
        "webp" -> "image/webp"
        "gif" -> "image/gif"
        "heic" -> "image/heic"
        "mp4" -> "video/mp4"
        "mov" -> "video/quicktime"
        "m4v" -> "video/x-m4v"
        "3gp" -> "video/3gpp"
        else -> "application/octet-stream"
    }

    /** Opens a ZIP from a content:// Uri. Uses the file descriptor directly; copies to cache only if that is not possible. */
    private fun openZip(ctx: Context, uri: Uri): OpenZip {
        try {
            val pfd = ctx.contentResolver.openFileDescriptor(uri, "r")
            if (pfd != null) {
                try {
                    return OpenZip(ZipFile(File("/proc/self/fd/" + pfd.fd)), pfd, null)
                } catch (e: Exception) {
                    pfd.close()
                }
            }
        } catch (e: SecurityException) {
            throw e
        } catch (e: Exception) { /* fall back to a cached copy */ }

        val size = try {
            ctx.contentResolver.query(uri, arrayOf(OpenableColumns.SIZE), null, null, null)?.use { if (it.moveToFirst()) it.getLong(0) else -1L } ?: -1L
        } catch (e: Exception) { -1L }
        val free = StatFs(ctx.cacheDir.path).availableBytes
        if (size > 0 && size > free - 100L * 1024 * 1024) throw SnapException("Not enough free space on the phone to read this ZIP. Free about ${(size / 1048576) + 100} MB and try again.")
        val tmp = File(ctx.cacheDir, "snap_zip_" + System.nanoTime() + ".zip")
        try {
            ctx.contentResolver.openInputStream(uri)?.use { ins -> tmp.outputStream().use { ins.copyTo(it, 256 * 1024) } }
                ?: throw SnapException("Could not open the selected file.")
            return OpenZip(ZipFile(tmp), null, tmp)
        } catch (e: Exception) {
            tmp.delete()
            throw e
        }
    }

    private fun parseJson(text: String): List<JsonMemory> {
        val t = text.trim().removePrefix("\uFEFF")
        val arr: JSONArray = if (t.startsWith("[")) {
            JSONArray(t)
        } else {
            val o = JSONObject(t)
            var found: JSONArray? = o.optJSONArray("Saved Media")
            val keys = o.keys()
            while (found == null && keys.hasNext()) found = o.optJSONArray(keys.next())
            found ?: throw SnapException("memories_history.json has an unexpected format.")
        }
        val out = ArrayList<JsonMemory>(arr.length())
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val m = DATE_RE.find(o.optString("Date", "")) ?: continue
            val epoch = try {
                LocalDateTime.of(
                    m.groupValues[1].toInt(), m.groupValues[2].toInt(), m.groupValues[3].toInt(),
                    m.groupValues[4].toInt(), m.groupValues[5].toInt(), m.groupValues[6].toInt()
                ).toEpochSecond(ZoneOffset.UTC)
            } catch (e: Exception) { continue }
            var lat: Double? = null
            var lon: Double? = null
            LOC_RE.find(o.optString("Location", ""))?.let {
                val la = it.groupValues[1].toDoubleOrNull()
                val lo = it.groupValues[2].toDoubleOrNull()
                // Snapchat writes 0.0, 0.0 when there is no location. That is "unavailable", never a real place.
                if (la != null && lo != null && abs(la) <= 90 && abs(lo) <= 180 && !(la == 0.0 && lo == 0.0)) { lat = la; lon = lo }
            }
            out.add(JsonMemory(epoch, o.optString("Media Type", "").equals("Video", true), lat, lon))
        }
        out.sortBy { it.epoch }
        return out
    }

    /** The export has no ID linking files to JSON rows, so files are matched by their ZIP timestamp. Returns matched count. */
    private fun matchMemories(groups: List<Group>, memories: List<JsonMemory>): Int {
        if (memories.isEmpty() || groups.isEmpty()) return 0
        val jt = LongArray(memories.size) { memories[it].epoch }
        val valid = groups.filter { (it.main?.ze?.time ?: -1L) > 0L }
        if (valid.isEmpty()) return 0
        val zone = ZoneId.systemDefault()
        // Two readings of the same timestamp: (A) as a real instant, (B) as the clock fields stored in the ZIP.
        val tA = LongArray(valid.size) { val ze = valid[it].main!!.ze; Math.floorDiv(ze.lastModifiedTime?.toMillis() ?: ze.time, 1000L) }
        val tB = LongArray(valid.size) {
            LocalDateTime.ofInstant(Instant.ofEpochMilli(valid[it].main!!.ze.time), zone).toEpochSecond(ZoneOffset.UTC)
        }
        val a = SnapMatcher.bestShift(tA, jt)
        val b = SnapMatcher.bestShift(tB, jt)
        val useB = b.second > a.second
        val times = if (useB) tB else tA
        val shift = if (useB) b.first else a.first

        val shifted = LongArray(valid.size) { times[it] + shift }
        val jVideo = BooleanArray(memories.size) { memories[it].isVideo }
        val mVideo = BooleanArray(valid.size) { valid[it].main!!.ext in VIDEO_EXT }
        val fileDay = LongArray(valid.size) {
            val d = valid[it].dateStr
            if (d == null) Long.MIN_VALUE else try { LocalDate.parse(d).toEpochDay() } catch (e: Exception) { Long.MIN_VALUE }
        }
        val res = SnapMatcher.assign(jt, jVideo, shifted, mVideo, fileDay)
        var matched = 0
        for (i in res.indices) {
            if (res[i] >= 0) {
                valid[i].meta = memories[res[i]]
                memories[res[i]].used = true
                matched++
            }
        }
        return matched
    }

    private fun offsetString(z: ZonedDateTime): String {
        val total = z.offset.totalSeconds
        val sign = if (total < 0) "-" else "+"
        val a = abs(total)
        return String.format("%s%02d:%02d", sign, a / 3600, (a % 3600) / 60)
    }

    /** EXIF stores coordinates as degrees, minutes, seconds in the form "d/1,m/1,s/10000". */
    private fun gpsRational(value: Double): String {
        val a = abs(value)
        val d = a.toInt()
        val mFull = (a - d) * 60.0
        val m = mFull.toInt()
        val s = (mFull - m) * 60.0
        return "$d/1,$m/1,${Math.round(s * 10000.0)}/10000"
    }

    /** Writes date and GPS into a JPEG using ExifInterface. Returns (dateWritten, gpsWritten). */
    private fun writeExif(file: File, meta: JsonMemory?): Pair<Boolean, Boolean> {
        if (meta == null) return Pair(false, false)
        return try {
            val ex = ExifInterface(file.absolutePath)
            val z = ZonedDateTime.ofInstant(Instant.ofEpochSecond(meta.epoch), ZoneId.systemDefault())
            val s = z.format(DateTimeFormatter.ofPattern("yyyy:MM:dd HH:mm:ss"))
            ex.setAttribute("DateTimeOriginal", s)
            ex.setAttribute("DateTimeDigitized", s)
            ex.setAttribute("DateTime", s)
            ex.setAttribute("OffsetTimeOriginal", offsetString(z))
            var gps = false
            val la = meta.lat
            val lo = meta.lon
            if (la != null && lo != null) {
                ex.setAttribute(ExifInterface.TAG_GPS_LATITUDE, gpsRational(la))
                ex.setAttribute(ExifInterface.TAG_GPS_LATITUDE_REF, if (la >= 0) "N" else "S")
                ex.setAttribute(ExifInterface.TAG_GPS_LONGITUDE, gpsRational(lo))
                ex.setAttribute(ExifInterface.TAG_GPS_LONGITUDE_REF, if (lo >= 0) "E" else "W")
                gps = true
            }
            ex.saveAttributes()
            Pair(true, gps)
        } catch (e: Exception) {
            Pair(false, false)
        }
    }

    /**
     * Draws the transparent overlay (caption, stickers) over the photo. Snapchat does not export the overlay's position,
     * so it is scaled to cover the photo. That is exact when both have the same shape and approximate when they differ a little.
     */
    private fun mergeOverlay(mainFile: File, overlayFile: File, outFile: File): MergeResult {
        var main: Bitmap? = null
        var overlay: Bitmap? = null
        try {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(mainFile.absolutePath, bounds)
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return MergeResult(false, false, "photo could not be read")
            var sample = 1
            while ((bounds.outWidth / sample).toLong() * (bounds.outHeight / sample) > 20_000_000L) sample *= 2
            val opts = BitmapFactory.Options().apply { inSampleSize = sample; inMutable = true }
            var bmp = BitmapFactory.decodeFile(mainFile.absolutePath, opts) ?: return MergeResult(false, false, "photo could not be decoded")
            val orientation = try {
                ExifInterface(mainFile.absolutePath).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)
            } catch (e: Exception) { ExifInterface.ORIENTATION_NORMAL }
            val matrix = Matrix()
            when (orientation) {
                ExifInterface.ORIENTATION_ROTATE_90 -> matrix.postRotate(90f)
                ExifInterface.ORIENTATION_ROTATE_180 -> matrix.postRotate(180f)
                ExifInterface.ORIENTATION_ROTATE_270 -> matrix.postRotate(270f)
                ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> matrix.postScale(-1f, 1f)
                ExifInterface.ORIENTATION_FLIP_VERTICAL -> matrix.postScale(1f, -1f)
            }
            if (!matrix.isIdentity) {
                val rotated = Bitmap.createBitmap(bmp, 0, 0, bmp.width, bmp.height, matrix, true)
                if (rotated !== bmp) bmp.recycle()
                bmp = rotated
            }
            main = if (bmp.isMutable && bmp.config == Bitmap.Config.ARGB_8888) bmp else bmp.copy(Bitmap.Config.ARGB_8888, true).also { bmp.recycle() }
            val base = main ?: return MergeResult(false, false, "photo could not be prepared")
            overlay = BitmapFactory.decodeFile(overlayFile.absolutePath)
            val ov = overlay ?: return MergeResult(false, false, "overlay format is not supported on this phone")

            val mr = base.width.toFloat() / base.height
            val orr = ov.width.toFloat() / ov.height
            val diff = abs(orr - mr) / mr
            if (diff > 0.10f) return MergeResult(false, false, "overlay shape does not match the photo, so it was not merged")
            val scale = max(base.width.toFloat() / ov.width, base.height.toFloat() / ov.height)
            val dw = ov.width * scale
            val dh = ov.height * scale
            val rect = RectF((base.width - dw) / 2f, (base.height - dh) / 2f, (base.width + dw) / 2f, (base.height + dh) / 2f)
            Canvas(base).drawBitmap(ov, null, rect, Paint(Paint.FILTER_BITMAP_FLAG))
            outFile.outputStream().use { base.compress(Bitmap.CompressFormat.JPEG, 95, it) }
            return MergeResult(true, diff > 0.01f || sample > 1, "")
        } catch (e: OutOfMemoryError) {
            return MergeResult(false, false, "not enough memory to merge this overlay")
        } catch (e: Exception) {
            return MergeResult(false, false, "overlay could not be merged (${e.message ?: "error"})")
        } finally {
            main?.recycle()
            overlay?.recycle()
        }
    }

    private fun childDir(parent: DocumentFile, name: String): DocumentFile =
        parent.findFile(name)?.takeIf { it.isDirectory } ?: parent.createDirectory(name)
            ?: throw SnapException("Could not create the folder \"$name\" in the selected location.")

    private fun writeDoc(ctx: Context, dir: DocumentFile, name: String, mime: String, write: (OutputStream) -> Unit): Uri {
        val doc = dir.createFile(mime, name) ?: throw SnapException("Could not create \"$name\" in the output folder.")
        try {
            ctx.contentResolver.openOutputStream(doc.uri)?.use { write(it) }
                ?: throw SnapException("Could not write \"$name\" to the output folder.")
        } catch (e: Exception) {
            try { doc.delete() } catch (x: Exception) { /* ignore */ }
            throw e
        }
        return doc.uri
    }

    private fun csv(s: String) = "\"" + s.replace("\"", "\"\"") + "\""

    suspend fun run(ctx: Context, zipUris: List<Uri>, tree: Uri) {
        val ui = SnapUi
        val work = File(ctx.cacheDir, "snap_work").apply { deleteRecursively(); mkdirs() }
        val opened = ArrayList<OpenZip>()
        val msgs = ArrayList<String>()
        fun warn(s: String) { if (msgs.size < 300) msgs.add(s) }
        try {
            // ---- 1. open the ZIP files
            ui.phase = "Opening ZIP files..."
            ui.indeterminate = true
            for ((i, u) in zipUris.withIndex()) {
                currentCoroutineContext().ensureActive()
                try { opened.add(openZip(ctx, u)) } catch (e: SecurityException) { throw e } catch (e: Exception) {
                    throw SnapException("Could not open ZIP file ${i + 1} of ${zipUris.size}: ${friendly(e)}")
                }
            }

            // ---- 2. list the contents (names are only used as labels, never as file paths)
            ui.phase = "Reading the export..."
            var jsonText: String? = null
            val groups = LinkedHashMap<String, Group>()
            var dupCounter = 0
            for (oz in opened) {
                val en = oz.zip.entries()
                while (en.hasMoreElements()) {
                    val ze = en.nextElement()
                    if (ze.isDirectory) continue
                    val name = ze.name
                    if (name.startsWith("__MACOSX/")) continue
                    val base = name.substringAfterLast('/')
                    if (base.equals("memories_history.json", true)) {
                        if (jsonText == null) {
                            if (ze.size > 300L * 1024 * 1024) throw SnapException("memories_history.json is too large to read safely.")
                            jsonText = oz.zip.getInputStream(ze).use { it.readBytes().toString(Charsets.UTF_8) }
                        }
                        continue
                    }
                    val ext = base.substringAfterLast('.', "").lowercase()
                    if (ext !in MEDIA_EXT) continue
                    val m = NAME_RE.matchEntire(base)
                    if (m == null && !name.contains("memories/", true)) continue
                    val key: String
                    val role: String
                    val dateStr: String?
                    if (m != null) {
                        dateStr = m.groupValues[1]
                        key = dateStr + "_" + m.groupValues[2]
                        role = m.groupValues[3]
                    } else {
                        dateStr = DATE_PREFIX.find(base)?.groupValues?.get(1)
                        key = base.substringBeforeLast('.')
                        role = "plain"
                    }
                    val entry = Entry(oz.zip, ze, base, ext)
                    val g = groups.getOrPut(key) { Group(key, dateStr) }
                    if (role == "overlay") {
                        if (g.overlay == null) g.overlay = entry else warn("Extra overlay ignored: $base")
                    } else if (g.main == null) {
                        g.main = entry
                    } else {
                        dupCounter++
                        val k2 = key + "#" + dupCounter
                        groups[k2] = Group(k2, dateStr).also { it.main = entry }
                    }
                }
            }
            val withMain = groups.values.filter { it.main != null }
            val orphans = groups.values.filter { it.main == null && it.overlay != null }
            if (withMain.isEmpty()) {
                throw SnapException("No Snapchat Memories photos or videos were found in the selected ZIP files. Select the ZIP files named mydata~... that were exported with \"Export your Memories\".")
            }

            // ---- 3. read the dates and locations
            ui.phase = "Reading dates and locations..."
            val jsonSnapshot = jsonText
            val memories: List<JsonMemory> = if (jsonSnapshot == null) {
                warn("memories_history.json was not found. Dates and GPS cannot be restored. Also select the first ZIP (the one without a number), which contains the json folder.")
                emptyList()
            } else {
                try { parseJson(jsonSnapshot) } catch (e: Exception) {
                    warn("memories_history.json could not be read (${friendly(e)}). Dates and GPS cannot be restored.")
                    emptyList()
                }
            }
            ui.phase = "Matching files with their dates..."
            val matched = matchMemories(withMain, memories)
            if (memories.isNotEmpty() && matched < withMain.size / 2) {
                warn("Only $matched of ${withMain.size} files could be matched with a date. The others are recovered without date and GPS.")
            }
            var st = SnapStats(found = withMain.size, matched = matched)
            ui.stats = st

            // ---- 4. output folders
            val root = DocumentFile.fromTreeUri(ctx, tree) ?: throw SnapException("The output folder is not available. Select it again.")
            val baseDir = childDir(root, "ChatRewind-Snapchat")
            val origDir = childDir(baseDir, "Originals")
            val recDir = childDir(baseDir, "Recovered")
            val origNames = (origDir.listFiles().mapNotNull { it.name }).toMutableSet()
            val recNames = (recDir.listFiles().mapNotNull { it.name }).toMutableSet()

            // ---- 5. recover each memory (one failure never stops the others)
            ui.indeterminate = false
            ui.phase = "Recovering..."
            val items = ArrayList<SnapItem>()
            val report = StringBuilder("file,type,date_utc,latitude,longitude,metadata_matched,metadata_in_file,overlay\n")
            val total = withMain.size + orphans.size
            var done = 0
            for (g in withMain) {
                currentCoroutineContext().ensureActive()
                val main = g.main!!
                val isVideo = main.ext in VIDEO_EXT
                val meta = g.meta
                val mergedName = g.key + "-merged.jpg"
                val src = File(work, "src." + main.ext)
                val ovf = File(work, "overlay.bin")
                val out = File(work, "merged.jpg")
                try {
                    if (main.base in recNames || mergedName in recNames) {
                        st = st.copy(skipped = st.skipped + 1)
                        warn("Already recovered earlier, skipped: ${main.base}")
                    } else if (isVideo) {
                        val uri = writeDoc(ctx, recDir, main.base, mimeFor(main.ext)) { o -> main.zip.getInputStream(main.ze).use { it.copyTo(o, 256 * 1024) } }
                        recNames.add(main.base)
                        var ovNote = ""
                        g.overlay?.let { ov ->
                            if (ov.base !in origNames) {
                                writeDoc(ctx, origDir, ov.base, mimeFor(ov.ext)) { o -> ov.zip.getInputStream(ov.ze).use { it.copyTo(o, 256 * 1024) } }
                                origNames.add(ov.base)
                            }
                            ovNote = "overlay kept separately (not merged into videos)"
                        }
                        st = st.copy(recovered = st.recovered + 1, videos = st.videos + 1)
                        items.add(SnapItem(main.base, uri, true, mimeFor(main.ext), meta?.let { Instant.ofEpochSecond(it.epoch).toString() }, meta?.lat != null,
                            listOf("video kept unchanged", ovNote).filter { it.isNotEmpty() }.joinToString(", ")))
                        report.append(csv(main.base)).append(",video,").append(meta?.let { Instant.ofEpochSecond(it.epoch).toString() } ?: "")
                            .append(",").append(meta?.lat?.toString() ?: "").append(",").append(meta?.lon?.toString() ?: "")
                            .append(",").append(if (meta != null) "yes" else "no").append(",no (videos are not edited),").append(if (g.overlay != null) "separate" else "none").append("\n")
                    } else {
                        // original files first, untouched
                        if (main.base !in origNames) {
                            writeDoc(ctx, origDir, main.base, mimeFor(main.ext)) { o -> main.zip.getInputStream(main.ze).use { it.copyTo(o, 256 * 1024) } }
                            origNames.add(main.base)
                        }
                        g.overlay?.let { ov ->
                            if (ov.base !in origNames) {
                                writeDoc(ctx, origDir, ov.base, mimeFor(ov.ext)) { o -> ov.zip.getInputStream(ov.ze).use { it.copyTo(o, 256 * 1024) } }
                                origNames.add(ov.base)
                            }
                        }
                        main.zip.getInputStream(main.ze).use { ins -> src.outputStream().use { ins.copyTo(it, 256 * 1024) } }
                        var upload = src
                        var uploadName = main.base
                        var uploadMime = mimeFor(main.ext)
                        var merged = false
                        var approx = false
                        val notes = ArrayList<String>()
                        val ov = g.overlay
                        if (ov != null) {
                            if (main.ext in MERGE_EXT) {
                                ov.zip.getInputStream(ov.ze).use { ins -> ovf.outputStream().use { ins.copyTo(it, 256 * 1024) } }
                                val r = mergeOverlay(src, ovf, out)
                                if (r.ok) {
                                    merged = true; approx = r.approximate
                                    upload = out; uploadName = mergedName; uploadMime = "image/jpeg"
                                    notes.add(if (approx) "overlay merged (approximate)" else "overlay merged")
                                } else {
                                    notes.add("overlay not merged: " + r.reason)
                                    warn("${main.base}: overlay not merged (${r.reason}). Original photo and overlay are in Originals.")
                                }
                            } else {
                                notes.add("overlay not merged (format not supported)")
                            }
                        }
                        var dateOk = false
                        var gpsOk = false
                        val isJpeg = upload === out || main.ext == "jpg" || main.ext == "jpeg"
                        if (isJpeg) {
                            val w = writeExif(upload, meta)
                            dateOk = w.first; gpsOk = w.second
                            if (meta != null && !dateOk) notes.add("date could not be written into the photo")
                        } else if (meta != null) {
                            notes.add("date and GPS are in the report (this format cannot store them)")
                        }
                        if (meta == null) notes.add("no date found for this file")
                        else if (meta.lat == null) notes.add("no GPS in the export")
                        val uri = writeDoc(ctx, recDir, uploadName, uploadMime) { o -> upload.inputStream().use { it.copyTo(o, 256 * 1024) } }
                        recNames.add(uploadName)
                        st = st.copy(
                            recovered = st.recovered + 1, images = st.images + 1,
                            datesRestored = st.datesRestored + (if (dateOk) 1 else 0),
                            gpsRestored = st.gpsRestored + (if (gpsOk) 1 else 0),
                            overlaysMerged = st.overlaysMerged + (if (merged) 1 else 0),
                            overlaysApprox = st.overlaysApprox + (if (merged && approx) 1 else 0)
                        )
                        items.add(SnapItem(uploadName, uri, false, uploadMime, meta?.let { Instant.ofEpochSecond(it.epoch).toString() }, gpsOk, notes.joinToString(", ")))
                        report.append(csv(uploadName)).append(",image,").append(meta?.let { Instant.ofEpochSecond(it.epoch).toString() } ?: "")
                            .append(",").append(meta?.lat?.toString() ?: "").append(",").append(meta?.lon?.toString() ?: "")
                            .append(",").append(if (meta != null) "yes" else "no").append(",").append(if (dateOk) "yes" else "no").append(",")
                            .append(if (merged) (if (approx) "merged (approximate)" else "merged") else if (ov != null) "not merged" else "none").append("\n")
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    if ((e.message ?: "").lowercase().let { "no space" in it || "enospc" in it }) throw e
                    st = st.copy(errors = st.errors + 1)
                    warn("${main.base}: ${friendly(e)}")
                } finally {
                    src.delete(); ovf.delete(); out.delete()
                }
                done++
                if (done % 10 == 0 || done == total) {
                    ui.progress = done.toFloat() / total
                    ui.stats = st
                    ui.items = items.toList()
                    ui.messages = msgs.toList()
                }
            }

            // overlays that have no photo: keep them, never drop silently
            for (g in orphans) {
                currentCoroutineContext().ensureActive()
                val ov = g.overlay!!
                try {
                    if (ov.base !in origNames) {
                        writeDoc(ctx, origDir, ov.base, mimeFor(ov.ext)) { o -> ov.zip.getInputStream(ov.ze).use { it.copyTo(o, 256 * 1024) } }
                        origNames.add(ov.base)
                    }
                    st = st.copy(skipped = st.skipped + 1)
                    warn("Overlay without a photo or video was kept in Originals: ${ov.base}")
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    st = st.copy(errors = st.errors + 1)
                    warn("${ov.base}: ${friendly(e)}")
                }
                done++
            }

            // report file
            try {
                baseDir.findFile("recovery_report.csv")?.delete()
                writeDoc(ctx, baseDir, "recovery_report.csv", "text/csv") { it.write(report.toString().toByteArray(Charsets.UTF_8)) }
            } catch (e: Exception) {
                warn("The report file could not be written: ${friendly(e)}")
            }
            ui.progress = 1f
            ui.stats = st
            ui.items = items.toList()
            ui.messages = msgs.toList()
            ui.phase = "Done. Saved in ${SnapUi.outName}/ChatRewind-Snapchat"
        } finally {
            ui.messages = msgs.toList()
            for (oz in opened) oz.close()
            work.deleteRecursively()
        }
    }
}
