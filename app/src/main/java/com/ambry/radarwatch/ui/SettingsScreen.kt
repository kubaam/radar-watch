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
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ambry.radarwatch.core.AlertEngine
import com.ambry.radarwatch.core.DashcamBufferPolicy
import com.ambry.radarwatch.core.Display
import com.ambry.radarwatch.core.GroupCode
import com.ambry.radarwatch.core.MapColors
import com.ambry.radarwatch.core.Options
import com.ambry.radarwatch.core.ScreenMode
import com.ambry.radarwatch.core.SoundMode
import com.ambry.radarwatch.core.SpeedingAlarm
import com.ambry.radarwatch.core.Turn
import com.ambry.radarwatch.service.UpdateState
import com.ambry.radarwatch.service.WatchState
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

internal fun WindowInsets.bottomOnly(): WindowInsets = only(WindowInsetsSides.Bottom + WindowInsetsSides.Horizontal)

@Composable
internal fun SettingsScreen(
    options: Options, display: Display, state: WatchState, message: String?, rootBusy: Boolean, sources: LiveSources, link: LinkView,
    version: String, update: UpdateState, events: List<Pair<Long, String>>, actions: Actions, phone: PhoneActions, close: () -> Unit,
) {
    val first: @Composable () -> Unit = {
        WarningCard(options, actions)
        LiveCard(options, state, sources, link, actions, phone)
        DisplayCard(options, display, actions, phone)
        DashcamCard(options, state, actions)
    }
    val second: @Composable () -> Unit = {
        SourcesCard(options, state, rootBusy, actions)
        DataCard(options, state, link, actions, phone)
        LinkCard(link, actions)
        UpdateCard(link, version, update, phone)
        if (events.isNotEmpty()) EventCard(events)
        Text(
            "Data: © přispěvatelé OpenStreetMap (ODbL), MapAtlas (CC BY 4.0), město Most. Databáze nejsou úplné, řiďte se značkami.",
            color = Muted, fontSize = 13.sp,
        )
    }
    Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing)) {
        Row(Modifier.fillMaxWidth().padding(4.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(close) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Zpět na mapu", tint = SignWhite) }
            Text("Nastavení", Modifier.weight(1f).semantics { heading() }, SignWhite, 24.sp, fontWeight = FontWeight.Bold)
            if (options.watching) TextButton(actions.toggleWatching) { Text("Vypnout hlídání", color = AlarmText) }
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
private fun WarningCard(options: Options, actions: Actions) = Card("Varování") {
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
    if (options.sound != SoundMode.SILENT) {
        Choice(
            "Hlasitost", "Vůči hlasitosti médií v telefonu",
            Options.VOLUMES.map { it to "$it %" }, options.volume, actions.setVolume,
        )
        Option(
            "Ticho při dodržení limitu", "Radar se známým limitem se ozve, jen když jedete rychleji. Na obrazovce je vždy.",
            options.quietAtLimit, true, actions.setQuietAtLimit,
        )
    }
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
    Option("Kamery na semaforech", "Hlídají jízdu na červenou, některé i rychlost", options.warnSignals, true, actions.setWarnSignals)
    Option("Měřené úseky", "Místa, kde smí stát mobilní radar", options.warnZones, true, actions.setWarnZones)
}

@Composable
private fun LiveCard(options: Options, state: WatchState, sources: LiveSources, link: LinkView, actions: Actions, phone: PhoneActions) =
    Card("Živé hlídky") {
        val where = if (link.controller) "Navigace běží v tomto telefonu, varuje dash telefon." else "Navigace musí běžet v tomto telefonu."
        Option("Z obrazovky Waze a dalších navigací", "Přečte varování, když je navigace vidět. $where", sources.screen, true, phone.setScreenReports)
        Option("Z oznámení navigací", "Funguje i s navigací na pozadí, pokud oznámení o hlídce posílá.", sources.notifications, true, phone.setAppReports)
        if (link.controller && state.hiddenCount == null) return@Card // The dash phone is not connected or too old for groups.
        Column(Modifier.padding(top = 10.dp)) {
            Labeled(
                "Skupina řidičů",
                when {
                    options.group.isEmpty() -> "Tlačítko „Hlídka tady“ uvidí hned všichni, kdo mají stejný kód. Zprávy jsou šifrované, jdou přes server ntfy.sh."
                    state.groupOnline -> "Připojeno, hlídky chodí okamžitě"
                    else -> "Připojí se za jízdy, potřebuje internet"
                },
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (options.group.isEmpty()) {
                    TextButton({ GroupCode.create().text.let { actions.setGroup(it); phone.shareGroup(it) } }) { Text("Založit", color = SignWhite) }
                    TextButton(phone.pasteGroup) { Text("Vložit zkopírovaný kód", color = SignWhite) }
                } else {
                    TextButton({ phone.shareGroup(options.group) }) { Text("Poslat kód", color = SignWhite) }
                    TextButton({ actions.setGroup("") }) { Text("Odejít", color = AlarmText) }
                }
            }
        }
    }

@Composable
private fun DisplayCard(options: Options, display: Display, actions: Actions, phone: PhoneActions) = Card("Obrazovka a mapa") {
    Choice(
        "Otočení", "Platí jen pro tento telefon",
        listOf(Turn.AUTO to "Podle telefonu", Turn.PORTRAIT to "Na výšku", Turn.LANDSCAPE to "Na šířku"),
        display.turn,
    ) { phone.setDisplay(display.copy(turn = it)) }
    Choice(
        "Barvy mapy", "Tmavá v noci neoslňuje",
        listOf(MapColors.DARK to "Tmavá", MapColors.LIGHT to "Světlá", MapColors.SUN to "Podle slunce", MapColors.SYSTEM to "Podle systému"),
        display.colors,
    ) { phone.setDisplay(display.copy(colors = it)) }
    Option("Otáčet mapu po směru jízdy", "Jinak je nahoře vždy sever", display.headingUp) { phone.setDisplay(display.copy(headingUp = it)) }
    Option("Měřítko podle rychlosti", "V obci 1 km, na dálnici 3 km. Upravíte dvěma prsty.", display.autoZoom) {
        phone.setDisplay(display.copy(autoZoom = it))
    }
    Option(
        "Podrobný podklad", "Lesy, vodu a budovy stahuje z openstreetmap.org, server tak vidí, kudy jedete. V cizině se použije vždy.",
        display.tiles,
    ) { phone.setDisplay(display.copy(tiles = it)) }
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
}

@Composable
private fun DashcamCard(options: Options, state: WatchState, actions: Actions) = Card("Dashcam") {
    Option(
        "Nahrávat jízdu",
        when {
            state.dashcamSaving -> "Ukládám video do Filmy/RadarWatch…"
            state.dashcamRecording -> "Nahrává, v bufferu je ${state.dashcamBufferSeconds} s"
            else -> "Za jízdy sama nahrává poslední minuty. Při nárazu nebo prudkém brzdění video uloží."
        },
        options.dashcam, true, actions.setDashcam,
    )
    if (options.dashcam) {
        Choice(
            "Délka videa", "Kolik posledních minut zůstává v telefonu",
            DashcamBufferPolicy.ALLOWED_BUFFER_MINUTES.map { it to "$it min" }, options.dashcamMinutes, actions.setDashcamMinutes,
        )
        Option("Nahrávat zvuk", "Mikrofon nahraje i hovor v autě", options.dashcamAudio, true, actions.setDashcamAudio)
        Option("Malé okno s obrazem", "Za jízdy ukáže živý obraz kamery v rohu", options.dashcamPreview, true, actions.setDashcamPreview)
    }
    if (state.dashcamSavedCount > 0) {
        Text("Uložená videa od zapnutí: ${state.dashcamSavedCount} (Filmy/RadarWatch)", color = Muted, fontSize = 14.sp)
    }
}

@Composable
private fun SourcesCard(options: Options, state: WatchState, rootBusy: Boolean, actions: Actions) = Card("Další zdroje varování") {
    Option(
        "Číst cedule kamerou",
        if (state.signCameraOn) "Kamera právě sleduje silnici" else "Telefon v držáku, zadní kamera na silnici. Víc hřeje.",
        options.signs, true, actions.setSigns,
    )
    Option("Hledat vysílače techniky", "Wi‑Fi a Bluetooth výrobců radarů. Zachytí málokterý.", options.radio, true, actions.setRadio)
    Option(
        "Využít root", if (rootBusy) "Nastavuji…" else "Hlídací proces oživí aplikaci, hledání Wi‑Fi bez omezení",
        options.root, !rootBusy, actions.setRoot,
    )
    if (options.root) Option(
        "Zachytávat veškerou Wi‑Fi", "Spustí se, jen když telefon není na Wi‑Fi ani hotspotu. Vedle ní funguje internet přes Bluetooth.",
        options.monitor && options.radio, options.radio, actions.setMonitor,
    )
}

@Composable
private fun DataCard(options: Options, state: WatchState, link: LinkView, actions: Actions, phone: PhoneActions) = Card("Data a internet") {
    Row(Modifier.padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Labeled(
            "Internet",
            when {
                !options.watching -> "Hotspot stačí připojit jednou, pak se telefon připojuje sám"
                state.internet == null -> "Bez připojení. Radary i mapa Česka fungují dál."
                else -> "Připojeno: ${state.internet}"
            },
            Modifier.weight(1f),
        )
        TextButton(actions.openWifi) { Text("Připojit hotspot", color = SignWhite) }
    }
    Row(Modifier.padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Labeled(
            "Databáze radarů",
            when {
                state.updating -> "Stahuji nová data…"
                state.cameraCount == 0 -> "Načte se po zapnutí hlídání"
                else -> "${state.cameraCount} míst, obnovuje se každý týden"
            },
            Modifier.weight(1f),
        )
        val enabled = options.watching && !state.updating
        TextButton(actions.update, enabled = enabled) { Text("Aktualizovat", color = if (enabled) SignWhite else Muted) }
    }
    val hidden = state.hiddenCount ?: 0
    if (hidden > 0) Row(Modifier.padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Labeled("Skrytá místa: $hidden", "Označili jste je „Není tu“, proto se nehlásí", Modifier.weight(1f))
        TextButton(actions.restoreHidden, enabled = options.watching) { Text("Vrátit všechna", color = if (options.watching) SignWhite else Muted) }
    }
    if (!link.controller) Column(Modifier.padding(vertical = 6.dp)) {
        Labeled("Záloha", "Vlastní radary a skrytá místa. Načtení nic nesmaže, jen přidá.")
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            TextButton(phone.saveBackup) { Text("Uložit do souboru", color = SignWhite) }
            TextButton(phone.loadBackup) { Text("Načíst", color = SignWhite) }
        }
    }
}

@Composable
private fun LinkCard(link: LinkView, actions: Actions) = Card("Propojení telefonů") {
    val other = if (link.controller) "Dash telefon" else "Ovládací telefon"
    Text(
        when {
            !link.linked -> "Druhý telefon uvidí mapu a radary a může všechno ovládat. Telefony nejdřív spárujte přes Bluetooth, ostatní je neuvidí."
            link.connected -> "$other je připojený"
            else -> "$other není v dosahu, připojí se sám"
        },
        Modifier.padding(top = 6.dp), Muted, 14.sp, lineHeight = 18.sp,
    )
    if (link.linked) {
        if (link.controller) Text(
            "Automatický hotspot: Nastavení, Režimy a rutiny, nová rutina. Když: připojené zařízení Bluetooth, vyberte dash telefon. " +
                "Pak: Mobilní hotspot zapnout. Po skončení rutiny ho vraťte na vypnuto. Když rutina na Bluetooth nereaguje, " +
                "použijte místo něj oznámení „Dash telefon je v dosahu“ a „Dash telefon je pryč“.",
            Modifier.padding(top = 6.dp), Muted, 14.sp, lineHeight = 18.sp,
        )
        TextButton(actions.unlink) { Text("Zrušit propojení", color = SignWhite) }
    } else {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            TextButton({ actions.link(false) }) { Text("Tohle je dash telefon", color = SignWhite) }
            TextButton({ actions.link(true) }) { Text("Tímhle budu ovládat", color = SignWhite) }
        }
    }
}

@Composable
private fun UpdateCard(link: LinkView, version: String, update: UpdateState, phone: PhoneActions) = Card("Aplikace") {
    Row(Modifier.padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        val other = if (link.controller && link.connected) ", dash telefon ${link.version ?: "starší"}" else ""
        Labeled(
            "Verze $version$other",
            when {
                update.ready != null -> "Verze ${update.ready} je stažená. Nainstaluje se sama po zaparkování, nebo klepnutím. Nastavení i propojení zůstanou."
                update.busy -> "Hledám novou verzi…"
                else -> update.message ?: "Nové verze stahuje sama z GitHubu"
            },
            Modifier.weight(1f),
        )
        TextButton(if (update.ready != null) phone.installUpdate else phone.checkUpdate, enabled = !update.busy) {
            Text(if (update.ready != null) "Nainstalovat" else "Zkontrolovat", color = if (update.busy) Muted else SignWhite)
        }
    }
}

@Composable
private fun EventCard(events: List<Pair<Long, String>>) = Card("Poslední události") {
    val time = SimpleDateFormat("d. M. HH:mm", Locale.ROOT)
    for ((at, text) in events) Row(Modifier.padding(top = 6.dp)) {
        Text(time.format(Date(at)), Modifier.width(104.dp), Muted, 14.sp)
        Text(text, color = SignWhite, fontSize = 14.sp)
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
