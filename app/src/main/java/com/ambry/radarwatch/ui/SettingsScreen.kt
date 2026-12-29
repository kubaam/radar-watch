package com.ambry.radarwatch.ui

import android.content.res.Configuration
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.produceState
import kotlinx.coroutines.delay
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.ambry.radarwatch.core.AlertEngine
import com.ambry.radarwatch.core.DashcamBufferPolicy
import com.ambry.radarwatch.core.Display
import com.ambry.radarwatch.core.GroupCode
import com.ambry.radarwatch.core.Language
import com.ambry.radarwatch.core.LinkCode
import com.ambry.radarwatch.core.MapColors
import com.ambry.radarwatch.core.Options
import com.ambry.radarwatch.core.ScreenMode
import com.ambry.radarwatch.core.SoundMode
import com.ambry.radarwatch.core.SpeedingAlarm
import com.ambry.radarwatch.core.Turn
import com.ambry.radarwatch.core.Units
import com.ambry.radarwatch.core.tr
import com.ambry.radarwatch.service.HiddenWaze
import com.ambry.radarwatch.service.LogUploader
import com.ambry.radarwatch.service.UpdateState
import com.ambry.radarwatch.service.WatchState
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

internal fun WindowInsets.bottomOnly(): WindowInsets = only(WindowInsetsSides.Bottom + WindowInsetsSides.Horizontal)

@Composable
internal fun SettingsScreen(
    options: Options, display: Display, state: WatchState, message: String?, rootBusy: Boolean, sources: LiveSources?, link: LinkView,
    version: String, update: UpdateState, events: List<Pair<Long, String>>, actions: Actions, phone: PhoneActions, close: () -> Unit,
) {
    val first: @Composable () -> Unit = {
        WarningCard(options, actions)
        if (link.setsLevels) AlertsCard(options, actions)
        else if (link.connected) Note(tr("Dash telefon má starší verzi, úrovně varování půjdou nastavit po jeho aktualizaci.", "The dash phone has an older version, warning levels can be set after it updates."))
        LiveCard(options, display, state, sources, link, actions, phone)
        DisplayCard(options, display, actions, phone)
        LayoutCard(display, phone)
        DashcamCard(options, state, link, actions)
    }
    val second: @Composable () -> Unit = {
        SourcesCard(options, state, rootBusy, actions)
        DataCard(options, state, link, actions, phone)
        LinkCard(link, actions, phone)
        UpdateCard(link, version, update, phone)
        if (events.isNotEmpty()) EventCard(events)
        LogCard(link, phone)
        Text(
            tr("Data: © přispěvatelé OpenStreetMap (ODbL), MapAtlas (CC BY 4.0), město Most. Databáze nejsou úplné, řiďte se značkami.", "Data: © OpenStreetMap contributors (ODbL), MapAtlas (CC BY 4.0), city of Most. The databases are not complete, follow the road signs."),
            color = Muted, fontSize = 13.sp,
        )
    }
    Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing)) {
        Row(Modifier.fillMaxWidth().padding(4.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(close) { Icon(Icons.AutoMirrored.Filled.ArrowBack, tr("Zpět na mapu", "Back to the map"), tint = SignWhite) }
            Text(tr("Nastavení", "Settings"), Modifier.weight(1f).semantics { heading() }, SignWhite, 24.sp, fontWeight = FontWeight.Bold)
            if (options.watching) TextButton(actions.toggleWatching, enabled = link.reachable) { Text(tr("Vypnout hlídání", "Stop watching"), color = if (link.reachable) AlarmText else Muted) }
        }
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(start = 12.dp, end = 12.dp, bottom = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            message?.let { Note(it) }
            if (LocalConfiguration.current.orientation == Configuration.ORIENTATION_LANDSCAPE) {
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(12.dp)) { first() }
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(12.dp)) { second() }
                }
            } else {
                first()
                second()
            }
        }
    }
}

@Composable
private fun WarningCard(options: Options, actions: Actions) = Card(tr("Varování", "Warnings")) {
    Choice(
        tr("Zvuk", "Sound"),
        when (options.sound) {
            SoundMode.VOICE -> tr("Český hlas a pípnutí, funguje i bez internetu", "English voice and a beep, works without internet")
            SoundMode.BEEP -> tr("Každé varování má vlastní melodii, přehrajete si je níže", "Every warning has its own melody, play them below")
            SoundMode.SILENT -> tr("Varuje jen obrazovka a oznámení", "Only the screen and notifications warn")
        },
        listOf(SoundMode.VOICE to tr("Hlas", "Voice"), SoundMode.BEEP to tr("Jen pípání", "Beeps only"), SoundMode.SILENT to tr("Ticho", "Silent")),
        options.sound, actions.setSound,
    )
    if (options.sound != SoundMode.SILENT) {
        Choice(
            tr("Hlasitost", "Volume"), tr("Vůči hlasitosti médií v telefonu", "Relative to the media volume of the phone"),
            Options.VOLUMES.map { it to "$it %" }, options.volume, actions.setVolume,
        )
        Option(
            tr("Ticho při dodržení limitu", "Silent within the limit"), tr("Radar se známým limitem se ozve, jen když jedete rychleji. Na obrazovce je vždy.", "A camera with a known limit speaks up only when you drive faster. The screen always shows it."),
            options.quietAtLimit, true, actions.setQuietAtLimit,
        )
    }
    Choice(
        tr("Varovat před radarem", "Warn before a camera"),
        if (options.warnMeters == 0) tr("Podle rychlosti: v obci 350 m, na dálnici 900 m", "By speed: 350 m in town, 900 m on a motorway") else tr("Vždy ${options.warnMeters} m předem", "Always ${options.warnMeters} m ahead"),
        AlertEngine.WARN_METERS.map { it to if (it == 0) tr("Podle rychlosti", "By speed") else Units.distance(it.toDouble()) },
        options.warnMeters, actions.setWarnMeters,
    )
    Choice(
        tr("Hlásit překročení limitu", "Warn about speeding"),
        if (options.speedingMargin == 0) tr("Limit silnice ukazuje jen obrazovka, pokud ho mapa zná", "Only the screen shows the road limit, when the map knows it")
        else tr("Ozve se po 5 sekundách nad limitem o víc než ${Units.speed(options.speedingMargin)} ${Units.speed}", "Speaks up after 5 seconds more than ${Units.speed(options.speedingMargin)} ${Units.speed} over the limit"),
        SpeedingAlarm.MARGINS.map { it to if (it == 0) tr("Nikdy", "Never") else "+${Units.speed(it)} ${Units.speed}" },
        options.speedingMargin, actions.setSpeedingMargin,
    )
}

@Composable
private fun LiveCard(options: Options, display: Display, state: WatchState, sources: LiveSources?, link: LinkView, actions: Actions, phone: PhoneActions) =
    Card(tr("Živé hlídky", "Live patrols")) {
        if (sources != null) {
            val where = if (link.controller) tr("Navigace běží v tomto telefonu, varuje dash telefon.", "The navigation runs in this phone, the dash phone warns.") else tr("Navigace musí běžet v tomto telefonu.", "The navigation must run in this phone.")
            Option(tr("Z obrazovky Waze a dalších navigací", "From the screen of Waze and other navigation"), tr("Přečte varování, když je navigace vidět. $where", "Reads warnings while the navigation is visible. $where"), sources.screen, true, phone.setScreenReports)
            if (sources.screen && (HiddenWaze.possible(options.root) || HiddenWaze.possibleBeside())) Option(tr("Hlášení z Waze", "Reports from Waze"), if (HiddenWaze.possible(options.root)) tr("Při jízdě běží Waze na pozadí, není vidět", "Waze runs in the background while driving, unseen") else tr("Při rozjezdu otevře Waze v druhé půlce obrazovky", "Opens Waze in the other half of the screen when you set off"), display.wazeBeside) { phone.setDisplay(display.copy(wazeBeside = it)) }
            Option(tr("Z oznámení navigací", "From navigation notifications"), tr("Funguje i s navigací na pozadí, pokud oznámení o hlídce posílá.", "Works with the navigation in the background too, if it sends notifications about patrols."), sources.notifications, true, phone.setAppReports)
        }
        if (link.controller && state.hiddenCount == null) return@Card // The dash phone is not connected or too old for groups.
        Column(Modifier.padding(top = 10.dp)) {
            Labeled(
                tr("Skupina řidičů", "Driver group"),
                when {
                    options.group.isEmpty() -> tr("Tlačítko „Hlídka tady“ uvidí hned všichni, kdo mají stejný kód. Zprávy jsou šifrované, jdou přes server ntfy.sh.", "Everyone with the same code sees your “Patrol here” at once. Messages are encrypted and go through the server ntfy.sh.")
                    state.groupOnline -> tr("Připojeno, hlídky chodí okamžitě", "Connected, patrols arrive at once")
                    else -> tr("Připojí se za jízdy, potřebuje internet", "Connects while driving, needs internet")
                },
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (options.group.isEmpty()) {
                    TextButton({ GroupCode.create().text.let { actions.setGroup(it); phone.shareGroup(it) } }) { Text(tr("Založit", "Create"), color = SignWhite) }
                    TextButton(phone.pasteGroup) { Text(tr("Vložit zkopírovaný kód", "Paste a copied code"), color = SignWhite) }
                } else {
                    TextButton({ phone.shareGroup(options.group) }) { Text(tr("Poslat kód", "Send the code"), color = SignWhite) }
                    TextButton({ actions.setGroup("") }) { Text(tr("Odejít", "Leave"), color = AlarmText) }
                }
            }
        }
    }

@Composable
private fun LayoutCard(display: Display, phone: PhoneActions) = Card(tr("Velikosti a rozložení", "Sizes and layout")) {
    Percent(
        tr("Panel s rychlostí a tlačítky", "Panel with speed and buttons"), tr("Na šířku ho změníte i tažením jeho okraje u mapy", "In landscape you can also drag its edge next to the map"),
        display.panelPercent, Display.PANEL_PERCENT,
    ) { phone.setDisplay(display.copy(panelPercent = it)) }
    Percent(
        tr("Radary a hlídky na mapě", "Cameras and patrols on the map"), tr("Velikost ikon", "Size of the icons"),
        display.iconPercent, Display.ICON_PERCENT,
    ) { phone.setDisplay(display.copy(iconPercent = it)) }
    Percent(
        tr("Tloušťka silnic", "Width of roads"), tr("Silnější jsou vidět i zdálky", "Wider ones are easier to see from afar"),
        display.roadPercent, Display.ROAD_PERCENT,
    ) { phone.setDisplay(display.copy(roadPercent = it)) }
    Percent(
        tr("Dohled mapy", "Range of the map"), tr("Víc ukáže delší kus cesty, méně větší detail", "More shows a longer part of the way, less more detail"),
        display.rangePercent, Display.RANGE_PERCENT,
    ) { phone.setDisplay(display.copy(rangePercent = it)) }
    Percent(
        tr("Krytí okna dashcamu", "Opacity of the dashcam window"), tr("Méně nechá prosvítat mapu", "Less lets the map shine through"),
        display.cameraOpacity, Display.CAMERA_OPACITY,
    ) { phone.setDisplay(display.copy(cameraOpacity = it)) }
    Option(tr("Panel vpravo", "Panel on the right"), tr("Jen na šířku, blíž k řidiči u telefonu vpravo od volantu nebo naopak", "Only in landscape, whichever side is closer to the driver"), display.panelRight) { phone.setDisplay(display.copy(panelRight = it)) }
    Option(tr("Tlačítka Hlídka a Radar", "Patrol and Camera buttons"), tr("Bez nich zbude víc místa, hlásit jde dál z oznámení", "More room without them, reporting still works from the notification"), display.reportButtons) { phone.setDisplay(display.copy(reportButtons = it)) }
    Option(tr("Strana a směr radaru", "Side and direction of the camera"), tr("Řádek na ceduli, třeba vpravo, měří váš směr", "A line on the sign, such as right, measures your way"), display.details) { phone.setDisplay(display.copy(details = it)) }
    Option(tr("Radary mimo trasu", "Cameras off your way"), tr("Na mapě i ty, ke kterým nejedete", "Also those that you are not driving to"), display.otherCameras) { phone.setDisplay(display.copy(otherCameras = it)) }
    Option(tr("Malé ulice", "Small streets"), tr("Bez nich je mapa ve městě čitelnější", "Without them the map is clearer in towns"), display.smallRoads) { phone.setDisplay(display.copy(smallRoads = it)) }
    Option(tr("Celá obrazovka", "Full screen"), tr("Schová lišty telefonu, vrátíte je tažením od okraje", "Hides the bars of the phone, swipe from the edge to see them"), display.fullScreen) { phone.setDisplay(display.copy(fullScreen = it)) }
    Option(tr("Nezhasínat za jízdy", "Stay on while driving"), tr("Bez nabíječky zhasne, když auto stojí", "Without a charger it goes dark when the car stands"), display.keepOn) { phone.setDisplay(display.copy(keepOn = it)) }
    Option(tr("Názvy míst", "Names of places"), tr("Obce na mapě", "Towns on the map"), display.towns) { phone.setDisplay(display.copy(towns = it)) }
    Option(tr("Kruhy vzdálenosti", "Distance rings"), tr("Měřítko kolem auta", "The scale around the car"), display.rings) { phone.setDisplay(display.copy(rings = it)) }
    Labeled(
        tr("Okno dashcamu", "Dashcam window"),
        tr("Na mapě ho přesunete prstem, zvětšíte dvěma prsty nebo tažením za roh", "Move it on the map with a finger, resize it with two fingers or by its corner"), Modifier.padding(top = 10.dp),
    )
    TextButton({ phone.setDisplay(display.withDefaultLayout()) }) { Text(tr("Vrátit výchozí velikosti", "Reset the sizes"), color = SignWhite) }
}

@Composable
private fun DisplayCard(options: Options, display: Display, actions: Actions, phone: PhoneActions) = Card(tr("Obrazovka a mapa", "Screen and map")) {
    Choice(
        "Jazyk / Language", tr("Texty i hlas, jen v tomto telefonu", "Texts and voice, only in this phone"),
        listOf(Language.AUTO to tr("Podle telefonu", "Automatic"), Language.CZECH to "Čeština", Language.ENGLISH to "English"),
        display.language,
    ) { phone.setDisplay(display.copy(language = it)) }
    Choice(
        tr("Otočení", "Rotation"), tr("Platí jen pro tento telefon", "Only for this phone"),
        listOf(Turn.AUTO to tr("Podle telefonu", "Automatic"), Turn.PORTRAIT to tr("Na výšku", "Portrait"), Turn.LANDSCAPE to tr("Na šířku", "Landscape")),
        display.turn,
    ) { phone.setDisplay(display.copy(turn = it)) }
    Choice(
        tr("Barvy mapy", "Map colours"), tr("Tmavá v noci neoslňuje", "The dark one does not dazzle at night"),
        listOf(MapColors.DARK to tr("Tmavá", "Dark"), MapColors.LIGHT to tr("Světlá", "Light"), MapColors.SUN to tr("Podle slunce", "By the sun"), MapColors.SYSTEM to tr("Podle systému", "Like the system")),
        display.colors,
    ) { phone.setDisplay(display.copy(colors = it)) }
    Option(tr("Otáčet mapu po směru jízdy", "Turn the map with the car"), tr("Jinak je nahoře vždy sever", "Otherwise north is always up"), display.headingUp) { phone.setDisplay(display.copy(headingUp = it)) }
    Option(tr("Měřítko podle rychlosti", "Scale by speed"), tr("V obci 1 km, na dálnici 3 km. Upravíte dvěma prsty.", "1 km in town, 3 km on a motorway. Adjust it with two fingers."), display.autoZoom) {
        phone.setDisplay(display.copy(autoZoom = it))
    }
    Option(
        tr("Podrobný podklad", "Detailed background"), tr("Lesy, vodu a budovy stahuje z openstreetmap.org, server tak vidí, kudy jedete. V cizině se použije vždy.", "Downloads forests, water and buildings from openstreetmap.org, so the server sees where you drive. Always used outside Czechia."),
        display.tiles,
    ) { phone.setDisplay(display.copy(tiles = it)) }
    Choice(
        tr("Zapnout obrazovku", "Turn the screen on"),
        when (options.screen) {
            ScreenMode.MANUAL -> tr("Obrazovku zapínáte sami", "You turn the screen on yourself")
            ScreenMode.ALERT -> tr("Při varování se rozsvítí a ukáže mapu", "Lights up with a warning and shows the map")
            ScreenMode.DRIVE -> tr("Rozsvítí se po rozjezdu a svítí celou jízdu", "Lights up when you drive off and stays on for the ride")
        },
        listOf(ScreenMode.MANUAL to tr("Ručně", "Manually"), ScreenMode.ALERT to tr("Při varování", "With a warning"), ScreenMode.DRIVE to tr("Celou jízdu", "Whole ride")),
        options.screen, actions.setScreen,
    )
}

@Composable
private fun DashcamCard(options: Options, state: WatchState, link: LinkView, actions: Actions) = Card("Dashcam") {
    Option(
        tr("Nahrávat jízdu", "Record rides"),
        when {
            state.dashcamSaving -> tr("Ukládám video do Filmy/RadarWatch…", "Saving the video to Movies/RadarWatch…")
            state.dashcamRecording -> tr("Nahrává, v bufferu je ${state.dashcamBufferSeconds} s", "Recording, ${state.dashcamBufferSeconds} s in the buffer")
            state.dashcamStalled -> tr("Nenahrává, kamera neposílá obraz", "Not recording, the camera sends no picture")
            else -> tr("Za jízdy sama nahrává poslední minuty. Při nárazu nebo prudkém brzdění uloží poslední minutu.", "Keeps the last minutes of the ride and saves the last one after an impact or hard braking.")
        },
        options.dashcam, true, actions.setDashcam,
    )
    if (options.dashcam) {
        Choice(
            tr("Délka videa", "Video length"), tr("Kolik posledních minut zůstává v telefonu", "How many last minutes stay in the phone"),
            DashcamBufferPolicy.ALLOWED_BUFFER_MINUTES.map { it to "$it min" }, options.dashcamMinutes, actions.setDashcamMinutes,
        )
        Option(tr("Nahrávat zvuk", "Record sound"), tr("Mikrofon nahraje i hovor v autě", "The microphone records talking in the car too"), options.dashcamAudio, true, actions.setDashcamAudio)
        // The picture stays in the phone that records.
        if (!link.controller) Option(tr("Malé okno s obrazem", "Small live window"), tr("Za jízdy ukáže živý obraz kamery v rohu", "Shows the live camera picture in a corner while driving"), options.dashcamPreview, true, actions.setDashcamPreview)
    }
    if (state.dashcamSavedCount > 0) {
        Text(tr("Uložená videa od zapnutí: ${state.dashcamSavedCount} (Filmy/RadarWatch)", "Videos saved since the start: ${state.dashcamSavedCount} (Movies/RadarWatch)"), color = Muted, fontSize = 14.sp)
    }
}

@Composable
private fun SourcesCard(options: Options, state: WatchState, rootBusy: Boolean, actions: Actions) = Card(tr("Další zdroje varování", "More warning sources")) {
    Option(
        tr("Číst cedule kamerou", "Read signs with the camera"),
        if (state.signCameraOn) tr("Kamera právě sleduje silnici", "The camera is watching the road") else tr("Telefon v držáku, zadní kamera na silnici. Víc hřeje.", "Phone in a mount, rear camera facing the road. Runs warmer. Czech signs only."),
        options.signs, true, actions.setSigns,
    )
    Option(tr("Hledat vysílače techniky", "Look for equipment transmitters"), tr("Tělové kamery policie a radary přes Bluetooth a Wi‑Fi, na desítky metrů. Zachytí málokterý.", "Police body cameras and speed cameras over Bluetooth and Wi‑Fi, within tens of metres. Catches few."), options.radio, true, actions.setRadio)
    Option(
        tr("Využít root", "Use root"), if (rootBusy) tr("Nastavuji…", "Setting up…") else tr("Hlídací proces oživí aplikaci, hledání Wi‑Fi bez omezení", "A watchdog revives the app, Wi‑Fi scans without limits"),
        options.root, !rootBusy, actions.setRoot,
    )
    if (options.root) Option(
        tr("Zachytávat veškerou Wi‑Fi", "Capture all Wi‑Fi"), tr("S USB Wi‑Fi adaptérem běží i na hotspotu. Vestavěný čip zabere celý, takže jen bez Wi‑Fi a hotspotu. Na hotspotu jinak běží běžné hledání.", "With a USB Wi‑Fi adapter it runs on a hotspot too. It takes the whole built‑in chip, so without one only off Wi‑Fi and hotspots, where the usual search runs instead."),
        options.monitor && options.radio, options.radio, actions.setMonitor,
    )
}

@Composable
private fun DataCard(options: Options, state: WatchState, link: LinkView, actions: Actions, phone: PhoneActions) = Card(tr("Data a internet", "Data and internet")) {
    Row(Modifier.padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Labeled(
            "Internet",
            when {
                !options.watching -> tr("Hotspot stačí připojit jednou, pak se telefon připojuje sám", "Connect the hotspot once, then the phone connects by itself")
                state.internet == null -> tr("Bez připojení. Radary i mapa Česka fungují dál.", "Not connected. Cameras and the map of Czechia keep working.")
                else -> tr("Připojeno: ${state.internet}", "Connected: ${state.internet}")
            },
            Modifier.weight(1f),
        )
        TextButton(actions.openWifi) { Text(tr("Připojit hotspot", "Connect hotspot"), color = SignWhite) }
    }
    Row(Modifier.padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Labeled(
            tr("Databáze radarů", "Camera database"),
            when {
                state.updating -> tr("Stahuji nová data…", "Downloading new data…")
                state.cameraCount == 0 -> tr("Načte se po zapnutí hlídání", "Loads when watching starts")
                state.camerasCheckedMs == null -> tr("${state.cameraCount} míst", "${state.cameraCount} places")
                state.camerasCheckedMs == 0L -> tr("${state.cameraCount} míst, novější se stáhnou s internetem", "${state.cameraCount} places, newer ones download once online")
                else -> SimpleDateFormat(tr("d. M. HH:mm", "d MMM HH:mm"), Locale.ENGLISH).format(Date(state.camerasCheckedMs)).let { tr("${state.cameraCount} míst, naposledy ověřeno $it", "${state.cameraCount} places, last checked $it") }
            },
            Modifier.weight(1f),
        )
        val enabled = options.watching && !state.updating
        TextButton(actions.update, enabled = enabled) { Text(tr("Aktualizovat", "Update"), color = if (enabled) SignWhite else Muted) }
    }
    val hidden = state.hiddenCount ?: 0
    if (hidden > 0) Row(Modifier.padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Labeled(tr("Skrytá místa: $hidden", "Hidden places: $hidden"), tr("Označili jste je „Není tu“, proto se nehlásí", "You marked them “Not there”, so they are not reported"), Modifier.weight(1f))
        TextButton(actions.restoreHidden, enabled = options.watching) { Text(tr("Vrátit všechna", "Restore all"), color = if (options.watching) SignWhite else Muted) }
    }
    if (!link.controller) Column(Modifier.padding(vertical = 6.dp)) {
        Labeled(tr("Záloha", "Backup"), tr("Vlastní radary a skrytá místa. Načtení nic nesmaže, jen přidá.", "Your own cameras and hidden places. Loading only adds, it deletes nothing."))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            TextButton(phone.saveBackup) { Text(tr("Uložit do souboru", "Save to a file"), color = SignWhite) }
            TextButton(phone.loadBackup) { Text(tr("Načíst", "Load"), color = SignWhite) }
        }
    }
}

@Composable
private fun LinkCard(link: LinkView, actions: Actions, phone: PhoneActions) = Card(tr("Propojení telefonů", "Linked phones")) {
    val other = if (link.controller) tr("Dash telefon", "Dash phone") else tr("Ovládací telefon", "Controlling phone")
    Text(
        when {
            !link.linked -> tr("Druhý telefon uvidí mapu a radary a může všechno ovládat. Spojí se přes jeho hotspot, Bluetooth zůstane volné pro rádio v autě.", "The other phone sees the map and cameras and can control everything. They connect over its hotspot, Bluetooth stays free for the car radio.")
            link.connected -> tr("$other je připojený", "$other is connected")
            else -> tr("$other není v dosahu, připojí se sám", "$other is out of range, it will connect by itself")
        },
        Modifier.padding(top = 6.dp), Muted, 14.sp, lineHeight = 18.sp,
    )
    if (link.linked) {
        if (link.controller) {
            var receives by remember { mutableStateOf(phone.receivesClips()) }
            Option(
                tr("Stahovat záběry z dashcam", "Download dashcam clips"),
                link.download?.let { (name, percent) -> tr("Stahuji $name: $percent %", "Downloading $name: $percent%") }
                    ?: tr("Uložená videa se sama zkopírují sem do Filmy/RadarWatch. Nejrychleji přes hotspot, přes Bluetooth za jízdy jen pomalu.", "Saved videos copy themselves here to Movies/RadarWatch. Fastest over the hotspot, over Bluetooth only slowly during a ride."),
                receives,
            ) { receives = it; phone.setReceiveClips(it) }
        }
        if (link.code != null) WifiLinkHelp(link) else if (link.controller) Text(
            tr(
                "Automatický hotspot: Nastavení, Režimy a rutiny, nová rutina. Když: připojené zařízení Bluetooth, vyberte dash telefon. " +
                    "Pak: Mobilní hotspot zapnout. Po skončení rutiny ho vraťte na vypnuto. Když rutina na Bluetooth nereaguje, " +
                    "použijte místo něj oznámení „Dash telefon je v dosahu“ a „Dash telefon je pryč“.",
                "Automatic hotspot: Settings, Modes and Routines, new routine. If: Bluetooth device connected, choose the dash phone. " +
                    "Then: turn Mobile hotspot on. Reverse it when the routine ends. If the routine does not react to Bluetooth, " +
                    "use the notifications “Dash phone is in range” and “Dash phone is gone” instead.",
            ),
            Modifier.padding(top = 6.dp), Muted, 14.sp, lineHeight = 18.sp,
        )
        TextButton(actions.unlink) { Text(tr("Zrušit propojení", "Unlink"), color = SignWhite) }
    } else {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            TextButton({ actions.link(false) }) { Text(tr("Tohle je dash telefon", "This is the dash phone"), color = SignWhite) }
            TextButton({ actions.link(true) }) { Text(tr("Tímhle budu ovládat", "This one controls"), color = SignWhite) }
        }
    }
}

@Composable
private fun WifiLinkHelp(link: LinkView) {
    val text = if (link.controller) tr(
        "Hotspot zapne telefon sám, když se dash telefon rozjede poblíž. Nastavte jednou: Nastavení, Režimy a rutiny, nová rutina. " +
            "Když: přijaté oznámení, aplikace Radar Watch, text „Dash telefon je v dosahu“. Pak: Mobilní hotspot zapnout. " +
            "Místo oznámení jde zvolit i připojení k rádiu v autě přes Bluetooth. Vypínání nastavíte přímo u hotspotu: vypnout, když není nic připojené.",
        "The phone turns the hotspot on by itself when the dash phone drives off nearby. Set it up once: Settings, Modes and Routines, new routine. " +
            "If: notification received, app Radar Watch, text “Dash phone is in range”. Then: Mobile hotspot on. " +
            "Connecting to the car radio over Bluetooth works as the condition too. Turning off is set in the hotspot itself: turn off when no device is connected.",
    ) else tr(
        "Připojte tento telefon jednou k hotspotu ovládacího telefonu (Data a internet, Připojit hotspot). Potom se připojuje sám a používá ho i pro aktualizace a hlídky.",
        "Connect this phone once to the hotspot of the controlling phone (Data and internet, Connect hotspot). Then it connects by itself and uses it for updates and patrols too.",
    )
    Text(text, Modifier.padding(top = 6.dp), Muted, 14.sp, lineHeight = 18.sp)
    if (!link.connected) Text(tr("Kód: ${link.code}", "Code: ${link.code}"), Modifier.padding(top = 8.dp), SignWhite, 17.sp, fontWeight = FontWeight.Medium)
}

/** The controlling phone shows a new code, the dash phone asks for it. */
@Composable
fun LinkDialog(asController: Boolean, onCode: (String) -> Unit, useBluetooth: () -> Unit, onDismiss: () -> Unit) {
    var text by rememberSaveable { mutableStateOf(if (asController) LinkCode.create().text else "") }
    val code = LinkCode.parse(text)
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (asController) tr("Kód pro dash telefon", "Code for the dash phone") else tr("Kód z ovládacího telefonu", "Code from the controlling phone")) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                if (asController) {
                    Text(text, fontSize = 30.sp, fontWeight = FontWeight.Bold)
                    Text(tr("Opište ho v dash telefonu: Nastavení, Propojení telefonů, Tohle je dash telefon.", "Type it into the dash phone: Settings, Linked phones, This is the dash phone."))
                } else {
                    OutlinedTextField(text, { text = it.take(20) }, singleLine = true, label = { Text("ABCDE-FGHJK") })
                }
                TextButton(useBluetooth) { Text(tr("Raději přes Bluetooth", "Use Bluetooth instead")) }
            }
        },
        confirmButton = { TextButton({ code?.let { onCode(it.text) } }, enabled = code != null) { Text(tr("Propojit", "Link")) } },
        dismissButton = { TextButton(onDismiss) { Text(tr("Zrušit", "Cancel")) } },
    )
}

@Composable
private fun UpdateCard(link: LinkView, version: String, update: UpdateState, phone: PhoneActions) = Card(tr("Aplikace", "App")) {
    Row(Modifier.padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        val other = if (link.controller && link.connected) tr(", dash telefon ", ", dash phone ") + (link.version ?: tr("starší", "older")) else ""
        Labeled(
            tr("Verze $version$other", "Version $version$other"),
            when {
                update.ready != null -> tr("Verze ${update.ready} je stažená. Nainstaluje se sama po zaparkování, nebo klepnutím. Nastavení i propojení zůstanou.", "Version ${update.ready} is downloaded. It installs itself after parking, or with a tap. Settings and the link stay.")
                update.busy -> tr("Hledám novou verzi…", "Looking for a new version…")
                else -> update.message ?: tr("Nové verze stahuje sama z GitHubu", "Downloads new versions from GitHub by itself")
            },
            Modifier.weight(1f),
        )
        TextButton(if (update.ready != null) phone.installUpdate else phone.checkUpdate, enabled = !update.busy) {
            Text(if (update.ready != null) tr("Nainstalovat", "Install") else tr("Zkontrolovat", "Check"), color = if (update.busy) Muted else SignWhite)
        }
    }
}

@Composable
private fun EventCard(events: List<Pair<Long, String>>) = Card(tr("Poslední události", "Recent events")) {
    val time = SimpleDateFormat(tr("d. M. HH:mm", "d MMM HH:mm"), Locale.ENGLISH)
    for ((at, text) in events) Row(Modifier.padding(top = 6.dp)) {
        Text(time.format(Date(at)), Modifier.width(104.dp), Muted, 14.sp)
        Text(text, color = SignWhite, fontSize = 14.sp)
    }
}

/** For finding out why the app was silent. */
@Composable
private fun LogCard(link: LinkView, phone: PhoneActions) = Card(tr("Ladicí záznam", "Debug log")) {
    var open by rememberSaveable { mutableStateOf(false) }
    Text(
        if (link.controller) tr("Co slyšel a dělal dash telefon. Stahuje se sám, když jsou telefony spojené.", "What the dash phone heard and did. It downloads by itself while the phones are linked.")
        else tr("Co telefon slyšel a dělal. Když kolem projede policie, dejte „Hlídka tady“: uloží se všechno, co kolem vysílalo.", "What the phone heard and did. When the police pass, tap “Patrol here”: everything that transmitted nearby gets saved."),
        Modifier.padding(top = 6.dp), Muted, 14.sp, lineHeight = 18.sp,
    )
    Row {
        TextButton({ open = !open }) { Text(if (open) tr("Skrýt", "Hide") else tr("Zobrazit", "Show"), color = SignWhite) }
        TextButton(phone.saveLog) { Text(tr("Uložit do souboru", "Save to a file"), color = SignWhite) }
    }
    LogSending(phone)
    if (open) {
        val lines by produceState(emptyList<String>()) {
            while (true) {
                value = phone.loadLog()
                delay(5_000)
            }
        }
        if (lines.isEmpty()) Text(tr("Zatím prázdný", "Empty so far"), color = Muted, fontSize = 14.sp)
        for (line in lines) Text(line, Modifier.padding(top = 2.dp), SignWhite, 12.sp, lineHeight = 15.sp)
    }
}

/** One phone with the key is enough, the controlling one sends the log of the dash phone too. */
@Composable
private fun LogSending(phone: PhoneActions) {
    var sends by remember { mutableStateOf(phone.sendsLog()) }
    var asks by rememberSaveable { mutableStateOf(false) }
    val status by LogUploader.status.collectAsStateWithLifecycle()
    Row(verticalAlignment = Alignment.CenterVertically) {
        Labeled(
            tr("Odesílat na GitHub", "Send to GitHub"),
            if (status != null || sends) status ?: tr("Odešle se, jakmile bude internet", "It is sent as soon as there is internet")
            else tr("Do soukromého repozitáře radar-watch-logs, jen s klíčem k němu. V záznamu jsou i zařízení kolem vás.", "To the private repository radar-watch-logs, only with a key to it. The log includes devices around you."),
            Modifier.weight(1f),
        )
        TextButton({ if (sends) { phone.setLogKey(""); sends = false } else asks = true }) {
            Text(if (sends) tr("Vypnout", "Turn off") else tr("Zadat klíč", "Enter a key"), color = SignWhite)
        }
    }
    if (asks) LogKeyDialog({ phone.setLogKey(it); sends = phone.sendsLog(); asks = false }) { asks = false }
}

@Composable
private fun LogKeyDialog(onKey: (String) -> Unit, onDismiss: () -> Unit) {
    var key by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(tr("Klíč z GitHubu", "Key from GitHub")) },
        text = { OutlinedTextField(key, { key = it.trim() }, singleLine = true, visualTransformation = PasswordVisualTransformation(), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password), label = { Text("github_pat_…") }) },
        confirmButton = { TextButton({ onKey(key) }, enabled = LogUploader.isToken(key)) { Text(tr("Uložit", "Save")) } },
        dismissButton = { TextButton(onDismiss) { Text(tr("Zrušit", "Cancel")) } },
    )
}

@Composable
fun PhonePicker(phones: List<Pair<String, String>>, onPick: (String) -> Unit, openBluetooth: () -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(tr("Vyberte druhý telefon", "Choose the other phone")) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                if (phones.isEmpty()) Text(tr("Žádné zařízení není spárované.", "No device is paired."))
                for ((address, name) in phones) TextButton(onClick = { onPick(address) }) { Text(name) }
            }
        },
        confirmButton = { TextButton(onClick = openBluetooth) { Text(tr("Spárovat nový", "Pair a new one")) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(tr("Zrušit", "Cancel")) } },
    )
}
