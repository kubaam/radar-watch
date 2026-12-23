package com.ambry.radarwatch.core

/** Navigation apps whose notifications or screen may carry live reports from other drivers. */
val REPORTING_APPS = mapOf(
    "com.waze" to "Waze",
    "com.google.android.apps.maps" to "Mapy Google",
    "cz.seznam.mapy" to "Mapy.com",
    "com.vialsoft.radarbot_free" to "Radarbot",
    "com.sygic.aura" to "Sygic",
    "com.tomtom.speedcams.android.map" to "TomTom AmiGO",
)

private val ENFORCEMENT = Regex(
    """\b(polici[eií]|policejní|hlídk[ayu]|radar(y|u|em|ů)?|měření rychlosti|měří rychlost|police|speed (trap|camera|check)s?)\b""",
    RegexOption.IGNORE_CASE,
)

private val DISTANCE = Regex("""\b(\d+(?:[.,]\d+)?)\s?(m|km|metrů)\b(?!\s?/)""", RegexOption.IGNORE_CASE)

/** Whether a notification of a navigation app warns about a patrol or a speed check. */
fun isEnforcementReport(text: String): Boolean = ENFORCEMENT.containsMatchIn(text)

/** Navigation apps report cameras as well as patrols, and the two sound different. */
fun isPolice(text: String): Boolean = Regex("polic|hlídk", RegexOption.IGNORE_CASE).containsMatchIn(text)

/** How far ahead the report says it is. */
fun reportMeters(text: String): Double? = DISTANCE.find(text)?.let { match ->
    match.groupValues[1].replace(',', '.').toDouble() * if (match.groupValues[2].equals("km", ignoreCase = true)) 1_000 else 1
}

/** Lets every report through once, although the navigation repeats it with a distance that shrinks every second. */
class ReportFilter {
    private class Seen(val meters: Double?, val atMs: Long)

    private val seen = HashMap<Pair<String, String>, Seen>()

    fun isNew(app: String, text: String, nowMs: Long): Boolean {
        val meters = reportMeters(text)
        val subject = if (meters == null) text.replace(Regex("""\d+"""), "") else ENFORCEMENT.find(text)?.value?.lowercase().orEmpty()
        val last = seen.put(app to subject, Seen(meters, nowMs)) ?: return true
        // The distance grows only when the next patrol takes the place of the one just passed.
        return nowMs - last.atMs >= FORGET_MS || (meters != null && last.meters != null && meters > last.meters + NEXT_METERS)
    }

    private companion object {
        const val FORGET_MS = 2 * 60_000L
        const val NEXT_METERS = 200.0
    }
}

/**
 * Finds a warning among the [texts] of a navigation screen, in reading order. Only one with a distance next to it
 * counts: menus and the form for reporting a patrol mention the police as well.
 */
fun screenReport(texts: List<String>): String? {
    for ((index, text) in texts.withIndex()) {
        if (text.length > MAX_WARNING || !isEnforcementReport(text)) continue
        if (DISTANCE.containsMatchIn(text)) return text
        val distance = listOf(index + 1, index - 1).mapNotNull(texts::getOrNull)
            .firstOrNull { it.length <= MAX_DISTANCE && DISTANCE.containsMatchIn(it) }
        if (distance != null) return "$text, $distance"
    }
    return null
}

private const val MAX_WARNING = 80
private const val MAX_DISTANCE = 20
