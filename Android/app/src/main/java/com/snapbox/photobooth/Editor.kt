package com.snapbox.photobooth

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

private const val SAMPLE_QR = "https://snapbox.example/s/abcdefghjk/"

/** What a measurement is shown in. Everything is stored as a fraction whichever is chosen. */
enum class PlaceUnit(val label: String) { MM("MM"), PERCENT("%"), DOTS("DOTS") }

private enum class Kind { SLOT, OVERLAY, TEXT, QR }

// MARK: - Library

/** Every layout the booth has, in the order guests see them. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun LayoutLibrary(booth: Booth, onEdit: (PrintTemplate) -> Unit) {
    val list = booth.templates
    var confirmDelete by remember { mutableStateOf<String?>(null) }
    Section("LAYOUTS") {
        VhsText("THE FORMAT PICKER SHOWS THE LAYOUTS MARKED OFFERED, IN THIS ORDER.", 13f, color = Vhs.dim, fringe = false)
        list.forEachIndexed { i, t ->
            Row(
                Modifier.fillMaxWidth().border(u(1f), Vhs.dim.copy(alpha = 0.3f)).padding(u(12f)),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.width(u(330f))) {
                    VhsText(t.name, 18f, fringe = false, color = if (t.offered) Vhs.phosphor else Vhs.dim)
                    VhsText("${t.label} · ${t.shotsLabel}", 13f, color = Vhs.amber, fringe = false)
                }
                FlowRow(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(u(8f)), verticalArrangement = Arrangement.spacedBy(u(8f))) {
                    Chip("EDIT", false) { onEdit(t) }
                    Chip(if (t.offered) "OFFERED" else "HIDDEN", t.offered) {
                        booth.saveTemplates(list.map { if (it.id == t.id) it.copy(offered = !it.offered) else it })
                    }
                    Chip("▲", false) {
                        if (i > 0) booth.saveTemplates(list.toMutableList().apply { add(i - 1, removeAt(i)) })
                    }
                    Chip("▼", false) {
                        if (i < list.size - 1) booth.saveTemplates(list.toMutableList().apply { add(i + 1, removeAt(i)) })
                    }
                    Chip("DUPLICATE", false) {
                        val copy = t.copy(id = newId(), name = "${t.name} COPY", offered = false)
                        booth.saveTemplates(list.toMutableList().apply { add(i + 1, copy) })
                    }
                    Chip(if (confirmDelete == t.id) "SURE? DELETE" else "DELETE", confirmDelete == t.id) {
                        if (confirmDelete == t.id) {
                            booth.saveTemplates(list.filterNot { it.id == t.id })
                            confirmDelete = null
                        } else confirmDelete = t.id
                    }
                }
            }
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(u(10f)), verticalArrangement = Arrangement.spacedBy(u(10f))) {
            Paper.entries.forEach { p -> Chip("+ NEW ${p.label}", false) { onEdit(Defaults.blank(p)) } }
            Chip("RESTORE MISSING DEFAULTS", false) {
                val names = list.map { it.name }.toSet()
                booth.saveTemplates(list + Defaults.all().filter { it.name !in names })
            }
        }
    }
}

// MARK: - Editor

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun LayoutEditor(booth: Booth, original: PrintTemplate, onClose: () -> Unit) {
    val ctx = LocalContext.current
    var draft by remember { mutableStateOf(original) }
    var selection by remember { mutableStateOf<String?>(null) }
    var showGrid by remember { mutableStateOf(true) }
    var snapping by remember { mutableStateOf(true) }
    var divisions by remember { mutableIntStateOf(12) }
    var unit by remember { mutableStateOf(PlaceUnit.MM) }
    var dirty by remember { mutableStateOf(false) }
    var replacing by remember { mutableStateOf<String?>(null) }
    var confirmLeave by remember { mutableStateOf(false) }
    fun edit(t: PrintTemplate) { draft = t; dirty = true }

    // The canvas is the printer's own render, so what is edited is what prints.
    // A label later in a run is shown when the code only goes on the last one.
    val proof by produceState<Bitmap?>(null, draft, booth.settings) {
        delay(80)
        val index = if (draft.qrOnLastLabelOnly) draft.labelsPerRun - 1 else 0
        value = withContext(Dispatchers.Default) {
            Renderer.label(draft, emptyList(), index, Renderer.Job(booth.settings, booth.branding, qr = SAMPLE_QR))
        }
    }

    fun import(uri: Uri): Pair<String, Float>? = runCatching {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        ctx.contentResolver.openInputStream(uri).use { BitmapFactory.decodeStream(it, null, bounds) }
        var sample = 1
        while (maxOf(bounds.outWidth, bounds.outHeight) / sample > 2000) sample *= 2
        val bmp = ctx.contentResolver.openInputStream(uri).use {
            BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = sample })
        }!!
        booth.branding.import(bmp) to (bmp.height.toFloat() / bmp.width)
    }.getOrNull()

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        val got = uri?.let(::import) ?: return@rememberLauncherForActivityResult
        val (file, ratio) = got
        val target = replacing
        if (target != null) {
            edit(draft.copy(overlays = draft.overlays.map { if (it.id == target) it.copy(file = file) else it }))
        } else {
            val w = 0.4f
            val h = (w * ratio * draft.paper.widthMm / draft.paper.heightMm).coerceIn(0.03f, 0.9f)
            val o = TemplateOverlay(file = file, rect = NormRect.centred(w, h))
            edit(draft.copy(overlays = draft.overlays + o))
            selection = o.id
        }
        replacing = null
    }

    fun save() {
        val list = booth.templates
        booth.saveTemplates(if (list.any { it.id == draft.id }) list.map { if (it.id == draft.id) draft else it } else list + draft)
        dirty = false
    }

    Row(Modifier.fillMaxSize().background(Vhs.field).clickable(remember { MutableInteractionSource() }, null) {}) {
        // ---- The canvas
        BoxWithConstraints(Modifier.weight(1f).fillMaxHeight().background(Vhs.black).padding(start = u(28f), end = u(28f), top = u(28f), bottom = u(48f)), contentAlignment = Alignment.Center) {
            val ratio = draft.paper.widthMm.toFloat() / draft.paper.heightMm
            var w = maxWidth
            var h = w / ratio
            if (h > maxHeight) { h = maxHeight; w = h * ratio }
            Box(Modifier.size(w, h).background(Color.White)) {
                proof?.let { Image(it.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = ContentScale.FillBounds) }
                EditorCanvas(
                    draft = draft, selection = selection, showGrid = showGrid, divisions = divisions,
                    onSelect = { selection = it },
                    onChange = { edit(it) },
                    snap = { r, id, resize -> if (!snapping) r else if (resize) snapResized(draft, r, id, divisions) else snapMoved(draft, r, id, divisions) },
                    snapAngles = snapping,
                )
            }
            VhsText("${draft.paper.widthMm} × ${draft.paper.heightMm} MM" + if (draft.labelsPerRun > 1) " · LABEL ${if (draft.qrOnLastLabelOnly) draft.labelsPerRun else 1} OF ${draft.labelsPerRun}" else "",
                12f, Modifier.align(Alignment.BottomCenter).offset(y = u(34f)), color = Vhs.dim, fringe = false)
        }

        // ---- The inspector
        Column(
            Modifier.width(u(500f)).fillMaxHeight().verticalScroll(rememberScrollState()).padding(u(20f)),
            verticalArrangement = Arrangement.spacedBy(u(14f)),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                VhsText("LAYOUT EDITOR", 20f)
                Spacer(Modifier.weight(1f))
                if (confirmLeave) {
                    Chip("DISCARD", true) { onClose() }
                } else {
                    Chip("✕", false) { if (dirty) confirmLeave = true else onClose() }
                }
                Spacer(Modifier.width(u(8f)))
                OsdButton(if (dirty) "● SAVE" else "SAVED", color = if (dirty) Vhs.ok else Vhs.dim, size = 15f, padH = 16f, padV = 10f) {
                    save(); confirmLeave = false
                }
            }
            TextRow("NAME", draft.name) { edit(draft.copy(name = it.uppercase())) }

            Card("ADD") {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(u(8f)), verticalArrangement = Arrangement.spacedBy(u(8f))) {
                    Chip("PHOTO SLOT", false) {
                        val next = (draft.slots.maxOfOrNull { it.photoIndex } ?: -1) + 1
                        val s = TemplateSlot(rect = NormRect.centred(0.4f, 0.3f), photoIndex = next)
                        edit(draft.copy(slots = draft.slots + s)); selection = s.id
                    }
                    Chip("IMAGE…", false) { replacing = null; picker.launch("image/*") }
                    Chip("TEXT", false) {
                        val t = TemplateText(rect = NormRect.centred(0.7f, 0.07f))
                        edit(draft.copy(texts = draft.texts + t)); selection = t.id
                    }
                    Chip("BLACK BAR", false) {
                        val o = TemplateOverlay(file = Defaults.RULE, rect = NormRect.centred(0.8f, 0.006f))
                        edit(draft.copy(overlays = draft.overlays + o)); selection = o.id
                    }
                    Chip(if (draft.qrBoxes.isEmpty()) "QR CODE" else "ANOTHER QR", false) {
                        val side = 0.18f
                        val q = TemplateQR(rect = NormRect(0.78f - side / 2, 0.8f, side, side * draft.paper.widthMm / draft.paper.heightMm).clamped())
                        edit(draft.copy(qrBoxes = draft.qrBoxes + q)); selection = q.id
                    }
                    Chip(if (draft.cutGuide == null) "CUTTING LINE" else "NO CUTTING LINE", draft.cutGuide != null) {
                        edit(draft.copy(cutGuide = if (draft.cutGuide == null) CutGuide() else null))
                    }
                }
            }

            Card("GUIDES") {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(u(8f)), verticalArrangement = Arrangement.spacedBy(u(8f))) {
                    Chip("GRID", showGrid) { showGrid = !showGrid }
                    Chip("SNAP", snapping) { snapping = !snapping }
                    listOf(8, 12, 16, 24).forEach { d -> Chip("$d", divisions == d) { divisions = d } }
                }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(u(8f))) {
                    VhsText("MEASURE IN", 13f, color = Vhs.dim, fringe = false)
                    PlaceUnit.entries.forEach { p -> Chip(p.label, unit == p) { unit = p } }
                }
            }

            selection?.let { id ->
                val kind = kindOf(draft, id)
                if (kind != null) SelectedCard(draft, id, kind, unit, onChange = { edit(it) }, onSelect = { selection = it },
                    onReplace = { replacing = id; picker.launch("image/*") })
            }

            draft.cutGuide?.let { cut ->
                Card("CUTTING LINE") {
                    MiniRow("DIRECTION") {
                        Chip("DOWN", cut.vertical) { edit(draft.copy(cutGuide = cut.copy(vertical = true))) }
                        Chip("ACROSS", !cut.vertical) { edit(draft.copy(cutGuide = cut.copy(vertical = false))) }
                    }
                    Nudge("POSITION", "${(cut.position * 100).roundToInt()}%",
                        { edit(draft.copy(cutGuide = cut.copy(position = (cut.position - 0.01f).coerceIn(0.05f, 0.95f)))) },
                        { edit(draft.copy(cutGuide = cut.copy(position = (cut.position + 0.01f).coerceIn(0.05f, 0.95f)))) })
                    MiniRow("") { Chip("CENTRE", false) { edit(draft.copy(cutGuide = cut.copy(position = 0.5f))) } }
                }
            }

            Card("ON THE LABEL") {
                val rows = draft.slots.map { it.id to "PHOTO ${it.photoIndex + 1}" } +
                    draft.overlays.map { it.id to if (it.file == Defaults.RULE) "BLACK BAR" else "IMAGE" } +
                    draft.texts.map { it.id to "TEXT · ${it.text.take(18)}" } +
                    draft.qrBoxes.mapIndexed { i, q -> q.id to "QR CODE ${i + 1}" }
                if (rows.isEmpty()) VhsText("NOTHING PLACED YET", 13f, color = Vhs.dim, fringe = false)
                rows.forEach { (id, name) ->
                    Row(
                        Modifier.fillMaxWidth()
                            .background(if (selection == id) Vhs.amber.copy(alpha = 0.15f) else Color.Transparent)
                            .clickable { selection = id }.padding(vertical = u(6f), horizontal = u(8f)),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        VhsText(name, 14f, color = if (selection == id) Vhs.amber else Vhs.phosphor, fringe = false)
                        Spacer(Modifier.weight(1f))
                        rectOf(draft, id)?.let { r ->
                            VhsText("${fmt(r.w, unit, true, draft)}×${fmt(r.h, unit, false, draft)}", 12f, color = Vhs.dim, fringe = false)
                        }
                    }
                }
            }

            Card("LABEL") {
                MiniRow("BACKGROUND") {
                    Chip("WHITE", draft.backgroundHex != "#000000") { edit(draft.copy(backgroundHex = "#FFFFFF")) }
                    Chip("BLACK", draft.backgroundHex == "#000000") { edit(draft.copy(backgroundHex = "#000000")) }
                }
                MiniRow("BORDER") {
                    Chip("ON", draft.border.enabled) { edit(draft.copy(border = draft.border.copy(enabled = true))) }
                    Chip("OFF", !draft.border.enabled) { edit(draft.copy(border = draft.border.copy(enabled = false))) }
                }
                if (draft.border.enabled) {
                    val b = draft.border
                    Nudge("THICKNESS", pct(b.width), { edit(draft.copy(border = b.copy(width = (b.width - 0.002f).coerceIn(0.002f, 0.08f)))) },
                        { edit(draft.copy(border = b.copy(width = (b.width + 0.002f).coerceIn(0.002f, 0.08f)))) })
                    Nudge("INSET", pct(b.inset), { edit(draft.copy(border = b.copy(inset = (b.inset - 0.005f).coerceIn(0f, 0.15f)))) },
                        { edit(draft.copy(border = b.copy(inset = (b.inset + 0.005f).coerceIn(0f, 0.15f)))) })
                    Nudge("CORNERS", pct(b.cornerRadius), { edit(draft.copy(border = b.copy(cornerRadius = (b.cornerRadius - 0.005f).coerceIn(0f, 0.12f)))) },
                        { edit(draft.copy(border = b.copy(cornerRadius = (b.cornerRadius + 0.005f).coerceIn(0f, 0.12f)))) })
                }
                Nudge("LABELS IN A RUN", "${draft.labelsPerRun}",
                    { edit(draft.copy(labelsPerRun = (draft.labelsPerRun - 1).coerceIn(1, 8))) },
                    { edit(draft.copy(labelsPerRun = (draft.labelsPerRun + 1).coerceIn(1, 8))) })
                if (draft.labelsPerRun > 1) {
                    VhsText("EACH LABEL IN THE RUN TAKES THE NEXT PHOTOGRAPHS — ${draft.shots} SHOTS IN ALL.", 12f, color = Vhs.dim, fringe = false)
                    MiniRow("CODE ON") {
                        Chip("LAST LABEL", draft.qrOnLastLabelOnly) { edit(draft.copy(qrOnLastLabelOnly = true)) }
                        Chip("EVERY LABEL", !draft.qrOnLastLabelOnly) { edit(draft.copy(qrOnLastLabelOnly = false)) }
                    }
                }
                MiniRow("GUESTS SEE IT") {
                    Chip("OFFERED", draft.offered) { edit(draft.copy(offered = true)) }
                    Chip("HIDDEN", !draft.offered) { edit(draft.copy(offered = false)) }
                }
                VhsText("${draft.slots.size} SLOT(S) · ${draft.shots} PHOTO(S) PER SESSION", 12f, color = Vhs.dim, fringe = false)
            }
            Spacer(Modifier.height(u(30f)))
        }
    }
}

// MARK: - Canvas

@Composable
private fun EditorCanvas(
    draft: PrintTemplate,
    selection: String?,
    showGrid: Boolean,
    divisions: Int,
    onSelect: (String?) -> Unit,
    onChange: (PrintTemplate) -> Unit,
    snap: (NormRect, String, Boolean) -> NormRect,
    snapAngles: Boolean,
) {
    // Gestures run in their own coroutine; they read the latest state through these.
    val latest = remember { arrayOfNulls<Any>(2) }
    latest[0] = draft
    latest[1] = selection
    @Suppress("UNCHECKED_CAST")
    fun t() = latest[0] as PrintTemplate
    fun sel() = latest[1] as String?

    val handle = with(androidx.compose.ui.platform.LocalDensity.current) { u(26f).toPx() }
    val lift = handle * 1.8f

    Canvas(
        Modifier.fillMaxSize()
            .pointerInput(Unit) {
                detectTapGestures { p -> onSelect(hitTest(t(), p, Size(size.width.toFloat(), size.height.toFloat()))) }
            }
            .pointerInput(Unit) {
                var mode = 0
                var id: String? = null
                var start = NormRect()
                var acc = Offset.Zero
                detectDragGestures(
                    onDragStart = { p ->
                        val sz = Size(size.width.toFloat(), size.height.toFloat())
                        acc = Offset.Zero
                        mode = 0
                        val current = sel()
                        val r = current?.let { rectOf(t(), it) }
                        if (current != null && r != null) {
                            val box = px(r, sz)
                            val local = unrotate(p, Offset(box.centerX(), box.centerY()), rotOf(t(), current))
                            if (dist(local, Offset(box.right, box.bottom)) < handle * 1.5f) mode = 2
                            else if (kindOf(t(), current) != Kind.QR && dist(local, Offset(box.centerX(), box.top - lift)) < handle * 1.5f) mode = 3
                        }
                        if (mode == 0) {
                            val hit = hitTest(t(), p, sz)
                            onSelect(hit)
                            id = hit
                            if (hit != null) mode = 1
                        } else id = current
                        start = id?.let { rectOf(t(), it) } ?: NormRect()
                    },
                    onDrag = { change, delta ->
                        val target = id ?: return@detectDragGestures
                        change.consume()
                        acc += delta
                        val w = size.width.toFloat()
                        val h = size.height.toFloat()
                        when (mode) {
                            1 -> {
                                val r = NormRect(start.x + acc.x / w, start.y + acc.y / h, start.w, start.h).clamped()
                                onChange(withRect(t(), target, snap(r, target, false)))
                            }
                            2 -> {
                                val d = unturn(acc, rotOf(t(), target))
                                val r = NormRect(start.x, start.y, start.w + d.x / w, start.h + d.y / h).clamped()
                                onChange(withRect(t(), target, snap(r, target, true)))
                            }
                            3 -> {
                                val c = Offset((start.x + start.w / 2) * w, (start.y + start.h / 2) * h)
                                val p = change.position
                                var deg = normalisedAngle(Math.toDegrees(atan2((p.y - c.y).toDouble(), (p.x - c.x).toDouble())).toFloat() + 90f)
                                if (snapAngles) {
                                    val q = (deg / 15f).roundToInt() * 15f
                                    if (abs(q - deg) < 4f) deg = normalisedAngle(q)
                                }
                                onChange(withRotation(t(), target, deg))
                            }
                        }
                    },
                )
            },
    ) {
        val sz = size
        if (showGrid) {
            val short = minOf(draft.paper.widthMm, draft.paper.heightMm).toFloat()
            val cols = (divisions * draft.paper.widthMm / short).roundToInt().coerceAtLeast(1)
            val rows = (divisions * draft.paper.heightMm / short).roundToInt().coerceAtLeast(1)
            val g = Color(0xFF33D9FF).copy(alpha = 0.18f)
            for (i in 1 until cols) drawLine(g, Offset(sz.width * i / cols, 0f), Offset(sz.width * i / cols, sz.height), 1f)
            for (i in 1 until rows) drawLine(g, Offset(0f, sz.height * i / rows), Offset(sz.width, sz.height * i / rows), 1f)
            val mid = Color(0xFFFF2659).copy(alpha = 0.25f)
            drawLine(mid, Offset(sz.width / 2, 0f), Offset(sz.width / 2, sz.height), 1.5f)
            drawLine(mid, Offset(0f, sz.height / 2), Offset(sz.width, sz.height / 2), 1.5f)
        }
        for (id in allIds(draft)) {
            val r = rectOf(draft, id) ?: continue
            val box = px(r, sz)
            val selected = id == selection
            val colour = if (selected) Vhs.amber else Color(0xFF33D9FF).copy(alpha = 0.55f)
            rotate(rotOf(draft, id), Offset(box.centerX(), box.centerY())) {
                drawRect(colour, Offset(box.left, box.top), Size(box.width(), box.height()),
                    style = Stroke(if (selected) 3f else 1.5f, pathEffect = if (selected) null else PathEffect.dashPathEffect(floatArrayOf(8f, 6f))))
                if (selected) {
                    drawRect(Vhs.amber, Offset(box.right - handle / 2, box.bottom - handle / 2), Size(handle, handle))
                    if (kindOf(draft, id) != Kind.QR) {
                        drawLine(Vhs.amber, Offset(box.centerX(), box.top), Offset(box.centerX(), box.top - lift), 2f)
                        drawCircle(Vhs.amber, handle / 2, Offset(box.centerX(), box.top - lift))
                    }
                }
            }
        }
    }
}

// MARK: - Selected item

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SelectedCard(
    t: PrintTemplate, id: String, kind: Kind, unit: PlaceUnit,
    onChange: (PrintTemplate) -> Unit, onSelect: (String?) -> Unit, onReplace: () -> Unit,
) {
    val r = rectOf(t, id) ?: return
    val title = when (kind) {
        Kind.SLOT -> "PHOTO SLOT"; Kind.OVERLAY -> "IMAGE"; Kind.TEXT -> "TEXT"
        Kind.QR -> if (t.qrBoxes.size > 1) "QR CODE ${t.qrBoxes.indexOfFirst { it.id == id } + 1} OF ${t.qrBoxes.size}" else "QR CODE"
    }
    Card(title) {
        fun set(nr: NormRect) = onChange(withRect(t, id, nr.clamped()))
        val step = when (unit) { PlaceUnit.MM -> 1f; PlaceUnit.PERCENT -> 1f; PlaceUnit.DOTS -> 8f }
        Placement("ACROSS", r.x, true, t, unit, step) { set(r.copy(x = it)) }
        Placement("DOWN", r.y, false, t, unit, step) { set(r.copy(y = it)) }
        Placement("WIDTH", r.w, true, t, unit, step) { set(r.copy(w = it)) }
        Placement("HEIGHT", r.h, false, t, unit, step) { set(r.copy(h = it)) }
        if (kind != Kind.QR) {
            val rot = rotOf(t, id)
            Nudge("TURN", "${rot.roundToInt()}°", { onChange(withRotation(t, id, rot - 5f)) }, { onChange(withRotation(t, id, rot + 5f)) })
            MiniRow("QUARTER") {
                Chip("LEFT", false) { onChange(withRotation(t, id, rot - 90f)) }
                Chip("RIGHT", false) { onChange(withRotation(t, id, rot + 90f)) }
                Chip("STRAIGHT", rot == 0f) { onChange(withRotation(t, id, 0f)) }
            }
        }
        MiniRow("CENTRE") {
            Chip("ACROSS", false) { set(r.copy(x = (1 - r.w) / 2)) }
            Chip("DOWN", false) { set(r.copy(y = (1 - r.h) / 2)) }
        }

        when (kind) {
            Kind.SLOT -> {
                val s = t.slots.first { it.id == id }
                fun up(n: TemplateSlot) = onChange(t.copy(slots = t.slots.map { if (it.id == id) n else it }))
                Nudge("SHOWS PHOTO", "${s.photoIndex + 1}", { up(s.copy(photoIndex = (s.photoIndex - 1).coerceAtLeast(0))) },
                    { up(s.copy(photoIndex = (s.photoIndex + 1).coerceAtMost(11))) })
                MiniRow("FITTING") { CropMode.entries.forEach { m -> Chip(m.title, s.cropMode == m) { up(s.copy(cropMode = m)) } } }
                Nudge("CORNERS", pct(s.cornerRadius), { up(s.copy(cornerRadius = (s.cornerRadius - 0.02f).coerceIn(0f, 0.5f))) },
                    { up(s.copy(cornerRadius = (s.cornerRadius + 0.02f).coerceIn(0f, 0.5f))) })
                MiniRow("OUTLINE") {
                    Chip("ON", s.outline) { up(s.copy(outline = true)) }
                    Chip("OFF", !s.outline) { up(s.copy(outline = false)) }
                }
            }
            Kind.OVERLAY -> {
                val o = t.overlays.first { it.id == id }
                val i = t.overlays.indexOf(o)
                fun up(n: TemplateOverlay) = onChange(t.copy(overlays = t.overlays.map { if (it.id == id) n else it }))
                if (o.file != Defaults.RULE) {
                    Nudge("OPACITY", pct(o.opacity), { up(o.copy(opacity = (o.opacity - 0.1f).coerceIn(0.1f, 1f))) },
                        { up(o.copy(opacity = (o.opacity + 0.1f).coerceIn(0.1f, 1f))) })
                    MiniRow("DOTS") {
                        Chip("LOGO", !o.dither) { up(o.copy(dither = false)) }
                        Chip("PHOTO", o.dither) { up(o.copy(dither = true)) }
                    }
                }
                MiniRow("LAYER") {
                    Chip("BEHIND PHOTOS", o.behindPhotos) { up(o.copy(behindPhotos = !o.behindPhotos)) }
                    Chip("INVERT", o.inverted) { up(o.copy(inverted = !o.inverted)) }
                }
                MiniRow("ORDER") {
                    Chip("FORWARD", false) { if (i < t.overlays.size - 1) onChange(t.copy(overlays = t.overlays.toMutableList().apply { add(i + 1, removeAt(i)) })) }
                    Chip("BACK", false) { if (i > 0) onChange(t.copy(overlays = t.overlays.toMutableList().apply { add(i - 1, removeAt(i)) })) }
                    if (o.file != Defaults.RULE) Chip("REPLACE…", false, onReplace)
                }
            }
            Kind.TEXT -> {
                val x = t.texts.first { it.id == id }
                fun up(n: TemplateText) = onChange(t.copy(texts = t.texts.map { if (it.id == id) n else it }))
                TextRow("SAYS", x.text) { up(x.copy(text = it)) }
                MiniRow("ADD") {
                    listOf("{TITLE}", "{FOOTER}", "{DATE}", "{TIME}", "{N}/{OF}").forEach { tok ->
                        Chip(tok.trim('{', '}'), false) { up(x.copy(text = (x.text + " " + tok).trim())) }
                    }
                }
                MiniRow("FACE") {
                    Chip("SANS", !x.mono) { up(x.copy(mono = false)) }
                    Chip("MONO", x.mono) { up(x.copy(mono = true)) }
                    Chip("BOLD", x.bold) { up(x.copy(bold = !x.bold)) }
                    Chip("WHITE ON BLACK", x.inverted) { up(x.copy(inverted = !x.inverted)) }
                }
                MiniRow("ALIGN") { TextAlign.entries.forEach { a -> Chip(a.title, x.align == a) { up(x.copy(align = a)) } } }
                Nudge("SPACING", "${(x.tracking * 100).roundToInt()}", { up(x.copy(tracking = (x.tracking - 0.02f).coerceIn(-0.05f, 0.5f))) },
                    { up(x.copy(tracking = (x.tracking + 0.02f).coerceIn(-0.05f, 0.5f))) })
                VhsText("THE TEXT FILLS THE BOX'S HEIGHT AND SHRINKS TO FIT ITS WIDTH.", 11f, color = Vhs.dim, fringe = false)
            }
            Kind.QR -> {
                VhsText("EVERY CODE CARRIES THE SAME ADDRESS. IT IS DRAWN SQUARE INSIDE ITS BOX.", 11f, color = Vhs.dim, fringe = false)
                // How many printer dots each square of a real session code gets here.
                val sideDots = minOf(r.w * t.paper.widthDots, r.h * t.paper.heightDots)
                val dots = (sideDots / (Qr.matrix(SAMPLE_QR).width + 2)).toInt()
                VhsText(
                    if (dots >= 3) "$dots DOTS A SQUARE — PHONES WILL READ IT" else "$dots DOT${if (dots == 1) "" else "S"} A SQUARE — TOO SMALL TO SCAN. MAKE IT AT LEAST ${((Qr.matrix(SAMPLE_QR).width + 2) * 3f / DOTS_PER_MM).toInt() + 1} MM.",
                    12f, color = if (dots >= 3) Vhs.ok else Vhs.rec, fringe = false,
                )
                if (t.qrBoxes.size > 1) {
                    Chip("MATCH THE OTHER SIDE", false) {
                        val split = t.cutGuide?.takeIf { it.vertical }?.position ?: 0.5f
                        val other = t.qrBoxes.first { it.id != id }
                        val mx = (2 * split - (other.rect.x + other.rect.w)).coerceIn(0f, 1f - other.rect.w)
                        onChange(withRect(t, id, other.rect.copy(x = mx)))
                    }
                }
            }
        }

        FlowRow(horizontalArrangement = Arrangement.spacedBy(u(8f))) {
            Chip("DUPLICATE", false) {
                val (n, newId) = duplicate(t, id)
                onChange(n); onSelect(newId)
            }
            Chip("REMOVE", false) {
                onChange(remove(t, id)); onSelect(null)
            }
        }
    }
}

// MARK: - Inspector furniture

@Composable
private fun Card(title: String, content: @Composable ColumnScope.() -> Unit) {
    Column(
        Modifier.fillMaxWidth().border(u(1.5f), Vhs.dim.copy(alpha = 0.35f)).padding(u(14f)),
        verticalArrangement = Arrangement.spacedBy(u(10f)),
    ) {
        VhsText(title, 15f, color = Vhs.amber)
        content()
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun MiniRow(label: String, content: @Composable () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.width(u(120f))) { VhsText(label, 12f, color = Vhs.dim, fringe = false) }
        FlowRow(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(u(8f)), verticalArrangement = Arrangement.spacedBy(u(8f))) { content() }
    }
}

@Composable
private fun Nudge(label: String, value: String, minus: () -> Unit, plus: () -> Unit) {
    MiniRow(label) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Chip("−", false, minus)
            Box(Modifier.width(u(86f)), contentAlignment = Alignment.Center) { VhsText(value, 16f, fringe = false) }
            Chip("+", false, plus)
        }
    }
}

/** One measurement, typed or nudged, in whichever unit is showing. */
@Composable
private fun Placement(label: String, frac: Float, across: Boolean, t: PrintTemplate, unit: PlaceUnit, step: Float, onSet: (Float) -> Unit) {
    val span = span(unit, across, t)
    val shown = fmtNumber(frac * span)
    var text by remember(shown) { mutableStateOf(shown) }
    MiniRow(label) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Chip("−", false) { onSet((frac * span - step) / span) }
            BasicTextField(
                value = text,
                onValueChange = { v ->
                    text = v
                    v.replace(',', '.').toFloatOrNull()?.let { onSet(it / span) }
                },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                cursorBrush = SolidColor(Vhs.amber),
                textStyle = TextStyle(color = Vhs.phosphor, fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Bold, fontSize = us(15f)),
                modifier = Modifier.padding(horizontal = u(8f)).width(u(76f)).border(u(1f), Vhs.phosphor.copy(alpha = 0.4f))
                    .background(Vhs.black).padding(horizontal = u(8f), vertical = u(8f)),
            )
            VhsText(unit.label, 11f, color = Vhs.dim, fringe = false)
            Spacer(Modifier.width(u(8f)))
            Chip("+", false) { onSet((frac * span + step) / span) }
        }
    }
}

@Composable
private fun TextRow(label: String, value: String, onChange: (String) -> Unit) {
    MiniRow(label) {
        BasicTextField(
            value = value, onValueChange = onChange, singleLine = true,
            cursorBrush = SolidColor(Vhs.amber),
            textStyle = TextStyle(color = Vhs.phosphor, fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Bold, fontSize = us(15f)),
            modifier = Modifier.fillMaxWidth().border(u(1f), Vhs.phosphor.copy(alpha = 0.4f)).background(Vhs.black)
                .padding(horizontal = u(10f), vertical = u(9f)),
        )
    }
}

// MARK: - Template arithmetic

private fun allIds(t: PrintTemplate): List<String> =
    t.overlays.filter { it.behindPhotos }.map { it.id } + t.slots.map { it.id } +
        t.overlays.filterNot { it.behindPhotos }.map { it.id } + t.texts.map { it.id } + t.qrBoxes.map { it.id }

private fun kindOf(t: PrintTemplate, id: String): Kind? = when {
    t.slots.any { it.id == id } -> Kind.SLOT
    t.overlays.any { it.id == id } -> Kind.OVERLAY
    t.texts.any { it.id == id } -> Kind.TEXT
    t.qrBoxes.any { it.id == id } -> Kind.QR
    else -> null
}

private fun rectOf(t: PrintTemplate, id: String): NormRect? =
    t.slots.firstOrNull { it.id == id }?.rect ?: t.overlays.firstOrNull { it.id == id }?.rect
        ?: t.texts.firstOrNull { it.id == id }?.rect ?: t.qrBoxes.firstOrNull { it.id == id }?.rect

private fun rotOf(t: PrintTemplate, id: String): Float =
    t.slots.firstOrNull { it.id == id }?.rotation ?: t.overlays.firstOrNull { it.id == id }?.rotation
        ?: t.texts.firstOrNull { it.id == id }?.rotation ?: 0f

private fun withRect(t: PrintTemplate, id: String, r: NormRect) = t.copy(
    slots = t.slots.map { if (it.id == id) it.copy(rect = r) else it },
    overlays = t.overlays.map { if (it.id == id) it.copy(rect = r) else it },
    texts = t.texts.map { if (it.id == id) it.copy(rect = r) else it },
    qrBoxes = t.qrBoxes.map { if (it.id == id) it.copy(rect = r) else it },
)

private fun withRotation(t: PrintTemplate, id: String, deg: Float): PrintTemplate {
    val d = normalisedAngle(deg)
    return t.copy(
        slots = t.slots.map { if (it.id == id) it.copy(rotation = d) else it },
        overlays = t.overlays.map { if (it.id == id) it.copy(rotation = d) else it },
        texts = t.texts.map { if (it.id == id) it.copy(rotation = d) else it },
    )
}

private fun remove(t: PrintTemplate, id: String) = t.copy(
    slots = t.slots.filterNot { it.id == id }, overlays = t.overlays.filterNot { it.id == id },
    texts = t.texts.filterNot { it.id == id }, qrBoxes = t.qrBoxes.filterNot { it.id == id },
)

private fun duplicate(t: PrintTemplate, id: String): Pair<PrintTemplate, String> {
    val n = newId()
    fun moved(r: NormRect) = r.copy(x = r.x + 0.03f, y = r.y + 0.03f).clamped()
    t.slots.firstOrNull { it.id == id }?.let { return t.copy(slots = t.slots + it.copy(id = n, rect = moved(it.rect))) to n }
    t.overlays.firstOrNull { it.id == id }?.let { return t.copy(overlays = t.overlays + it.copy(id = n, rect = moved(it.rect))) to n }
    t.texts.firstOrNull { it.id == id }?.let { return t.copy(texts = t.texts + it.copy(id = n, rect = moved(it.rect))) to n }
    t.qrBoxes.firstOrNull { it.id == id }?.let { return t.copy(qrBoxes = t.qrBoxes + it.copy(id = n, rect = moved(it.rect))) to n }
    return t to id
}

/** Topmost first: the code, then text, then the artwork in front, the photographs, the artwork behind. */
private fun hitTest(t: PrintTemplate, p: Offset, sz: Size): String? {
    for (id in allIds(t).reversed()) {
        val r = rectOf(t, id) ?: continue
        val box = px(r, sz)
        val local = unrotate(p, Offset(box.centerX(), box.centerY()), rotOf(t, id))
        // A thin bar is hard to hit with a finger, so every box is at least a fingertip tall.
        val slack = maxOf(0f, (24f - box.height()) / 2)
        if (local.x in box.left..box.right && local.y in (box.top - slack)..(box.bottom + slack)) return id
    }
    return null
}

private fun px(r: NormRect, sz: Size) = android.graphics.RectF(r.x * sz.width, r.y * sz.height, r.right * sz.width, r.bottom * sz.height)

private fun unrotate(p: Offset, c: Offset, deg: Float): Offset {
    if (deg == 0f) return p
    val a = Math.toRadians(-deg.toDouble())
    val dx = p.x - c.x
    val dy = p.y - c.y
    return Offset((c.x + dx * cos(a) - dy * sin(a)).toFloat(), (c.y + dx * sin(a) + dy * cos(a)).toFloat())
}

/** A movement across the label, in the axes of something turned by `deg`. */
private fun unturn(d: Offset, deg: Float): Offset = unrotate(d, Offset.Zero, deg)

private fun dist(a: Offset, b: Offset) = (a - b).getDistance()

private fun span(unit: PlaceUnit, across: Boolean, t: PrintTemplate) = when (unit) {
    PlaceUnit.MM -> (if (across) t.paper.widthMm else t.paper.heightMm).toFloat()
    PlaceUnit.PERCENT -> 100f
    PlaceUnit.DOTS -> (if (across) t.paper.widthDots else t.paper.heightDots).toFloat()
}

private fun fmtNumber(v: Float) = if (abs(v - v.roundToInt()) < 0.05f) "${v.roundToInt()}" else "%.1f".format(v)
private fun fmt(frac: Float, unit: PlaceUnit, across: Boolean, t: PrintTemplate) = fmtNumber(frac * span(unit, across, t))
private fun pct(v: Float) = "${(v * 100).roundToInt()}%"

// MARK: - Snapping
//
// Within a hair of a line, take the line. Lines are the grid, the label's edges
// and middle, and the edges and centres of everything else on it — which is
// what makes two slots line up without either being typed.

private const val SNAP = 0.012f

private fun snapLines(t: PrintTemplate, across: Boolean, exclude: String, divisions: Int): List<Float> {
    val out = mutableListOf(0f, 0.5f, 1f)
    val short = minOf(t.paper.widthMm, t.paper.heightMm).toFloat()
    val count = (divisions * (if (across) t.paper.widthMm else t.paper.heightMm) / short).roundToInt().coerceAtLeast(1)
    for (i in 0..count) out += i.toFloat() / count
    for (id in allIds(t)) {
        if (id == exclude) continue
        val r = rectOf(t, id) ?: continue
        if (across) out += listOf(r.x, r.x + r.w / 2, r.right) else out += listOf(r.y, r.y + r.h / 2, r.bottom)
    }
    t.cutGuide?.let { if (it.vertical == across) out += it.position }
    return out
}

private fun nearest(v: Float, lines: List<Float>): Float? {
    var best: Float? = null
    var gap = SNAP
    for (l in lines) {
        val g = abs(l - v)
        if (g <= gap) { gap = g; best = l }
    }
    return best
}

/** Moving snaps by whichever edge is closest — left, middle or right — without being told which. */
private fun snapMoved(t: PrintTemplate, r: NormRect, id: String, divisions: Int): NormRect {
    val xs = snapLines(t, true, id, divisions)
    val ys = snapLines(t, false, id, divisions)
    fun best(edges: List<Float>, lines: List<Float>): Float {
        var delta = 0f
        var gap = Float.MAX_VALUE
        for (e in edges) nearest(e, lines)?.let { l -> if (abs(l - e) < gap) { gap = abs(l - e); delta = l - e } }
        return delta
    }
    val dx = best(listOf(r.x, r.x + r.w / 2, r.right), xs)
    val dy = best(listOf(r.y, r.y + r.h / 2, r.bottom), ys)
    return r.copy(x = r.x + dx, y = r.y + dy).clamped()
}

/** Resizing moves one corner, so only the far edges snap. */
private fun snapResized(t: PrintTemplate, r: NormRect, id: String, divisions: Int): NormRect {
    var out = r
    nearest(r.right, snapLines(t, true, id, divisions))?.let { out = out.copy(w = maxOf(0.01f, it - r.x)) }
    nearest(r.bottom, snapLines(t, false, id, divisions))?.let { out = out.copy(h = maxOf(0.003f, it - r.y)) }
    return out.clamped()
}
