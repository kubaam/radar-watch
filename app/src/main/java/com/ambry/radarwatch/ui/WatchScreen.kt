package com.ambry.radarwatch.ui

import android.content.res.Configuration
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.rememberTransformableState
import androidx.compose.foundation.gestures.transformable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.Role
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
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.ambry.radarwatch.core.AlertEngine
import com.ambry.radarwatch.core.DashcamBufferPolicy
import com.ambry.radarwatch.core.Fix
import com.ambry.radarwatch.core.MapView
import com.ambry.radarwatch.core.Options
import com.ambry.radarwatch.core.ScreenMode
import com.ambry.radarwatch.core.SoundMode
import com.ambry.radarwatch.core.SpeedCamera
import com.ambry.radarwatch.core.SpeedingAlarm
import com.ambry.radarwatch.core.bearingDegrees
import com.ambry.radarwatch.core.distanceMeters
import com.ambry.radarwatch.data.TileStore
import com.ambry.radarwatch.service.Mode
import com.ambry.radarwatch.service.WatchService
import com.ambry.radarwatch.service.WatchState
import com.ambry.radarwatch.service.label
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

// Colours of Czech road signs on asphalt.
private val Asphalt = Color(0xFF20262B)
private val Verge = Color(0xFF2C343A)
private val SignBlue = Color(0xFF1B4F9C)
private val SignRed = Color(0xFFC8102E)
private val SignWhite = Color(0xFFF5F7F8)
private val Muted = Color(0xFFB3BEC6)
private val WorkAmber = Color(0xFFF2B632)

/** Turns the bright map dark: inverted, almost grey and dimmed. */
private val NightMap = ColorFilter.colorMatrix(
    ColorMatrix(
        floatArrayOf(
            -0.45f, -0.35f, -0.10f, 0f, 235f,
            -0.20f, -0.60f, -0.10f, 0f, 240f,
            -0.20f, -0.35f, -0.35f, 0f, 245f,
            0f, 0f, 0f, 1f, 0f,
        ),
    ),
)

data class LinkView(val linked: Boolean, val controller: Boolean, val connected: Boolean)

class Actions(
    val toggleWatching: () -> Unit,
    val report: () -> Unit,
    val update: () -> Unit,
    val setSound: (SoundMode) -> Unit,
    val setWarnMeters: (Int) -> Unit,
    val setSpeedingMargin: (Int) -> Unit,
    val setScreen: (ScreenMode) -> Unit,
    val setRadio: (Boolean) -> Unit,
    val setSigns: (Boolean) -> Unit,
    val setDashcam: (Boolean) -> Unit,
    val setDashcamMinutes: (Int) -> Unit,
    val setDashcamAudio: (Boolean) -> Unit,
    val saveDashcamClip: () -> Unit,
    val setRoot: (Boolean) -> Unit,
    val setMonitor: (Boolean) -> Unit,
    val openAppSettings: () -> Unit,
    val switchLocationOn: () -> Unit,
    val setAppReports: (Boolean) -> Unit,
    val openWifi: () -> Unit,
    /** True when this phone should control the other one. */
    val link: (Boolean) -> Unit,
    val unlink: () -> Unit,
)

@Composable
fun WatchScreen(
    options: Options,
    message: String?,
    rootBusy: Boolean,
    link: LinkView,
    loadEvents: suspend () -> List<Pair<Long, String>>,
    actions: Actions,
) {
    val state by WatchState.flow.collectAsStateWithLifecycle()
    val events by produceState(emptyList<Pair<Long, String>>(), state.eventVersion) { value = loadEvents() }

    // Without sound the picture is all the driver has, so the screen must not go dark.
    val view = LocalView.current
    SideEffect { view.keepScreenOn = state.mode == Mode.DRIVING }

    MaterialTheme(colorScheme = darkColorScheme(background = Asphalt, surface = Asphalt, primary = SignBlue)) {
        Column(
            Modifier.fillMaxSize().background(Asphalt).verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            val config = LocalConfiguration.current
            val wide = config.orientation == Configuration.ORIENTATION_LANDSCAPE
            val ahead = state.ahead.map { it.camera.id }.toSet()
            if (wide) {
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Box(Modifier.weight(1f)) { SignBoard(state) }
                    state.fix?.let { Box(Modifier.weight(1f)) { RoadMap(it, state.around, ahead, (config.screenHeightDp - 32).dp) } }
                }
            } else {
                SignBoard(state)
            }
            if (link.controller && !link.connected) Note("Dash telefon není v dosahu.", WorkAmber)
            state.legalWarning?.let { Note(it, WorkAmber) }
            message?.let { Note(it, WorkAmber) }
            if (state.gpsOff) BigButton("Zapnout polohu", SignBlue, Modifier.fillMaxWidth(), true, actions.switchLocationOn)
            if (options.watching && !options.backgroundLocation) {
                Note("Aby hlídání přežilo restart telefonu, povolte polohu „Vždy“.", WorkAmber)
                TextButton(onClick = actions.openAppSettings) { Text("Otevřít nastavení aplikace", color = SignWhite) }
            }
            if (!wide) state.fix?.let { RoadMap(it, state.around, ahead, 420.dp) }
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                BigButton(
                    if (options.watching) "Vypnout hlídání" else "Zapnout hlídání",
                    if (options.watching) Verge else SignBlue, Modifier.weight(1f), true, actions.toggleWatching,
                )
                BigButton("Radar tady", SignRed, Modifier.weight(1f), state.fix != null, actions.report)
            }
            Column {
                Choice(
                    "Zvuk",
                    when (options.sound) {
                        SoundMode.VOICE -> "Český hlas a pípnutí, funguje i bez internetu"
                        SoundMode.BEEP -> "Jedno pípnutí je varování, tři znamenají, že jedete moc rychle"
                        SoundMode.SILENT -> "Varuje jen obrazovka a oznámení"
                    },
                    listOf(SoundMode.VOICE to "Hlas", SoundMode.BEEP to "Jen pípání", SoundMode.SILENT to "Ticho"),
                    options.sound, actions.setSound,
                )
                Choice(
                    "Varovat před radarem",
                    if (options.warnMeters == 0) "Podle rychlosti: v obci 350 m, na dálnici 900 m" else "Vždy ${options.warnMeters} m předem",
                    AlertEngine.WARN_METERS.map { it to if (it == 0) "Podle rychlosti" else "$it m" },
                    options.warnMeters, actions.setWarnMeters,
                )
                Choice(
                    "Hlásit překročení limitu",
                    if (options.speedingMargin == 0) "Limit silnice ukazuje jen obrazovka, pokud ho mapa zná"
                    else "Ozve se po 5 sekundách nad limitem o víc než ${options.speedingMargin} km/h",
                    SpeedingAlarm.MARGINS.map { it to if (it == 0) "Nikdy" else "+$it km/h" },
                    options.speedingMargin, actions.setSpeedingMargin,
                )
                Choice(
                    "Zapnout obrazovku",
                    when (options.screen) {
                        ScreenMode.MANUAL -> "Obrazovku zapínáte sami"
                        ScreenMode.ALERT -> "Při varování se rozsvítí a ukáže mapu"
                        ScreenMode.DRIVE -> "Rozsvítí se po rozjezdu a svítí celou jízdu"
                    },
                    listOf(ScreenMode.MANUAL to "Ručně", ScreenMode.ALERT to "Při varování", ScreenMode.DRIVE to "Celou jízdu"),
                    options.screen, actions.setScreen,
                )
                Option(
                    "Hlášení z Waze a dalších navigací",
                    "Přečte jejich oznámení o hlídkách a radarech. Navigace musí běžet v tomto telefonu.",
                    options.appReports, true, actions.setAppReports,
                )
                Option(
                    "Číst cedule kamerou",
                    if (state.signCameraOn) "Kamera právě sleduje silnici" else "Telefon v držáku, zadní kamera na silnici. Víc hřeje.",
                    options.signs, true, actions.setSigns,
                )
                Option("Hledat vysílače techniky", "Wi‑Fi a Bluetooth výrobců radarů. Zachytí málokterý.", options.radio, true, actions.setRadio)
                Option(
                    "Využít root",
                    if (rootBusy) "Nastavuji…" else "Hlídací proces oživí aplikaci, hledání Wi‑Fi bez omezení",
                    options.root, !rootBusy, actions.setRoot,
                )
                if (options.root) Option(
                    "Zachytávat veškerou Wi‑Fi",
                    "Spustí se, jen když telefon není na Wi‑Fi ani hotspotu. Vedle ní funguje internet přes Bluetooth.",
                    options.monitor && options.radio, options.radio, actions.setMonitor,
                )
            }
            DashcamSection(options = options, state = state, actions = actions)
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Internet", color = SignWhite, fontSize = 17.sp, fontWeight = FontWeight.Medium)
                    Text(
                        when {
                            !options.watching -> "Hotspot stačí připojit jednou, pak se telefon připojuje sám"
                            state.internet == null -> "Není. Radary z databáze hlídám dál."
                            else -> "Připojeno: ${state.internet}"
                        },
                        color = Muted, fontSize = 14.sp,
                    )
                }
                TextButton(onClick = actions.openWifi) { Text("Připojit hotspot", color = SignWhite) }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Databáze radarů", color = SignWhite, fontSize = 17.sp, fontWeight = FontWeight.Medium)
                    Text(
                        when {
                            state.updating -> "Stahuji nová data…"
                            state.cameraCount == 0 -> "Načte se po zapnutí hlídání"
                            else -> "${state.cameraCount} míst, obnovuje se každý týden"
                        },
                        color = Muted, fontSize = 14.sp,
                    )
                }
                TextButton(onClick = actions.update, enabled = options.watching && !state.updating) {
                    Text("Aktualizovat", color = if (options.watching && !state.updating) SignWhite else Muted)
                }
            }
            LinkSection(link, actions)
            if (events.isNotEmpty()) EventLog(events)
            Text(
                "Data: © přispěvatelé OpenStreetMap (ODbL), MapAtlas (CC BY 4.0), město Most. Databáze nejsou úplné, řiďte se značkami.",
                color = Muted, fontSize = 13.sp,
            )
        }
    }
}

@Composable
private fun DashcamSection(options: Options, state: WatchState, actions: Actions) {
    Column(
        Modifier
            .fillMaxWidth()
            .background(Verge, RoundedCornerShape(12.dp))
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Option(
            title = "Dashcam",
            detail = when {
                state.dashcamSaving -> "Ukládám video do Filmy/RadarWatch…"
                state.dashcamRecording -> "Nahrává, v bufferu je ${state.dashcamBufferSeconds} s"
                else -> "Za jízdy sama nahrává poslední minuty. Při nárazu nebo prudkém brzdění video uloží."
            },
            checked = options.dashcam,
            enabled = true,
            onChange = actions.setDashcam,
        )
        Choice(
            "Délka videa", "Kolik posledních minut zůstává v telefonu",
            DashcamBufferPolicy.ALLOWED_BUFFER_MINUTES.map { it to "$it min" }, options.dashcamMinutes, actions.setDashcamMinutes,
        )
        Option("Nahrávat zvuk", "Mikrofon nahraje i hovor v autě", options.dashcamAudio, options.dashcam, actions.setDashcamAudio)
        val canSave = (state.dashcamRecording || state.dashcamBufferSeconds > 0) && !state.dashcamSaving
        BigButton(
            text = if (state.dashcamSaving) "Ukládám…" else "Uložit video",
            color = SignBlue,
            modifier = Modifier.fillMaxWidth(),
            enabled = canSave && options.watching,
            onClick = actions.saveDashcamClip,
        )
        if (state.dashcamSavedCount > 0) {
            Text(
                "Uložená videa od zapnutí: ${state.dashcamSavedCount} (Filmy/RadarWatch)",
                color = Muted,
                fontSize = 13.sp,
            )
        }
    }
}

/** The answer to "what is ahead of me", drawn as a blue information sign that turns red when speeding. */
@Composable
private fun SignBoard(state: WatchState) {
    val next = state.ahead.firstOrNull()
    val speed = state.fix?.speedKph?.roundToInt() ?: 0
    val limit = if (state.mode != Mode.DRIVING) null else state.sectionLimitKph ?: next?.camera?.limitKph ?: state.roadLimitKph
    val measured = state.sectionAverageKph?.roundToInt() ?: speed
    val speeding = limit != null && measured > limit + AlertEngine.TOLERANCE_KPH
    val shape = RoundedCornerShape(14.dp)
    Row(
        Modifier.fillMaxWidth().background(if (speeding) SignRed else SignBlue, shape).padding(5.dp)
            .border(2.dp, SignWhite, RoundedCornerShape(10.dp)).padding(18.dp).heightIn(min = 116.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            val (big, small) = when {
                state.mode == Mode.OFF -> "Vypnuto" to "Radary se nehlídají"
                state.gpsOff -> "Bez polohy" to "Poloha je v telefonu vypnutá, radary nehlídám"
                state.mode == Mode.PARKED -> "Stojíte" to "Probudím se, až se rozjedete"
                state.fix == null -> "Hledám GPS" to "Pod širým nebem to trvá do minuty"
                state.sectionAverageKph != null -> "Ø $measured km/h" to
                    (state.sectionAdviceKph?.let { "Do konce úseku jeďte nejvýš $it, teď jedete $speed" } ?: "Úsekové měření, teď jedete $speed")
                next != null -> "${(next.distance / 10).roundToInt() * 10} m" to "${next.camera.kind.label()}, jedete $speed km/h"
                else -> "$speed km/h" to "Do 2 km žádný známý radar"
            }
            Text(big, color = SignWhite, fontSize = 40.sp, lineHeight = 44.sp, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(4.dp))
            Text(small, color = SignWhite, fontSize = 17.sp, lineHeight = 22.sp)
        }
        if (limit != null) {
            Spacer(Modifier.width(12.dp))
            Box(
                Modifier.size(92.dp).background(SignWhite, CircleShape).padding(3.dp).border(11.dp, SignRed, CircleShape)
                    .semantics { contentDescription = "Limit $limit kilometrů v hodině" },
                contentAlignment = Alignment.Center,
            ) {
                Text("$limit", color = Color.Black, fontSize = if (limit > 99) 28.sp else 36.sp, fontWeight = FontWeight.Bold)
            }
        }
    }
}

/** Heading-up map with every known camera around. Two fingers change the scale; without tiles a plain plan stays. */
@Composable
private fun RoadMap(fix: Fix, cameras: List<SpeedCamera>, ahead: Set<String>, height: Dp) {
    val measurer = rememberTextMeasurer()
    val context = LocalContext.current
    val store = remember { TileStore(context.applicationContext) }
    var metersAhead by rememberSaveable { mutableFloatStateOf(AlertEngine.AHEAD_METERS.toFloat()) }
    val scaling = rememberTransformableState { zoom, _, _ ->
        metersAhead = (metersAhead / zoom).coerceIn(500f, WatchService.MAP_METERS.toFloat())
    }
    // The direction is unknown while standing, so keep the last one instead of turning the map north.
    var heading by remember { mutableDoubleStateOf(0.0) }
    LaunchedEffect(fix.bearing) { fix.bearing?.let { heading = it } }
    BoxWithConstraints(
        Modifier.fillMaxWidth().height(height).clip(RoundedCornerShape(14.dp)).background(Verge).transformable(scaling)
            .semantics { contentDescription = "Mapa: ${cameras.size} radarů v okolí, ${ahead.size} ve směru jízdy" },
    ) {
        val density = LocalDensity.current
        val width = constraints.maxWidth.toFloat()
        val bottomEdge = constraints.maxHeight.toFloat()
        val car = with(density) { Offset(width / 2, bottomEdge - 28.dp.toPx()) }
        val metersToPx = with(density) { (car.y - 16.dp.toPx()) / metersAhead }
        val map = MapView(fix.lat, fix.lon, heading, metersToPx.toDouble(), density.density.toDouble())
        val placed = map.tiles(car.y.toDouble(), (bottomEdge - car.y).toDouble(), car.x.toDouble())
        val images = store.get(placed.map { it.tile })
        Canvas(Modifier.fillMaxSize()) {
            if (images.isEmpty()) drawRoad(car)
            rotate(-heading.toFloat(), car) {
                for (tile in placed) {
                    val left = (car.x + tile.left).roundToInt()
                    val top = (car.y + tile.top).roundToInt()
                    // The next tile starts exactly where this one ends, so rounding leaves no seams.
                    val right = (car.x + tile.left + map.tilePx).roundToInt()
                    val bottom = (car.y + tile.top + map.tilePx).roundToInt()
                    images[tile.tile]?.let {
                        drawImage(it, dstOffset = IntOffset(left, top), dstSize = IntSize(right - left, bottom - top), colorFilter = NightMap)
                    }
                }
            }
            val step = listOf(100, 200, 500, 1_000, 2_000, 5_000).first { it * 5 >= metersAhead }
            for (meters in step until metersAhead.toInt() step step) {
                val y = car.y - meters * metersToPx
                drawLine(Muted.copy(alpha = 0.35f), Offset(0f, y), Offset(size.width, y), 1.dp.toPx())
                drawText(measurer, "$meters m", Offset(10.dp.toPx(), y + 2.dp.toPx()), TextStyle(Muted, 12.sp))
            }
            // Cameras ahead are drawn last so that they stay on top.
            for (camera in cameras.sortedBy { it.id in ahead }) {
                val angle = (bearingDegrees(fix.lat, fix.lon, camera.lat, camera.lon) - heading) * PI / 180
                val radius = distanceMeters(fix.lat, fix.lon, camera.lat, camera.lon).toFloat() * metersToPx
                val at = Offset(car.x + radius * sin(angle).toFloat(), car.y - radius * cos(angle).toFloat())
                if (at.x in 0f..size.width && at.y in 0f..size.height) drawCamera(measurer, camera, at, camera.id in ahead)
            }
            val arrow = Path().apply {
                moveTo(car.x, car.y - 13.dp.toPx())
                lineTo(car.x + 10.dp.toPx(), car.y + 11.dp.toPx())
                lineTo(car.x, car.y + 5.dp.toPx())
                lineTo(car.x - 10.dp.toPx(), car.y + 11.dp.toPx())
                close()
            }
            drawPath(arrow, SignWhite)
        }
        Text("© OpenStreetMap", Modifier.align(Alignment.BottomEnd).padding(6.dp), Muted, 11.sp)
    }
}

private fun DrawScope.drawRoad(car: Offset) {
    drawRect(Asphalt, Offset(car.x - 26.dp.toPx(), 0f), size.copy(width = 52.dp.toPx()))
    drawLine(
        SignWhite.copy(alpha = 0.6f), Offset(car.x, 0f), Offset(car.x, size.height), 2.dp.toPx(),
        pathEffect = PathEffect.dashPathEffect(floatArrayOf(14.dp.toPx(), 12.dp.toPx())),
    )
}

private fun DrawScope.drawCamera(measurer: TextMeasurer, camera: SpeedCamera, at: Offset, ahead: Boolean) {
    if (!ahead) {
        drawCircle(Muted, 5.dp.toPx(), at)
        return
    }
    drawCircle(SignWhite, 14.dp.toPx(), at)
    drawCircle(SignRed, 12.dp.toPx(), at, style = Stroke(4.dp.toPx()))
    val text = measurer.measure(camera.limitKph?.toString() ?: "?", TextStyle(Color.Black, 11.sp, FontWeight.Bold))
    drawText(text, topLeft = Offset(at.x - text.size.width / 2f, at.y - text.size.height / 2f))
}

@Composable
private fun BigButton(text: String, color: Color, modifier: Modifier, enabled: Boolean, onClick: () -> Unit) {
    Button(
        onClick, modifier.height(64.dp), enabled, RoundedCornerShape(12.dp),
        ButtonDefaults.buttonColors(color, SignWhite, Verge, Muted),
    ) { Text(text, fontSize = 17.sp, fontWeight = FontWeight.Medium) }
}

@Composable
private fun Option(title: String, detail: String, checked: Boolean, enabled: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().toggleable(checked, enabled, Role.Switch, onChange).padding(vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, color = SignWhite, fontSize = 17.sp, fontWeight = FontWeight.Medium)
            Text(detail, color = Muted, fontSize = 14.sp, lineHeight = 18.sp)
        }
        Spacer(Modifier.width(12.dp))
        Switch(checked, null, enabled = enabled, colors = SwitchDefaults.colors(checkedThumbColor = SignWhite, checkedTrackColor = SignBlue))
    }
}

/** One of a few values, as chips that wrap on a narrow screen. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun <T> Choice(title: String, detail: String, values: List<Pair<T, String>>, selected: T, onSelect: (T) -> Unit) {
    Column(Modifier.fillMaxWidth().padding(vertical = 10.dp)) {
        Text(title, color = SignWhite, fontSize = 17.sp, fontWeight = FontWeight.Medium)
        Text(detail, color = Muted, fontSize = 14.sp, lineHeight = 18.sp)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            for ((value, label) in values) FilterChip(
                selected = value == selected,
                onClick = { onSelect(value) },
                label = { Text(label) },
                colors = FilterChipDefaults.filterChipColors(
                    selectedContainerColor = SignBlue, selectedLabelColor = SignWhite, labelColor = SignWhite,
                ),
            )
        }
    }
}

@Composable
private fun LinkSection(link: LinkView, actions: Actions) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text("Propojení telefonů", color = SignWhite, fontSize = 17.sp, fontWeight = FontWeight.Medium)
        val other = if (link.controller) "Dash telefon" else "Ovládací telefon"
        Text(
            when {
                !link.linked -> "Druhý telefon uvidí mapu a radary a může všechno ovládat. Telefony nejdřív spárujte přes Bluetooth, ostatní je neuvidí."
                link.connected -> "$other je připojený"
                else -> "$other není v dosahu, připojí se sám"
            },
            color = Muted, fontSize = 14.sp, lineHeight = 18.sp,
        )
        if (link.linked) {
            if (link.controller) Text(
                "Automatický hotspot: Nastavení, Režimy a rutiny, nová rutina. Když: připojené zařízení Bluetooth, vyberte dash telefon. " +
                    "Pak: Mobilní hotspot zapnout. Po skončení rutiny ho vraťte na vypnuto. Když rutina na Bluetooth nereaguje, " +
                    "použijte místo něj oznámení „Dash telefon je v dosahu“ a „Dash telefon je pryč“.",
                color = Muted, fontSize = 14.sp, lineHeight = 18.sp,
            )
            TextButton(onClick = actions.unlink) { Text("Zrušit propojení", color = SignWhite) }
        } else {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TextButton(onClick = { actions.link(false) }) { Text("Tohle je dash telefon", color = SignWhite) }
                TextButton(onClick = { actions.link(true) }) { Text("Tímhle budu ovládat", color = SignWhite) }
            }
        }
    }
}

@Composable
fun PhonePicker(phones: List<Pair<String, String>>, onPick: (String) -> Unit, openBluetooth: () -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Vyberte druhý telefon") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                if (phones.isEmpty()) Text("Žádné zařízení není spárované.")
                for ((address, name) in phones) TextButton(onClick = { onPick(address) }) { Text(name) }
            }
        },
        confirmButton = { TextButton(onClick = openBluetooth) { Text("Spárovat nový") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Zrušit") } },
    )
}

@Composable
private fun EventLog(events: List<Pair<Long, String>>) {
    val time = SimpleDateFormat("d. M. HH:mm", Locale.ROOT)
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text("Poslední události", color = SignWhite, fontSize = 17.sp, fontWeight = FontWeight.Medium)
        for ((at, text) in events) Row {
            Text(time.format(Date(at)), Modifier.width(104.dp), Muted, 14.sp)
            Text(text, color = SignWhite, fontSize = 14.sp)
        }
    }
}

@Composable
private fun Note(text: String, color: Color) = Text(text, color = color, fontSize = 15.sp, lineHeight = 20.sp)
