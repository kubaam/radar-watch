package com.ambry.radarwatch.core

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.ByteBuffer
import java.util.Random
import java.util.zip.GZIPInputStream
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sqrt

/**
 * Drives to every camera in the bundled databases along real roads (tools/make_routes.py) with a
 * noisy 1 Hz GPS and counts cameras that were passed without a timely warning.
 */
class MissRateTest {
    private companion object {
        const val SETTLING_METERS = 60.0
        val ROADS = File("src/main/assets/limits_cz.bin").readBytes()
    }

    /** How badly the driver and the receiver behave. Outages last eight seconds. */
    private class Conditions(val name: String, val seed: Long, val speedFactor: Double, val noise: Double, val outagesPerMinute: Double)

    private class Vertex(val lat: Double, val lon: Double, val kph: Int, val limitKnown: Boolean) {
        val speedMps = kph / 3.6
    }

    private class Route(val target: GeoPoint, val main: Boolean, val road: List<Vertex>)

    private val cameras = Parsers.mapAtlas(File("src/main/assets/mapatlas_cz.geojson").readText()) +
        Parsers.most(File("src/main/assets/most.geojson").readText()) +
        Parsers.overpass(File("src/main/assets/osm_cz.json").readText())
    private val grid = cameras.groupBy { cell(it.lat, it.lon) }

    private fun cell(lat: Double, lon: Double) = (lat / 0.05).toInt() to (lon / 0.05).toInt()

    private fun near(lat: Double, lon: Double): List<SpeedCamera> {
        val (y, x) = cell(lat, lon)
        return (-1..1).flatMap { dy -> (-1..1).flatMap { dx -> grid[y + dy to x + dx].orEmpty() } }
    }

    private fun routes(): Sequence<Route> =
        GZIPInputStream(File("src/test/resources/routes.txt.gz").inputStream()).bufferedReader().lineSequence().map { line ->
            val (lat, lon, main, road) = line.split(";")
            Route(GeoPoint(lat.toDouble(), lon.toDouble()), main == "1", road.split(" ").map {
                val (a, b, kph) = it.split(",")
                Vertex(a.toDouble(), b.toDouble(), kph.substringBefore('.').toInt(), limitKnown = '.' !in kph)
            })
        }

    /** One raw position per second, slowing down for sharp turns, with slowly drifting GPS error. */
    private fun drive(road: List<Vertex>, random: Random, conditions: Conditions): List<Triple<GeoPoint, Double, Long>> {
        val along = DoubleArray(road.size)
        for (i in 1 until road.size) along[i] = along[i - 1] + distanceMeters(road[i - 1].lat, road[i - 1].lon, road[i].lat, road[i].lon)
        val turns = (1 until road.size - 1).filter {
            angleBetween(
                bearingDegrees(road[it - 1].lat, road[it - 1].lon, road[it].lat, road[it].lon),
                bearingDegrees(road[it].lat, road[it].lon, road[it + 1].lat, road[it + 1].lon),
            ) > 40
        }.map { along[it] }
        val result = mutableListOf<Triple<GeoPoint, Double, Long>>()
        var position = 0.0
        var segment = 0
        var errorNorth = 0.0
        var errorEast = 0.0
        var time = 1_000L
        var silentUntil = 0L
        while (position < along.last()) {
            while (segment < road.size - 2 && along[segment + 1] <= position) segment++
            val a = road[segment]
            val b = road[segment + 1]
            val part = (position - along[segment]) / (along[segment + 1] - along[segment]).coerceAtLeast(0.01)
            errorNorth = errorNorth * 0.9 + random.nextGaussian() * conditions.noise
            errorEast = errorEast * 0.9 + random.nextGaussian() * conditions.noise
            if (random.nextDouble() < conditions.outagesPerMinute / 60) silentUntil = time + 8_000
            val speed = minOf(a.speedMps * conditions.speedFactor, turns.minOfOrNull { sqrt(49 + 5 * abs(position - it)) } ?: 99.0)
            val lat = a.lat + (b.lat - a.lat) * part + errorNorth / METERS_PER_DEGREE
            val lon = a.lon + (b.lon - a.lon) * part + errorEast / METERS_PER_DEGREE / cos(Math.toRadians(a.lat))
            if (time >= silentUntil) result += Triple(GeoPoint(lat, lon), speed, time)
            position += speed
            time += 1_000
        }
        return result
    }

    /** When the car last turned sharply before [passing]; nothing can warn about a camera behind a corner. */
    private fun lastTurn(fixes: List<Fix>, passing: Fix): Long =
        fixes.filter { it.timeMs <= passing.timeMs && it.bearing != null }.zipWithNext()
            .lastOrNull { (a, b) -> angleBetween(a.bearing!!, b.bearing!!) > 30 }?.second?.timeMs ?: 0

    @Test
    fun `no camera on a real road is missed`() {
        val working = listOf(
            Conditions("normal", 1, 1.0, 1.7, 0.0),
            Conditions("other noise", 2, 1.0, 1.7, 0.0),
            Conditions("speeding", 3, 1.4, 1.7, 0.0),
            Conditions("bad GPS", 4, 1.0, 3.5, 0.0),
        ).sumOf(::missesUnder)
        assertTrue("missed $working cameras", working == 0)
        // Nothing can help when the car also turns while GPS is silent, so a few remain.
        val withOutages = missesUnder(Conditions("outages", 5, 1.2, 1.7, 1.0))
        assertTrue("missed $withOutages cameras during outages", withOutages <= 12)
    }

    @Test
    fun `the shown speed limit belongs to the road`() {
        val random = Random(6)
        // The drives share one random generator, so they are made in order; judging them is independent.
        val counts = routes().filter { it.road.size > 1 }
            .map { it to drive(it.road, random, Conditions("limits", 6, 1.0, 1.7, 0.0)) }.chunked(200).toList()
            .parallelStream().map { drives -> judge(RoadFile(ByteBuffer.wrap(ROADS)), drives) }.toList()
        val (right, wrong, blank, rightlyBlank, borrowed) = List(5) { i -> counts.sumOf { it[i] } }
        println("LIMITS right=$right wrong=$wrong blank=$blank, road without a limit: blank=$rightlyBlank borrowed=$borrowed")
        assertTrue("wrong $wrong of $right", wrong < right * 0.02)
        assertTrue("blank $blank of $right", blank < right * 0.05)
    }

    /** Seconds with the limit right, wrong, blank, and on a road without a known limit blank or borrowed. */
    private fun judge(file: RoadFile, drives: List<Pair<Route, List<Triple<GeoPoint, Double, Long>>>>): IntArray {
        var right = 0
        var wrong = 0
        var blank = 0
        var borrowed = 0
        var rightlyBlank = 0
        for ((route, positions) in drives) {
            val filter = FixFilter()
            val limits = RoadLimits(file)
            for ((at, speed, time) in positions) {
                val fix = filter.accept(at.lat, at.lon, time, 8.0, speed, null) ?: continue
                val shown = limits.onFix(fix)
                val here = route.road.zipWithNext().filter { (a, b) -> metersToRoad(at, a, b) < SETTLING_METERS }
                    .map { (a, _) -> a.kph to a.limitKnown }.distinct()
                // Right after a change the old limit is still shown for a moment.
                val (truth, known) = here.singleOrNull() ?: continue
                if (time < 5_000) continue
                when {
                    !known -> if (shown == null) rightlyBlank++ else borrowed++
                    shown == null -> blank++
                    shown == truth -> right++
                    else -> wrong++
                }
            }
        }
        return intArrayOf(right, wrong, blank, rightlyBlank, borrowed)
    }

    private fun metersToRoad(at: GeoPoint, a: Vertex, b: Vertex): Double {
        val east = METERS_PER_DEGREE * cos(Math.toRadians(at.lat))
        val (ax, ay) = (a.lon - at.lon) * east to (a.lat - at.lat) * METERS_PER_DEGREE
        val (dx, dy) = (b.lon - a.lon) * east to (b.lat - a.lat) * METERS_PER_DEGREE
        val part = (-(ax * dx + ay * dy) / (dx * dx + dy * dy).coerceAtLeast(0.01)).coerceIn(0.0, 1.0)
        return hypot(ax + part * dx, ay + part * dy)
    }

    private fun missesUnder(conditions: Conditions): Int {
        val random = Random(conditions.seed)
        // The drives share one random generator, so they are made in order; judging them is independent.
        val results = routes().filter { it.road.size > 1 }.map { it to drive(it.road, random, conditions) }.toList()
            // Neighbours together, because reading the roads around takes longer than following them.
            .sortedWith(compareBy({ (it.first.target.lat * 10).toInt() }, { it.first.target.lon })).chunked(100)
            .parallelStream().map(::passes).toList()
        val missed = results.flatMap { it.missed }
        val late = results.flatMap { it.late }
        println("MISS ${conditions.name}: expected=${results.sumOf { it.expected }} missed=${missed.size} late=${late.size} alerts=${results.sumOf { it.alerts }} offRoad=${results.sumOf { it.offRoad }}")
        val known = results.flatMap { it.known }
        println("KNOWN of ${known.size}: side ${known.groupingBy { it.first }.eachCount()}, measured ${known.groupingBy { it.second }.eachCount()}")
        missed.distinct().shuffled(Random(2)).take(12).forEach { println("MISSED $it") }
        late.distinct().shuffled(Random(2)).take(4).forEach { println("LATE $it") }
        return missed.size
    }

    private class Passes(val expected: Int, val alerts: Int, val offRoad: Int, val missed: List<String>, val late: List<String>, val known: List<Pair<Side?, Measured>>)

    private fun passes(drives: List<Pair<Route, List<Triple<GeoPoint, Double, Long>>>>): Passes {
        var expected = 0
        var alerts = 0
        var offRoad = 0
        val missed = mutableListOf<String>()
        val late = mutableListOf<String>()
        val known = mutableListOf<Pair<Side?, Measured>>()
        val roads = RoadAhead(RoadFile(ByteBuffer.wrap(ROADS)))
        for ((route, positions) in drives) {
            val candidates = near(route.target.lat, route.target.lon)
            val targets = candidates.filter { distanceMeters(it.lat, it.lon, route.target.lat, route.target.lon) < 1 }
            val filter = FixFilter()
            val engine = AlertEngine()
            val tracker = SectionTracker()
            val fixes = positions.mapNotNull { (at, speed, time) ->
                filter.accept(at.lat, at.lon, time, 8.0, speed, null)
            }
            val said = mutableListOf<Pair<Fix, CameraAlert>>()
            val covered = mutableSetOf<String>()
            val details = HashMap<String, Pair<Side?, Measured>>()
            for ((index, fix) in fixes.withIndex()) {
                // The service estimates the position every second while GPS is silent.
                fixes.getOrNull(index - 1)?.let { last ->
                    for (time in last.timeMs + 2_000 until fix.timeMs step 1_000) {
                        val guess = last.continuedTo(time) ?: break
                        engine.onFix(guess, engine.ahead(guess, candidates), tracker::covers)?.let { said += guess to it }
                    }
                }
                tracker.onFix(fix, candidates)
                val ahead = engine.ahead(fix, candidates, roads)
                engine.onFix(fix, ahead, tracker::covers)?.let { said += fix to it }
                for (next in ahead) if (next.camera in targets && next.distance < 200) details[next.camera.id] = next.side to next.measured
                targets.filter(tracker::covers).forEach { covered += it.id }
            }
            alerts += said.size
            offRoad += said.count { (_, alert) ->
                fixes.minOf { distanceMeters(it.lat, it.lon, alert.camera.lat, alert.camera.lon) } > 60
            }
            known += details.values
            val passing = fixes.minByOrNull { distanceMeters(it.lat, it.lon, route.target.lat, route.target.lon) } ?: continue
            val heading = passing.bearing ?: continue
            for (camera in targets) {
                if (if (camera.eitherWay) !route.main else !camera.measures(heading)) continue
                // Routes that begin right at the camera leave no room for a warning.
                if (passing.timeMs - fixes.first().timeMs < 12_000) continue
                if (camera.id in covered) continue
                expected++
                val first = said.firstOrNull { (fix, alert) ->
                    fix.timeMs <= passing.timeMs &&
                        distanceMeters(alert.camera.lat, alert.camera.lon, camera.lat, camera.lon) < 120
                }?.first
                val label = "${camera.id} ${camera.kind} ${camera.travelDeg} heading ${heading.toInt()} at ${camera.lat},${camera.lon} " +
                    said.joinToString(prefix = "said ") { (fix, alert) ->
                        "${alert.camera.id.takeLast(8)}@${(fix.timeMs - passing.timeMs) / 1000}s/" +
                            distanceMeters(alert.camera.lat, alert.camera.lon, camera.lat, camera.lon).toInt()
                    }
                if (first == null) missed += label
                else if (passing.timeMs - first.timeMs < 5_000 && passing.timeMs - lastTurn(fixes, passing) >= 6_000) late += "$label ${(passing.timeMs - first.timeMs) / 1000} s"
            }
        }
        return Passes(expected, alerts, offRoad, missed, late, known)
    }
}
