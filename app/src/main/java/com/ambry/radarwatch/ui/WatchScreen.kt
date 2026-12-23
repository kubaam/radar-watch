package com.ambry.radarwatch.ui

import android.content.res.Configuration
import androidx.activity.compose.BackHandler
import androidx.camera.view.PreviewView
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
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
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.ambry.radarwatch.core.AlertEngine
import com.ambry.radarwatch.core.Display
import com.ambry.radarwatch.core.DashcamBufferPolicy
import com.ambry.radarwatch.core.Fix
import com.ambry.radarwatch.core.Options
import com.ambry.radarwatch.core.ScreenMode
import com.ambry.radarwatch.core.SoundMode
import com.ambry.radarwatch.core.isNewer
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
) {
    /** Up to 1.4.1 the dash phone could save only the whole buffer. */
    val savesMinutes: Boolean get() = !controller || isNewer(version ?: "0", "1.4.1")
}

class Actions(
    val toggleWatching: () -> Unit,
    val report: () -> Unit,
    val reportPatrol: () -> Unit,
    /** Takes the id of the camera that is not there. */
    val hide: (String) -> Unit,
    val restoreHidden: () -> Unit,
    /** Code of the group, empty to leave it. */
    val setGroup: (String) -> Unit,
    val update: () -> Unit,
    val setSound: (SoundMode) -> Unit,
    val setVolume: (Int) -> Unit,
    val setQuietAtLimit: (Boolean) -> Unit,
    val setWarnSignals: (Boolean) -> Unit,
    val setWarnZones: (Boolean) -> Unit,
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

    // Without sound the picture is all the driver has, so the screen must not go dark.
    val view = LocalView.current
    SideEffect { view.keepScreenOn = state.mode == Mode.DRIVING }

    MaterialTheme(colorScheme = darkColorScheme(background = Asphalt, surface = Asphalt, primary = SignBlue)) {
        Box(Modifier.fillMaxSize().background(Asphalt)) {
            if (settingsOpen) {
                BackHandler { settingsOpen = false }
                SettingsScreen(options, display, state, message, rootBusy, sources, link, version, update, events, actions, phone) { settingsOpen = false }
            } else {
                DriveScreen(options, display, state, message, link, update, actions, phone) { settingsOpen = true }
            }
        }
    }
}

@Composable
private fun DriveScreen(
    options: Options, display: Display, state: WatchState, message: String?, link: LinkView, update: UpdateState,
    actions: Actions, phone: PhoneActions, openSettings: () -> Unit,
) {
    // The map stays where the car was parked instead of disappearing.
    var lastFix by remember { mutableStateOf<Fix?>(null) }
    SideEffect { state.fix?.let { lastFix = it } }
    val fix = state.fix ?: lastFix?.copy(speedMps = 0.0)
    val ahead = state.ahead.map { it.camera.id }.toSet()
    val safe = Modifier.windowInsetsPadding(WindowInsets.safeDrawing)
    val notes: @Composable () -> Unit = {
        if (link.controller && !link.connected) Note(tr("Dash telefon není v dosahu.", "The dash phone is out of range."))
        state.legalWarning?.let { Note(it) }
        message?.let { Note(it) }
        update.ready?.let { ready ->
            if (state.mode != Mode.DRIVING) BigButton(tr("Nainstalovat verzi $ready", "Install version $ready"), SignBlue, Modifier.fillMaxWidth(), !update.busy, phone.installUpdate)
        }
        if (state.gpsOff) BigButton(tr("Zapnout polohu", "Turn location on"), SignBlue, Modifier.fillMaxWidth(), true, actions.switchLocationOn)
        if (options.watching && !options.backgroundLocation) {
            Note(tr("Aby hlídání přežilo restart telefonu, povolte polohu „Vždy“.", "Allow location “All the time” so that watching survives a restart."))
            TextButton(onClick = actions.openAppSettings) { Text(tr("Otevřít nastavení aplikace", "Open app settings"), color = SignWhite) }
        }
    }

    if (LocalConfiguration.current.orientation == Configuration.ORIENTATION_LANDSCAPE) {
        Row(Modifier.fillMaxSize()) {
            Column(safe.weight(0.42f).fillMaxHeight().padding(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Column(Modifier.weight(1f).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    SignBoard(state)
                    notes()
                }
                Speed(state, openSettings)
                DriveButtons(options, state, link, actions, Modifier.height(48.dp))
            }
            Box(Modifier.weight(0.58f).fillMaxHeight()) {
                MapOrRoad(fix, state, ahead, display, Modifier.fillMaxSize(), above = 24.dp, below = 0.dp)
                Column(safe.align(Alignment.TopEnd).padding(12.dp), Arrangement.spacedBy(10.dp), Alignment.End) {
                    AbsentButton(state, actions)
                    DashcamWindow(state, options.dashcam && options.dashcamPreview && !link.controller)
                }
            }
        }
    } else {
        var panel by remember { mutableStateOf(0) }
        Box(Modifier.fillMaxSize()) {
            val below = with(LocalDensity.current) { panel.toDp() }
            MapOrRoad(fix, state, ahead, display, Modifier.fillMaxSize(), above = SIGN_HEIGHT, below = below)
            Column(safe.padding(12.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                SignBoard(state)
                AbsentButton(state, actions)
                notes()
                DashcamWindow(state, options.dashcam && options.dashcamPreview && !link.controller)
            }
            Column(
                Modifier.align(Alignment.BottomCenter).fillMaxWidth().onSizeChanged { panel = it.height }
                    .background(Asphalt, RoundedCornerShape(topStart = 26.dp, topEnd = 26.dp))
                    .windowInsetsPadding(WindowInsets.safeDrawing.bottomOnly()).padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                Speed(state, openSettings)
                DriveButtons(options, state, link, actions, Modifier)
            }
        }
    }
}

/** Below the sign, which has a fixed place above the map. */
@Composable
private fun ColumnScope.AbsentButton(state: WatchState, actions: Actions) {
    val camera = state.nearby ?: return
    BigButton(tr("Není tu: ${camera.kind.label()}", "Not there: ${camera.kind.label()}"), Verge, Modifier.align(Alignment.End)) { actions.hide(camera.id) }
}

@Composable
private fun DashcamWindow(state: WatchState, show: Boolean) {
    if (!show || !state.dashcamRecording) return
    val context = LocalContext.current
    val previewView = remember {
        PreviewView(context).apply {
            scaleType = PreviewView.ScaleType.FILL_CENTER
            implementationMode = PreviewView.ImplementationMode.COMPATIBLE
        }
    }
    Box(
        Modifier.width(232.dp).height(130.dp).clip(RoundedCornerShape(14.dp))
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
    }
}

@Composable
private fun MapOrRoad(
    fix: Fix?, state: WatchState, ahead: Set<String>, display: Display, modifier: Modifier, above: Dp, below: Dp,
) {
    if (fix != null) RoadMap(fix, state.around, ahead, display, above, below, modifier) else Box(modifier.background(Verge))
}

/** What counts now: in a section the average, otherwise the speed. */
private fun isSpeeding(state: WatchState, limit: Int?): Boolean {
    val measured = state.sectionAverageKph ?: state.fix?.speedKph ?: return false
    return limit != null && measured.roundToInt() > limit + AlertEngine.TOLERANCE_KPH
}

private fun currentLimit(state: WatchState): Int? =
    if (state.mode != Mode.DRIVING) null else state.sectionLimitKph ?: state.ahead.firstOrNull()?.camera?.limitKph ?: state.roadLimitKph

/** The answer to "what is ahead of me", drawn as a blue information sign that turns red when speeding. */
@Composable
private fun SignBoard(state: WatchState) {
    val next = state.ahead.firstOrNull()
    val average = state.sectionAverageKph?.roundToInt()
    val (big, small) = when {
        state.mode == Mode.OFF -> tr("Vypnuto", "Off") to tr("Radary se nehlídají", "Cameras are not watched")
        state.gpsOff -> tr("Bez polohy", "No location") to tr("Poloha je v telefonu vypnutá, radary nehlídám", "Location is off in the phone, not watching cameras")
        state.mode == Mode.PARKED -> tr("Stojíte", "Parked") to tr("Probudím se, až se rozjedete", "I wake up when you drive off")
        state.fix == null -> tr("Hledám GPS", "Searching for GPS") to tr("Pod širým nebem to trvá do minuty", "Takes up to a minute under the open sky")
        average != null -> "Ø $average km/h" to
            (state.sectionAdviceKph?.let { tr("Do konce úseku jeďte nejvýš $it", "Drive at most $it until the end") } ?: tr("Úsekové měření", "Average-speed section"))
        next != null -> "${(next.distance / 10).roundToInt() * 10} m" to next.camera.kind.label()
        else -> tr("Volno", "All clear") to tr("Do 2 km žádný známý radar", "No known camera within 2 km")
    }
    val warning = state.mode == Mode.DRIVING && state.fix != null && (average != null || next != null)
    val color by animateColorAsState(
        when {
            warning && isSpeeding(state, currentLimit(state)) -> SignRed
            warning -> SignBlue
            else -> Verge
        },
        label = "sign",
    )
    Column(
        Modifier.fillMaxWidth().background(color, RoundedCornerShape(20.dp)).padding(5.dp)
            .border(2.dp, if (warning) SignWhite else Muted.copy(alpha = 0.3f), RoundedCornerShape(16.dp)).padding(horizontal = 18.dp, vertical = 12.dp),
    ) {
        Text(big, color = SignWhite, fontSize = if (warning) 44.sp else 28.sp, lineHeight = 48.sp, fontWeight = FontWeight.Bold)
        Text(small, color = SignWhite, fontSize = 18.sp, lineHeight = 23.sp)
        if (average == null && next != null && warning) {
            Spacer(Modifier.height(10.dp))
            LinearProgressIndicator(
                progress = { (1 - next.distance / AlertEngine.AHEAD_METERS).toFloat().coerceIn(0f, 1f) },
                modifier = Modifier.fillMaxWidth().height(8.dp).clip(CircleShape),
                color = SignWhite, trackColor = SignWhite.copy(alpha = 0.25f), gapSize = 0.dp, drawStopIndicator = {},
            )
        }
    }
}

@Composable
private fun Speed(state: WatchState, openSettings: () -> Unit) {
    val limit = currentLimit(state)
    val speed = state.fix?.speedKph?.roundToInt() ?: 0
    val color by animateColorAsState(if (limit != null && speed > limit + AlertEngine.TOLERANCE_KPH) AlarmText else SignWhite, label = "speed")
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Row(
            Modifier.weight(1f).semantics(mergeDescendants = true) { contentDescription = tr("Rychlost $speed kilometrů v hodině", "Speed $speed kilometres per hour") },
            verticalAlignment = Alignment.Bottom,
        ) {
            Text("$speed", color = color, fontSize = 68.sp, lineHeight = 68.sp, fontWeight = FontWeight.Bold)
            Text(" km/h", Modifier.padding(bottom = 10.dp), Muted, 17.sp)
        }
        if (limit != null) {
            LimitSign(limit, 72.dp)
            Spacer(Modifier.width(12.dp))
        }
        FilledIconButton(openSettings, Modifier.size(56.dp), colors = IconButtonDefaults.filledIconButtonColors(Verge, SignWhite)) {
            Icon(Icons.Filled.Settings, tr("Nastavení", "Settings"), Modifier.size(28.dp))
        }
    }
}

@Composable
private fun DriveButtons(options: Options, state: WatchState, link: LinkView, actions: Actions, size: Modifier) {
    var choosing by remember { mutableStateOf(false) }
    if (choosing) LaunchedEffect(Unit) {
        delay(8_000)
        choosing = false
    }
    if (!options.watching) {
        BigButton(tr("Zapnout hlídání", "Start watching"), SignBlue, size.fillMaxWidth(), true, actions.toggleWatching)
        return
    }
    // An older dash phone would ignore the patrol without a word.
    if (state.hiddenCount != null) Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        BigButton(tr("Hlídka tady", "Patrol here"), SignBlue, size.weight(1f), state.fix != null, actions.reportPatrol)
        BigButton(tr("Radar tady", "Camera here"), SignRed, size.weight(1f), state.fix != null, actions.report)
    }
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        if (state.hiddenCount == null) BigButton(tr("Radar tady", "Camera here"), SignRed, size.weight(1f), state.fix != null, actions.report)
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
            BigButton(tr("Vypnout", "Turn off"), Verge, size.weight(1f), true, actions.toggleWatching)
        }
    }
}
