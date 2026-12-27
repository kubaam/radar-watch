package com.ambry.radarwatch.core

import org.junit.Assert.assertEquals
import org.junit.Test

class MarksTest {
    @Test
    fun `a sign never lies on a more important one`() {
        val section = Mark("section", 100f, 100f, 19f)
        val camera = Mark("camera", 110f, 100f, 11f)
        val beside = Mark("beside", 130f, 100f, 11f)
        assertEquals(listOf(section, beside), withoutOverlaps(listOf(section, camera, beside)))
        assertEquals("what was pushed out pushes nobody", listOf(section, Mark("next", 131f, 100f, 11f)), withoutOverlaps(listOf(section, camera, Mark("next", 131f, 100f, 11f))))
    }
}
