package com.ambry.radarwatch.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import com.ambry.radarwatch.core.CameraKind

private val Ink = Color(0xFF14181B)
private val LampBlue = Color(0xFF4FA3FF)
private val Lights = listOf(Color(0xFFE5383B), Color(0xFFF2B632), Color(0xFF3FBF5F))

/** The same picture for a kind of place on the map, on the sign and in lists. */
@Composable
internal fun KindIcon(kind: CameraKind, size: Dp, modifier: Modifier = Modifier) =
    Canvas(modifier.size(size)) { drawKind(kind, center, this.size.minDimension / 2) }

/** Only the drawing in one colour, for buttons. */
@Composable
internal fun KindGlyph(kind: CameraKind, size: Dp, color: Color, ground: Color, modifier: Modifier = Modifier) =
    Canvas(modifier.size(size)) {
        if (kind == CameraKind.PATROL) drawCar(center, this.size.minDimension / 2, color, ground, lamps = false)
        else drawCameraBox(center, this.size.minDimension / 2, color, ground)
    }

internal fun DrawScope.drawKind(kind: CameraKind, at: Offset, radius: Float) = when (kind) {
    CameraKind.PATROL -> {
        disc(at, radius, SignBlue)
        drawCar(at, radius * 0.66f, SignWhite, SignBlue, lamps = true)
    }
    CameraKind.SIGNAL -> {
        disc(at, radius, Ink)
        Lights.forEachIndexed { index, color -> drawCircle(color, radius * 0.2f, at + Offset(0f, (index - 1) * radius * 0.5f)) }
    }
    CameraKind.SECTION -> {
        disc(at, radius, SignBlue)
        drawSection(at, radius * 0.62f)
    }
    CameraKind.ZONE -> {
        disc(at, radius, SignBlue)
        drawWaves(at, radius * 0.62f)
    }
    CameraKind.REPORTED -> {
        disc(at, radius, WorkAmber)
        drawCameraBox(at, radius * 0.66f, Ink, WorkAmber)
    }
    CameraKind.SPOT, CameraKind.VARIABLE -> {
        drawCircle(SignWhite, radius, at)
        drawCircle(SignRed, radius * 0.88f, at, style = Stroke(radius * 0.2f))
        drawCameraBox(at, radius * 0.56f, Ink, SignWhite)
    }
}

/** A limit on a traffic sign with a small picture of what watches it. */
internal fun DrawScope.drawLimit(measurer: TextMeasurer, kind: CameraKind, limit: Int, at: Offset, radius: Float) {
    drawCircle(SignWhite, radius, at)
    drawCircle(SignRed, radius * 0.86f, at, style = Stroke(radius * 0.24f))
    val text = measurer.measure("$limit", TextStyle(Color.Black, (radius * if (limit > 99) 0.62f else 0.78f).toSp(), FontWeight.Bold))
    drawText(text, topLeft = Offset(at.x - text.size.width / 2f, at.y - text.size.height / 2f))
    drawKind(kind, at + Offset(radius * 0.86f, radius * 0.86f), radius * 0.56f)
}

private fun DrawScope.disc(at: Offset, radius: Float, color: Color) {
    drawCircle(SignWhite, radius, at)
    drawCircle(color, radius * 0.88f, at)
}

/** A police car from the front with its light bar. */
private fun DrawScope.drawCar(at: Offset, r: Float, color: Color, ground: Color, lamps: Boolean) {
    fun box(left: Float, top: Float, right: Float, bottom: Float, tint: Color, corner: Float = 0.1f) =
        drawRoundRect(tint, Offset(at.x + left * r, at.y + top * r), Size((right - left) * r, (bottom - top) * r), CornerRadius(corner * r))
    box(-0.45f, -0.95f, -0.04f, -0.68f, if (lamps) SignRed else color)
    box(0.04f, -0.95f, 0.45f, -0.68f, if (lamps) LampBlue else color)
    val cabin = Path().apply {
        moveTo(at.x - 0.5f * r, at.y - 0.58f * r)
        lineTo(at.x + 0.5f * r, at.y - 0.58f * r)
        lineTo(at.x + 0.78f * r, at.y + 0.02f * r)
        lineTo(at.x - 0.78f * r, at.y + 0.02f * r)
        close()
    }
    drawPath(cabin, color)
    val window = Path().apply {
        moveTo(at.x - 0.38f * r, at.y - 0.42f * r)
        lineTo(at.x + 0.38f * r, at.y - 0.42f * r)
        lineTo(at.x + 0.54f * r, at.y - 0.06f * r)
        lineTo(at.x - 0.54f * r, at.y - 0.06f * r)
        close()
    }
    drawPath(window, ground)
    box(-0.95f, 0f, 0.95f, 0.62f, color, 0.18f)
    box(-0.82f, 0.5f, -0.46f, 0.92f, color)
    box(0.46f, 0.5f, 0.82f, 0.92f, color)
    drawCircle(ground, 0.13f * r, at + Offset(-0.62f * r, 0.27f * r))
    drawCircle(ground, 0.13f * r, at + Offset(0.62f * r, 0.27f * r))
    box(-0.28f, 0.2f, 0.28f, 0.36f, ground, 0.06f)
}

private fun DrawScope.drawCameraBox(at: Offset, r: Float, color: Color, ground: Color) {
    drawRoundRect(color, Offset(at.x - 0.36f * r, at.y - 0.78f * r), Size(0.72f * r, 0.4f * r), CornerRadius(0.12f * r))
    drawRoundRect(color, Offset(at.x - r, at.y - 0.56f * r), Size(2 * r, 1.3f * r), CornerRadius(0.22f * r))
    drawCircle(ground, 0.44f * r, at + Offset(0f, 0.08f * r))
    drawCircle(color, 0.24f * r, at + Offset(0f, 0.08f * r))
}

/** Two gantries and the way between them. */
private fun DrawScope.drawSection(at: Offset, r: Float) {
    val width = 0.2f * r
    for (x in listOf(-0.85f, 0.85f)) drawLine(SignWhite, at + Offset(x * r, -0.75f * r), at + Offset(x * r, 0.75f * r), width, StrokeCap.Round)
    drawLine(SignWhite, at + Offset(-0.5f * r, 0f), at + Offset(0.42f * r, 0f), width, StrokeCap.Round)
    for (y in listOf(-0.3f, 0.3f)) drawLine(SignWhite, at + Offset(0.14f * r, y * r), at + Offset(0.46f * r, 0f), width, StrokeCap.Round)
}

private fun DrawScope.drawWaves(at: Offset, r: Float) {
    val source = at + Offset(-0.75f * r, 0.6f * r)
    drawCircle(SignWhite, 0.2f * r, source)
    for (wave in listOf(0.65f, 1.1f, 1.55f)) {
        drawArc(SignWhite, -80f, 70f, false, source - Offset(wave * r, wave * r), Size(2 * wave * r, 2 * wave * r), style = Stroke(0.18f * r, cap = StrokeCap.Round))
    }
}
