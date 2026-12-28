package com.ambry.radarwatch.service

import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.util.Base64
import org.json.JSONArray
import org.json.JSONObject

/** A file in the dash phone that the other phone may download. */
data class Offer(val name: String, val size: Long)

/** Lines with files start with it, all others are the state for the screen. */
const val FILE_LINE = "#"

/** The first version whose dash phone gives files away. */
const val FILES_SINCE = "1.7.5"

private val CLIP = Regex("RadarWatch_[0-9_]+(?: \\(\\d+\\))?\\.(?:mp4|srt)")

/** The name comes from the other phone and becomes a path here. */
fun isClip(name: String): Boolean = CLIP.matches(name)

/** Not [complete] when more files may exist, but cannot be given now. */
fun encodeOffers(offers: List<Offer>, complete: Boolean = true): String =
    FILE_LINE + JSONObject().put("complete", complete).put("offers", JSONArray(offers.map { JSONObject().put("name", it.name).put("size", it.size) }))

fun encodePart(name: String, at: Long, data: ByteArray): String =
    FILE_LINE + JSONObject().put("file", name).put("at", at).put("data", Base64.getEncoder().encodeToString(data))

/**
 * Downloads files from the dash phone piece by piece. It asks for one piece at a time, so the state for the screen gets
 * between them, and continues where it ended after the link was lost. Logs go first and grow, clips are finished once.
 */
class FileReceiver(
    private val incoming: File,
    private val logs: File,
    private val wantsClips: () -> Boolean,
    private val isDone: (String) -> Boolean,
    private val hasRoom: (Long) -> Boolean,
    /** Puts a whole clip where the user looks for it. False when that failed and it has to come again. */
    private val finish: (File) -> Boolean,
) {
    data class Ask(val name: String, val at: Long)

    private var offers = emptyList<Offer>()
    private val skipped = HashSet<String>()

    /** What is being downloaded and how many percent are here. */
    var progress: Pair<String, Int>? = null
        private set

    /** Takes one line without [FILE_LINE] and returns what to ask for next, null when everything is here. */
    fun onLine(line: String): Ask? {
        val json = JSONObject(line)
        val list = json.optJSONArray("offers")
        if (list != null) {
            offers = (0 until list.length()).map(list::getJSONObject).map { Offer(it.getString("name"), it.getLong("size")) }
                .filter { it.size > 0 && (isClip(it.name) || DebugLog.isLog(it.name)) }
            // The dash phone started its log again, for example after a reinstall.
            for (offer in offers) if (DebugLog.isLog(offer.name) && place(offer).length() > offer.size) place(offer).delete()
            // Pieces of clips that are gone from the dash phone.
            if (json.optBoolean("complete")) incoming.listFiles().orEmpty().filter { file -> offers.none { it.name == file.name } }.forEach { it.delete() }
        } else {
            take(json.getString("file"), json.getLong("at"), Base64.getDecoder().decode(json.getString("data")))
        }
        return next()
    }

    private fun place(offer: Offer) = File(if (isClip(offer.name)) incoming else logs, offer.name)

    private fun take(name: String, at: Long, data: ByteArray) {
        val offer = offers.find { it.name == name } ?: return
        val file = place(offer)
        if (file.length() != at) return
        if (data.isEmpty()) { // Deleted meanwhile, or it cannot be read.
            skipped += name
            if (isClip(name)) file.delete()
            return
        }
        file.parentFile?.mkdirs()
        try {
            FileOutputStream(file, true).use { it.write(data) }
        } catch (e: IOException) { // A full storage here must not end the link.
            skipped += name
            DebugLog.add("$name was not stored: ${e.message}")
            return
        }
        if (!isClip(name) || file.length() < offer.size) return
        if (file.length() > offer.size || !finish(file)) {
            skipped += name
            file.delete()
        }
    }

    private fun next(): Ask? {
        val offer = offers.firstOrNull { DebugLog.isLog(it.name) && it.name !in skipped && place(it).length() < it.size }
            ?: offers.takeIf { wantsClips() }?.firstOrNull { isClip(it.name) && it.name !in skipped && !isDone(it.name) && hasRoom(it.size) }
        val at = offer?.let { place(it).length() } ?: 0
        progress = offer?.takeIf { isClip(it.name) }?.let { it.name to (at * 100 / it.size).toInt() }
        return offer?.let { Ask(it.name, at) }
    }
}
