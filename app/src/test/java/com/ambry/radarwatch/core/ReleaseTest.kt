package com.ambry.radarwatch.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class ReleaseTest {
    private val sha = "49693667b012a437071faa9e906614537a4a4a2105ff5b898ba8e60e1b6ddda3"
    private val url = "https://github.com/kubaam/radar-watch/releases/download/v1.1.0/radar-watch-1.1.0.apk"

    private fun answer(tag: String = "v1.1.0", url: String = this.url, digest: String = "\"sha256:$sha\"") =
        """{"tag_name":"$tag","assets":[{"name":"notes.txt","size":1,"browser_download_url":"x"},
           {"name":"radar-watch-1.1.0.apk","size":26468420,"digest":$digest,"browser_download_url":"$url"}]}"""

    @Test
    fun `reads the answer of GitHub`() = assertEquals(Release("1.1.0", url, sha, 26_468_420), parseRelease(answer(), full = false))

    @Test
    fun `refuses what cannot be verified`() {
        assertNull(parseRelease(answer(digest = "null"), full = false))
        assertNull(parseRelease(answer(url = "https://example.com/radar-watch.apk"), full = false))
        assertNull(parseRelease(answer(tag = "../../x"), full = false))
        assertNull(parseRelease("""{"tag_name":"v2.0.0","assets":[]}""", full = false))
    }

    @Test
    fun `compares versions as numbers`() {
        assertTrue(isNewer("1.10.0", "1.9.9"))
        assertTrue(isNewer("1.3.1", "1.3"))
        assertFalse(isNewer("1.3.0", "1.3"))
        assertFalse(isNewer("1.2.9", "1.3.0"))
    }

    @Test
    fun `each kind of the app updates to its own APK`() {
        fun asset(name: String) = """{"name":"$name","size":5,"digest":"sha256:$sha","browser_download_url":"https://github.com/kubaam/radar-watch/releases/download/v2.0/$name"}"""
        val both = listOf("radar-watch-2.0-full.apk", "radar-watch-2.0-standard.apk")
        for (names in listOf(both, both.reversed())) {
            val json = """{"tag_name":"v2.0","assets":[${names.joinToString(transform = ::asset)}]}"""
            assertTrue(parseRelease(json, full = true)!!.url.endsWith("/radar-watch-2.0-full.apk"))
            assertTrue(parseRelease(json, full = false)!!.url.endsWith("/radar-watch-2.0-standard.apk"))
        }
        assertNull(parseRelease(answer(), full = true))
    }

    /** Play Protect blocks a downloaded APK that declares any of these. */
    @Test
    fun `the standard APK cannot read other apps`() {
        val manifest = File("src/main/AndroidManifest.xml").readText()
        for (word in listOf("NOTIFICATION_LISTENER", "ACCESSIBILITY", "READ_SMS", "RECEIVE_SMS")) assertFalse(word, word in manifest)
    }
}
