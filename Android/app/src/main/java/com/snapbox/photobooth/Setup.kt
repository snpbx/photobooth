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
                Stepper("LABEL GAP MM", s.gapMm, 0..10) { set(s.copy(gapMm = it)) }
                Stepper("SHIFT RIGHT MM", s.offsetXmm, 0..20) { set(s.copy(offsetXmm = it)) }
                Stepper("SHIFT DOWN MM", s.offsetYmm, 0..20) { set(s.copy(offsetYmm = it)) }
                Toggle("ROTATE 180°", s.flip) { set(s.copy(flip = it)) }
                Line("TEST PRINT") {
                    Row(horizontalArrangement = Arrangement.spacedBy(u(10f)), verticalAlignment = Alignment.CenterVertically) {
                        Paper.entries.forEach { paper ->
                            Chip(paper.label, false) {
                                status = "SENDING…"
                                scope.launch { status = booth.testPrint(paper) }
                            }
                        }
                        VhsText(status, 14f, color = if (status.startsWith("FAILED")) Vhs.rec else Vhs.ok, fringe = false)
                    }
                }
            }

            Section("SESSION") {
                Line("FORMATS OFFERED") {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(u(10f)), verticalArrangement = Arrangement.spacedBy(u(10f))) {
                        PrintLayout.entries.forEach { l ->
                            val on = l.id in s.enabledLayouts
                            val name = if (l.paper == Paper.STICKER) l.paper.label else "${l.paper.label} ${l.title}"
                            Chip(name, on) {
                                val next = if (on) s.enabledLayouts - l.id else s.enabledLayouts + l.id
                                if (next.isNotEmpty()) set(s.copy(enabledLayouts = next))
                            }
                        }
                    }
                }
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
private fun Section(title: String, content: @Composable ColumnScope.() -> Unit) {
    Column(
        Modifier.fillMaxWidth().border(u(1.5f), Vhs.dim.copy(alpha = 0.35f)).padding(u(24f)),
        verticalArrangement = Arrangement.spacedBy(u(16f)),
    ) {
        VhsText(title, 18f, color = Vhs.amber)
        content()
    }
}

@Composable
private fun Line(label: String, control: @Composable () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.width(u(340f))) { VhsText(label, 15f, color = Vhs.dim, fringe = false) }
        Box(Modifier.weight(1f)) { control() }
    }
}

@Composable
private fun Chip(text: String, selected: Boolean, onClick: () -> Unit) {
    OsdButton(text, color = if (selected) Vhs.amber else Vhs.phosphor, size = 15f, selected = selected, padH = 18f, padV = 10f, onClick = onClick)
}

@Composable
private fun <T> Choice(label: String, options: List<T>, value: T, name: (T) -> String, onPick: (T) -> Unit) {
    Line(label) {
        Row(horizontalArrangement = Arrangement.spacedBy(u(10f))) {
            options.forEach { o -> Chip(name(o), o == value) { onPick(o) } }
        }
    }
}

@Composable
private fun Stepper(label: String, value: Int, range: IntRange, onChange: (Int) -> Unit) {
    Line(label) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Chip("−", false) { onChange((value - 1).coerceIn(range)) }
            Box(Modifier.width(u(80f)), contentAlignment = Alignment.Center) { VhsText("$value", 22f, fringe = false) }
            Chip("+", false) { onChange((value + 1).coerceIn(range)) }
        }
    }
}

@Composable
private fun Toggle(label: String, value: Boolean, onChange: (Boolean) -> Unit) {
    Line(label) {
        Row(horizontalArrangement = Arrangement.spacedBy(u(10f))) {
            Chip("ON", value) { onChange(true) }
            Chip("OFF", !value) { onChange(false) }
        }
    }
}

@Composable
private fun Field(label: String, value: String, keyboard: KeyboardType = KeyboardType.Text, onChange: (String) -> Unit) {
    Line(label) {
        BasicTextField(
            value = value,
            onValueChange = onChange,
            singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = keyboard),
            cursorBrush = SolidColor(Vhs.amber),
            textStyle = TextStyle(color = Vhs.phosphor, fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Bold, fontSize = us(18f)),
            modifier = Modifier.fillMaxWidth().border(u(1.5f), Vhs.phosphor.copy(alpha = 0.5f))
                .background(Vhs.black).padding(horizontal = u(16f), vertical = u(12f)),
        )
    }
}
