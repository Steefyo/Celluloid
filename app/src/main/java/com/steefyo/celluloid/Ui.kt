package com.steefyo.celluloid

import android.graphics.Bitmap
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageShader
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.ExperimentalTextApi
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.random.Random

// The "Noir Editorial" pieces: a black poster with one red thread. Square corners, hairlines, no shadows.

val Ground = Color(0xFF0B0A0A)
val Surface = Color(0xFF151313)
val Raised = Color(0xFF1E1B1B)
val Hairline = Color(0xFF2A2626)
val Strong = Color(0xFF4A4242)
val Ink = Color(0xFFECE6DC)
val InkSoft = Color(0xFFD8D1C7)
val Muted = Color(0xFF9A928A)
val Accent = Color(0xFFFF4D64)
val AccentWash = Color(0xFF120708)
val AccentLine = Color(0xFF3A1A1F)
val Scrim = Color(0xA6000000)

@OptIn(ExperimentalTextApi::class)
private fun bodoni(size: Int) = FontFamily(
    Font(R.font.bodoni_moda, variationSettings = FontVariation.Settings(FontVariation.weight(400), FontVariation.Setting("opsz", size.toFloat().coerceIn(6f, 96f)))),
)

@OptIn(ExperimentalTextApi::class)
private val grotesk = FontFamily(
    Font(R.font.space_grotesk, FontWeight.Normal, variationSettings = FontVariation.Settings(FontVariation.weight(400))),
    Font(R.font.space_grotesk, FontWeight.Medium, variationSettings = FontVariation.Settings(FontVariation.weight(500))),
    Font(R.font.space_grotesk, FontWeight.SemiBold, variationSettings = FontVariation.Settings(FontVariation.weight(600))),
)

@OptIn(ExperimentalTextApi::class)
private val jetbrains = FontFamily(
    Font(R.font.jetbrains_mono, FontWeight.Normal, variationSettings = FontVariation.Settings(FontVariation.weight(400))),
    Font(R.font.jetbrains_mono, FontWeight.Medium, variationSettings = FontVariation.Settings(FontVariation.weight(500))),
)

private val displays = listOf(26, 40, 48, 56, 64, 72).associateWith {
    TextStyle(Ink, it.sp, fontFamily = bodoni(it), lineHeight = (it * 0.95f).sp, letterSpacing = if (it >= 48) (-2).sp else (-0.5).sp)
}
private val body = TextStyle(Ink, 15.sp, fontFamily = grotesk, lineHeight = 22.sp)
private val small = TextStyle(Muted, 13.sp, fontFamily = grotesk, lineHeight = 19.sp)
private val label = TextStyle(Muted, 10.sp, fontFamily = jetbrains, lineHeight = 14.sp, letterSpacing = 2.sp)
private val meta = TextStyle(Muted, 11.sp, fontFamily = jetbrains, lineHeight = 16.sp, letterSpacing = 1.sp)
val Numeric = TextStyle(Ink, 16.sp, fontFamily = jetbrains, lineHeight = 20.sp)

/** Screen titles: one noun, uppercase, in the display serif. */
@Composable fun Display(text: String, size: Int = 56, modifier: Modifier = Modifier, color: Color = Ink) =
    BasicText(text, modifier.semantics { heading() }, displays.getValue(size).copy(color = color), maxLines = 1, overflow = TextOverflow.Ellipsis)
@Composable fun Body(text: String, modifier: Modifier = Modifier, color: Color = Ink, bold: Boolean = false, align: TextAlign = TextAlign.Start, maxLines: Int = Int.MAX_VALUE) =
    BasicText(text, modifier, body.copy(color, fontWeight = if (bold) FontWeight.SemiBold else FontWeight.Normal, textAlign = align), maxLines = maxLines, overflow = TextOverflow.Ellipsis)
@Composable fun Small(text: String, modifier: Modifier = Modifier, color: Color = Muted, maxLines: Int = Int.MAX_VALUE) =
    BasicText(text, modifier, small.copy(color), maxLines = maxLines, overflow = TextOverflow.Ellipsis)
/** Mono corner labels: uppercase facts with 2px tracking. */
@Composable fun Label(text: String, modifier: Modifier = Modifier, color: Color = Muted) =
    BasicText(text.uppercase(), modifier, label.copy(color), maxLines = 1, overflow = TextOverflow.Ellipsis)
@Composable fun Meta(text: String, modifier: Modifier = Modifier, color: Color = Muted, maxLines: Int = 1) =
    BasicText(text.uppercase(), modifier, meta.copy(color), maxLines = maxLines, overflow = TextOverflow.Ellipsis)

@Composable fun Rule(modifier: Modifier = Modifier, color: Color = Hairline) = Box(modifier.fillMaxWidth().height(1.dp).background(color))

/** A pair of mono labels at the two corners of a hero area. */
@Composable fun Corners(left: String, right: String, modifier: Modifier = Modifier, rightColor: Color = Muted) =
    Row(modifier.fillMaxWidth(), Arrangement.SpaceBetween) { Label(left); Label(right, color = rightColor) }

/** A mono section heading with a hairline running out to the right: "SAVED — 12 ———". */
@Composable fun Section(text: String, modifier: Modifier = Modifier, trailing: String? = null, color: Color = Muted) =
    Row(modifier.fillMaxWidth(), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
        Label(text, color = color)
        Rule(Modifier.weight(1f))
        if (trailing != null) Label(trailing)
    }

enum class Look { Fill, Outline, Quiet, Warn, Accent }

/** The button: 44px tall, square, bone fill for the one primary action. */
@Composable
fun Press(text: String, modifier: Modifier = Modifier, look: Look = Look.Quiet, height: Dp = 44.dp, enabled: Boolean = true, onClick: () -> Unit) {
    val fill = look == Look.Fill && enabled
    val accent = look == Look.Accent && enabled
    val edge = when { fill -> Ink; accent -> Accent; !enabled -> Hairline; look == Look.Outline -> Ink; else -> Strong }
    Box(
        modifier.heightIn(min = height).background(when { fill -> Ink; accent -> Accent; else -> Color.Transparent }).border(1.dp, edge)
            .clickable(enabled, role = Role.Button, onClick = onClick).padding(horizontal = 14.dp, vertical = 8.dp),
        Alignment.Center,
    ) {
        val color = when { !enabled -> Muted; fill || accent -> Ground; look == Look.Warn -> Accent; else -> Ink }
        Body(text, color = color, bold = fill || accent || look == Look.Outline, align = TextAlign.Center, maxLines = 1)
    }
}

/** A square switch, accent when on. */
@Composable
fun Toggle(on: Boolean, name: String, onChange: (Boolean) -> Unit) {
    Box(
        Modifier.size(44.dp, 24.dp).background(if (on) Accent else Color.Transparent).border(1.dp, if (on) Accent else Strong)
            .clickable(role = Role.Switch, onClick = { onChange(!on) }).semantics { contentDescription = name },
        if (on) Alignment.CenterEnd else Alignment.CenterStart,
    ) { Box(Modifier.padding(3.dp).size(18.dp).background(if (on) Ground else Strong)) }
}

/** Mono segmented control; the chosen segment is bone on black. */
@Composable
fun <T> Segments(options: List<Pair<T, String>>, selected: T, modifier: Modifier = Modifier, onSelect: (T) -> Unit) {
    Row(modifier.fillMaxWidth().border(1.dp, Hairline)) {
        options.forEach { (value, name) ->
            val on = value == selected
            Box(
                Modifier.weight(1f).height(40.dp).background(if (on) Ink else Color.Transparent)
                    .clickable(role = Role.RadioButton, onClick = { onSelect(value) }),
                Alignment.Center,
            ) { Label(name, color = if (on) Ground else Muted) }
        }
    }
}

/** A 44px square tap target around a line icon. */
@Composable
fun IconPress(name: String, modifier: Modifier = Modifier, color: Color = Ink, onClick: () -> Unit, draw: DrawScope.(Color) -> Unit) {
    Box(modifier.size(44.dp).clickable(role = Role.Button, onClickLabel = name, onClick = onClick), Alignment.Center) {
        Canvas(Modifier.size(22.dp).semantics { contentDescription = name }) { draw(color) }
    }
}

// Line icons on a 24-grid, 1.5px stroke, square caps. Drawn, so no icon font and no emoji.
private fun DrawScope.stroke(width: Float = 1.5f) = Stroke(width = width * size.width / 24f, cap = StrokeCap.Square)
private fun DrawScope.u(v: Float) = v * size.width / 24f
fun DrawScope.iconSettings(c: Color) {
    val s = stroke()
    drawLine(c, Offset(u(4f), u(7f)), Offset(u(20f), u(7f)), s.width, s.cap); drawRect(c, Offset(u(14f), u(5f)), androidx.compose.ui.geometry.Size(u(4f), u(4f)), style = s)
    drawLine(c, Offset(u(4f), u(12f)), Offset(u(20f), u(12f)), s.width, s.cap); drawRect(c, Offset(u(7f), u(10f)), androidx.compose.ui.geometry.Size(u(4f), u(4f)), style = s)
    drawLine(c, Offset(u(4f), u(17f)), Offset(u(20f), u(17f)), s.width, s.cap); drawRect(c, Offset(u(12f), u(15f)), androidx.compose.ui.geometry.Size(u(4f), u(4f)), style = s)
}
fun DrawScope.iconBack(c: Color) {
    val s = stroke()
    drawLine(c, Offset(u(20f), u(12f)), Offset(u(5f), u(12f)), s.width, s.cap)
    drawPath(Path().apply { moveTo(u(11f), u(6f)); lineTo(u(5f), u(12f)); lineTo(u(11f), u(18f)) }, c, style = s)
}
fun DrawScope.iconClose(c: Color) {
    val s = stroke()
    drawLine(c, Offset(u(6f), u(6f)), Offset(u(18f), u(18f)), s.width, s.cap); drawLine(c, Offset(u(18f), u(6f)), Offset(u(6f), u(18f)), s.width, s.cap)
}
fun DrawScope.iconDown(c: Color) {
    val s = stroke()
    drawLine(c, Offset(u(12f), u(4f)), Offset(u(12f), u(16f)), s.width, s.cap)
    drawPath(Path().apply { moveTo(u(6f), u(10f)); lineTo(u(12f), u(16f)); lineTo(u(18f), u(10f)) }, c, style = s)
    drawLine(c, Offset(u(5f), u(20f)), Offset(u(19f), u(20f)), s.width, s.cap)
}
fun DrawScope.iconPaste(c: Color) {
    val s = stroke()
    drawRect(c, Offset(u(6f), u(5f)), androidx.compose.ui.geometry.Size(u(12f), u(15f)), style = s)
    drawRect(c, Offset(u(9f), u(3f)), androidx.compose.ui.geometry.Size(u(6f), u(4f)), style = s)
    drawLine(c, Offset(u(9f), u(12f)), Offset(u(15f), u(12f)), s.width, s.cap); drawLine(c, Offset(u(9f), u(16f)), Offset(u(13f), u(16f)), s.width, s.cap)
}
fun DrawScope.iconPlay(c: Color) {
    drawPath(Path().apply { moveTo(u(8f), u(5f)); lineTo(u(19f), u(12f)); lineTo(u(8f), u(19f)); close() }, c, style = stroke())
}

/** The film reel drawn as line art, for the empty state. */
fun DrawScope.reelArt(c: Color) {
    val s = Stroke(width = 0.8f * size.width / 100f, cap = StrokeCap.Square)
    val cx = size.width / 2; val cy = size.height / 2; val r = size.minDimension * 0.42f
    drawCircle(c, r, Offset(cx, cy), style = s)
    drawCircle(c, r * 0.18f, Offset(cx, cy), style = s)
    for (i in 0 until 5) {
        val a = Math.toRadians(90.0 + i * 72.0)
        drawCircle(c, r * 0.22f, Offset(cx + (r * 0.55f * Math.cos(a)).toFloat(), cy - (r * 0.55f * Math.sin(a)).toFloat()), style = s)
    }
    drawOval(c, Offset(cx - r * 1.35f, cy - r * 0.45f), androidx.compose.ui.geometry.Size(r * 2.7f, r * 0.9f), style = s)
}

private val noise: androidx.compose.ui.graphics.ImageBitmap by lazy {
    val n = 128
    val px = IntArray(n * n)
    val rnd = Random(7)
    for (i in px.indices) { val v = rnd.nextInt(256); px[i] = (rnd.nextInt(90) shl 24) or (v shl 16) or (v shl 8) or v }
    Bitmap.createBitmap(px, n, n, Bitmap.Config.ARGB_8888).asImageBitmap()
}

/** Paper grain over a ground: subtle by default, off in settings. */
fun Modifier.grain(on: Boolean): Modifier = if (!on) this else drawWithCache {
    val brush = ShaderBrush(ImageShader(noise, TileMode.Repeated, TileMode.Repeated))
    onDrawWithContent { drawContent(); drawRect(brush, alpha = 0.08f) }
}

/** A settings row: text left, a mono value or a control right, hairline under. */
@Composable
fun SettingRow(text: String, modifier: Modifier = Modifier, onClick: (() -> Unit)? = null, trailing: @Composable RowScope.() -> Unit) {
    Row(
        modifier.fillMaxWidth().heightIn(min = 48.dp).then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier),
        Arrangement.SpaceBetween, Alignment.CenterVertically,
    ) { Body(text, Modifier.weight(1f).padding(end = 12.dp)); trailing() }
    Rule()
}

@Composable fun Gap(h: Dp) = Spacer(Modifier.height(h))
@Composable fun WGap(w: Dp) = Spacer(Modifier.width(w))

val NoRipple = MutableInteractionSource()
