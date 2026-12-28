package com.ambry.radarwatch.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ambry.radarwatch.core.CameraKind
import com.ambry.radarwatch.core.tr
import kotlin.math.roundToInt

// Colours of Czech road signs on asphalt.
internal val Asphalt = Color(0xFF20262B)
internal val Verge = Color(0xFF2C343A)
internal val SignBlue = Color(0xFF1B4F9C)
internal val SignRed = Color(0xFFC8102E)
internal val SignWhite = Color(0xFFF5F7F8)
internal val Muted = Color(0xFFB3BEC6)
internal val WorkAmber = Color(0xFFF2B632)

/** Red that stays readable as text on a dark background. */
internal val AlarmText = Color(0xFFFF6B70)

@Composable
internal fun BoxScope.Attribution() {
    Text(
        "© OpenStreetMap",
        Modifier.align(Alignment.BottomStart).padding(6.dp).background(Asphalt.copy(alpha = 0.6f), RoundedCornerShape(4.dp)).padding(horizontal = 4.dp),
        Muted, 10.sp,
    )
}

@Composable
internal fun LimitSign(limit: Int, size: Dp, modifier: Modifier = Modifier) {
    Box(
        modifier.size(size).background(SignWhite, CircleShape).padding(size / 30).border(size / 8, SignRed, CircleShape)
            .clearAndSetSemantics { contentDescription = tr("Limit $limit kilometrů v hodině", "Limit $limit kilometres per hour") },
        contentAlignment = Alignment.Center,
    ) {
        Text("$limit", color = Color.Black, fontSize = (size.value * if (limit > 99) 0.31f else 0.4f).sp, fontWeight = FontWeight.Bold)
    }
}

@Composable
internal fun Note(text: String, color: Color = WorkAmber) {
    Text(
        text,
        Modifier.fillMaxWidth().background(Verge.copy(alpha = 0.95f), RoundedCornerShape(12.dp)).padding(horizontal = 14.dp, vertical = 10.dp),
        color, 15.sp, lineHeight = 20.sp,
    )
}

@Composable
internal fun BigButton(text: String, color: Color, modifier: Modifier = Modifier, enabled: Boolean = true, icon: CameraKind? = null, onClick: () -> Unit) {
    Button(
        onClick, modifier.heightIn(min = 60.dp), enabled, RoundedCornerShape(16.dp),
        ButtonDefaults.buttonColors(color, SignWhite, Verge, Muted),
            contentPadding = PaddingValues(horizontal = 8.dp),
    ) {
        if (icon != null) KindGlyph(icon, 22.dp, if (enabled) SignWhite else Muted, if (enabled) color else Verge, Modifier.padding(end = 7.dp))
        // One word cannot wrap, so beside a picture it must be smaller.
        Text(text, fontSize = if (icon != null && ' ' !in text) 15.sp else 17.sp, letterSpacing = 0.sp, fontWeight = FontWeight.Medium, textAlign = TextAlign.Center, maxLines = 2, overflow = TextOverflow.Ellipsis)
    }
}

/** One group of settings. */
@Composable
internal fun Card(title: String, content: @Composable ColumnScope.() -> Unit) {
    Column(Modifier.fillMaxWidth().background(Verge, RoundedCornerShape(18.dp)).padding(horizontal = 16.dp, vertical = 14.dp)) {
        Text(title, Modifier.semantics { heading() }, WorkAmber, 15.sp, fontWeight = FontWeight.Bold)
        content()
    }
}

@Composable
internal fun Labeled(title: String, detail: String, modifier: Modifier = Modifier) {
    Column(modifier) {
        Text(title, color = SignWhite, fontSize = 17.sp, fontWeight = FontWeight.Medium)
        Text(detail, color = Muted, fontSize = 14.sp, lineHeight = 18.sp)
    }
}

@Composable
internal fun Option(title: String, detail: String, checked: Boolean, enabled: Boolean = true, onChange: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().toggleable(checked, enabled, Role.Switch, onChange).padding(vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Labeled(title, detail, Modifier.weight(1f))
        Spacer(Modifier.width(12.dp))
        Switch(checked, null, enabled = enabled, colors = SwitchDefaults.colors(checkedThumbColor = SignWhite, checkedTrackColor = SignBlue))
    }
}

/** A value in percent; [onChange] comes when the finger leaves. */
@Composable
internal fun Percent(title: String, detail: String, value: Int, range: IntRange, onChange: (Int) -> Unit) {
    var moving by remember(value) { mutableFloatStateOf(value.toFloat()) }
    Column(Modifier.fillMaxWidth().padding(vertical = 10.dp)) {
        Labeled("$title: ${moving.roundToInt()} %", detail)
        Slider(
            moving, { moving = (it / 5).roundToInt() * 5f }, valueRange = range.first.toFloat()..range.last.toFloat(),
            onValueChangeFinished = { onChange(moving.roundToInt()) },
            colors = SliderDefaults.colors(thumbColor = SignWhite, activeTrackColor = SignBlue, inactiveTrackColor = Muted.copy(alpha = 0.4f)),
            modifier = Modifier.semantics { contentDescription = title },
        )
    }
}

/** One of a few values, as chips that wrap on a narrow screen. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun <T> Choice(title: String, detail: String, values: List<Pair<T, String>>, selected: T, onSelect: (T) -> Unit) {
    Column(Modifier.fillMaxWidth().padding(vertical = 10.dp)) {
        Labeled(title, detail)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            for ((value, label) in values) Chip(label, value == selected) { onSelect(value) }
        }
    }
}

@Composable
internal fun Chip(label: String, selected: Boolean, onClick: () -> Unit) = FilterChip(
    selected = selected,
    onClick = onClick,
    label = { Text(label) },
    colors = FilterChipDefaults.filterChipColors(selectedContainerColor = SignBlue, selectedLabelColor = SignWhite, labelColor = SignWhite),
)
