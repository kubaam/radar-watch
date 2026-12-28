package com.ambry.radarwatch.ui

import android.graphics.Bitmap
import android.graphics.Matrix
import android.graphics.Paint
import android.os.SystemClock
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.rememberTransformableState
import androidx.compose.foundation.gestures.transformable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.windowInsetsTopHeight
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableFloatState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ambry.radarwatch.core.CameraKind
import com.ambry.radarwatch.core.Display
import com.ambry.radarwatch.core.Fix
import com.ambry.radarwatch.core.MapColors
import com.ambry.radarwatch.core.MapMotion
import com.ambry.radarwatch.core.MapView
import com.ambry.radarwatch.core.Mark
import com.ambry.radarwatch.core.RoadCell
import com.ambry.radarwatch.core.RoadFile
import com.ambry.radarwatch.core.SpeedCamera
import com.ambry.radarwatch.core.angleBetween
import com.ambry.radarwatch.core.bearingDegrees
import com.ambry.radarwatch.core.distanceMeters
import com.ambry.radarwatch.core.isSunUp
import com.ambry.radarwatch.core.metersAheadAt
import com.ambry.radarwatch.core.Units
import com.ambry.radarwatch.core.tr
import com.ambry.radarwatch.core.withoutOverlaps
import com.ambry.radarwatch.data.Place
import com.ambry.radarwatch.data.TileStore
import com.ambry.radarwatch.data.placesOf
import com.ambry.radarwatch.data.roadsOf
import com.ambry.radarwatch.service.WatchService
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/** [roads] go from motorways to the smallest streets. */
private class MapPalette(val ground: Color, val roads: List<Color>, val label: Color, val line: Color, val tiles: ColorFilter?)

private val DarkMap = MapPalette(
    ground = Color(0xFF161B20),
    roads = listOf(0xFF5F8FD6, 0xFF5479B3, 0xFF96A1AA, 0xFF76828B, 0xFF5B666F, 0xFF3A444C).map { Color(it) },
    label = Color(0xFFD6DEE4),
    line = Color(0xFFB3BEC6),
    // Lightness is inverted and dimmed, hues stay, so that water is still blue.
    tiles = ColorFilter.colorMatrix(
        ColorMatrix(
            floatArrayOf(
                0.30f, -0.75f, -0.08f, 0f, 157f,
                -0.22f, -0.23f, -0.08f, 0f, 163f,
                -0.22f, -0.75f, 0.44f, 0f, 168f,
                0f, 0f, 0f, 1f, 0f,
            ),
        ),
    ),
)

private val LightMap = MapPalette(
    ground = Color(0xFFDDE3E7),
    roads = listOf(0xFF3E71C4, 0xFF5B88CF, 0xFFC97A12, 0xFFB8904A, 0xFF7D8992, 0xFF98A4AC).map { Color(it) },
    label = Color(0xFF20262B),
    line = Color(0xFF6B7780),
    tiles = null,
)

/** Widths of the kinds of roads in dp when two kilometres are visible. */
private val WIDTHS = floatArrayOf(6.5f, 5.5f, 5f, 4f, 3f, 1.8f)

private const val FRAME_NANOS = 32_000_000L
private const val MAX_LABELS = 10
private const val MAX_CELLS = 150

/** Size of a cell in tools/make_limits.py in degrees, and half of its diagonal in metres. */
private const val CELL_LAT = 0.02
private const val CELL_LON = 0.03
private const val CELL_RADIUS = 1_600f

/** Smaller roads would only be noise, and slow to draw, on a map of a wide area. */
private fun kindsAt(metersAhead: Float) = when {
    metersAhead > 7_000 -> 3
    metersAhead > 4_500 -> 4
    metersAhead > 3_200 -> 5
    else -> RoadFile.KINDS
}

private fun now() = SystemClock.uptimeMillis()

/**
 * Map with every known camera around, drawn from the roads in the phone. Two fingers change the scale.
 * [above] and [below] are the heights of what lies over the edges of the map, [pinch] is the scale set by the fingers.
 */
@Composable
fun RoadMap(
    fix: Fix, cameras: List<SpeedCamera>, ahead: Set<String>, display: Display, pinch: MutableFloatState, above: Dp, below: Dp,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current.applicationContext
    val measurer = rememberTextMeasurer(cacheSize = 64)
    val store = remember { TileStore(context) }
    val roads = remember { roadsOf(context) }
    val palette = when (display.colors) {
        MapColors.DARK -> DarkMap
        MapColors.LIGHT -> LightMap
        MapColors.SUN -> {
            val now by produceState(System.currentTimeMillis()) {
                while (true) {
                    delay(60_000)
                    value = System.currentTimeMillis()
                }
            }
            if (isSunUp(fix.lat, fix.lon, now)) LightMap else DarkMap
        }
        MapColors.SYSTEM -> if (isSystemInDarkTheme()) DarkMap else LightMap
    }

    val scaling = rememberTransformableState { zoom, _, _ -> pinch.floatValue = (pinch.floatValue / zoom).coerceIn(0.4f, 6f) }
    val wanted = ((if (display.autoZoom) metersAheadAt(fix.speedKph).toFloat() else 2_000f) * pinch.floatValue * display.rangePercent / 100)
        .coerceIn(500f, WatchService.MAP_METERS.toFloat())

    val motion = remember { MapMotion() }
    val scale = remember { FloatArray(1) }
    if (scale[0] == 0f) scale[0] = wanted
    LaunchedEffect(fix) { motion.onFix(fix, now()) }

    // Read only while drawing, so that a frame redraws the canvas and nothing else.
    var frame by remember { mutableLongStateOf(0L) }
    val target = remember { mutableFloatStateOf(wanted) }.apply { floatValue = wanted }
    LaunchedEffect(Unit) {
        var last = 0L
        while (true) {
            val still = !motion.moving(now()) && kotlin.math.abs(scale[0] / target.floatValue - 1) < 0.005f
            // A phone on a hot windscreen has better things to do than to repeat the same picture.
            if (still) delay(100)
            withFrameNanos { nanos ->
                if (still || nanos - last < FRAME_NANOS) return@withFrameNanos
                val seconds = ((nanos - last) / 1e9f).coerceAtMost(0.1f)
                scale[0] += (target.floatValue - scale[0]) * (seconds * 3)
                last = nanos
                frame = nanos
            }
        }
    }

    var cells by remember { mutableStateOf(emptyMap<Pair<Int, Int>, RoadCell>()) }
    var places by remember { mutableStateOf(emptyList<Place>()) }
    val reach = wanted * 1.7
    LaunchedEffect(fix, wanted) {
        val near = roads.cellsAround(fix.lat, fix.lon, reach)
        if (near.any { it !in cells }) {
            val known = cells
            cells = withContext(Dispatchers.Default) {
                val kept = if (known.size > MAX_CELLS) known.filterKeys { it in near } else known
                kept + near.filter { it !in kept }.associateWith { (row, column) -> roads.cell(row, column) }
            }
        }
        places = withContext(Dispatchers.Default) {
            placesOf(context).filter { distanceMeters(fix.lat, fix.lon, it.lat, it.lon) < reach && (it.rank < 2 || wanted < 6_000) }
        }
    }
    // Abroad the phone has no roads of its own.
    val abroad = roads.cellsAround(fix.lat, fix.lon, 1.0).isEmpty()
    val tiled = display.tiles || abroad

    BoxWithConstraints(
        modifier.background(palette.ground).clipToBounds().transformable(scaling)
            .semantics { contentDescription = tr("Mapa. Míst v okolí: ${cameras.size}, ve směru jízdy: ${ahead.size}", "Map. Places around: ${cameras.size}, ahead: ${ahead.size}") },
    ) {
        val density = LocalDensity.current
        val width = constraints.maxWidth.toFloat()
        val height = constraints.maxHeight.toFloat()
        val clear = height - with(density) { below.toPx() }
        val car = Offset(width / 2, if (display.headingUp) clear - with(density) { 44.dp.toPx() } else clear / 2)
        // In a small window the sign takes all the height, and nothing or less would mirror the map.
        val visible = (car.y - with(density) { above.toPx() }).coerceAtLeast(height * 0.3f)
        val smooth = remember { Paint(Paint.FILTER_BITMAP_FLAG) }
        val matrix = remember { Matrix() }

        // Thousands of lines are too much for every frame, so they are drawn aside once and the picture moves with the car.
        var picture by remember { mutableStateOf<RoadPicture?>(null) }
        val margin = with(density) { PICTURE_MARGIN.toPx() }
        LaunchedEffect(cells, palette, width, height, car, visible, display.headingUp, display.roadPercent, display.smallRoads) {
            if (picture != null) delay(120) // While the edge of the panel is dragged the size changes with every frame.
            var shown: RoadPicture? = null
            var spare: Bitmap? = null
            while (true) {
                val pose = motion.at(now())
                if (pose != null) {
                    val up = if (display.headingUp) pose.heading else 0.0
                    val pxPerMeter = visible / scale[0]
                    if (shown?.fits(pose.lat, pose.lon, up, pxPerMeter, margin / 2) != true) {
                        val bitmap = spare ?: Bitmap.createBitmap((width + 2 * margin).toInt(), (height + 2 * margin).toInt(), Bitmap.Config.ARGB_8888)
                        val next = RoadPicture(bitmap, pose.lat, pose.lon, up, pxPerMeter, car + Offset(margin, margin))
                        withContext(Dispatchers.Default) { next.draw(cells.values, palette, density.density * display.roadPercent / 100, display.smallRoads) }
                        spare = shown?.bitmap
                        shown = next
                        picture = next
                    }
                }
                delay(50) // Also leaves the last frame time to finish with the spare picture.
            }
        }

        if (tiled) LaunchedEffect(fix, wanted, display.headingUp) {
            val view = MapView(fix.lat, fix.lon, if (display.headingUp) fix.bearing ?: 0.0 else 0.0, (visible / wanted).toDouble(), density.density.toDouble())
            store.request(view.tiles(car.y * 1.1, (height - car.y) * 1.1, width * 0.6).map { it.tile })
        }

        Canvas(Modifier.fillMaxSize()) {
            val pose = motion.at(frame / 1_000_000) ?: return@Canvas
            val metersAhead = scale[0]
            val pxPerMeter = visible / metersAhead
            val up = if (display.headingUp) pose.heading else 0.0

            fun place(lat: Double, lon: Double): Offset {
                val angle = (bearingDegrees(pose.lat, pose.lon, lat, lon) - up) * PI / 180
                val radius = distanceMeters(pose.lat, pose.lon, lat, lon).toFloat() * pxPerMeter
                return Offset(car.x + radius * sin(angle).toFloat(), car.y - radius * cos(angle).toFloat())
            }

            if (tiled) {
                val view = MapView(pose.lat, pose.lon, up, pxPerMeter.toDouble(), density.density.toDouble())
                rotate(-up.toFloat(), car) {
                    for (tile in view.tiles(car.y.toDouble(), (height - car.y).toDouble(), width / 2.0)) {
                        val image = store[tile.tile] ?: continue
                        val left = (car.x + tile.left).roundToInt()
                        val top = (car.y + tile.top).roundToInt()
                        // The next tile starts exactly where this one ends, so rounding leaves no seams.
                        val right = (car.x + tile.left + view.tilePx).roundToInt()
                        val bottom = (car.y + tile.top + view.tilePx).roundToInt()
                        drawImage(image, dstOffset = IntOffset(left, top), dstSize = IntSize(right - left, bottom - top), colorFilter = palette.tiles)
                    }
                }
            }

            picture?.let { roads ->
                val at = place(roads.lat, roads.lon)
                matrix.setTranslate(-roads.car.x, -roads.car.y)
                matrix.postRotate((roads.up - up).toFloat())
                matrix.postScale(pxPerMeter / roads.pxPerMeter, pxPerMeter / roads.pxPerMeter)
                matrix.postTranslate(at.x, at.y)
                drawIntoCanvas { it.nativeCanvas.drawBitmap(roads.bitmap, matrix, smooth) }
            }

            if (display.towns) drawLabels(measurer, places, palette, ::place)
            if (display.rings) drawScale(measurer, car, metersAhead, pxPerMeter, palette)
            // What the driver is heading for comes first, then patrols and sections, as in the warning.
            val marks = cameras.filter { display.otherCameras || it.id in ahead || it.kind == CameraKind.PATROL || it.kind.isTraffic }
                .sortedWith(
                    compareBy(
                        { it.id !in ahead },
                        { it.kind != CameraKind.PATROL && !it.kind.isTraffic },
                        { it.kind == CameraKind.ZONE },
                        { it.kind != CameraKind.SECTION },
                        { it.limitKph == null },
                        { it.id },
                    ),
                )
                .map { camera ->
                    val at = place(camera.lat, camera.lon)
                    Mark(camera, at.x, at.y, markRadius(camera, camera.id in ahead) * display.iconPercent / 100f)
                }
                .filter { it.x in 0f..size.width && it.y in 0f..size.height }
            for (mark in withoutOverlaps(marks)) drawCamera(measurer, mark.item, Offset(mark.x, mark.y), mark.item.id in ahead, mark.radius)
            rotate(if (display.headingUp) 0f else pose.heading.toFloat(), car) { drawCar(car) }
        }
        if (tiled) Box(Modifier.fillMaxSize().padding(bottom = below)) { Attribution() }
        // The icons of the system are always white, for the dark rest of the app.
        if (palette === LightMap) Box(Modifier.fillMaxWidth().windowInsetsTopHeight(WindowInsets.statusBars).background(Asphalt.copy(alpha = 0.6f)))
    }
}

private val PICTURE_MARGIN = 72.dp

/** Roads as seen from one place, with the car at [car]. */
private class RoadPicture(val bitmap: Bitmap, val lat: Double, val lon: Double, val up: Double, val pxPerMeter: Float, val car: Offset) {
    fun fits(lat: Double, lon: Double, up: Double, pxPerMeter: Float, slack: Float): Boolean =
        distanceMeters(this.lat, this.lon, lat, lon) * pxPerMeter < slack && angleBetween(this.up, up) < 5 && pxPerMeter / this.pxPerMeter in 0.92f..1.08f

    fun draw(cells: Collection<RoadCell>, palette: MapPalette, density: Float, smallRoads: Boolean) {
        bitmap.eraseColor(android.graphics.Color.TRANSPARENT)
        val canvas = android.graphics.Canvas(bitmap)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeCap = Paint.Cap.ROUND }
        val metersAhead = car.y / pxPerMeter
        val reach = hypot(bitmap.width.toFloat(), bitmap.height.toFloat()) / pxPerMeter + CELL_RADIUS
        val shown = cells.filter { distanceMeters(lat, lon, it.lat + CELL_LAT / 2, it.lon + CELL_LON / 2) < reach }
        val thickness = sqrt(2_000 / metersAhead).coerceIn(0.6f, 1.7f) * density
        val east = METERS_PER_DEGREE_NORTH * cos(lat * PI / 180)
        val kinds = if (smallRoads) kindsAt(metersAhead) else minOf(kindsAt(metersAhead), RoadFile.KINDS - 1)
        for (kind in kinds - 1 downTo 0) {
            paint.color = palette.roads[kind].toArgb()
            paint.strokeWidth = WIDTHS[kind] * thickness / pxPerMeter
            for (cell in shown) {
                val lines = cell.segments[kind]
                if (lines.isEmpty()) continue
                canvas.save()
                canvas.translate(car.x, car.y)
                canvas.rotate(-up.toFloat())
                canvas.scale(pxPerMeter, pxPerMeter)
                canvas.translate(((cell.lon - lon) * east).toFloat(), ((lat - cell.lat) * METERS_PER_DEGREE_NORTH).toFloat())
                canvas.drawLines(lines, paint)
                canvas.restore()
            }
        }
    }
}

private const val METERS_PER_DEGREE_NORTH = RoadFile.METERS * RoadFile.UNITS

private fun DrawScope.drawLabels(measurer: TextMeasurer, places: List<Place>, palette: MapPalette, place: (Double, Double) -> Offset) {
    val taken = mutableListOf<Rect>()
    for (town in places) {
        if (taken.size >= MAX_LABELS) return
        val at = place(town.lat, town.lon)
        if (at.x !in 0f..size.width || at.y !in 0f..size.height) continue
        val style = TextStyle(
            palette.label.copy(alpha = if (town.rank == 2) 0.75f else 1f),
            if (town.rank == 0) 19.sp else if (town.rank == 1) 16.sp else 13.sp,
            if (town.rank == 2) FontWeight.Medium else FontWeight.Bold,
            shadow = Shadow(palette.ground, blurRadius = 8f),
        )
        val text = measurer.measure(town.name, style, maxLines = 1)
        val box = Rect(at.x - text.size.width / 2f, at.y - text.size.height / 2f, at.x + text.size.width / 2f, at.y + text.size.height / 2f)
        if (taken.any { it.overlaps(box) }) continue
        taken += box
        drawText(text, topLeft = box.topLeft)
    }
}

/** Arcs instead of straight lines, because the distance is the same in every direction. */
private fun DrawScope.drawScale(measurer: TextMeasurer, car: Offset, metersAhead: Float, pxPerMeter: Float, palette: MapPalette) {
    val step = listOf(100, 200, 500, 1_000, 2_000, 5_000).first { it * 4 >= metersAhead }
    for (meters in step until metersAhead.toInt() step step) {
        val radius = meters * pxPerMeter
        drawCircle(palette.line.copy(alpha = 0.22f), radius, car, style = Stroke(1.dp.toPx()))
        val text = measurer.measure(if (Units.imperial || meters < 1_000) Units.distance(meters.toDouble()) else "${meters / 1000f} km".replace(".0", "").replace(".", tr(",", ".")), TextStyle(palette.line, 12.sp))
        drawText(text, topLeft = Offset(car.x - text.size.width / 2f, car.y - radius - text.size.height))
    }
}

private fun DrawScope.drawCar(car: Offset) {
    drawCircle(SignBlue.copy(alpha = 0.25f), 30.dp.toPx(), car)
    val arrow = Path().apply {
        moveTo(car.x, car.y - 18.dp.toPx())
        lineTo(car.x + 14.dp.toPx(), car.y + 15.dp.toPx())
        lineTo(car.x, car.y + 7.dp.toPx())
        lineTo(car.x - 14.dp.toPx(), car.y + 15.dp.toPx())
        close()
    }
    drawPath(arrow, SignBlue)
    drawPath(arrow, SignWhite, style = Stroke(3.dp.toPx()))
}

private fun DrawScope.markRadius(camera: SpeedCamera, ahead: Boolean): Float {
    // A patrol matters even beside the road, because it moves.
    val live = camera.kind == CameraKind.PATROL || camera.kind.isTraffic
    return (if (ahead) 19.dp else if (live) 15.dp else 11.dp).toPx()
}

private fun DrawScope.drawCamera(measurer: TextMeasurer, camera: SpeedCamera, at: Offset, ahead: Boolean, radius: Float) {
    if (ahead) drawCircle((if (camera.kind == CameraKind.PATROL) SignBlue else SignRed).copy(alpha = 0.3f), radius * 1.7f, at)
    val limit = camera.limitKph
    if (ahead && limit != null) drawLimit(measurer, camera.kind, Units.speed(limit), at, radius) else drawKind(camera.kind, at, radius)
}
