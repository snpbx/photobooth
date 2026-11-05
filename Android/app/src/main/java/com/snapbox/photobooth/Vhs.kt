package com.snapbox.photobooth

import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.max

/**
 * The 1990s camcorder on-screen display, carried over from the Mac booth: a black
 * field, monospaced capitals with a red/cyan split, scanlines and a vignette.
 */
object Vhs {
    val black = Color(0xFF040405)
    val field = Color(0xFF090A0B)
    val phosphor = Color(0xFFF2F2EC)
    val dim = Color(0xFF8A8B82)
    val amber = Color(0xFFFFB000)
    val rec = Color(0xFFFF3B30)
    val ok = Color(0xFF4FFA78)
    val fringeA = Color(0xFFFF2659)
    val fringeB = Color(0xFF33D9FF)

    fun dateStamp(d: Date): String =
        SimpleDateFormat("dd.MM.yyyy", Locale.US).format(d) + " " +
            SimpleDateFormat("EEE", Locale.US).format(d).uppercase()

    fun clock(d: Date): String = SimpleDateFormat("HH:mm", Locale.US).format(d)

    fun timecode(seconds: Long): String {
        val t = max(0L, seconds)
        return "%02d:%02d:%02d".format(t / 3600, (t / 60) % 60, t % 60)
    }
}

/**
 * The OSD is authored against a 1280 × 800 stage — the Redmi Pad SE's 1920 × 1200
 * panel in dp — and scaled, so the same numbers hold on any landscape tablet.
 */
val LocalStage = compositionLocalOf { 1f }

/**
 * Set over a live picture. With no dark wash behind it, white OSD text needs a
 * shadow of its own to stay readable against a bright face or a lit wall.
 */
val LocalOverPicture = compositionLocalOf { false }

@Composable
fun u(v: Float): Dp = (v * LocalStage.current).dp

@Composable
fun us(v: Float): TextUnit {
    val d = LocalDensity.current
    return (v * LocalStage.current / d.fontScale).sp
}

@Composable
fun Stage(content: @Composable BoxScope.() -> Unit) {
    BoxWithConstraints(Modifier.fillMaxSize().background(Vhs.black)) {
        val scale = minOf(maxWidth.value / 1280f, maxHeight.value / 800f)
        CompositionLocalProvider(LocalStage provides scale) {
            Box(Modifier.fillMaxSize(), content = content)
        }
    }
}

/** A line of OSD text: white glyphs, a chromatic split behind them, and a little bloom. */
@Composable
fun VhsText(
    text: String,
    size: Float,
    modifier: Modifier = Modifier,
    color: Color = Vhs.phosphor,
    weight: FontWeight = FontWeight.Bold,
    tracking: Float = 0.14f,
    fringe: Boolean = true,
) {
    val style = TextStyle(
        fontFamily = FontFamily.Monospace,
        fontWeight = weight,
        fontSize = us(size),
        letterSpacing = tracking.em,
    )
    val t = text.uppercase()
    if (!fringe) {
        val shade = if (LocalOverPicture.current) Shadow(Color.Black.copy(alpha = 0.9f), blurRadius = 10f) else null
        BasicText(t, modifier, style.copy(color = color, shadow = shade))
        return
    }
    val split = u(max(0.6f, size * 0.045f))
    val bloom = with(LocalDensity.current) { u(size * 0.18f).toPx() }
    Box(modifier) {
        BasicText(t, Modifier.offset(x = -split).alpha(0.7f), style.copy(color = Vhs.fringeA))
        BasicText(t, Modifier.offset(x = split).alpha(0.7f), style.copy(color = Vhs.fringeB))
        val glow = if (LocalOverPicture.current) Shadow(Color.Black.copy(alpha = 0.9f), Offset(0f, bloom * 0.15f), bloom * 1.6f)
        else Shadow(color.copy(alpha = 0.55f), blurRadius = bloom)
        BasicText(t, style = style.copy(color = color, shadow = glow))
    }
}

/** The blinking record lamp. */
@Composable
fun RecDot(color: Color = Vhs.rec, blink: Boolean = true, size: Float = 14f) {
    val a = if (blink) {
        val t = rememberInfiniteTransition(label = "rec")
        val phase by t.animateFloat(0f, 1f, infiniteRepeatable(tween(1100, easing = LinearEasing), RepeatMode.Restart), label = "rec")
        if (phase < 0.55f) 1f else 0.15f
    } else 1f
    Box(Modifier.size(u(size)).alpha(a).background(color, CircleShape))
}

/** Scanlines, a vignette and a slow tracking band — the whole CRT in one layer. */
@Composable
fun CrtOverlay(scanlineAlpha: Float = 0.22f, vignette: Float = 0.55f, band: Boolean = true) {
    val t = rememberInfiniteTransition(label = "band")
    val bandY by t.animateFloat(-0.2f, 1.1f, infiniteRepeatable(tween(7000, easing = LinearEasing)), label = "band")
    Canvas(Modifier.fillMaxSize()) {
        var y = 0f
        while (y < size.height) {
            drawRect(Color.Black.copy(alpha = scanlineAlpha), Offset(0f, y), Size(size.width, 1f))
            y += 3f
        }
        drawRect(
            Brush.radialGradient(
                0.45f to Color.Transparent,
                0.80f to Color.Black.copy(alpha = vignette * 0.5f),
                1.0f to Color.Black.copy(alpha = vignette),
                center = center,
                radius = maxOf(size.width, size.height) * 0.62f,
            ),
        )
        if (band) {
            val h = size.height * 0.10f
            drawRect(
                Brush.verticalGradient(
                    listOf(Color.Transparent, Color.White.copy(alpha = 0.045f), Color.Transparent),
                    startY = bandY * size.height, endY = bandY * size.height + h,
                ),
                Offset(0f, bandY * size.height), Size(size.width, h), blendMode = BlendMode.Screen,
            )
        }
    }
}

/** Viewfinder corner brackets. */
@Composable
fun Brackets(modifier: Modifier, color: Color = Vhs.dim, arm: Float = 52f, stroke: Float = 3f) {
    val a = with(LocalDensity.current) { u(arm).toPx() }
    val s = with(LocalDensity.current) { u(stroke).toPx() }
    Canvas(modifier) {
        val w = size.width
        val h = size.height
        fun l(x1: Float, y1: Float, x2: Float, y2: Float) = drawLine(color, Offset(x1, y1), Offset(x2, y2), s)
        l(0f, 0f, a, 0f); l(0f, 0f, 0f, a)
        l(w, 0f, w - a, 0f); l(w, 0f, w, a)
        l(0f, h, a, h); l(0f, h, 0f, h - a)
        l(w, h, w - a, h); l(w, h, w, h - a)
    }
}

/** The SnapBox mark: square viewfinder, lens ring, flash dot. */
@Composable
fun LogoMark(size: Float) {
    Canvas(Modifier.size(u(size))) {
        val w = this.size.width
        val st = w * 0.035f
        drawRoundRect(Vhs.phosphor, Offset(st / 2, st / 2), Size(w - st, w - st), CornerRadius(w * 0.04f), style = Stroke(st))
        drawCircle(Vhs.phosphor, w * 0.21f, Offset(w * 0.5f, w * 0.52f), style = Stroke(w * 0.12f))
        drawCircle(Vhs.phosphor, w * 0.045f, Offset(w * 0.76f, w * 0.25f))
    }
}

@Composable
fun Logo(size: Float = 1f) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        LogoMark(190f * size)
        Spacer(Modifier.width(u(48f * size)))
        BasicText(
            "SnapBox",
            style = TextStyle(
                color = Vhs.phosphor,
                fontSize = us(150f * size),
                fontWeight = FontWeight.Black,
                letterSpacing = (-0.02).em,
                shadow = Shadow(Vhs.phosphor.copy(alpha = 0.35f), blurRadius = 18f),
            ),
        )
    }
}

/** A console button: OSD capitals in a hairline box, filled while held. */
@Composable
fun OsdButton(
    text: String,
    modifier: Modifier = Modifier,
    color: Color = Vhs.phosphor,
    size: Float = 22f,
    dot: Color? = null,
    selected: Boolean = false,
    padH: Float = 28f,
    padV: Float = 18f,
    onClick: () -> Unit,
) {
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    val fill = when {
        pressed -> color.copy(alpha = 0.30f)
        selected -> color.copy(alpha = 0.16f)
        else -> Vhs.black.copy(alpha = 0.55f)
    }
    Row(
        modifier
            .border(u(if (selected) 3f else 2f), color.copy(alpha = if (selected) 1f else 0.75f))
            .background(fill)
            .clickable(interactionSource = source, indication = null, onClick = onClick)
            .padding(horizontal = u(padH), vertical = u(padV)),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center,
    ) {
        if (dot != null) {
            RecDot(dot, blink = false, size = size * 0.6f)
            Spacer(Modifier.width(u(size * 0.6f)))
        }
        VhsText(text, size, color = color, fringe = false)
    }
}

/** The four corners of the viewfinder, shared by every guest screen. */
@Composable
fun OsdFrame(
    booth: Booth,
    mode: String,
    right: String,
    rightSub: String,
    recording: Boolean = false,
) {
    val now = rememberNow()
    val battery = rememberBattery()
    val elapsed = if (booth.sessionStart > 0) (now.time - booth.sessionStart) / 1000 else 0L
    Box(Modifier.fillMaxSize().padding(horizontal = u(40f), vertical = u(34f))) {
        Column(Modifier.align(Alignment.TopStart)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                RecDot(if (recording) Vhs.rec else Vhs.rec.copy(alpha = 0.35f), blink = recording)
                Spacer(Modifier.width(u(12f)))
                VhsText(mode, 24f)
            }
            Spacer(Modifier.size(u(6f)))
            VhsText(Vhs.timecode(elapsed), 22f)
            if (!booth.camera.available) {
                Spacer(Modifier.size(u(8f)))
                VhsText("▲ DEMO — NO CAMERA", 14f, color = Vhs.amber)
            }
        }
        Column(Modifier.align(Alignment.TopEnd).padding(end = u(30f)), horizontalAlignment = Alignment.End) {
            VhsText(right, 24f)
            Spacer(Modifier.size(u(6f)))
            VhsText(rightSub, 15f, color = Vhs.dim)
        }
        Column(Modifier.align(Alignment.BottomStart)) {
            VhsText(Vhs.clock(now), 26f)
            Spacer(Modifier.size(u(4f)))
            VhsText(Vhs.dateStamp(now), 26f)
        }
        Column(Modifier.align(Alignment.BottomEnd), horizontalAlignment = Alignment.End) {
            VhsText("PRN " + Printers.describe(booth.settings), 13f, color = Vhs.dim)
            Spacer(Modifier.size(u(8f)))
            val bars = ((battery + 12) / 25).coerceIn(0, 4)
            VhsText("SP " + "▮".repeat(bars) + "▯".repeat(4 - bars), 16f, color = if (battery < 15) Vhs.rec else Vhs.phosphor)
        }
    }
}

@Composable
fun rememberNow(): Date {
    var now by remember { mutableStateOf(Date()) }
    LaunchedEffect(Unit) {
        while (true) {
            delay(1000 - System.currentTimeMillis() % 1000)
            now = Date()
        }
    }
    return now
}

@Composable
fun rememberBattery(): Int {
    val ctx = LocalContext.current
    var level by remember { mutableIntStateOf(100) }
    LaunchedEffect(Unit) {
        while (true) {
            val i: Intent? = ctx.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
            if (i != null) {
                val l = i.getIntExtra(BatteryManager.EXTRA_LEVEL, 100)
                val s = i.getIntExtra(BatteryManager.EXTRA_SCALE, 100)
                level = l * 100 / s.coerceAtLeast(1)
            }
            delay(60_000)
        }
    }
    return level
}
