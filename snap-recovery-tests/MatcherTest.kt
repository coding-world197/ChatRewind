import com.example.msgsaver.SnapMatcher
import java.util.Random

fun check(name: String, ok: Boolean, detail: String = "") { println((if (ok) "PASS " else "FAIL ") + name + (if (detail.isNotEmpty()) "  [" + detail + "]" else "")); if (!ok) kotlin.system.exitProcess(1) }

fun main() {
    val rnd = Random(42)
    val start = 1_600_000_000L
    // 2000 rows over ~2 years + 10 bursts of 5 clips at the same second
    val rows = ArrayList<Pair<Long, Boolean>>()
    repeat(2000) { rows.add(Pair(start + (rnd.nextDouble() * 63_000_000).toLong(), rnd.nextInt(4) == 0)) }
    repeat(10) { val t = start + (rnd.nextDouble() * 63_000_000).toLong(); repeat(5) { rows.add(Pair(t, true)) } }
    rows.sortBy { it.first }
    val jt = LongArray(rows.size) { rows[it].first }
    val jVideo = BooleanArray(rows.size) { rows[it].second }

    for (offsetH in listOf(0L, 5L, -7L)) {
        // files: 95% of rows have a file (5% deleted from the account), plus 30 files with no row at all
        val truth = ArrayList<Int>()
        val times = ArrayList<Long>()
        val vid = ArrayList<Boolean>()
        val day = ArrayList<Long>()
        for (i in rows.indices) {
            if (rnd.nextInt(100) < 5) continue
            val t = rows[i].first + offsetH * 3600 + (if (rnd.nextBoolean()) 1 else 0) // 2-second ZIP resolution
            truth.add(i); times.add(t); vid.add(rows[i].second); day.add(Math.floorDiv(rows[i].first, 86400L))
        }
        repeat(30) { truth.add(-1); times.add(start + (rnd.nextDouble() * 63_000_000).toLong() + offsetH * 3600); vid.add(false); day.add(Long.MIN_VALUE) }
        val t = times.toLongArray()

        val shift = SnapMatcher.bestShift(t, jt)
        check("offset ${offsetH}h: shift found", shift.first == -offsetH * 3600, "shift=${shift.first / 3600.0}h matches=${shift.second}/${t.size}")
        val shifted = LongArray(t.size) { t[it] + shift.first }
        val res = SnapMatcher.assign(jt, jVideo, shifted, vid.toBooleanArray(), day.toLongArray())

        var good = 0; var wrong = 0; var missed = 0; var falsePos = 0
        for (i in res.indices) {
            val tr = truth[i]
            if (tr < 0) { if (res[i] >= 0) falsePos++; continue }
            if (res[i] < 0) { missed++; continue }
            if (jt[res[i]] == jt[tr] && jVideo[res[i]] == jVideo[tr]) good++ else wrong++
        }
        val real = truth.count { it >= 0 }
        check("offset ${offsetH}h: no wrong matches", wrong == 0, "good=$good wrong=$wrong missed=$missed falsePos=$falsePos of $real real files")
        check("offset ${offsetH}h: nearly all matched", good >= real - 2, "good=$good of $real")
        check("offset ${offsetH}h: files without a row stay unmatched", falsePos <= 1, "falsePos=$falsePos")
        // each row used at most once
        val seen = HashSet<Int>(); var dup = 0
        for (r in res) if (r >= 0 && !seen.add(r)) dup++
        check("offset ${offsetH}h: no row used twice", dup == 0)
    }

    // file-name day guard: a file whose name says a different day than the row must be refused
    val jt2 = longArrayOf(1_700_000_000L)
    val r = SnapMatcher.assign(jt2, booleanArrayOf(false), longArrayOf(1_700_000_001L), booleanArrayOf(false), longArrayOf(Math.floorDiv(1_700_000_000L, 86400L) + 10))
    check("day guard refuses a match from the wrong day", r[0] == -1)
    val r2 = SnapMatcher.assign(jt2, booleanArrayOf(false), longArrayOf(1_700_000_001L), booleanArrayOf(false), longArrayOf(Math.floorDiv(1_700_000_000L, 86400L)))
    check("same day is accepted", r2[0] == 0)
    val r3 = SnapMatcher.assign(jt2, booleanArrayOf(true), longArrayOf(1_700_000_001L), booleanArrayOf(false), longArrayOf(Long.MIN_VALUE))
    check("photo is never matched to a video row", r3[0] == -1)
    val e = SnapMatcher.bestShift(LongArray(0), jt2)
    check("empty input is safe", e.first == 0L && e.second == 0)
    println("ALL MATCHER TESTS PASSED")
}
