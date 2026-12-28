package com.ambry.radarwatch.ui

import android.content.res.Configuration
import androidx.activity.compose.BackHandler
import androidx.camera.view.PreviewView
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableFloatState
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.ambry.radarwatch.core.AlertEngine
import com.ambry.radarwatch.core.AlertLevel
import com.ambry.radarwatch.core.AlertType
import com.ambry.radarwatch.core.CameraKind
import com.ambry.radarwatch.core.Display
import com.ambry.radarwatch.core.DashcamBufferPolicy
import com.ambry.radarwatch.core.Fix
import com.ambry.radarwatch.core.Measured
import com.ambry.radarwatch.core.Options
import com.ambry.radarwatch.core.ScreenMode
import com.ambry.radarwatch.core.SoundMode
import com.ambry.radarwatch.core.isNewer
import com.ambry.radarwatch.core.detail
import com.ambry.radarwatch.core.isSameDeviceAs
import com.ambry.radarwatch.core.mostImportant
import com.ambry.radarwatch.core.nearLimitKph
import com.ambry.radarwatch.core.Units
import com.ambry.radarwatch.core.tr
import com.ambry.radarwatch.service.DashcamPreview
import com.ambry.radarwatch.service.Mode
import com.ambry.radarwatch.service.UpdateState
import com.ambry.radarwatch.service.WatchState
import com.ambry.radarwatch.service.label
import kotlinx.coroutines.delay
import kotlin.math.roundToInt

/** Where this phone reads reports from other drivers; null in the standard APK, which cannot. */
data class LiveSources(val notifications: Boolean = false, val screen: Boolean = false)

/** Status bar and the usual sign on top of the map; measuring the sign would rescale the map with every change of it. */
private val SIGN_HEIGHT = 190.dp

/** [version] is the one in the other phone, when it says so. */
data class LinkView(
    val linked: Boolean, val controller: Boolean, val connected: Boolean, val version: String? = null,
    /** Set when the phones are linked over Wi-Fi. */
    val code: String? = null,
    /** The clip coming from the dash phone and its percent. */
    val download: Pair<String, Int>? = null,
) {
    /** A command to a phone out of range would be lost. */
    val reachable: Boolean get() = !controller || connected

    /** Up to 1.4.1 the dash phone could save only the whole buffer. */
    val savesMinutes: Boolean get() = !controller || isNewer(version ?: "0", "1.4.1")

    /** Up to 1.5.0 the dash phone would ignore it without a word. */
    val reportsTraffic: Boolean get() = !controller || isNewer(version ?: "0", "1.5.0")

    /** Up to 1.7.2 the dash phone had only switches and does not know levels. */
    val setsLevels: Boolean get() = !controller || isNewer(version ?: "0", "1.7.2")
}

class Actions(
    val toggleWatching: () -> Unit,
    val report: () -> Unit,
    val reportPatrol: () -> Unit,
    /** One of [CameraKind.TRAFFIC]. */
    val reportTraffic: (CameraKind) -> Unit,
    /** Takes the id of the camera that is not there. */
    val hide: (String) -> Unit,
    val restoreHidden: () -> Unit,
    /** Code of the group, empty to leave it. */
    val setGroup: (String) -> Unit,
    val update: () -> Unit,
    val setSound: (SoundMode) -> Unit,
    val setVolume: (Int) -> Unit,
    val setQuietAtLimit: (Boolean) -> Unit,
    val setLevel: (AlertType, AlertLevel) -> Unit,
    val setWarnMeters: (Int) -> Unit,
    val setSpeedingMargin: (Int) -> Unit,
    val setScreen: (ScreenMode) -> Unit,
    val setRadio: (Boolean) -> Unit,
    val setSigns: (Boolean) -> Unit,
    val setDashcam: (Boolean) -> Unit,
    val setDashcamMinutes: (Int) -> Unit,
    val setDashcamAudio: (Boolean) -> Unit,
    val setDashcamPreview: (Boolean) -> Unit,
    /** Null saves the whole buffer. */
    val saveDashcamClip: (Int?) -> Unit,
    val setRoot: (Boolean) -> Unit,
    val setMonitor: (Boolean) -> Unit,
    val openAppSettings: () -> Unit,
    val switchLocationOn: () -> Unit,
    val openWifi: () -> Unit,
    /** True when this phone should control the other one. */
    val link: (Boolean) -> Unit,
    val unlink: () -> Unit,
)

/** Things that always concern the phone in the hand, even when it controls the other one. */
class PhoneActions(
    val setDisplay: (Display) -> Unit,
    val checkUpdate: () -> Unit,
    val installUpdate: () -> Unit,
    val setAppReports: (Boolean) -> Unit,
    val setScreenReports: (Boolean) -> Unit,
    val shareGroup: (String) -> Unit,
    /** Joins the group whose code was copied. */
    val pasteGroup: () -> Unit,
    val saveBackup: () -> Unit,
    val loadBackup: () -> Unit,
    val saveLog: () -> Unit,
    val loadLog: suspend () -> List<String>,
    val sendsLog: () -> Boolean,
    /** The key to the repository with logs, empty to stop sending. */
    val setLogKey: (String) -> Unit,
    val receivesClips: () -> Boolean,
    val setReceiveClips: (Boolean) -> Unit,
)

@Composable
fun WatchScreen(
    options: Options,
    display: Display,
    message: String?,
    rootBusy: Boolean,
    sources: LiveSources?,
    link: LinkView,
    version: String,
    update: UpdateState,
    loadEvents: suspend () -> List<Pair<Long, String>>,
    actions: Actions,
    phone: PhoneActions,
) {
    val state by WatchState.flow.collectAsStateWithLifecycle()
    val events by produceState(emptyList<Pair<Long, String>>(), state.eventVersion) { value = loadEvents() }
    var settingsOpen by rememberSaveable { mutableStateOf(false) }
    // The map stays where the car was parked instead of disappearing. Both also outlast a visit to the settings.
    var lastFix by remember { mutableStateOf<Fix?>(null) }
    SideEffect { state.fix?.let { lastFix = it } }
    val pinch = rememberSaveable { mutableFloatStateOf(1f) }

    // Without sound the picture is all the driver has, so the screen must not go dark.
    val view = LocalView.current
    SideEffect { view.keepScreenOn = state.staysLit && display.keepOn }

    MaterialTheme(colorScheme = darkColorScheme(background = Asphalt, surface = Asphalt, primary = SignBlue)) {
        Box(Modifier.fillMaxSize().background(Asphalt)) {
            if (settingsOpen) {
                BackHandler { settingsOpen = false }
                SettingsScreen(options, display, state, message, rootBusy, sources, link, version, update, events, actions, phone) { settingsOpen = false }
                Banners(state.banners, Modifier.align(Alignment.TopCenter).windowInsetsPadding(WindowInsets.safeDrawing).padding(12.dp))
            } else {
                DriveScreen(options, display, state, lastFix, pinch, message, link, update, actions, phone) { settingsOpen = true }
            }
        }
    }
}

@Composable
private fun DriveScreen(
    options: Options, display: Display, state: WatchState, lastFix: Fix?, pinch: MutableFloatState, message: String?, link: LinkView,
    update: UpdateState, actions: Actions, phone: PhoneActions, openSettings: () -> Unit,
) {
    val fix = state.fix ?: lastFix?.copy(speedMps = 0.0)
    val ahead = remember(state.around, state.ahead) {
        state.around.filter { shown -> state.ahead.any { shown.isSameDeviceAs(it.camera) } }.map { it.id }.toSet()
    }
    val safe = Modifier.windowInsetsPadding(WindowInsets.safeDrawing)
    val showCamera = options.dashcam && options.dashcamPreview && !link.controller
    // More would not fit across the screen.
    val scale = minOf(display.panelPercent / 100f, LocalConfiguration.current.screenWidthDp / PORTRAIT_WIDTH)
    val notes: @Composable () -> Unit = {
        state.legalWarning?.let { Note(it) }
        message?.let { Note(it) }
        update.ready?.let { ready ->
            if (state.mode != Mode.DRIVING) BigButton(tr("Nainstalovat verzi $ready", "Install version $ready"), SignBlue, Modifier.fillMaxWidth(), !update.busy, onClick = phone.installUpdate)
        }
        if (state.gpsOff) BigButton(tr("Zapnout polohu", "Turn location on"), SignBlue, Modifier.fillMaxWidth(), true, onClick = actions.switchLocationOn)
        if (options.watching && !options.backgroundLocation) {
            Note(tr("Aby hlídání přežilo restart telefonu i aktualizaci aplikace, povolte polohu „Vždy“.", "Allow location “All the time” so that watching survives a restart and an update of the app."))
            TextButton(onClick = actions.openAppSettings) { Text(tr("Otevřít nastavení aplikace", "Open app settings"), color = SignWhite) }
        }
    }

    if (LocalConfiguration.current.orientation == Configuration.ORIENTATION_LANDSCAPE) {
        val panelSide = if (display.panelRight) WindowInsetsSides.End else WindowInsetsSides.Start
        val mapSide = if (display.panelRight) WindowInsetsSides.Start else WindowInsetsSides.End
        var percent by remember(display.panelPercent) { mutableFloatStateOf(display.panelPercent.toFloat()) }
        val height = LocalConfiguration.current.screenHeightDp
        val panel: @Composable () -> Unit = {
            Column(
                Modifier.fillMaxHeight().windowInsetsPadding(WindowInsets.safeDrawing.only(panelSide + WindowInsetsSides.Vertical))
                    .padding(8.dp).width(PANEL_WIDTH * (percent / 100)),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                // A wide panel on a low screen would not fit if everything grew with it.
                Scaled(minOf(percent / 100, height / PANEL_HEIGHT)) {
                    Column(Modifier.weight(1f).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        SignBoard(options, state, link, display.details, compact = true)
                        notes()
                    }
                    Speed(options, state, openSettings, compact = true)
                    DriveButtons(options, state, link, actions, display.reportButtons, compact = true)
                }
            }
        }
        val map: @Composable RowScope.() -> Unit = {
            Box(Modifier.weight(1f).fillMaxHeight()) {
                var cards by remember { mutableStateOf(0) }
                MapOrRoad(fix, state, ahead, display, pinch, Modifier.fillMaxSize(), above = 24.dp, below = 0.dp)
                DashcamWindow(state, showCamera, display, phone, Modifier.windowInsetsPadding(WindowInsets.safeDrawing.only(mapSide + WindowInsetsSides.Vertical)).padding(top = with(LocalDensity.current) { cards.toDp() }))
                Column(
                    Modifier.align(Alignment.TopEnd).windowInsetsPadding(WindowInsets.safeDrawing.only(mapSide + WindowInsetsSides.Vertical)).padding(10.dp),
                    Arrangement.spacedBy(10.dp), Alignment.End) {
                    Banners(state.banners, Modifier.align(Alignment.CenterHorizontally).onSizeChanged { cards = it.height })
                    AbsentButton(state, actions)
                }
                PanelEdge(
                    Modifier.align(if (display.panelRight) Alignment.CenterEnd else Alignment.CenterStart),
                    onDrag = { moved ->
                        val change = moved / PANEL_WIDTH.value * 100
                        percent = (percent + if (display.panelRight) -change else change).coerceIn(Display.PANEL_PERCENT.first.toFloat(), Display.PANEL_PERCENT.last.toFloat())
                    },
                    onEnd = { phone.setDisplay(display.copy(panelPercent = percent.roundToInt())) },
                )
            }
        }
        Row(Modifier.fillMaxSize()) {
            if (!display.panelRight) panel()
            map()
            if (display.panelRight) panel()
        }
    } else {
        var panel by remember { mutableStateOf(0) }
        var cards by remember { mutableStateOf(0) }
        Box(Modifier.fillMaxSize()) {
            val below = with(LocalDensity.current) { panel.toDp() }
            MapOrRoad(fix, state, ahead, display, pinch, Modifier.fillMaxSize(), above = SIGN_HEIGHT * scale, below = below)
            DashcamWindow(state, showCamera, display, phone, safe.padding(top = SIGN_HEIGHT * scale - 24.dp + with(LocalDensity.current) { cards.toDp() }, bottom = below))
            Column(safe.padding(12.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Scaled(scale) { SignBoard(options, state, link, display.details) }
                Banners(state.banners, Modifier.onSizeChanged { cards = it.height })
                AbsentButton(state, actions)
                notes()
            }
            Column(
                Modifier.align(Alignment.BottomCenter).fillMaxWidth().onSizeChanged { panel = it.height }
                    .background(Asphalt, RoundedCornerShape(topStart = 26.dp, topEnd = 26.dp))
                    .windowInsetsPadding(WindowInsets.safeDrawing.bottomOnly()).padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                Scaled(scale) {
                    Speed(options, state, openSettings)
                    DriveButtons(options, state, link, actions, display.reportButtons)
                }
            }
        }
    }
}

/** Of the panel beside the map in landscape. */
private val PANEL_WIDTH = 216.dp

/** What its contents need in dp, with the bars of the system. */
private const val PANEL_HEIGHT = 350f

/** The same across a screen held upright. */
private const val PORTRAIT_WIDTH = 340f

/** Everything inside is drawn [scale] times as large. */
@Composable
private fun Scaled(scale: Float, content: @Composable () -> Unit) {
    val density = LocalDensity.current
    CompositionLocalProvider(LocalDensity provides Density(density.density * scale, density.fontScale), content = content)
}

/** Dragged to make the panel wider; [onDrag] gets dp. */
@Composable
private fun PanelEdge(modifier: Modifier, onDrag: (Float) -> Unit, onEnd: () -> Unit) {
    val drag by rememberUpdatedState(onDrag)
    val end by rememberUpdatedState(onEnd)
    Box(
        modifier.width(28.dp).fillMaxHeight(0.5f)
            .pointerInput(Unit) { detectHorizontalDragGestures(onDragEnd = { end() }) { change, moved -> change.consume(); drag(moved.toDp().value) } }
            .semantics { contentDescription = tr("Tažením změníte šířku panelu", "Drag to change the width of the panel") },
        contentAlignment = Alignment.Center,
    ) { Box(Modifier.width(5.dp).height(52.dp).background(Muted.copy(alpha = 0.6f), CircleShape)) }
}

/** Below the sign, which has a fixed place above the map. */
@Composable
private fun ColumnScope.AbsentButton(state: WatchState, actions: Actions) {
    val camera = state.nearby ?: return
    BigButton(tr("Není tu: ${camera.kind.label()}", "Not there: ${camera.kind.label()}"), Verge, Modifier.align(Alignment.End)) { actions.hide(camera.id) }
}

/** One finger moves it, two fingers or its corner resize it. */
@Composable
private fun DashcamWindow(state: WatchState, show: Boolean, display: Display, phone: PhoneActions, modifier: Modifier) {
    if (!show || !state.dashcamRecording) return
    val context = LocalContext.current
    val previewView = remember {
        PreviewView(context).apply {
            scaleType = PreviewView.ScaleType.FILL_CENTER
            implementationMode = PreviewView.ImplementationMode.COMPATIBLE
        }
    }
    var wanted by remember(display.cameraWidth) { mutableFloatStateOf(display.cameraWidth.toFloat()) }
    var x by remember(display.cameraX) { mutableFloatStateOf(display.cameraX / 1_000f) }
    var y by remember(display.cameraY) { mutableFloatStateOf(display.cameraY / 1_000f) }
    val latest by rememberUpdatedState(display)
    LaunchedEffect(wanted, x, y) {
        delay(500)
        val moved = latest.copy(cameraWidth = wanted.roundToInt(), cameraX = (x * 1_000).roundToInt(), cameraY = (y * 1_000).roundToInt())
        if (moved != latest) phone.setDisplay(moved)
    }
    BoxWithConstraints(modifier.fillMaxSize().padding(10.dp)) {
        val space = maxWidth to maxHeight
        val largest = minOf(maxWidth.value, maxHeight.value * 16 / 9)
        fun fitting() = wanted.coerceAtMost(largest)
        fun resize(width: Float) {
            wanted = width.coerceIn(Display.CAMERA_WIDTH.first.toFloat(), maxOf(largest, Display.CAMERA_WIDTH.first.toFloat()).coerceAtMost(Display.CAMERA_WIDTH.last.toFloat()))
        }
        fun move(dx: Float, dy: Float) {
            val freeX = maxWidth.value - fitting()
            val freeY = maxHeight.value - fitting() * 9 / 16
            if (freeX > 1) x = (x + dx / freeX).coerceIn(0f, 1f)
            if (freeY > 1) y = (y + dy / freeY).coerceIn(0f, 1f)
        }
        val width = fitting()
        Box(
            Modifier.offset(((maxWidth.value - width) * x).dp, ((maxHeight.value - width * 9 / 16) * y).dp)
                .size(width.dp, (width * 9 / 16).dp).alpha(display.cameraOpacity / 100f).clip(RoundedCornerShape(14.dp))
                .background(Verge).border(2.dp, SignWhite.copy(alpha = 0.6f), RoundedCornerShape(14.dp)),
        ) {
            if (state.dashcamPreviewUnsupported) {
                Text(
                    tr("Živý obraz tento telefon neukáže, nahrává se dál", "This phone cannot show the live picture, recording goes on"),
                    Modifier.align(Alignment.Center).padding(8.dp), Muted, 12.sp, lineHeight = 15.sp,
                )
            } else {
                AndroidView(factory = { previewView }, modifier = Modifier.fillMaxSize())
                DisposableEffect(previewView) {
                    val provider = previewView.surfaceProvider
                    DashcamPreview.attach(provider)
                    onDispose { DashcamPreview.detach(provider) }
                }
                Row(
                    Modifier.align(Alignment.TopStart).padding(6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                ) {
                    Box(Modifier.size(9.dp).clip(CircleShape).background(SignRed))
                    Text("REC ${state.dashcamBufferSeconds} s", color = SignWhite, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                }
            }
            Box(
                Modifier.fillMaxSize().pointerInput(space) {
                    detectTransformGestures { _, pan, zoom, _ ->
                        if (zoom != 1f) resize(fitting() * zoom)
                        move(pan.x.toDp().value, pan.y.toDp().value)
                    }
                }.semantics { contentDescription = tr("Okno dashcamu, prstem ho přesunete, dvěma zvětšíte", "Dashcam window, move it with a finger, resize it with two") },
            )
            // In the corner that has room to grow.
            val left = x > 0.5f
            Box(
                Modifier.align(if (left) Alignment.BottomStart else Alignment.BottomEnd).size(36.dp).pointerInput(space, left) {
                    detectDragGestures { change, moved ->
                        change.consume()
                        resize(fitting() + moved.x.toDp().value * if (left) -1 else 1)
                    }
                },
                contentAlignment = if (left) Alignment.BottomStart else Alignment.BottomEnd,
            ) { Box(Modifier.padding(6.dp).size(12.dp).background(SignWhite.copy(alpha = 0.75f), CircleShape)) }
        }
    }
}

@Composable
private fun MapOrRoad(
    fix: Fix?, state: WatchState, ahead: Set<String>, display: Display, pinch: MutableFloatState, modifier: Modifier, above: Dp, below: Dp,
) {
    if (fix != null) RoadMap(fix, state.around, ahead, display, pinch, above, below, modifier) else Box(modifier.background(Verge))
}

private fun isSpeeding(state: WatchState, limit: Int?): Boolean {
    val speed = state.fix?.speedKph ?: return false
    return limit != null && speed.roundToInt() > limit + AlertEngine.TOLERANCE_KPH
}

private fun currentLimit(options: Options, state: WatchState): Int? {
    val fix = state.fix.takeIf { state.mode == Mode.DRIVING } ?: return null
    return state.sectionLimitKph ?: state.ahead.nearLimitKph(fix.speedMps, options.warnMeters) ?: state.roadLimitKph
}

/** The answer to "what is ahead of me", drawn as a blue information sign that turns red when speeding. */
@Composable
private fun SignBoard(options: Options, state: WatchState, link: LinkView, details: Boolean, compact: Boolean = false) {
    val next = state.ahead.mostImportant(state.fix?.speedMps ?: 0.0)
    val section = state.inSection
    val (big, small) = when {
        link.controller && !link.connected ->
            tr("Nespojeno", "Not connected") to tr("Dash telefon není v dosahu, na jeho hlídání to nemá vliv", "The dash phone is out of range, its watching is not affected")
        state.mode == Mode.OFF -> tr("Vypnuto", "Off") to tr("Radary se nehlídají", "Cameras are not watched")
        state.gpsOff -> tr("Bez polohy", "No location") to tr("Poloha je v telefonu vypnutá, radary nehlídám", "Location is off in the phone, not watching cameras")
        state.mode == Mode.PARKED -> tr("Stojíte", "Parked") to tr("Probudím se, až se rozjedete", "I wake up when you drive off")
        state.fix == null -> tr("Hledám GPS", "Searching for GPS") to tr("Pod širým nebem to trvá do minuty", "Takes up to a minute under the open sky")
        next != null -> Units.distance(next.distance) to next.camera.kind.label()
        section -> CameraKind.SECTION.label() to tr("Radar měří celou cestu do konce úseku", "Speed is measured all the way to its end")
        state.noData -> tr("Bez dat", "No data") to tr("Pro tuhle oblast nemám radary, stáhnou se s internetem", "No cameras stored for this area, they download once online")
        else -> tr("Volno", "All clear") to Units.distance(2_000.0).replace("2000 m", "2 km").let {
            if (AlertType.someCamerasOff(options::level)) tr("Do $it nic z toho, co máte zapnuté", "Nothing you have switched on within $it")
            else tr("Do $it žádný známý radar", "No known camera within $it")
        }
    }
    val warning = state.mode == Mode.DRIVING && state.fix != null && (section || next != null)
    val color by animateColorAsState(
        when {
            warning && isSpeeding(state, currentLimit(options, state)) -> SignRed
            warning -> SignBlue
            else -> Verge
        },
        label = "sign",
    )
    Column(
        Modifier.fillMaxWidth().background(color, RoundedCornerShape(20.dp)).padding(5.dp)
            .border(2.dp, if (warning) SignWhite else Muted.copy(alpha = 0.3f), RoundedCornerShape(16.dp))
            .padding(horizontal = if (compact) 12.dp else 18.dp, vertical = if (compact) 6.dp else 12.dp),
    ) {
        val size = if (next != null && warning) 44 else 28
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(big, Modifier.weight(1f), SignWhite, (if (compact) size * 3 / 4 else size).sp, lineHeight = (if (compact) 36 else 48).sp, fontWeight = FontWeight.Bold)
            if (next != null && warning) KindIcon(next.camera.kind, if (compact) 38.dp else 50.dp)
        }
        Text(small, color = SignWhite, fontSize = (if (compact) 15 else 18).sp, lineHeight = (if (compact) 19 else 23).sp)
        if (next != null && warning) {
            val detail = next.detail()
            if (details && detail.isNotEmpty()) Text(detail, color = SignWhite.copy(alpha = 0.85f), fontSize = (if (compact) 14 else 16).sp, lineHeight = (if (compact) 18 else 21).sp)
            Spacer(Modifier.height(if (compact) 4.dp else 10.dp))
            LinearProgressIndicator(
                progress = { (1 - next.distance / AlertEngine.AHEAD_METERS).toFloat().coerceIn(0f, 1f) },
                modifier = Modifier.fillMaxWidth().height(if (compact) 6.dp else 8.dp).clip(CircleShape),
                color = SignWhite, trackColor = SignWhite.copy(alpha = 0.25f), gapSize = 0.dp, drawStopIndicator = {},
            )
        }
    }
}

@Composable
private fun Speed(options: Options, state: WatchState, openSettings: () -> Unit, compact: Boolean = false) {
    val limit = currentLimit(options, state)
    val speedKph = state.fix?.speedKph ?: 0.0
    val speed = Units.speed(speedKph)
    // Without GPS the car may still be moving, so a zero would be a lie.
    val unknown = state.mode == Mode.DRIVING && state.fix == null
    val color by animateColorAsState(if (limit != null && speedKph.roundToInt() > limit + AlertEngine.TOLERANCE_KPH) AlarmText else SignWhite, label = "speed")
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Row(
            Modifier.weight(1f).semantics(mergeDescendants = true) { contentDescription = if (unknown) tr("Rychlost neznám", "Speed unknown") else tr("Rychlost $speed ${Units.speed}", "Speed $speed ${Units.speed}") },
            verticalAlignment = Alignment.Bottom,
        ) {
            Text(if (unknown) "–" else "$speed", color = color, fontSize = (if (compact) { if (speed > 99) 42 else 50 } else if (speed > 99) 58 else 68).sp, lineHeight = (if (compact) 52 else 68).sp, fontWeight = FontWeight.Bold)
            Text(" ${Units.speed}", Modifier.padding(bottom = if (compact) 8.dp else 10.dp), Muted, (if (compact) 13 else 17).sp, maxLines = 1, softWrap = false)
        }
        if (limit != null) {
            LimitSign(Units.speed(limit), if (compact) 50.dp else 72.dp)
            Spacer(Modifier.width(if (compact) 8.dp else 12.dp))
        }
        FilledIconButton(openSettings, Modifier.size(if (compact) 48.dp else 56.dp), colors = IconButtonDefaults.filledIconButtonColors(Verge, SignWhite)) {
            Icon(Icons.Filled.Settings, tr("Nastavení", "Settings"), Modifier.size(28.dp))
        }
    }
}

@Composable
private fun DriveButtons(options: Options, state: WatchState, link: LinkView, actions: Actions, reports: Boolean, compact: Boolean = false) {
    val size = if (compact) Modifier.height(48.dp) else Modifier
    val gap = Arrangement.spacedBy(if (compact) 8.dp else 10.dp)
    var choosing by remember { mutableStateOf(false) }
    if (choosing) LaunchedEffect(Unit) {
        delay(8_000)
        choosing = false
    }
    val reachable = link.reachable
    if (!options.watching) {
        BigButton(tr("Zapnout hlídání", "Start watching"), SignBlue, size.fillMaxWidth(), reachable, onClick = actions.toggleWatching)
        return
    }
    var traffic by remember { mutableStateOf(false) }
    if (traffic) {
        LaunchedEffect(Unit) {
            delay(8_000)
            traffic = false
        }
        for (row in (CameraKind.TRAFFIC + null).chunked(3)) Row(horizontalArrangement = gap) {
            for (kind in row) TrafficButton(kind, Modifier.weight(1f).height(if (compact) 48.dp else 64.dp)) {
                traffic = false
                kind?.let(actions.reportTraffic)
            }
        }
        return
    }
    // An older dash phone would ignore the patrol without a word.
    if (state.hiddenCount != null && reports) Row(horizontalArrangement = gap) {
        BigButton(if (compact) tr("Hlídka", "Patrol") else tr("Hlídka tady", "Patrol here"), SignBlue, size.weight(1f), state.fix != null, CameraKind.PATROL, actions.reportPatrol)
        BigButton(if (compact) tr("Radar", "Camera") else tr("Radar tady", "Camera here"), SignRed, size.weight(1f), state.fix != null, CameraKind.SPOT, actions.report)
    }
    Row(horizontalArrangement = gap) {
        if (state.hiddenCount == null && reports) BigButton(if (compact) tr("Radar", "Camera") else tr("Radar tady", "Camera here"), SignRed, size.weight(1f), state.fix != null, CameraKind.SPOT, actions.report)
        if (options.dashcam) {
            val canSave = (state.dashcamRecording || state.dashcamBufferSeconds > 0) && !state.dashcamSaving
            // Longer choices than what the buffer holds would only promise something that is not there.
            val minutes = DashcamBufferPolicy.ALLOWED_BUFFER_MINUTES.filter { it <= options.dashcamMinutes }
            if (choosing && canSave) for (choice in minutes) BigButton("$choice min", SignBlue, size.weight(1f)) {
                choosing = false
                actions.saveDashcamClip(choice)
            } else BigButton(if (state.dashcamSaving) tr("Ukládám…", "Saving…") else tr("Uložit video", "Save video"), SignBlue, size.weight(1f), canSave) {
                if (minutes.size > 1 && link.savesMinutes) choosing = true else actions.saveDashcamClip(null)
            }
        } else {
            BigButton(tr("Vypnout", "Turn off"), Verge, size.weight(1f), reachable, onClick = actions.toggleWatching)
        }
        if (reports && link.reportsTraffic) FilledIconButton(
            { traffic = true }, Modifier.size(if (compact) 48.dp else 60.dp), state.fix != null, RoundedCornerShape(16.dp),
            IconButtonDefaults.filledIconButtonColors(Verge, SignWhite),
        ) { KindIcon(CameraKind.HAZARD, 32.dp, Modifier.semantics { contentDescription = tr("Nahlásit dopravu", "Report traffic") }) }
    }
}

/** What to report, or the way back for null. */
@Composable
private fun TrafficButton(kind: CameraKind?, modifier: Modifier, onClick: () -> Unit) {
    Column(
        modifier.background(Verge, RoundedCornerShape(14.dp)).clickable(role = Role.Button, onClick = onClick).padding(4.dp),
        Arrangement.Center, Alignment.CenterHorizontally,
    ) {
        if (kind != null) KindIcon(kind, 24.dp)
        val label = when (kind) {
            CameraKind.HAZARD -> tr("Překážka", "Hazard")
            CameraKind.JAM -> tr("Kolona", "Jam")
            CameraKind.WORKS -> tr("Práce", "Works")
            CameraKind.CLOSED -> tr("Uzavírka", "Closed")
            null -> tr("Zpět", "Back")
            else -> kind.label()
        }
        Text(label, color = SignWhite, fontSize = if (kind == null) 15.sp else 12.sp, lineHeight = 14.sp, maxLines = 1)
    }
}
