package com.ambry.radarwatch.core

/** Navigation apps whose notifications may carry live reports from other drivers. */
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

/** Whether a notification of a navigation app warns about a patrol or a speed check. */
fun isEnforcementReport(text: String): Boolean = ENFORCEMENT.containsMatchIn(text)
