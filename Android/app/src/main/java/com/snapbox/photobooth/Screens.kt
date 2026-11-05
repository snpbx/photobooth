package com.snapbox.photobooth

import android.graphics.Bitmap
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.viewinterop.AndroidView
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

@Composable
fun BoothApp(booth: Booth, requestPermissions: () -> Unit, exit: () -> Unit) {
    var setupOpen by remember { mutableStateOf(false) }
    val phase = booth.phase

    // Guests are never more than a minute or two from the start screen.
    LaunchedEffect(phase) {
        when (phase) {
            Phase.Choose -> { delay(45_000); booth.finish() }
            is Phase.Review -> { delay(90_000); booth.finish() }
            is Phase.Done -> { delay(if (phase.ok) 12_000 else 60_000); booth.finish() }
            else -> {}
        }
    }

    BackHandler {
        when {
            setupOpen -> setupOpen = false
            phase != Phase.Idle -> booth.finish()
        }
    }

    Stage {
        // The live view stays in the composition the whole time; screens draw over it.
        AndroidView(factory = { booth.camera.view }, modifier = Modifier.fillMaxSize())

        when (phase) {
            Phase.Idle -> IdleScreen(booth)
            Phase.Choose -> ChooseScreen(booth)
            is Phase.Shooting -> ShootScreen(booth, phase)
            Phase.Developing -> DevelopingScreen(booth)
            is Phase.Review -> PrintScreen(booth, phase.sheet, phase)
            is Phase.Printing -> PrintScreen(booth, phase.sheet, phase)
            is Phase.Done -> PrintScreen(booth, phase.sheet, phase)
        }

        // Dialled back while a guest is framing, so they can see whether they are in the shot.
        // Dialled back wherever the guest is looking at themselves: the start
        // screen is a mirror first and a title card second.
        val mirror = phase is Phase.Shooting || phase == Phase.Idle
        CrtOverlay(scanlineAlpha = if (mirror) 0.08f else 0.22f, vignette = if (mirror) 0.22f else 0.55f)

        // Setup hides behind a long press on the top-right corner.
        Box(
            Modifier.align(Alignment.TopEnd).size(u(84f))
                .pointerInput(Unit) { detectTapGestures(onLongPress = { setupOpen = true }) },
            contentAlignment = Alignment.Center,
        ) {
            VhsText("⚙", 20f, color = Vhs.dim.copy(alpha = 0.35f), fringe = false)
        }

        if (setupOpen) SetupScreen(booth, onClose = { setupOpen = false }, requestPermissions, exit)
    }
}

// MARK: - Idle

@Composable
private fun IdleScreen(booth: Booth) = CompositionLocalProvider(LocalOverPicture provides true) {
    Box(
        Modifier.fillMaxSize()
            .clickable(remember { MutableInteractionSource() }, null) { booth.start() },
    ) {
        OsdFrame(booth, "CAPTURE MODE", "${booth.layouts.size} FORMATS", "SNPBX-TAB")
        Column(Modifier.align(Alignment.Center), horizontalAlignment = Alignment.CenterHorizontally) {
            Logo(0.78f)
            Spacer(Modifier.height(u(56f)))
            Box(Modifier.width(u(900f)).height(u(190f)), contentAlignment = Alignment.Center) {
                Brackets(Modifier.fillMaxSize())
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    PulsingText("TAP TO START", 64f)
                    Spacer(Modifier.height(u(14f)))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        RecDot(Vhs.rec)
                        Spacer(Modifier.width(u(12f)))
                        VhsText("4×6 WAYBILL · 50×40 STICKER", 18f, color = Vhs.amber)
                    }
                }
            }
            Spacer(Modifier.height(u(40f)))
            VhsText(booth.settings.tagline, 26f, color = Vhs.phosphor.copy(alpha = 0.8f))
        }
        booth.notice?.let {
            LaunchedEffect(it) { delay(4000); booth.notice = null }
            VhsText(it, 18f, Modifier.align(Alignment.BottomCenter).padding(bottom = u(60f)), color = Vhs.ok)
        }
    }
}

@Composable
private fun PulsingText(text: String, size: Float) {
    val a = remember { Animatable(0.45f) }
    LaunchedEffect(Unit) {
        while (true) {
            a.animateTo(1f, tween(900)); a.animateTo(0.45f, tween(900))
        }
    }
    VhsText(text, size, Modifier.alpha(a.value), tracking = 0.18f)
}

// MARK: - Format picker

@Composable
private fun ChooseScreen(booth: Booth) {
    val choices = booth.layouts
    val thumbs by produceState<Map<String, Bitmap>>(emptyMap(), booth.settings, booth.templates) {
        value = withContext(Dispatchers.Default) {
            choices.associate { it.id to Renderer.preview(it, booth.settings, booth.branding) }
        }
    }
    Box(Modifier.fillMaxSize().background(Vhs.black.copy(alpha = 0.93f))) {
        OsdFrame(booth, "MENU", "SELECT", "FORMAT")
        Column(Modifier.fillMaxSize().padding(top = u(70f), bottom = u(40f)), horizontalAlignment = Alignment.CenterHorizontally) {
            VhsText("CHOOSE YOUR PRINT", 44f)
            Spacer(Modifier.height(u(10f)))
            VhsText("TAP A FORMAT TO BEGIN", 17f, color = Vhs.amber)
            Spacer(Modifier.height(u(34f)))
            Row(horizontalArrangement = Arrangement.spacedBy(u(if (choices.size > 3) 22f else 36f)), verticalAlignment = Alignment.Bottom) {
                choices.forEach { l -> FormatCard(l, thumbs[l.id], compact = choices.size > 3) { booth.choose(l) } }
            }
            Spacer(Modifier.weight(1f))
            OsdButton("◀ BACK", size = 18f, padV = 12f) { booth.finish() }
        }
    }
}

@Composable
private fun FormatCard(l: PrintTemplate, thumb: Bitmap?, compact: Boolean, onClick: () -> Unit) {
    val source = remember { MutableInteractionSource() }
    val w = if (compact) 238f else 300f
    Column(
        Modifier.width(u(w))
            .border(u(2f), Vhs.dim.copy(alpha = 0.6f))
            .background(Vhs.field.copy(alpha = 0.8f))
            .clickable(source, null, onClick = onClick)
            .padding(u(18f)),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        BoxWithConstraints(Modifier.fillMaxWidth().height(u(if (compact) 330f else 380f)), contentAlignment = Alignment.Center) {
            if (thumb != null) PaperImage(thumb, maxWidth, maxHeight)
        }
        Spacer(Modifier.height(u(18f)))
        VhsText(l.name, if (l.name.length > 9) 22f else 30f)
        Spacer(Modifier.height(u(6f)))
        VhsText(l.shotsLabel, 16f, color = Vhs.amber)
        Spacer(Modifier.height(u(4f)))
        VhsText(l.label, 13f, color = Vhs.dim, fringe = false)
    }
}

/** A sheet drawn as paper: fitted to the box, true to its proportions. */
@Composable
fun PaperImage(sheet: Bitmap, maxW: androidx.compose.ui.unit.Dp, maxH: androidx.compose.ui.unit.Dp) {
    val r = sheet.width.toFloat() / sheet.height
    var w = maxW
    var h = w / r
    if (h > maxH) { h = maxH; w = h * r }
    Image(
        sheet.asImageBitmap(), null,
        Modifier.size(w, h).shadow(u(18f)).background(Color(0xFFF7F5EF)),
        contentScale = ContentScale.FillBounds,
    )
}

// MARK: - Shooting

@Composable
private fun ShootScreen(booth: Booth, p: Phase.Shooting) {
    val t = booth.template
    val aspect = t.slotForShot(p.shot - 1)?.let(t::physicalAspect) ?: 1f
    Box(Modifier.fillMaxSize()) {
        if (p is Phase.Captured) {
            Box(Modifier.fillMaxSize().background(Vhs.black))
        }
        // The framing guide: what the print keeps, with what it trims dimmed.
        Canvas(Modifier.fillMaxSize()) {
            val g = guideRect(size.width, size.height, aspect)
            val shade = Color.Black.copy(alpha = 0.62f)
            drawRect(shade, Offset.Zero, Size(size.width, g.top))
            drawRect(shade, Offset(0f, g.bottom), Size(size.width, size.height - g.bottom))
            drawRect(shade, Offset(0f, g.top), Size(g.left, g.height()))
            drawRect(shade, Offset(g.right, g.top), Size(size.width - g.right, g.height()))
            drawRect(Vhs.phosphor.copy(alpha = 0.55f), Offset(g.left, g.top), Size(g.width(), g.height()), style = Stroke(2f))
            val third = Vhs.phosphor.copy(alpha = 0.14f)
            for (k in 1..2) {
                drawLine(third, Offset(g.left + g.width() * k / 3, g.top), Offset(g.left + g.width() * k / 3, g.bottom), 1.5f)
                drawLine(third, Offset(g.left, g.top + g.height() * k / 3), Offset(g.right, g.top + g.height() * k / 3), 1.5f)
            }
        }

        if (p is Phase.Captured) {
            BoxWithConstraints(Modifier.fillMaxSize()) {
                val g = guideRect(maxWidth.value, maxHeight.value, aspect)
                Image(
                    p.photo.asImageBitmap(), null,
                    Modifier.padding(start = g.left.dp(), top = g.top.dp()).size(g.width().dp(), g.height().dp()),
                    contentScale = ContentScale.FillBounds,
                )
            }
            Box(
                Modifier.align(Alignment.BottomCenter).padding(bottom = u(110f))
                    .border(u(1.5f), Vhs.phosphor.copy(alpha = 0.4f)).background(Vhs.black.copy(alpha = 0.7f))
                    .padding(horizontal = u(26f), vertical = u(12f)),
            ) { VhsText("PHOTO STORED", 24f) }
        }

        val mode = if (p is Phase.Captured) "REVIEW" else "REC"
        OsdFrame(booth, mode, "PHOTO ${p.shot}/${p.of}", "${booth.template.name} · ${booth.template.label}", recording = true)

        if (p is Phase.Countdown) {
            Column(Modifier.align(Alignment.Center), horizontalAlignment = Alignment.CenterHorizontally) {
                VhsText("${p.n}", 260f, tracking = 0f)
                if (p.n == 1) VhsText("SMILE!", 34f, color = Vhs.amber)
            }
        }
        if (p is Phase.Flash) {
            val a = remember { Animatable(1f) }
            LaunchedEffect(p) { a.animateTo(0f, tween(320)) }
            Box(Modifier.fillMaxSize().alpha(a.value).background(Color.White))
        }
    }
}

private fun Float.dp() = androidx.compose.ui.unit.Dp(this)

// MARK: - Developing

@Composable
private fun DevelopingScreen(booth: Booth) {
    Box(Modifier.fillMaxSize().background(Vhs.black)) {
        OsdFrame(booth, "PLAY ▶", booth.template.shotsLabel, booth.template.label)
        Column(Modifier.align(Alignment.Center), horizontalAlignment = Alignment.CenterHorizontally) {
            PulsingText("DEVELOPING", 54f)
            Spacer(Modifier.height(u(14f)))
            VhsText("PREPARING YOUR ${booth.template.label}", 18f, color = Vhs.amber)
        }
    }
}

// MARK: - Review, printing, done

@Composable
private fun PrintScreen(booth: Booth, sheet: Bitmap, p: Phase) {
    Box(Modifier.fillMaxSize().background(Vhs.black.copy(alpha = 0.96f))) {
        OsdFrame(booth, "PLAY ▶", booth.template.shotsLabel, booth.template.label, recording = p is Phase.Printing)
        Row(
            Modifier.fillMaxSize().padding(start = u(150f), end = u(120f), top = u(70f), bottom = u(70f)),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            BoxWithConstraints(Modifier.weight(1f).fillMaxHeight(), contentAlignment = Alignment.Center) {
                PaperImage(sheet, maxWidth * 0.92f, maxHeight)
            }
            Spacer(Modifier.width(u(50f)))
            Column(Modifier.width(u(420f)), verticalArrangement = Arrangement.spacedBy(u(20f))) {
                when (p) {
                    is Phase.Review -> ReviewControls(booth)
                    is Phase.Printing -> {
                        PulsingText("PRINTING", 50f)
                        VhsText("SENDING TO ${Printers.describe(booth.settings)}", 15f, color = Vhs.dim)
                        VhsText("${booth.copies} × ${booth.template.label}", 18f, color = Vhs.amber)
                    }
                    is Phase.Done -> if (p.ok) {
                        VhsText("TAKE YOUR PRINT", 40f, color = Vhs.ok)
                        VhsText("THANK YOU!", 22f)
                        Spacer(Modifier.height(u(10f)))
                        OsdButton("● PRINT ANOTHER", Modifier.fillMaxWidth(), dot = null) { booth.print() }
                        OsdButton("✓ FINISH", Modifier.fillMaxWidth(), color = Vhs.ok) { booth.finish() }
                        DigitalCopyCard(booth)
                    } else {
                        VhsText("PRINT FAILED", 40f, color = Vhs.rec)
                        VhsText(p.message.ifEmpty { "PRINTER DID NOT ANSWER" }, 15f, color = Vhs.amber, fringe = false)
                        VhsText("PLEASE ASK A HOST", 18f, color = Vhs.dim)
                        Spacer(Modifier.height(u(10f)))
                        OsdButton("↻ TRY AGAIN", Modifier.fillMaxWidth(), color = Vhs.rec) { booth.print() }
                        OsdButton("✓ FINISH", Modifier.fillMaxWidth()) { booth.finish() }
                    }
                    else -> {}
                }
            }
        }
    }
}

@Composable
private fun ReviewControls(booth: Booth) {
    VhsText("YOUR PRINT", 40f)
    VhsText("${booth.template.name} · ${booth.template.label}", 16f, color = Vhs.amber)
    Spacer(Modifier.height(u(6f)))
    if (booth.settings.maxCopies > 1) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            VhsText("COPIES", 20f, color = Vhs.dim, fringe = false)
            Spacer(Modifier.weight(1f))
            OsdButton("−", size = 26f, padH = 22f, padV = 8f) { booth.copies = (booth.copies - 1).coerceAtLeast(1) }
            Box(Modifier.width(u(72f)), contentAlignment = Alignment.Center) { VhsText("${booth.copies}", 32f) }
            OsdButton("+", size = 26f, padH = 22f, padV = 8f) {
                booth.copies = (booth.copies + 1).coerceAtMost(booth.settings.maxCopies)
            }
        }
    }
    OsdButton("PRINT", Modifier.fillMaxWidth(), color = Vhs.rec, size = 34f, dot = Vhs.rec, padV = 26f) { booth.print() }
    OsdButton("↺ RETAKE", Modifier.fillMaxWidth()) { booth.retake() }
    OsdButton("✕ NO PRINT, FINISH", Modifier.fillMaxWidth(), color = Vhs.dim, size = 17f) { booth.finish() }
    DigitalCopyCard(booth)
}

/** The same code that is on the print, for a guest who would rather scan the screen. */
@Composable
private fun DigitalCopyCard(booth: Booth) {
    val link = booth.sessionLink ?: return
    if (!booth.settings.showQR) return
    val qr = remember(link) { Qr.bitmap(link, 300) } ?: return
    Row(verticalAlignment = Alignment.CenterVertically) {
        Image(qr.asImageBitmap(), null, Modifier.size(u(128f)), filterQuality = androidx.compose.ui.graphics.FilterQuality.None)
        Spacer(Modifier.width(u(18f)))
        Column {
            VhsText("SCAN FOR YOUR", 15f, color = Vhs.amber)
            VhsText("DIGITAL COPY", 22f)
            Spacer(Modifier.height(u(4f)))
            VhsText("IT ARRIVES WHEN THE BOOTH UPLOADS", 11f, color = Vhs.dim, fringe = false)
        }
    }
}
