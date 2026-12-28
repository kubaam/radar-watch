package com.ambry.radarwatch.core

/** Navigation apps whose notifications or screen may carry live reports from other drivers. */
val REPORTING_APPS = mapOf(
    "com.waze" to "Waze",
    "com.google.android.apps.maps" to "Mapy Google",
    "cz.seznam.mapy" to "Mapy.com",
    "com.vialsoft.radarbot_free" to "Radarbot",
    "com.sygic.aura" to "Sygic",
    "com.tomtom.speedcams.android.map" to "TomTom AmiGO",
    "de.blitzer" to "Blitzer.de",
    "nl.flitsmeister" to "Flitsmeister",
    "pl.neptis.yanosik.mobi.android" to "Yanosik",
    "com.coyotesystems.android" to "Coyote",
    "com.here.app.maps" to "HERE WeGo",
    "com.huawei.maps.app" to "Petal Maps",
    "ru.yandex.yandexnavi" to "Yandex Navigator",
    "ru.yandex.yandexmaps" to "Yandex Maps",
    "com.mybedy.antiradar" to "ContraCam",
    "com.smartdriver.antiradar" to "Antiradar",
    "com.skt.tmap.ku" to "TMAP",
    "com.locnall.KimGiSa" to "KakaoNavi",
    "com.mmi.maps" to "Mappls",
)

// Czech, Slovak, English, German, Polish, French, Spanish, Portuguese, Italian, Dutch, Hungarian, Turkish, Russian, Ukrainian and Korean.
private const val POLICE = "polici[eiíaąję]*|policejní|policajn\\p{L}*|hlídk[ayu]|police|polizei|polizia|carabinieri|policj\\p{L}*|policía|polícia|" +
    "politie|rendőr\\p{L}*|polis|jandarma|gendarm\\p{L}*|полици\\p{L}*|поліці\\p{L}*|дпс|경찰"
private const val CAMERA = "radar(?:y|u|em|ů|s|e|es|en|ów)?|měření rychlosti|měří rychlost|meranie rýchlosti|speed (?:trap|camera|check)s?|mobile camera|" +
    "blitzer|geschwindigkeitskontrolle|fotoradar\\p{L}*|kontrola prędkości|contrôle de vitesse|autovelox|controle de velocidade|" +
    "control de velocidad|flitser|snelheidscontrole|traffipax|камер\\p{L}* скорости|радар\\p{L}*|단속"

private const val SECTION = "úsekové(?: měření)?|úsekový radar|average[- ]speed(?: camera| check| zone)?s?|section control|abschnittskontrolle|" +
    "odcinkow\\p{L}* pomiar\\p{L}*(?: prędkości)?|radar tronçon|vitesse moyenne|velocidad media|radar de tramo|trajectcontrole|velocità media"

/** Only what stands there for good: a "speed check" or a mobile radar is gone tomorrow. */
private const val FIXED = "radar(?:y|u|em|ů|s|e|es|en|ów)?|speed cameras?|fotoradar\\p{L}*|autovelox|камер\\p{L}* скорости"
private const val PASSING = "mobil\\p{L}*|mobile|przenośn\\p{L}*|dočasn\\p{L}*|temporary|pohyblivý"

private val POLICE_WORD = word(POLICE)
private val SECTION_WORD = word(SECTION)
private val FIXED_WORD = word(FIXED)
private val PASSING_WORD = word(PASSING)

/** "Average speed zone next 700 m" is how long the section is, and the driver is in it already. */
private val SECTION_LENGTH = Regex("(?:$SECTION).*(?<!\\p{L})(?:next|for|dalších|následujících|ďalších|nasledujúcich)[\\s\u00A0]+\\d", RegexOption.IGNORE_CASE)
private val ENFORCEMENT = word("$POLICE|$SECTION|$CAMERA")

private val DISTANCE = Regex(
    """(?<![\d.,])(\d+(?:[.,]\d+)?)\s?(km|mi|miles?|ft|feet|yd|yards?|m|metrů|metrov|meters?|metres?|mètres|metros|metri|км|м)(?!\p{L})(?!\s?/)""",
    RegexOption.IGNORE_CASE,
)

private fun word(words: String) = Regex("(?<!\\p{L})(?:$words)(?!\\p{L})", RegexOption.IGNORE_CASE)

/** Whether a notification of a navigation app warns about a patrol or a speed check. */
fun isEnforcementReport(text: String): Boolean = ENFORCEMENT.containsMatchIn(text) && !SECTION_LENGTH.containsMatchIn(text)

/** Navigation apps report cameras as well as patrols, and the two sound different. */
fun isPolice(text: String): Boolean = POLICE_WORD.containsMatchIn(text)

/** What to remember for the next rides from a report, null when it may be gone by then. */
fun lastingCamera(text: String): CameraKind? = when {
    isPolice(text) || PASSING_WORD.containsMatchIn(text) -> null
    SECTION_WORD.containsMatchIn(text) -> CameraKind.SECTION
    FIXED_WORD.containsMatchIn(text) -> CameraKind.REPORTED
    else -> null
}

/** How far ahead the report says it is. */
fun reportMeters(text: String): Double? = DISTANCE.find(text)?.let { match ->
    match.groupValues[1].replace(',', '.').toDouble() * when (match.groupValues[2].lowercase()) {
        "km", "км" -> 1_000.0
        "mi", "mile", "miles" -> Units.METERS_PER_MILE
        "ft", "feet" -> 0.3048
        "yd", "yard", "yards" -> 0.9144
        else -> 1.0
    }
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
