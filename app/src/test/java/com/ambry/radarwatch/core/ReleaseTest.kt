package com.ambry.radarwatch.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ReleaseTest {
    private val sha = "49693667b012a437071faa9e906614537a4a4a2105ff5b898ba8e60e1b6ddda3"
    private val url = "https://github.com/kubaam/radar-watch/releases/download/v1.1.0/radar-watch-1.1.0.apk"

    private fun answer(tag: String = "v1.1.0", url: String = this.url, digest: String = "\"sha256:$sha\"") =
        """{"tag_name":"$tag","assets":[{"name":"notes.txt","size":1,"browser_download_url":"x"},
           {"name":"radar-watch-1.1.0.apk","size":26468420,"digest":$digest,"browser_download_url":"$url"}]}"""

    @Test
    fun `reads the answer of GitHub`() = assertEquals(Release("1.1.0", url, sha, 26_468_420), parseRelease(answer()))

    @Test
    fun `refuses what cannot be verified`() {
        assertNull(parseRelease(answer(digest = "null")))
        assertNull(parseRelease(answer(url = "https://example.com/radar-watch.apk")))
        assertNull(parseRelease(answer(tag = "../../x")))
        assertNull(parseRelease("""{"tag_name":"v2.0.0","assets":[]}"""))
    }

    @Test
    fun `compares versions as numbers`() {
        assertTrue(isNewer("1.10.0", "1.9.9"))
        assertTrue(isNewer("1.3.1", "1.3"))
        assertFalse(isNewer("1.3.0", "1.3"))
        assertFalse(isNewer("1.2.9", "1.3.0"))
    }
}
