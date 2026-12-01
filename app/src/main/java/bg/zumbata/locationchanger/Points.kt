package bg.zumbata.locationchanger

data class Point(val name: String, val lat: Double, val lon: Double)

/** Parses "name,lat,long" CSV (RFC 4180 quoting). Rows without valid coordinates (e.g. the header) are skipped. */
fun parsePoints(csv: String): List<Point> = csv.lineSequence().mapNotNull { line ->
    val f = splitCsvLine(line)
    if (f.size < 3) return@mapNotNull null
    val lat = f[f.size - 2].trim().toDoubleOrNull() ?: return@mapNotNull null
    val lon = f[f.size - 1].trim().toDoubleOrNull() ?: return@mapNotNull null
    if (lat !in -90.0..90.0 || lon !in -180.0..180.0) return@mapNotNull null
    Point(f.dropLast(2).joinToString(",").trim(), lat, lon)
}.toList()

private fun splitCsvLine(line: String): List<String> {
    val out = mutableListOf<String>()
    val cur = StringBuilder()
    var quoted = false
    var i = 0
    while (i < line.length) {
        val c = line[i]
        when {
            quoted && c == '"' && i + 1 < line.length && line[i + 1] == '"' -> { cur.append('"'); i++ }
            c == '"' -> quoted = !quoted
            c == ',' && !quoted -> { out.add(cur.toString()); cur.clear() }
            else -> cur.append(c)
        }
        i++
    }
    out.add(cur.toString())
    return out
}
