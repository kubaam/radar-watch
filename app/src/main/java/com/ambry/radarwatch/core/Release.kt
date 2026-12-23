package com.ambry.radarwatch.core

import org.json.JSONObject

/** A published version of this app. */
data class Release(val version: String, val url: String, val sha256: String, val size: Long)

private const val DOWNLOADS = "https://github.com/kubaam/radar-watch/releases/download/"
private const val MAX_BYTES = 200_000_000L
private val VERSION = Regex("""\d{1,4}(\.\d{1,4}){1,3}""")
private val SHA256 = Regex("[0-9a-f]{64}")

/**
 * Reads GitHub's answer about the latest release and picks the APK of the same kind as this app, [full] or standard.
 * Null when it carries none that could be verified.
 */
fun parseRelease(json: String, full: Boolean): Release? {
    val root = JSONObject(json)
    val version = root.getString("tag_name").removePrefix("v")
    if (!VERSION.matches(version)) return null
    val assets = root.getJSONArray("assets")
    val apk = (0 until assets.length()).map(assets::getJSONObject).find {
        val name = it.getString("name")
        name.endsWith(".apk") && name.endsWith("-full.apk") == full
    } ?: return null
    val url = apk.getString("browser_download_url")
    val sha256 = apk.optString("digest").removePrefix("sha256:")
    val size = apk.getLong("size")
    if (!url.startsWith(DOWNLOADS) || !SHA256.matches(sha256) || size !in 1..MAX_BYTES) return null
    return Release(version, url, sha256, size)
}

/** Compares by numbers, so that 1.10 is newer than 1.9. */
fun isNewer(version: String, than: String): Boolean {
    val a = version.split('.').map { it.toIntOrNull() ?: 0 }
    val b = than.split('.').map { it.toIntOrNull() ?: 0 }
    for (i in 0 until maxOf(a.size, b.size)) {
        val difference = (a.getOrNull(i) ?: 0).compareTo(b.getOrNull(i) ?: 0)
        if (difference != 0) return difference > 0
    }
    return false
}
