package com.ambry.radarwatch.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ambry.radarwatch.core.AlertLevel
import com.ambry.radarwatch.core.AlertType
import com.ambry.radarwatch.core.Options
import com.ambry.radarwatch.core.SoundMode
import com.ambry.radarwatch.core.tr
import com.ambry.radarwatch.service.label

/** How loudly the app tells about each kind of news. A tap on a row unfolds its choices, choosing one plays it. */
@Composable
internal fun AlertsCard(options: Options, actions: Actions) = Card(tr("Co hlásit a jak nahlas", "What to announce and how")) {
    var open by rememberSaveable { mutableStateOf<AlertType?>(null) }
    when (options.sound) {
        SoundMode.VOICE -> null
        SoundMode.BEEP -> tr("Zvuk výše je jen pípání, takže místo hlasu zazní melodie.", "The sound above is beeps only, so a melody replaces the voice.")
        SoundMode.SILENT -> tr("Zvuk výše je vypnutý, takže nezazní nic.", "The sound above is off, so nothing will be heard.")
    }?.let { Text(it, color = Muted, fontSize = 14.sp, lineHeight = 18.sp) }
    for (type in AlertType.entries) {
        val level = options.level(type)
        val missing = type.missingSwitch(options)
        Row(
            Modifier.fillMaxWidth().clickable(role = Role.Button) { open = type.takeIf { it != open } }.padding(vertical = 9.dp),
            Arrangement.spacedBy(14.dp), Alignment.CenterVertically,
        ) {
            AlertIcon(type, 36.dp)
            Text(type.label(), Modifier.weight(1f), SignWhite, 17.sp, fontWeight = FontWeight.Medium)
            Text(if (missing != null) tr("Nezapnuto", "Not turned on") else level.label(), color = if (missing != null || level == AlertLevel.OFF) Muted else WorkAmber, fontSize = 15.sp)
        }
        if (open == type) Levels(type, level, missing) { actions.setLevel(type, it) }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Levels(type: AlertType, selected: AlertLevel, missing: String?, onSelect: (AlertLevel) -> Unit) {
    Column(Modifier.padding(start = 50.dp, bottom = 8.dp)) {
        (missing?.let { tr("Nejdřív zapněte „$it“", "First turn on “$it”") } ?: type.detail())?.let { Text(it, color = Muted, fontSize = 14.sp, lineHeight = 18.sp) }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            for (level in type.levels) Chip(level.label(), level == selected) { onSelect(level) }
        }
    }
}

private fun AlertLevel.label(): String = when (this) {
    AlertLevel.VOICE -> tr("Hlas", "Voice")
    AlertLevel.BEEP -> tr("Pípnutí", "Beep")
    AlertLevel.CARD -> tr("Jen karta", "Card only")
    AlertLevel.OFF -> tr("Vypnuto", "Off")
}

private fun AlertType.label(): String = kind?.label() ?: when (this) {
    AlertType.RADIO -> tr("Policejní technika v dosahu", "Police equipment in range")
    AlertType.SIGN -> tr("Cedule měření rychlosti", "Speed check sign")
    AlertType.SPEEDING -> tr("Překročení limitu", "Speeding")
    AlertType.GPS -> tr("Ztráta GPS", "Lost GPS")
    else -> tr("Potíže s dashcamem", "Dashcam trouble")
}

/** Title of the setting without which this news never comes, null when it can come. */
private fun AlertType.missingSwitch(options: Options): String? = when (this) {
    AlertType.SPEEDING -> tr("Hlásit překročení limitu", "Warn about speeding").takeIf { options.speedingMargin == 0 }
    AlertType.SIGN -> tr("Číst cedule kamerou", "Read signs with the camera").takeIf { !options.signs }
    AlertType.RADIO -> tr("Hledat vysílače techniky", "Look for equipment transmitters").takeIf { !options.radio }
    AlertType.DASHCAM -> tr("Nahrávat jízdu", "Record rides").takeIf { !options.dashcam }
    else -> null
}

private fun AlertType.detail(): String? = when (this) {
    AlertType.SECTION -> tr("Začátek, konec i upozornění předem", "Its start, its end and the warning ahead")
    AlertType.SIGNAL -> tr("Hlídají jízdu na červenou, některé i rychlost", "They watch for running a red light, some also for speed")
    AlertType.ZONE -> tr("Místa, kde smí stát mobilní radar", "Places where a mobile radar may stand")
    AlertType.REPORTED -> tr("Od vás, od skupiny a z navigací", "From you, from the group and from navigation")
    AlertType.PATROL -> tr("Od skupiny a z navigací, třeba z Waze", "From the group and from navigation such as Waze")
    AlertType.ACCIDENT, AlertType.HAZARD, AlertType.JAM, AlertType.WORKS, AlertType.CLOSED ->
        tr("Od skupiny, melodie řekne co, hlas jak daleko", "From the group, the melody says what and the voice how far")
    AlertType.SPEEDING -> tr("O kolik nad limit, nastavíte výše", "How much over the limit is set above")
    else -> null
}
