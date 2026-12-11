import kotlin.math.abs
fun main() {
val NAME_RE = Regex("""^(\d{4}-\d{2}-\d{2})_(.+)-(main|overlay)\.([A-Za-z0-9]+)$""")
val DATE_PREFIX = Regex("""^(\d{4}-\d{2}-\d{2})""")
val DATE_RE = Regex("""(\d{4})-(\d{2})-(\d{2})[ T](\d{2}):(\d{2}):(\d{2})""")
val LOC_RE = Regex("""(-?\d+(?:\.\d+)?)\s*,\s*(-?\d+(?:\.\d+)?)""")
fun gpsRational(value: Double): String {
        val a = abs(value)
        val d = a.toInt()
        val mFull = (a - d) * 60.0
        val m = mFull.toInt()
        val s = (mFull - m) * 60.0
        return "$d/1,$m/1,${Math.round(s * 10000.0)}/10000"
    }

    val m = NAME_RE.matchEntire("2024-03-16_A1B2C3D4-E5F6-47A8-9B0C-1D2E3F4A5B6C-main.jpg")!!
    check(m.groupValues[1] == "2024-03-16" && m.groupValues[2] == "A1B2C3D4-E5F6-47A8-9B0C-1D2E3F4A5B6C" && m.groupValues[3] == "main" && m.groupValues[4] == "jpg") { "name regex: " + m.groupValues }
    val o = NAME_RE.matchEntire("2016-09-14_9D8EB6C5-1111-2222-3333-444455556666-overlay.png")!!
    check(o.groupValues[3] == "overlay") { "overlay regex" }
    check(NAME_RE.matchEntire("random.jpg") == null) { "random name must not match" }
    check(DATE_PREFIX.find("2024-03-16_x.jpg")!!.groupValues[1] == "2024-03-16") { "date prefix" }
    val d = DATE_RE.find("2026-08-15 18:03:48 UTC")!!.groupValues
    check(d.drop(1).joinToString(",") == "2026,08,15,18,03,48") { "date regex " + d }
    val l = LOC_RE.find("Latitude, Longitude: 37.774900, -122.41940")!!.groupValues
    check(l[1].toDouble() == 37.7749 && l[2].toDouble() == -122.4194) { "loc regex " + l }
    val z = LOC_RE.find("Latitude, Longitude: 0.0, 0.0")!!.groupValues
    check(z[1].toDouble() == 0.0 && z[2].toDouble() == 0.0) { "zero loc parsed (then treated as unavailable)" }
    check(LOC_RE.find("") == null) { "empty location" }
    // GPS rational round trip
    for (v in listOf(37.7749, 40.7128, 24.8607, 67.0011, 0.5, 89.999999, 179.5)) {
        val parts = gpsRational(v).split(",").map { val (a, b) = it.split("/"); a.toDouble() / b.toDouble() }
        val back = parts[0] + parts[1] / 60 + parts[2] / 3600
        check(abs(back - v) < 1e-5) { "gps round trip $v -> $back" }
    }
    println("ALL REGEX / GPS TESTS PASSED")
}
