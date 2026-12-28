package com.ambry.radarwatch.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneOffset

class DashcamTest {
    @Test
    fun `a phone that fell before saving does not turn the whole clip`() {
        assertEquals(90, DashcamBufferPolicy.clipRotation(listOf(90 to 10_000L, 90 to 10_000L, 0 to 10_000L)))
        assertEquals(0, DashcamBufferPolicy.clipRotation(emptyList()))
    }

    private fun segment(index: Int, sizeBytes: Long = 12_000_000) =
        SegmentInfo(startMs = index * 10_000L, basePtsUs = index * 10_000_000L, durationMs = 10_000, sizeBytes = sizeBytes)

    @Test
    fun `file name keeps everything needed to join segments`() {
        assertEquals(segment(7), SegmentInfo.parse(segment(7).fileName, 12_000_000))
        assertNull(SegmentInfo.parse("1700000000000.part", 1))
        assertNull(SegmentInfo.parse("seg_99999999999999999999_1_1.mp4", 1))
    }

    @Test
    fun `buffer drops the oldest segments over the time or size limit`() {
        val segments = (1..8).map { segment(it) }
        assertEquals(listOf(segment(2), segment(1)), DashcamBufferPolicy.segmentsToPrune(segments, 60_000))
        assertEquals(6, DashcamBufferPolicy.segmentsToPrune(segments, 60_000, maxBufferBytes = 24_000_000).size)
        assertTrue(DashcamBufferPolicy.segmentsToPrune(listOf(segment(1, 1_000)), 0, 1).isEmpty())
        assertTrue(DashcamBufferPolicy.segmentsToPrune(emptyList(), 60_000).isEmpty())
    }

    @Test
    fun `a clock that went back does not make new segments the oldest`() {
        val lastRide = (100..118).map { segment(it) }
        assertEquals(1_190_001L, DashcamBufferPolicy.nextStartMs(lastRide, 1_190_001))
        assertEquals(5L, DashcamBufferPolicy.nextStartMs(emptyList(), 5))

        val stored = lastRide.toMutableList()
        repeat(3) { stored += SegmentInfo(DashcamBufferPolicy.nextStartMs(stored, 5_000L + it * 10_000), it * 10_000_000L, 10_000) }
        val fresh = stored.takeLast(3)
        assertTrue(DashcamBufferPolicy.segmentsToPrune(stored, 180_000).none { it in fresh })
        assertEquals(fresh, DashcamBufferPolicy.selectClipSegments(stored, 30_000))
    }

    @Test
    fun `clip takes the newest segments in order and never an older ride`() {
        val ride = (100..105).map { segment(it) }
        assertEquals(ride.takeLast(3), DashcamBufferPolicy.selectClipSegments(ride.shuffled(), 25_000))
        assertEquals(ride, DashcamBufferPolicy.selectClipSegments(listOf(segment(1), segment(2)) + ride, 180_000))
        assertTrue(DashcamBufferPolicy.selectClipSegments(emptyList(), 60_000).isEmpty())
    }

    @Test
    fun `impact needs two hard samples in a row and fires once`() {
        val detector = IncidentDetector()
        assertFalse(detector.onAcceleration(60.0))
        assertFalse(detector.onAcceleration(3.0))
        assertFalse(detector.onAcceleration(30.0))
        assertTrue(detector.onAcceleration(30.0))
        assertFalse(detector.onAcceleration(30.0))
    }

    @Test
    fun `only emergency braking from driving speed counts`() {
        fun fires(from: Double, to: Double, afterMs: Long) =
            IncidentDetector().run { onSpeed(from, 1_000) || onSpeed(to, 1_000 + afterMs) }
        assertTrue(fires(25.0, 17.0, 1_000))
        assertFalse("normal braking", fires(25.0, 21.5, 1_000))
        assertFalse("too slow", fires(7.0, 0.0, 1_000))
        assertFalse("GPS outage", fires(25.0, 0.0, 10_000))
        assertFalse("repeated fix", fires(25.0, 0.0, 0))
    }

    @Test
    fun `subtitles follow the clip time across a pause`() {
        val spans = listOf(ClipSpan(0, 10_000, 0), ClipSpan(40_000, 10_000, 10_000))
        val track = listOf(
            TrackPoint(9_500, 50.0, 14.5, 90), TrackPoint(20_000, 50.0, 14.5, 0), TrackPoint(40_100, 50.1, 14.5, 30),
        )
        assertEquals(
            """
            1
            00:00:09,500 --> 00:00:10,100
            1. 1. 1970 00:00:09  90 km/h
            50.00000, 14.50000

            2
            00:00:10,100 --> 00:00:11,100
            1. 1. 1970 00:00:40  30 km/h
            50.10000, 14.50000

            """.trimIndent(),
            clipSubtitles(spans, track, ZoneOffset.UTC),
        )
    }
}
