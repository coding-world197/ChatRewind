package com.example.msgsaver

import kotlin.math.abs
import kotlin.math.max

/**
 * Matches exported files with rows of memories_history.json.
 * Snapchat's export has no ID linking the two, so the only link is time: each file's ZIP timestamp
 * is compared with the "Date" of every row. Pure Kotlin (no Android classes), so it can be tested on a computer.
 */
object SnapMatcher {
    const val TOLERANCE_SEC = 3L   // ZIP timestamps only have 2-second resolution

    fun lowerBound(a: LongArray, v: Long): Int {
        var lo = 0
        var hi = a.size
        while (lo < hi) {
            val mid = (lo + hi) ushr 1
            if (a[mid] < v) lo = mid + 1 else hi = mid
        }
        return lo
    }

    fun nearestDiff(sorted: LongArray, t: Long): Long {
        val lo = lowerBound(sorted, t)
        var d = Long.MAX_VALUE
        if (lo < sorted.size) d = minOf(d, abs(sorted[lo] - t))
        if (lo > 0) d = minOf(d, abs(sorted[lo - 1] - t))
        return d
    }

    private fun countMatches(times: LongArray, jt: LongArray, shift: Long): Int {
        var c = 0
        for (t in times) if (nearestDiff(jt, t + shift) <= TOLERANCE_SEC) c++
        return c
    }

    /** ZIP timestamps carry the time of day but can sit at a constant offset. A shift is kept only if it clearly helps. */
    fun bestShift(times: LongArray, jt: LongArray): Pair<Long, Int> {
        if (times.isEmpty() || jt.isEmpty()) return Pair(0L, 0)
        val base = countMatches(times, jt, 0L)
        var best = base
        var bestShift = 0L
        var s = -14 * 3600L
        while (s <= 14 * 3600L) {
            if (s != 0L) {
                val c = countMatches(times, jt, s)
                if (c > best) { best = c; bestShift = s }
            }
            s += 900L
        }
        return if (best > base + max(3, times.size / 200)) Pair(bestShift, best) else Pair(0L, base)
    }

    /**
     * jt: sorted row times (UTC seconds). jVideo: row is a video. t: file times (already shifted). mVideo: file is a video.
     * fileDay: UTC day number taken from the file name, or Long.MIN_VALUE if unknown.
     * Returns, for each file, the index of its row, or -1 if it could not be matched safely.
     */
    fun assign(jt: LongArray, jVideo: BooleanArray, t: LongArray, mVideo: BooleanArray, fileDay: LongArray): IntArray {
        val result = IntArray(t.size) { -1 }
        val used = BooleanArray(jt.size)
        val order = t.indices.sortedBy { t[it] }
        for (i in order) {
            var idx = lowerBound(jt, t[i] - TOLERANCE_SEC)
            var bestIdx = -1
            var bestD = Long.MAX_VALUE
            while (idx < jt.size && jt[idx] <= t[i] + TOLERANCE_SEC) {
                if (!used[idx] && jVideo[idx] == mVideo[i]) {
                    val d = abs(jt[idx] - t[i])
                    if (d < bestD) { bestD = d; bestIdx = idx }
                }
                idx++
            }
            if (bestIdx < 0) continue
            // The date in the file name is the UTC date of the memory. If it disagrees by more than a day, do not trust the match.
            val fd = fileDay[i]
            if (fd != Long.MIN_VALUE && abs(Math.floorDiv(jt[bestIdx], 86400L) - fd) > 1) continue
            used[bestIdx] = true
            result[i] = bestIdx
        }
        return result
    }
}
