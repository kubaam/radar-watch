package com.ambry.radarwatch.core

import java.util.PriorityQueue
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.sin

enum class Side { LEFT, RIGHT }

/** How far a camera is along the road and on which side of it, null when it stands on the line of the road. */
class Reach(val meters: Double, val side: Side?)

/**
 * Follows the roads in the phone from the car forwards, so that a camera on another road, for example the one the car
 * has just turned off, is not taken for one ahead. Roads that touch or cross count as connected, even over a bridge:
 * a needless warning is better than a missing one.
 */
class RoadAhead(private val file: RoadFile) {
    /** Ends in units of [RoadFile.UNITS]; [along] and [against] say whether that direction may be driven. */
    private class Segment(val aLat: Double, val aLon: Double, val bLat: Double, val bLon: Double, val along: Boolean, val against: Boolean, east: Double) {
        val length = hypot((bLon - aLon) * east, (bLat - aLat) * METERS).coerceAtLeast(0.01)
        val course = (Math.toDegrees(atan2((bLon - aLon) * east, (bLat - aLat) * METERS)) + 360) % 360
        /** Its corners are mostly those of a roundabout and no turns. */
        val oneWay = along != against
        var links: List<Link>? = null

        fun sameAs(other: Segment) = aLat == other.aLat && aLon == other.aLon && bLat == other.bLat && bLon == other.bLon
    }

    /** Where [other] can be entered from a segment, both places in metres from the starts. */
    private class Link(val at: Double, val other: Segment, val otherAt: Double)

    private class Step(val segment: Segment, val forward: Boolean, val at: Double, val meters: Double)

    /** A camera in metres from the car, the longest way to it that counts and how far the best road so far passes it. */
    private class Wanted(val x: Double, val y: Double, var bound: Double, var offset: Double = Double.MAX_VALUE)

    private class Target(val camera: SpeedCamera, val at: Double, val offset: Double)

    private val loaded = HashSet<Pair<Int, Int>>()
    private val squares = HashMap<Long, MutableList<Segment>>()
    private var east = METERS

    /**
     * Those of [cameras] that the road leads to. A camera without a value is one that the roads know nothing about.
     * Null when the car is not on a known road, so nothing can be said.
     */
    fun reach(fix: Fix, cameras: Collection<SpeedCamera>): Map<SpeedCamera, Reach?>? {
        val heading = fix.bearing ?: return null
        if (cameras.isEmpty() || fix.estimated) return null
        // Kept for the whole drive through one area, because working out the links takes the most time.
        if (loaded.size > MAX_CELLS) {
            loaded.clear()
            squares.clear()
        }
        east = METERS * cos(fix.lat * PI / 180)
        val starts = near(fix.lat, fix.lon, CAR_METERS).flatMap { segment ->
            listOf(true, false).filter { angleBetween(course(segment, it), heading) <= CAR_DEGREES }.map { segment to it }
        }
        // Against a one-way road the map is wrong or the traffic diverted, so the roads cannot be trusted there.
        val legal = starts.filter { (segment, forward) -> allowed(segment, forward) }
        if (legal.isEmpty()) return null

        val targets = HashMap<Segment, MutableList<Target>>()
        val found = HashMap<SpeedCamera, Reach?>()
        for (camera in cameras) {
            val roads = near(camera.lat, camera.lon, CAMERA_METERS)
            if (roads.isEmpty()) found[camera] = null
            for (road in roads) targets.getOrPut(road) { mutableListOf() } += Target(camera, position(road, camera.lat, camera.lon), offset(road, camera.lat, camera.lon))
        }
        val wanted = targets.values.flatten().map { it.camera }.distinct()
            .associateWith { Wanted((it.lon * UNITS - fix.lon * UNITS) * east, (it.lat - fix.lat) * UNITS * METERS, allowance(distanceMeters(fix.lat, fix.lon, it.lat, it.lon))) }

        /** Whether a place reached after [meters] may still lie on the way to one of the cameras. */
        fun leadsSomewhere(segment: Segment, at: Double, meters: Double): Boolean {
            val part = at / segment.length
            val x = (segment.aLon + (segment.bLon - segment.aLon) * part - fix.lon * UNITS) * east
            val y = (segment.aLat + (segment.bLat - segment.aLat) * part - fix.lat * UNITS) * METERS
            for (camera in wanted.values) {
                val left = camera.bound + CAMERA_METERS - meters
                if (left > 0 && (camera.x - x) * (camera.x - x) + (camera.y - y) * (camera.y - y) <= left * left) return true
            }
            return false
        }

        val queue = PriorityQueue<Step>(compareBy { it.meters })
        for ((segment, forward) in legal) queue += Step(segment, forward, position(segment, fix.lat, fix.lon), 0.0)
        // How early each segment has been entered, in its two directions. Whoever comes later and further along finds nothing new.
        val entered = HashMap<Segment, DoubleArray>()
        while (queue.isNotEmpty()) {
            val step = queue.poll()!!
            val segment = step.segment
            val sign = if (step.forward) 1 else -1
            val index = if (step.forward) 0 else 1
            val earliest = entered.getOrPut(segment) { doubleArrayOf(Double.MAX_VALUE, Double.MAX_VALUE) }
            if (step.at * sign >= earliest[index] - 1) continue
            earliest[index] = step.at * sign
            targets[segment]?.forEach { target ->
                val further = (target.at - step.at) * sign
                val meters = step.meters + further.coerceAtLeast(0.0)
                val sought = wanted.getValue(target.camera)
                // The road it stands at is the closest one, for example not the slip road next to it.
                if (further < -PASSED_METERS || meters > sought.bound || abs(target.offset) >= sought.offset) return@forEach
                if (sought.offset == Double.MAX_VALUE) sought.bound = meters + 2 * CAMERA_METERS
                sought.offset = abs(target.offset)
                val right = target.offset * sign
                found[target.camera] = Reach(meters, if (abs(right) < ON_LINE_METERS) null else if (right > 0) Side.RIGHT else Side.LEFT)
            }
            val course = course(segment, step.forward)
            for (link in links(segment)) {
                val further = (link.at - step.at) * sign
                if (further < -1) continue
                val meters = step.meters + further.coerceAtLeast(0.0)
                val other = link.other
                val before = entered[other]
                var useful = -1 // Not worked out yet, because it costs more than the rest.
                for (way in 0..1) {
                    val forward = way == 0
                    if (!allowed(other, forward) || (if (forward) other.length - link.otherAt else link.otherAt) < 1) continue
                    if (before != null && (if (forward) link.otherAt else -link.otherAt) >= before[way] - 1) continue
                    val turn = angleBetween(course, course(other, forward))
                    if (turn > MAX_TURN_DEGREES) continue
                    if (useful < 0) useful = if (leadsSomewhere(other, link.otherAt, meters)) 1 else 0
                    if (useful == 0) break
                    queue += Step(other, forward, link.otherAt, meters + if (turn > TURN_DEGREES && !(segment.oneWay && other.oneWay)) TURN_METERS else 0.0)
                }
            }
        }
        return found
    }

    /**
     * The place [meters] ahead along the road, going straight on at junctions. Without a known road it lies in the
     * direction of travel, or nowhere if it must be [onRoad].
     */
    fun placeAhead(fix: Fix, meters: Double, onRoad: Boolean = false): RoadPoint? {
        val heading = fix.bearing ?: return null
        east = METERS * cos(fix.lat * PI / 180)
        val start = near(fix.lat, fix.lon, CAR_METERS).flatMap { segment -> listOf(true, false).map { segment to it } }
            .filter { (segment, forward) -> allowed(segment, forward) && angleBetween(course(segment, forward), heading) <= CAR_DEGREES }
            .minByOrNull { (segment, _) -> abs(offset(segment, fix.lat, fix.lon)) }
        var (segment, forward) = start ?: return if (onRoad) null else RoadPoint(ahead(fix.lat, fix.lon, heading, meters), heading)
        var at = position(segment, fix.lat, fix.lon)
        var left = meters
        repeat(MAX_STEPS) {
            val room = if (forward) segment.length - at else at
            if (left <= room) return RoadPoint(along(segment, if (forward) at + left else at - left), course(segment, forward))
            val end = if (forward) segment.length else 0.0
            val course = course(segment, forward)
            val next = links(segment).filter { abs(it.at - end) < TOUCH_METERS }.flatMap { link -> listOf(true, false).map { link to it } }
                .filter { (link, way) -> allowed(link.other, way) && (if (way) link.other.length - link.otherAt else link.otherAt) > 1 }
                .minByOrNull { (link, way) -> angleBetween(course, course(link.other, way)) }
            left -= room
            if (next == null || angleBetween(course, course(next.first.other, next.second)) > MAX_TURN_DEGREES) {
                if (onRoad) return null
                val edge = along(segment, end)
                return RoadPoint(ahead(edge.lat, edge.lon, course, left), course)
            }
            segment = next.first.other
            forward = next.second
            at = next.first.otherAt
        }
        return null
    }

    /**
     * Where the car is by now if it kept its speed along the road, which bends in a tunnel too. Null when it was not on
     * a known road or that was too long ago.
     */
    fun continued(fix: Fix, nowMs: Long): Fix? {
        val elapsed = nowMs - fix.timeMs
        if (elapsed !in 1..MAX_OUTAGE_MS) return null
        val (at, course) = placeAhead(fix, fix.speedMps * elapsed / 1000, onRoad = true) ?: return null
        return fix.copy(lat = at.lat, lon = at.lon, bearing = course, timeMs = nowMs)
    }

    private fun along(s: Segment, at: Double) =
        GeoPoint((s.aLat + (s.bLat - s.aLat) * at / s.length) / UNITS, (s.aLon + (s.bLon - s.aLon) * at / s.length) / UNITS)

    private fun ahead(lat: Double, lon: Double, heading: Double, meters: Double) =
        GeoPoint(lat + meters * cos(heading * PI / 180) / METERS / UNITS, lon + meters * sin(heading * PI / 180) / east / UNITS)

    private fun allowed(segment: Segment, forward: Boolean) = if (forward) segment.along else segment.against

    private fun course(segment: Segment, forward: Boolean) = if (forward) segment.course else (segment.course + 180) % 360

    /** Metres from the start of the segment to the place on it that is closest to a point. */
    private fun position(s: Segment, lat: Double, lon: Double): Double {
        val length = s.length
        val dx = (s.bLon - s.aLon) * east
        val dy = (s.bLat - s.aLat) * METERS
        return (((lon * UNITS - s.aLon) * east * dx + (lat * UNITS - s.aLat) * METERS * dy) / length).coerceIn(0.0, length)
    }

    /** Distance from the segment, positive to the right of it. */
    private fun offset(s: Segment, lat: Double, lon: Double): Double {
        val part = position(s, lat, lon) / s.length
        val x = (lon * UNITS - s.aLon - (s.bLon - s.aLon) * part) * east
        val y = (lat * UNITS - s.aLat - (s.bLat - s.aLat) * part) * METERS
        val cross = (s.bLat - s.aLat) * METERS * x - (s.bLon - s.aLon) * east * y
        return if (cross >= 0) hypot(x, y) else -hypot(x, y)
    }

    private fun near(lat: Double, lon: Double, meters: Double): Set<Segment> =
        around(lat * UNITS, lon * UNITS).filterTo(LinkedHashSet()) { abs(offset(it, lat, lon)) <= meters }

    private fun links(segment: Segment): List<Link> {
        segment.links?.let { return it }
        val candidates = LinkedHashSet<Segment>()
        samples(segment) { lat, lon -> candidates += around(lat, lon) }
        val links = mutableListOf<Link>()
        for (other in candidates) if (other !== segment) {
            val crossing = crossing(segment, other)
            if (crossing != null) links += crossing
            // Ends that touch: junctions inside a road were simplified away, so they lie anywhere on its line.
            else for ((lat, lon) in listOf(other.aLat to other.aLon, other.bLat to other.bLon)) {
                if (abs(offset(segment, lat / UNITS, lon / UNITS)) <= TOUCH_METERS) {
                    links += Link(position(segment, lat / UNITS, lon / UNITS), other, position(other, lat / UNITS, lon / UNITS))
                }
            }
            for ((lat, lon) in listOf(segment.aLat to segment.aLon, segment.bLat to segment.bLon)) {
                if (abs(offset(other, lat / UNITS, lon / UNITS)) <= TOUCH_METERS) {
                    links += Link(position(segment, lat / UNITS, lon / UNITS), other, position(other, lat / UNITS, lon / UNITS))
                }
            }
        }
        // Ends that meet are found from both sides.
        return links.distinctBy { Triple(it.other, it.at.toInt(), it.otherAt.toInt()) }.also { segment.links = it }
    }

    private fun crossing(s: Segment, o: Segment): Link? {
        val (sx, sy) = (s.bLon - s.aLon) * east to (s.bLat - s.aLat) * METERS
        val (ox, oy) = (o.bLon - o.aLon) * east to (o.bLat - o.aLat) * METERS
        val cross = sx * oy - sy * ox
        if (abs(cross) < 1e-6) return null
        val (dx, dy) = (o.aLon - s.aLon) * east to (o.aLat - s.aLat) * METERS
        val t = (dx * oy - dy * ox) / cross
        val u = (dx * sy - dy * sx) / cross
        return if (t in 0.0..1.0 && u in 0.0..1.0) Link(t * hypot(sx, sy), o, u * hypot(ox, oy)) else null
    }

    /** Segments in the squares around a place in units. */
    private fun around(lat: Double, lon: Double): Set<Segment> {
        // Cells overlap by less than a square, so a place close to the edge needs the neighbours as well.
        for (y in -1..1 step 2) for (x in -1..1 step 2) load(
            Math.floorDiv((lat + y * SQUARE).toInt() - file.south, file.cellLat), Math.floorDiv((lon + x * SQUARE).toInt() - file.west, file.cellLon),
        )
        val found = LinkedHashSet<Segment>()
        for (y in -1..1) for (x in -1..1) squares[square(lat + y * SQUARE, lon + x * SQUARE)]?.let(found::addAll)
        return found
    }

    private fun square(lat: Double, lon: Double): Long = (floor(lat / SQUARE).toLong() shl 32) xor (floor(lon / SQUARE).toLong() and 0xFFFFFFFFL)

    private fun load(row: Int, column: Int) {
        if (!loaded.add(row to column)) return
        val lat0 = file.south + row * file.cellLat
        val lon0 = file.west + column * file.cellLon
        file.lines(row, column) { along, against, _, at, points ->
            for (i in 0 until points - 1) {
                val p = at + i * 4
                val segment = Segment(
                    (lat0 + file.data.getShort(p)).toDouble(), (lon0 + file.data.getShort(p + 2)).toDouble(),
                    (lat0 + file.data.getShort(p + 4)).toDouble(), (lon0 + file.data.getShort(p + 6)).toDouble(),
                    along != FORBIDDEN, against != FORBIDDEN, east,
                )
                // A road across the edge is in both cells.
                if (squares[square(segment.aLat, segment.aLon)]?.any(segment::sameAs) == true) continue
                samples(segment) { lat, lon ->
                    val into = squares.getOrPut(square(lat, lon)) { mutableListOf() }
                    if (into.lastOrNull() !== segment) into += segment
                }
            }
        }
    }

    /** Places along a segment, close enough to hit every square that matters. */
    private inline fun samples(s: Segment, visit: (Double, Double) -> Unit) {
        val count = (maxOf(abs(s.bLat - s.aLat), abs(s.bLon - s.aLon)) / (SQUARE / 2)).toInt() + 1
        for (i in 0..count) visit(s.aLat + (s.bLat - s.aLat) * i / count, s.aLon + (s.bLon - s.aLon) * i / count)
    }

    private companion object {
        const val UNITS = RoadFile.UNITS
        const val METERS = RoadFile.METERS

        /** In units: at least 70 m. */
        const val SQUARE = 100.0
        const val FORBIDDEN = 255
        const val MAX_STEPS = 500

        /** The speed is only assumed, so the place is worth less every second. */
        const val MAX_OUTAGE_MS = 90_000L
        const val MAX_CELLS = 40
        const val CAR_METERS = 25.0
        const val CAR_DEGREES = 40.0
        const val CAMERA_METERS = 35.0
        const val ON_LINE_METERS = 3.5
        const val TOUCH_METERS = 5.0
        const val PASSED_METERS = 20.0
        const val MAX_TURN_DEGREES = 140.0

        /** The driver rather goes on straight, so a camera around several corners has to be closer. */
        const val TURN_DEGREES = 50.0
        const val TURN_METERS = 40.0

        /** The longest way to a camera at a [straight] distance; roads bend, but nobody drives around the block. */
        fun allowance(straight: Double) = straight * 1.35 + 120
    }
}

/** A place on the road and the direction of travel there, in degrees. */
data class RoadPoint(val at: GeoPoint, val course: Double)
