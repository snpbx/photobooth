package com.snapbox.photobooth

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID

/**
 * A print the operator has arranged themselves, ported from the Mac booth's
 * PrintTemplate. Every rectangle is a fraction of the label — 0…1 on both axes,
 * origin top-left — so a layout keeps its proportions whatever the resolution.
 *
 * Two things are new on the tablet. Text boxes, because a thermal label has no
 * colour to carry a brand and the caption has to be drawn. And `labelsPerRun`:
 * a 50×40 sticker strip is four labels in a row off the roll, each the same
 * design and each taking the next photograph.
 */
data class PrintTemplate(
    val id: String = newId(),
    val name: String = "Untitled layout",
    val paper: Paper = Paper.WAYBILL,
    val backgroundHex: String = "#FFFFFF",
    val slots: List<TemplateSlot> = emptyList(),
    val overlays: List<TemplateOverlay> = emptyList(),
    val texts: List<TemplateText> = emptyList(),
    val qrBoxes: List<TemplateQR> = emptyList(),
    val border: TemplateBorder = TemplateBorder(),
    val cutGuide: CutGuide? = null,
    /** Labels printed one after another for a session. Each takes the next photographs. */
    val labelsPerRun: Int = 1,
    /** With several labels in a run, the guest code goes on the last one only. */
    val qrOnLastLabelOnly: Boolean = true,
    /** Shown to guests on the format picker. */
    val offered: Boolean = true,
    val subtitle: String = "",
) {
    /** Distinct photographs one label needs — two slots may share one. */
    val photosPerLabel get() = slots.map { it.photoIndex }.toSet().size.coerceAtLeast(if (slots.isEmpty()) 0 else 1)
    val shots get() = (slots.maxOfOrNull { it.photoIndex + 1 } ?: 0) * labelsPerRun.coerceAtLeast(1)

    /** The slot a given shot lands in, so the framing guide can match its shape. */
    fun slotForShot(shot: Int): TemplateSlot? {
        val per = slots.maxOfOrNull { it.photoIndex + 1 } ?: return null
        return slots.firstOrNull { it.photoIndex == shot % per } ?: slots.firstOrNull()
    }

    /** Width over height of a slot as it lands on paper, not as a fraction. */
    fun physicalAspect(slot: TemplateSlot) =
        (slot.rect.w * paper.widthMm) / (slot.rect.h * paper.heightMm).toFloat()

    val label get() = if (labelsPerRun > 1) "${paper.label} × $labelsPerRun" else paper.label
    val shotsLabel get() = if (shots == 1) "1 SHOT" else "$shots SHOTS"
}

data class NormRect(val x: Float = 0.1f, val y: Float = 0.1f, val w: Float = 0.3f, val h: Float = 0.2f) {
    /** Inside the label and above a floor, so a stray drag cannot lose something off the paper. */
    fun clamped(minSize: Float = 0.003f): NormRect {
        val cw = w.coerceIn(minSize, 1f)
        val ch = h.coerceIn(minSize, 1f)
        return NormRect(x.coerceIn(0f, 1f - cw), y.coerceIn(0f, 1f - ch), cw, ch)
    }

    val right get() = x + w
    val bottom get() = y + h

    companion object {
        fun centred(w: Float, h: Float) = NormRect((1 - w) / 2, (1 - h) / 2, w, h)
    }
}

enum class CropMode(val title: String) { FILL("FILL"), FIT("FIT") }

data class TemplateSlot(
    val id: String = newId(),
    val rect: NormRect = NormRect(),
    /** Which photograph fills it. Two slots may share one — a strip printed twice. */
    val photoIndex: Int = 0,
    /** A fraction of the slot's shorter side, so it scales with the slot. */
    val cornerRadius: Float = 0f,
    val cropMode: CropMode = CropMode.FILL,
    /** Degrees clockwise about the slot's centre; `rect` stays the unturned one. */
    val rotation: Float = 0f,
    val outline: Boolean = true,
)

data class TemplateOverlay(
    val id: String = newId(),
    /** A PNG in the booth's branding folder. */
    val file: String = "",
    val rect: NormRect = NormRect(),
    val opacity: Float = 1f,
    val behindPhotos: Boolean = false,
    val rotation: Float = 0f,
    /** A logo drawn white for a dark screen is invisible on white paper. */
    val inverted: Boolean = false,
    /** Photographic artwork is dithered like a photograph; a logo is cut to black and white. */
    val dither: Boolean = false,
)

enum class TextAlign(val title: String) { LEFT("LEFT"), CENTRE("CENTRE"), RIGHT("RIGHT") }

data class TemplateText(
    val id: String = newId(),
    /** {TITLE}, {FOOTER}, {DATE}, {TIME} and {DAY} are filled in when the label is printed. */
    val text: String = "{TITLE}",
    val rect: NormRect = NormRect(0.1f, 0.8f, 0.8f, 0.08f),
    val bold: Boolean = true,
    val mono: Boolean = false,
    val align: TextAlign = TextAlign.CENTRE,
    val rotation: Float = 0f,
    /** White text on a black bar. */
    val inverted: Boolean = false,
    val tracking: Float = 0.04f,
)

data class TemplateQR(val id: String = newId(), val rect: NormRect = NormRect(0.72f, 0.84f, 0.2f, 0.13f))

data class TemplateBorder(
    val enabled: Boolean = false,
    /** Fractions of the label width, so the weight holds at any size. */
    val width: Float = 0.012f,
    val inset: Float = 0.02f,
    val cornerRadius: Float = 0.02f,
)

data class CutGuide(
    val vertical: Boolean = true,
    val position: Float = 0.5f,
    val width: Float = 0.004f,
    val dash: Float = 0.012f,
    val gap: Float = 0.010f,
    val inset: Float = 0.02f,
)

fun newId(): String = UUID.randomUUID().toString()

/** Degrees wrapped into (-180, 180], so a quarter turn left reads -90 and not 270. */
fun normalisedAngle(degrees: Float): Float {
    var d = degrees % 360f
    if (d > 180f) d -= 360f
    if (d <= -180f) d += 360f
    return if (d == 0f) 0f else d
}

// MARK: - Store

/**
 * The operator's layouts as one JSON file. The order in the file is the order
 * on the guests' format picker, so there is no separate position to keep in step.
 */
class TemplateStore(private val ctx: Context) {
    private val file = File(ctx.filesDir, "templates.json")

    /**
     * The tablet's library, brought up to date with the layouts bundled in the
     * APK. Layouts are designed on the Mac in Layout Studio and travel inside the
     * APK; when a new bundle arrives its layouts replace their own earlier copies
     * and take the bundle's order, while anything made on the tablet alone is
     * kept, after them.
     */
    fun load(): List<PrintTemplate> {
        val stored = read(file.takeIf { it.exists() }?.readText())
        val bundleText = runCatching { ctx.assets.open("layouts/templates.json").bufferedReader().use { it.readText() } }.getOrNull()
        val prefs = ctx.getSharedPreferences("booth", Context.MODE_PRIVATE)
        val stamp = bundleText?.hashCode()?.toString()
        if (bundleText != null && stamp != prefs.getString("layoutBundle", null)) {
            val bundled = read(bundleText)
            if (bundled.isNotEmpty()) {
                copyBundledArt()
                val ids = bundled.map { it.id }.toSet()
                val merged = bundled + stored.filterNot { it.id in ids }
                save(merged)
                prefs.edit().putString("layoutBundle", stamp).apply()
                return merged
            }
        }
        return stored.ifEmpty { Defaults.all().also(::save) }
    }

    private fun read(text: String?): List<PrintTemplate> = runCatching {
        val arr = JSONArray(text!!)
        (0 until arr.length()).map { TemplateJson.decode(arr.getJSONObject(it)) }
    }.getOrDefault(emptyList())

    /** Artwork the bundled layouts point at, copied beside the tablet's own. */
    private fun copyBundledArt() {
        val names = runCatching { ctx.assets.list("layouts/branding") }.getOrNull() ?: return
        val dir = File(ctx.filesDir, "branding").apply { mkdirs() }
        for (n in names) runCatching {
            ctx.assets.open("layouts/branding/$n").use { input -> File(dir, n).outputStream().use { input.copyTo(it) } }
        }
    }

    fun save(list: List<PrintTemplate>) {
        val arr = JSONArray()
        list.forEach { arr.put(TemplateJson.encode(it)) }
        val tmp = File(ctx.filesDir, "templates.json.tmp")
        tmp.writeText(arr.toString(2))
        tmp.renameTo(file)
    }
}

/** Lenient on the way in: a field added later must never make an older library unreadable. */
object TemplateJson {
    fun encode(t: PrintTemplate): JSONObject = JSONObject().apply {
        put("id", t.id); put("name", t.name); put("paper", t.paper.name); put("backgroundHex", t.backgroundHex)
        put("subtitle", t.subtitle)
        put("labelsPerRun", t.labelsPerRun); put("qrOnLastLabelOnly", t.qrOnLastLabelOnly); put("offered", t.offered)
        put("slots", JSONArray().apply {
            t.slots.forEach { s ->
                put(JSONObject().put("id", s.id).put("rect", rect(s.rect)).put("photoIndex", s.photoIndex)
                    .put("cornerRadius", s.cornerRadius.toDouble()).put("cropMode", s.cropMode.name)
                    .put("rotation", s.rotation.toDouble()).put("outline", s.outline))
            }
        })
        put("overlays", JSONArray().apply {
            t.overlays.forEach { o ->
                put(JSONObject().put("id", o.id).put("file", o.file).put("rect", rect(o.rect))
                    .put("opacity", o.opacity.toDouble()).put("behindPhotos", o.behindPhotos)
                    .put("rotation", o.rotation.toDouble()).put("inverted", o.inverted).put("dither", o.dither))
            }
        })
        put("texts", JSONArray().apply {
            t.texts.forEach { x ->
                put(JSONObject().put("id", x.id).put("text", x.text).put("rect", rect(x.rect)).put("bold", x.bold)
                    .put("mono", x.mono).put("align", x.align.name).put("rotation", x.rotation.toDouble())
                    .put("inverted", x.inverted).put("tracking", x.tracking.toDouble()))
            }
        })
        put("qrBoxes", JSONArray().apply { t.qrBoxes.forEach { q -> put(JSONObject().put("id", q.id).put("rect", rect(q.rect))) } })
        put("border", JSONObject().put("enabled", t.border.enabled).put("width", t.border.width.toDouble())
            .put("inset", t.border.inset.toDouble()).put("cornerRadius", t.border.cornerRadius.toDouble()))
        t.cutGuide?.let { c ->
            put("cutGuide", JSONObject().put("vertical", c.vertical).put("position", c.position.toDouble())
                .put("width", c.width.toDouble()).put("dash", c.dash.toDouble()).put("gap", c.gap.toDouble())
                .put("inset", c.inset.toDouble()))
        }
    }

    fun decode(j: JSONObject): PrintTemplate {
        val d = PrintTemplate()
        return PrintTemplate(
            id = j.optString("id", d.id),
            name = j.optString("name", d.name),
            paper = runCatching { Paper.valueOf(j.optString("paper")) }.getOrDefault(d.paper),
            backgroundHex = j.optString("backgroundHex", d.backgroundHex),
            subtitle = j.optString("subtitle", ""),
            labelsPerRun = j.optInt("labelsPerRun", 1).coerceIn(1, 12),
            qrOnLastLabelOnly = j.optBoolean("qrOnLastLabelOnly", true),
            offered = j.optBoolean("offered", true),
            slots = list(j, "slots") { s ->
                TemplateSlot(
                    id = s.optString("id", newId()), rect = rect(s.optJSONObject("rect")),
                    photoIndex = s.optInt("photoIndex", 0),
                    cornerRadius = s.optDouble("cornerRadius", 0.0).toFloat(),
                    cropMode = runCatching { CropMode.valueOf(s.optString("cropMode")) }.getOrDefault(CropMode.FILL),
                    rotation = s.optDouble("rotation", 0.0).toFloat(),
                    outline = s.optBoolean("outline", true),
                )
            },
            overlays = list(j, "overlays") { o ->
                TemplateOverlay(
                    id = o.optString("id", newId()), file = o.optString("file", ""), rect = rect(o.optJSONObject("rect")),
                    opacity = o.optDouble("opacity", 1.0).toFloat(), behindPhotos = o.optBoolean("behindPhotos", false),
                    rotation = o.optDouble("rotation", 0.0).toFloat(), inverted = o.optBoolean("inverted", false),
                    dither = o.optBoolean("dither", false),
                )
            },
            texts = list(j, "texts") { x ->
                TemplateText(
                    id = x.optString("id", newId()), text = x.optString("text", "{TITLE}"),
                    rect = rect(x.optJSONObject("rect")), bold = x.optBoolean("bold", true),
                    mono = x.optBoolean("mono", false),
                    align = runCatching { TextAlign.valueOf(x.optString("align")) }.getOrDefault(TextAlign.CENTRE),
                    rotation = x.optDouble("rotation", 0.0).toFloat(), inverted = x.optBoolean("inverted", false),
                    tracking = x.optDouble("tracking", 0.04).toFloat(),
                )
            },
            qrBoxes = list(j, "qrBoxes") { q -> TemplateQR(q.optString("id", newId()), rect(q.optJSONObject("rect"))) },
            border = j.optJSONObject("border")?.let { b ->
                TemplateBorder(
                    b.optBoolean("enabled", false), b.optDouble("width", 0.012).toFloat(),
                    b.optDouble("inset", 0.02).toFloat(), b.optDouble("cornerRadius", 0.02).toFloat(),
                )
            } ?: d.border,
            cutGuide = j.optJSONObject("cutGuide")?.let { c ->
                CutGuide(
                    c.optBoolean("vertical", true), c.optDouble("position", 0.5).toFloat(),
                    c.optDouble("width", 0.004).toFloat(), c.optDouble("dash", 0.012).toFloat(),
                    c.optDouble("gap", 0.010).toFloat(), c.optDouble("inset", 0.02).toFloat(),
                )
            },
        )
    }

    private fun rect(r: NormRect) = JSONObject().put("x", r.x.toDouble()).put("y", r.y.toDouble())
        .put("w", r.w.toDouble()).put("h", r.h.toDouble())

    private fun rect(j: JSONObject?): NormRect {
        if (j == null) return NormRect()
        return NormRect(
            j.optDouble("x", 0.1).toFloat(), j.optDouble("y", 0.1).toFloat(),
            j.optDouble("w", 0.3).toFloat(), j.optDouble("h", 0.2).toFloat(),
        ).clamped()
    }

    private fun <T> list(j: JSONObject, key: String, f: (JSONObject) -> T): List<T> {
        val arr = j.optJSONArray(key) ?: return emptyList()
        return (0 until arr.length()).mapNotNull { i -> arr.optJSONObject(i)?.let(f) }
    }
}

/** The layouts a fresh install opens with — every one of them editable. */
object Defaults {
    // Dots to fractions, so the defaults can be read in the units they were drawn in.
    private fun w(x: Int, y: Int, ww: Int, hh: Int) = NormRect(x / 800f, y / 1200f, ww / 800f, hh / 1200f)
    private fun s(x: Int, y: Int, ww: Int, hh: Int) = NormRect(x / 400f, y / 320f, ww / 400f, hh / 320f)

    private fun waybillCaption(bottom: Int, qr: Boolean = true): Pair<List<TemplateText>, List<TemplateQR>> {
        val textW = if (qr) 560 else 736
        val texts = listOf(
            TemplateText(text = "{TITLE}", rect = w(32, bottom + 34, textW, 80), bold = true,
                align = if (qr) TextAlign.LEFT else TextAlign.CENTRE, tracking = 0.02f),
            TemplateText(text = "{FOOTER}", rect = w(32, bottom + 124, textW, 34), bold = true, mono = true,
                align = if (qr) TextAlign.LEFT else TextAlign.CENTRE, tracking = 0.1f),
            TemplateText(text = "● REC  {DATE} {DAY}  {TIME}", rect = w(32, bottom + 172, textW, 26), bold = false,
                mono = true, align = if (qr) TextAlign.LEFT else TextAlign.CENTRE, tracking = 0.12f),
        )
        val boxes = if (qr) listOf(TemplateQR(rect = w(616, bottom + 28, 152, 152))) else emptyList()
        return texts to boxes
    }

    private fun divider(bottom: Int) = TemplateOverlay(file = RULE, rect = w(32, bottom + 16, 736, 4))

    fun classic(): PrintTemplate {
        val (t, q) = waybillCaption(892)
        return PrintTemplate(name = "CLASSIC", subtitle = "4×6 WAYBILL", paper = Paper.WAYBILL,
            slots = listOf(TemplateSlot(rect = w(32, 32, 736, 860))), texts = t, qrBoxes = q,
            overlays = listOf(divider(892)))
    }

    fun grid(): PrintTemplate {
        val (t, q) = waybillCaption(892)
        return PrintTemplate(name = "GRID", subtitle = "4×6 WAYBILL", paper = Paper.WAYBILL,
            slots = listOf(
                TemplateSlot(rect = w(32, 32, 360, 422), photoIndex = 0), TemplateSlot(rect = w(408, 32, 360, 422), photoIndex = 1),
                TemplateSlot(rect = w(32, 470, 360, 422), photoIndex = 2), TemplateSlot(rect = w(408, 470, 360, 422), photoIndex = 3),
            ), texts = t, qrBoxes = q, overlays = listOf(divider(892)))
    }

    fun strip(): PrintTemplate {
        val (t, q) = waybillCaption(892)
        return PrintTemplate(name = "STRIP", subtitle = "4×6 WAYBILL", paper = Paper.WAYBILL,
            slots = listOf(
                TemplateSlot(rect = w(32, 32, 736, 276), photoIndex = 0),
                TemplateSlot(rect = w(32, 324, 736, 276), photoIndex = 1),
                TemplateSlot(rect = w(32, 616, 736, 276), photoIndex = 2),
            ), texts = t, qrBoxes = q, overlays = listOf(divider(892)))
    }

    /**
     * Four 50×40 labels in a row: a shot on each, numbered like frames of film,
     * the code on the last one. Off the roll they read as a photo strip.
     *
     * The code is 14 mm across. A session address is about 33 squares wide, and
     * at 203 dpi anything under three dots a square is a code phones refuse.
     */
    fun stickerStrip() = PrintTemplate(
        name = "STICKER STRIP", subtitle = "4 × 50×40 STICKERS", paper = Paper.STICKER, labelsPerRun = 4,
        slots = listOf(TemplateSlot(rect = s(12, 12, 376, 196))),
        texts = listOf(
            TemplateText(text = "{TITLE}", rect = s(12, 222, 252, 40), bold = true, align = TextAlign.LEFT, tracking = 0.02f),
            TemplateText(text = "{DATE}  #{N}/{OF}", rect = s(12, 272, 252, 20), bold = true, mono = true,
                align = TextAlign.LEFT, tracking = 0.1f),
        ),
        qrBoxes = listOf(TemplateQR(rect = s(276, 208, 112, 112))),
    )

    /** The other reading of a sticker strip: four frames across one label, like film. */
    fun miniStrip() = PrintTemplate(
        name = "MINI STRIP", subtitle = "50×40 STICKER", paper = Paper.STICKER, offered = false,
        slots = (0 until 4).map { i -> TemplateSlot(rect = s(10 + i * 96, 10, 90, 192), photoIndex = i) },
        texts = listOf(
            TemplateText(text = "{TITLE}", rect = s(10, 222, 260, 40), bold = true, align = TextAlign.LEFT),
            TemplateText(text = "{DATE}", rect = s(10, 272, 260, 20), bold = true, mono = true, align = TextAlign.LEFT, tracking = 0.12f),
        ),
        qrBoxes = listOf(TemplateQR(rect = s(278, 208, 112, 112))),
    )

    fun all() = listOf(classic(), grid(), strip(), stickerStrip(), miniStrip())

    /** A blank to start from, for each paper. */
    fun blank(paper: Paper) = PrintTemplate(
        name = "NEW ${paper.label}", subtitle = paper.label, paper = paper, offered = false,
        slots = listOf(TemplateSlot(rect = NormRect.centred(0.8f, 0.6f).copy(y = 0.05f))),
        texts = listOf(TemplateText(rect = NormRect(0.1f, 0.75f, 0.8f, 0.08f))),
    )

    /** A built-in black rule the defaults use, so it can be moved or deleted like any image. */
    const val RULE = "@rule"
}
