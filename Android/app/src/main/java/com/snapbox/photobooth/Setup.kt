package com.snapbox.photobooth

import android.content.Intent
import android.provider.Settings
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import kotlinx.coroutines.launch

/** The operator console: event text, the printer and how it is reached, and the session. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SetupScreen(booth: Booth, onClose: () -> Unit, requestPermissions: () -> Unit, exit: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val s = booth.settings
    fun set(n: BoothSettings) = booth.update(n)
    var status by remember { mutableStateOf("") }
    var refresh by remember { mutableIntStateOf(0) }
    var editing by remember { mutableStateOf<PrintTemplate?>(null) }
    var siteStatus by remember { mutableStateOf("") }

    editing?.let { t ->
        LayoutEditor(booth, t, onClose = { editing = null })
        return
    }

    Box(
        Modifier.fillMaxSize().background(Vhs.field)
            .clickable(remember { MutableInteractionSource() }, null) {},
    ) {
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState())
                .padding(horizontal = u(64f), vertical = u(36f)),
            verticalArrangement = Arrangement.spacedBy(u(22f)),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                RecDot(Vhs.amber, blink = false)
                Spacer(Modifier.width(u(14f)))
                VhsText("SETUP", 34f)
                Spacer(Modifier.weight(1f))
                OsdButton("✕ CLOSE", size = 18f, padV = 12f, onClick = onClose)
            }

            Section("EVENT") {
                Field("TITLE ON PRINT", s.eventTitle) { set(s.copy(eventTitle = it)) }
                Field("FOOTER LINE", s.footer) { set(s.copy(footer = it)) }
                Field("START SCREEN LINE", s.tagline) { set(s.copy(tagline = it)) }
            }

            Section("PRINTER") {
                Choice("CONNECTION", Link.entries, s.link, { it.label }) { set(s.copy(link = it)) }
                when (s.link) {
                    Link.USB -> {
                        val devices = remember(refresh) { Printers.usbDevices(ctx) }
                        Line("USB PORT") {
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(u(10f)), verticalArrangement = Arrangement.spacedBy(u(10f))) {
                                devices.forEach { d ->
                                    Chip("${d.name} · ${d.key}", s.usbDevice == d.key) { set(s.copy(usbDevice = d.key)) }
                                }
                                if (devices.isEmpty()) VhsText("NOTHING ON USB — PLUG THE PRINTER IN WITH AN OTG CABLE", 14f, color = Vhs.amber, fringe = false)
                                Chip("↻ REFRESH", false) { refresh++ }
                            }
                        }
                    }
                    Link.BLUETOOTH -> Line("PAIRED PRINTER") {
                        if (!Printers.hasBluetoothPermission(ctx)) {
                            Chip("ALLOW BLUETOOTH", false) { requestPermissions() }
                        } else {
                            val devices = remember(refresh) { Printers.bondedDevices(ctx) }
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(u(10f)), verticalArrangement = Arrangement.spacedBy(u(10f))) {
                                devices.forEach { d ->
                                    Chip(d.name, s.btAddress == d.key) { set(s.copy(btAddress = d.key, btName = d.name)) }
                                }
                                if (devices.isEmpty()) VhsText("NO PAIRED DEVICES", 14f, color = Vhs.amber, fringe = false)
                                Chip("PAIR NEW…", false) {
                                    ctx.startActivity(Intent(Settings.ACTION_BLUETOOTH_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                                }
                                Chip("↻ REFRESH", false) { refresh++ }
                            }
                        }
                    }
                    Link.WIFI -> {
                        Field("PRINTER IP", s.wifiHost, KeyboardType.Uri) { set(s.copy(wifiHost = it.trim())) }
                        Field("PORT", s.wifiPort.toString(), KeyboardType.Number) {
                            it.toIntOrNull()?.let { p -> set(s.copy(wifiPort = p.coerceIn(1, 65535))) }
                        }
                    }
                }
                Choice("LANGUAGE", Language.entries, s.language, { it.label }) { set(s.copy(language = it)) }
                Stepper("DARKNESS", s.density, 0..15) { set(s.copy(density = it)) }
                Stepper("PHOTO BRIGHTNESS", s.brightness, -4..4) { set(s.copy(brightness = it)) }
                Choice("DITHER", Dither.entries, s.dither, { it.label }) { set(s.copy(dither = it)) }
            }

            AlignmentSection(booth)

            LayoutLibrary(booth) { editing = it }

            Section("DIGITAL COPY") {
                VhsText("AS ON THE MAC BOOTH: PHOTOGRAPHS ON CLOUDINARY, A PAGE PER SESSION ON GITHUB PAGES, AND A CODE ON THE PRINT THAT OPENS IT. EITHER ONE ALONE WORKS TOO.",
                    13f, color = Vhs.dim, fringe = false)
                Toggle("UPLOAD SESSIONS", s.uploadEnabled) { set(s.copy(uploadEnabled = it)); booth.uploader.nudge() }
                Field("CLOUDINARY CLOUD NAME", s.cloudinaryCloud) { set(s.copy(cloudinaryCloud = it.trim())) }
                Field("UNSIGNED UPLOAD PRESET", s.cloudinaryPreset) { set(s.copy(cloudinaryPreset = it.trim())) }
                Field("CLOUDINARY FOLDER", s.cloudinaryFolder) { set(s.copy(cloudinaryFolder = it.trim())) }
                Field("GITHUB OWNER", s.pagesOwner) { set(s.copy(pagesOwner = it.trim())) }
                Field("GITHUB REPOSITORY", s.pagesRepo) { set(s.copy(pagesRepo = it.trim())) }
                Field("BRANCH", s.pagesBranch) { set(s.copy(pagesBranch = it.trim())) }
                Field("GITHUB TOKEN", s.pagesToken, KeyboardType.Password) { set(s.copy(pagesToken = it.trim())) }
                Field("SITE ADDRESS (OPTIONAL)", s.siteBase, KeyboardType.Uri) { set(s.copy(siteBase = it.trim())) }
                Field("PAGES FOLDER ON THE SITE", s.pagesPath) { set(s.copy(pagesPath = it.trim())) }
                Line("") {
                    VhsText("CODES OPEN " + (GalleryLinks.sessionUrl(s.copy(uploadEnabled = true), "<token>") ?: "— NOTHING SET UP YET"),
                        13f, color = Vhs.amber, fringe = false)
                }
                Field("SITE TITLE", s.siteTitle) { set(s.copy(siteTitle = it)) }
                Field("INSTAGRAM TO FOLLOW", s.instagramHandle) { set(s.copy(instagramHandle = it.trim())) }
                Field("FOOTER LINK", s.brandLink, KeyboardType.Uri) { set(s.copy(brandLink = it.trim())) }
                Stepper("DAYS PHOTOS STAY UP (NOTICE)", s.retentionDays, 0..90) { set(s.copy(retentionDays = it)) }
                Toggle("UPLOAD THE PHOTOGRAPHS", s.uploadOriginals) { set(s.copy(uploadOriginals = it)) }
                Toggle("UPLOAD THE PRINT", s.uploadPrint) { set(s.copy(uploadPrint = it)) }
                Toggle("MAKE A GIF", s.makeGif) { set(s.copy(makeGif = it)) }
                Toggle("UPLOAD THE GIF", s.uploadGif) { set(s.copy(uploadGif = it)) }
                Toggle("MAKE A SHORT VIDEO", s.makeVideo) { set(s.copy(makeVideo = it)) }
                Toggle("UPLOAD THE VIDEO", s.uploadVideo) { set(s.copy(uploadVideo = it)) }
                Line("QUEUE") {
                    Row(horizontalArrangement = Arrangement.spacedBy(u(10f)), verticalAlignment = Alignment.CenterVertically) {
                        VhsText("${booth.uploader.pending} WAITING · ${booth.uploader.status}", 14f, color = Vhs.phosphor, fringe = false)
                        Chip("UPLOAD NOW", false) { booth.uploader.nudge() }
                    }
                }
                booth.uploader.lastError?.let { Line("LAST ERROR") { VhsText(it, 13f, color = Vhs.rec, fringe = false) } }
                Line("CHECK") {
                    Row(horizontalArrangement = Arrangement.spacedBy(u(10f)), verticalAlignment = Alignment.CenterVertically) {
                        Chip("TEST CONNECTION", false) { siteStatus = "CHECKING…"; scope.launch { siteStatus = booth.uploader.test(booth.settings) } }
                        Chip("SET UP SITE", false) { siteStatus = "WRITING…"; scope.launch { siteStatus = booth.uploader.setUpSite(booth.settings) } }
                    }
                }
                if (siteStatus.isNotEmpty()) Line("") {
                    VhsText(siteStatus, 13f, color = if (siteStatus.startsWith("FAILED")) Vhs.rec else Vhs.ok, fringe = false)
                }
            }

            Section("GUEST CODE") {
                Toggle("PRINT THE CODE", s.printQR) { set(s.copy(printQR = it)) }
                Toggle("SHOW IT ON SCREEN", s.showQR) { set(s.copy(showQR = it)) }
                Choice("IT OPENS", QRTarget.entries, s.qrTarget, { it.label }) { set(s.copy(qrTarget = it)) }
                if (s.qrTarget == QRTarget.CUSTOM) Field("MY LINK", s.customQRLink, KeyboardType.Uri) { set(s.copy(customQRLink = it.trim())) }
                VhsText("WHERE THE CODE SITS IS PART OF EACH LAYOUT — MOVE IT IN THE LAYOUT EDITOR.", 13f, color = Vhs.dim, fringe = false)
            }

            Section("SESSION") {
                Choice("CAMERA", listOf(true, false), s.frontCamera, { if (it) "FRONT" else "BACK" }) { set(s.copy(frontCamera = it)) }
                Stepper("COUNTDOWN SECONDS", s.countdown, 1..10) { set(s.copy(countdown = it)) }
                Stepper("MOST COPIES A GUEST MAY ASK FOR", s.maxCopies, 1..10) { set(s.copy(maxCopies = it)) }
                Toggle("PRINT WITHOUT ASKING", s.autoPrint) { set(s.copy(autoPrint = it)) }
            }

            Section("BOOTH") {
                Line("PRINTS ARE ALSO SAVED TO") { VhsText("PICTURES/SNAPBOX", 16f, color = Vhs.dim, fringe = false) }
                Line("") { OsdButton("EXIT APP", color = Vhs.rec, size = 16f, padV = 10f, onClick = exit) }
            }
            Spacer(Modifier.height(u(40f)))
        }
    }
}

@Composable
internal fun Section(title: String, content: @Composable ColumnScope.() -> Unit) {
    Column(
        Modifier.fillMaxWidth().border(u(1.5f), Vhs.dim.copy(alpha = 0.35f)).padding(u(24f)),
        verticalArrangement = Arrangement.spacedBy(u(16f)),
    ) {
        VhsText(title, 18f, color = Vhs.amber)
        content()
    }
}

@Composable
internal fun Line(label: String, control: @Composable () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.width(u(340f))) { VhsText(label, 15f, color = Vhs.dim, fringe = false) }
        Box(Modifier.weight(1f)) { control() }
    }
}

@Composable
internal fun Chip(text: String, selected: Boolean, onClick: () -> Unit) {
    OsdButton(text, color = if (selected) Vhs.amber else Vhs.phosphor, size = 15f, selected = selected, padH = 18f, padV = 10f, onClick = onClick)
}

@Composable
internal fun <T> Choice(label: String, options: List<T>, value: T, name: (T) -> String, onPick: (T) -> Unit) {
    Line(label) {
        Row(horizontalArrangement = Arrangement.spacedBy(u(10f))) {
            options.forEach { o -> Chip(name(o), o == value) { onPick(o) } }
        }
    }
}

@Composable
internal fun Stepper(label: String, value: Int, range: IntRange, onChange: (Int) -> Unit) {
    Line(label) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Chip("−", false) { onChange((value - 1).coerceIn(range)) }
            Box(Modifier.width(u(80f)), contentAlignment = Alignment.Center) { VhsText("$value", 22f, fringe = false) }
            Chip("+", false) { onChange((value + 1).coerceIn(range)) }
        }
    }
}

@Composable
internal fun Toggle(label: String, value: Boolean, onChange: (Boolean) -> Unit) {
    Line(label) {
        Row(horizontalArrangement = Arrangement.spacedBy(u(10f))) {
            Chip("ON", value) { onChange(true) }
            Chip("OFF", !value) { onChange(false) }
        }
    }
}

@Composable
internal fun Field(label: String, value: String, keyboard: KeyboardType = KeyboardType.Text, onChange: (String) -> Unit) {
    Line(label) {
        BasicTextField(
            value = value,
            onValueChange = onChange,
            singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = keyboard),
            visualTransformation = if (keyboard == KeyboardType.Password) androidx.compose.ui.text.input.PasswordVisualTransformation()
            else androidx.compose.ui.text.input.VisualTransformation.None,
            cursorBrush = SolidColor(Vhs.amber),
            textStyle = TextStyle(color = Vhs.phosphor, fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Bold, fontSize = us(18f)),
            modifier = Modifier.fillMaxWidth().border(u(1.5f), Vhs.phosphor.copy(alpha = 0.5f))
                .background(Vhs.black).padding(horizontal = u(16f), vertical = u(12f)),
        )
    }
}

/**
 * Where each paper lands under the head. A 50 mm sticker roll sits in the middle
 * of a 4″ printer, so its picture has to start well in from the head's edge;
 * the calibration label carries millimetre rulers on every side, so whatever is
 * cut off or left blank can be read straight off it and typed in here.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AlignmentSection(booth: Booth) {
    val scope = rememberCoroutineScope()
    val s = booth.settings
    var paper by remember { mutableStateOf(Paper.STICKER) }
    var status by remember { mutableStateOf("") }
    val t = s.tune(paper)
    fun set(n: PaperTune) = booth.update(s.withTune(paper, n))
    fun mm(v: Float) = (if (v > 0) "+" else "") + "%.1f".format(java.util.Locale.US, v)

    Section("ALIGNMENT") {
        Choice("PAPER", Paper.entries, paper, { it.label }) { paper = it; status = "" }
        VhsText("PRINT THE CALIBRATION LABEL AND READ THE RULERS: IF 3 MM IS MISSING ON THE LEFT, SHIFT RIGHT +3. IF THE PICTURE STARTS PART-WAY DOWN THE LABEL, FIND THE GAP FIRST.",
            13f, color = Vhs.dim, fringe = false)
        Line("SHIFT ACROSS") {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(u(8f))) {
                Chip("−1", false) { set(t.copy(shiftX = t.shiftX - 1f)) }
                Chip("−0.5", false) { set(t.copy(shiftX = t.shiftX - 0.5f)) }
                Box(Modifier.width(u(150f)), contentAlignment = Alignment.Center) { VhsText("${mm(t.shiftX)} MM", 18f, fringe = false) }
                Chip("+0.5", false) { set(t.copy(shiftX = t.shiftX + 0.5f)) }
                Chip("+1", false) { set(t.copy(shiftX = t.shiftX + 1f)) }
            }
        }
        Line("SHIFT DOWN") {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(u(8f))) {
                Chip("−1", false) { set(t.copy(shiftY = t.shiftY - 1f)) }
                Chip("−0.5", false) { set(t.copy(shiftY = t.shiftY - 0.5f)) }
                Box(Modifier.width(u(150f)), contentAlignment = Alignment.Center) { VhsText("${mm(t.shiftY)} MM", 18f, fringe = false) }
                Chip("+0.5", false) { set(t.copy(shiftY = t.shiftY + 0.5f)) }
                Chip("+1", false) { set(t.copy(shiftY = t.shiftY + 1f)) }
            }
        }
        Line("QUICK PLACE") {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(u(8f)), verticalArrangement = Arrangement.spacedBy(u(8f))) {
                Chip("CENTRE ON ${s.headMm} MM HEAD", false) { set(t.copy(shiftX = (s.headMm - paper.widthMm) / 2f, shiftY = 0f)) }
                Chip("LEFT EDGE", false) { set(t.copy(shiftX = 0f, shiftY = 0f)) }
                Chip("RIGHT EDGE", false) { set(t.copy(shiftX = (s.headMm - paper.widthMm).toFloat(), shiftY = 0f)) }
            }
        }
        Line("GAP BETWEEN LABELS") {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(u(8f))) {
                Chip("−0.5", false) { set(t.copy(gapMm = (t.gapMm - 0.5f).coerceAtLeast(0f))) }
                Box(Modifier.width(u(100f)), contentAlignment = Alignment.Center) { VhsText("${t.gapMm} MM", 18f, fringe = false) }
                Chip("+0.5", false) { set(t.copy(gapMm = (t.gapMm + 0.5f).coerceAtMost(12f))) }
            }
        }
        Toggle("ROTATE 180°", t.flip) { set(t.copy(flip = it)) }
        Stepper("PRINT HEAD WIDTH MM", s.headMm, 48..120) { booth.update(s.copy(headMm = it)) }
        Line("PRINTER") {
            Row(horizontalArrangement = Arrangement.spacedBy(u(10f)), verticalAlignment = Alignment.CenterVertically) {
                Chip("CALIBRATION LABEL", false) { status = "SENDING…"; scope.launch { status = booth.testPrint(paper) } }
                Chip("FIND THE GAP", false) { status = "SENDING…"; scope.launch { status = booth.findGap(paper) } }
            }
        }
        if (status.isNotEmpty()) Line("") {
            VhsText(status, 14f, color = if (status.startsWith("FAILED")) Vhs.rec else Vhs.ok, fringe = false)
        }
    }
}
