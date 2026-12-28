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

// The words of Waze and other navigation in the languages of Europe, in Turkish and in Korean.
private const val POLICE = "polici[eiíaąję]*|policejní|policajn\\p{L}*|policijsk\\p{L}*|policij\\p{L}*|policeja|hlídk[ayu]|hliadk[ay]|police|" +
    "polizei|kontrolle|polizia|poliziaren|carabinieri|policj\\p{L}*|policía|polícia|poliți[ae]|politie|mobiele controle|politi|politikamera|poliskamera|ukryta|" +
    "poliisi\\p{L}*|politsei|polisie|garda[íi]?|rendőr\\p{L}*|polis|jandarma|gendarm\\p{L}*|αστυνομία\\p{L}*|полици\\p{L}*|полице\\p{L}*|" +
    "поліц[іе]\\p{L}*|паліцы\\p{L}*|дпс|경찰"
private const val FIXED_NATIVE = "geschwindigkeitsblitzer|snelheidscamera|flitspaal|cámara de velocidad|fartkamera|fotoboks|nopeuskamera|" +
    "kiiruskaamera|hitrostna kamera|kamera za (?:mjerenje brzine|brzinu)|cameră viteză|hız kamerası|sebességmérő kamera|" +
    "κάμερα ελέγχου ταχύτητας|камера (?:за скорост|контролю швидкості)|контроль скорости|greičio matuoklis|abiadura kamera"
private const val CAMERA = "radar(?:y|u|em|ů|s|e|es|en|ów)?|měření rychlosti|měří rychlost|meranie rýchlosti|speed (?:trap|camera|check)s?|mobile camera|" +
    "blitzer|geschwindigkeitskontrolle|fotoradar\\p{L}*|kontrola prędkości|contrôle de vitesse|autovelox|controle de velocidade|" +
    "control de velocidad|flitser|snelheidscontrole|traffipax|sebességmérés|mobil kamera|telecamera mobile|fotovogn|kilnojamas matuoklis|" +
    "ραντάρ ταχύτητας|камер\\p{L}* скорости|мабільная камера|радар\\p{L}*|단속|$FIXED_NATIVE"

// Never the average speed alone: that is a figure on the panel of a trip.
private const val SECTION = "úsekové(?: měření)?|úsekový radar|average[- ]speed (?:camera|check|zone)s?|section control|abschnittskontrolle|" +
    "odcinkow\\p{L}* pomiar\\p{L}*(?: prędkości)?|radar tronçon|radar de tramo|zona controlada per radar de tram|trajectcontrole|" +
    "velocidad controlada|zone de contrôle|controllo velocità media|controlo de velocidade média|zone de viteză medie|zona pros(?:ečne|j\\.) brzine|" +
    "meritev povprečne hitrosti|medelhastighetszon|zone med gennemsnitshastighed|gjennomsnittsmåling|keskinopeusvalvonta-alue|" +
    "keskmise kiiruse ala|vidējā ātruma zona|átlagsebesség mérés|ortalama hız bölgesi|ζώνη ελέγχου μέσης ταχύτητας|" +
    "участък със средна скорост|вимірювання середньої швидкості"

/** Only what stands there for good: a "speed check" or a mobile radar is gone tomorrow. */
private const val FIXED = "radar(?:y|u|em|ů|s|e|es|en|ów)?|speed cameras?|fotoradar\\p{L}*|autovelox|камер\\p{L}* скорости|$FIXED_NATIVE"
private const val PASSING = "mobil\\p{L}*|m[óo]v(?:il|el|eis|iles)|przenośn\\p{L}*|ruchom\\p{L}*|dočasn\\p{L}*|temporary|pohyblivý|" +
    "мобильн\\p{L}*|мобільн\\p{L}*|передвижн\\p{L}*"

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

/** What a report is about, for its picture and sound. */
fun reportedKind(text: String): CameraKind = when {
    isPolice(text) -> CameraKind.PATROL
    SECTION_WORD.containsMatchIn(text) -> CameraKind.SECTION
    else -> CameraKind.REPORTED
}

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

/** The word that says what a report with a distance is about. */
fun reportSubject(text: String): String = ENFORCEMENT.find(text)?.value?.lowercase().orEmpty()

/** Lets every report through once, although the navigation repeats it with a distance that shrinks every second. */
class ReportFilter {
    private class Seen(val meters: Double?, val atMs: Long)

    private val seen = HashMap<Pair<String, String>, Seen>()

    /**
     * True when the last report asked about in [isNew] was a repeat that has come near enough for a better place on the
     * map. The first distance is the least accurate, and the driver may have turned off since.
     */
    var closer = false
        private set

    fun isNew(app: String, text: String, nowMs: Long): Boolean {
        val meters = reportMeters(text)
        val subject = if (meters == null) text.replace(Regex("""\d+"""), "") else reportSubject(text)
        closer = false
        val last = seen.put(app to subject, Seen(meters, nowMs)) ?: return true
        // The distance grows only when the next patrol takes the place of the one just passed. After a silence less is
        // enough, because the first report was gone already.
        val growth = if (nowMs - last.atMs > GAP_MS) JITTER_METERS else NEXT_METERS
        if (nowMs - last.atMs >= FORGET_MS || (meters != null && last.meters != null && meters > last.meters + growth)) return true
        closer = meters != null && last.meters != null && listOf(AlertEngine.AHEAD_METERS, STORE_METERS).any { last.meters > it && meters <= it }
        return false
    }

    companion object {
        /** From here the place is good enough to be remembered for the next rides. */
        const val STORE_METERS = 300.0
        private const val FORGET_MS = 2 * 60_000L
        private const val GAP_MS = 15_000L
        private const val NEXT_METERS = 200.0

        /** The distance of one report may move a little while the car stands. */
        private const val JITTER_METERS = 50.0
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
