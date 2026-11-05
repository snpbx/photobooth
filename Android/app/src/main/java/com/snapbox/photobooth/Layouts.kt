package com.snapbox.photobooth

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.DashPathEffect
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Thermal heads are 203 dpi: 8 dots to the millimetre. */
const val DOTS_PER_MM = 8

enum class Paper(val label: String, val widthMm: Int, val heightMm: Int) {
    WAYBILL("4×6 WAYBILL", 100, 150),
    STICKER("50×40 STICKER", 50, 40);

    val widthDots get() = widthMm * DOTS_PER_MM
    val heightDots get() = heightMm * DOTS_PER_MM
}

/** The framing guide on screen and the crop taken from the camera are the same rectangle. */
fun guideRect(w: Float, h: Float, aspect: Float): RectF {
    var gh = h * 0.88f
    var gw = gh * aspect
    if (gw > w * 0.9f) {
        gw = w * 0.9f; gh = gw / aspect
    }
    return RectF((w - gw) / 2, (h - gh) / 2, (w + gw) / 2, (h + gh) / 2)
}

fun cropToGuide(frame: Bitmap, aspect: Float): Bitmap {
    val r = guideRect(frame.width.toFloat(), frame.height.toFloat(), aspect)
    return Bitmap.createBitmap(frame, r.left.toInt(), r.top.toInt(), r.width().toInt(), r.height().toInt())
}

/** Logos and stickers the operator imported, kept as PNGs so transparency survives. */
class Branding(ctx: Context) {
    val dir = File(ctx.filesDir, "branding").apply { mkdirs() }
    private val cache = HashMap<String, Bitmap?>()

    fun file(name: String) = File(dir, name)

    fun load(name: String): Bitmap? = synchronized(cache) {
        cache.getOrPut(name) { runCatching { BitmapFactory.decodeFile(file(name).path) }.getOrNull() }
    }

    fun import(bitmap: Bitmap): String {
        val name = "art-${System.currentTimeMillis()}.png"
        file(name).outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        return name
    }
}

/**
 * Draws a template onto a label, in the Mac booth's order: background, the
 * artwork that sits behind, the photographs, the artwork in front, then the
 * text, the border, the cutting line and last of all the code.
 *
 * `thermal` renders for the printer — photographs dithered, everything snapped
 * to pure black and white at 203 dpi, so the screen shows exactly what the head
 * will burn. Without it the same layout comes out in colour for the digital copy.
 */
object Renderer {
    data class Job(
        val settings: BoothSettings,
        val branding: Branding,
        val date: Date = Date(),
        val qr: String? = null,
        val thermal: Boolean = true,
        /** Digital copies are drawn larger than the label, so a phone shows them sharp. */
        val scale: Float = 1f,
    )

    fun session(t: PrintTemplate, photos: List<Bitmap>, job: Job): List<Bitmap> =
        (0 until t.labelsPerRun.coerceAtLeast(1)).map { label(t, photos, it, job) }

    fun label(t: PrintTemplate, photos: List<Bitmap>, index: Int, job: Job): Bitmap {
        val w = (t.paper.widthDots * job.scale).toInt()
        val h = (t.paper.heightDots * job.scale).toInt()
        val sheet = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val c = Canvas(sheet)
        val bg = parseColor(t.backgroundHex)
        val dark = luminance(bg) < 0.5f
        c.drawColor(if (job.thermal) (if (dark) Color.BLACK else Color.WHITE) else bg)
        val ink = if (dark) Color.WHITE else Color.BLACK
        fun r(n: NormRect) = RectF(n.x * w, n.y * h, n.right * w, n.bottom * h)

        val perLabel = t.slots.maxOfOrNull { it.photoIndex + 1 } ?: 0
        fun drawOverlays(behind: Boolean) {
            for (o in t.overlays.filter { it.behindPhotos == behind }) drawOverlay(c, o, r(o.rect), ink, job)
        }

        drawOverlays(behind = true)
        for (slot in t.slots) {
            val photo = photos.getOrNull(index * perLabel + slot.photoIndex)
            drawSlot(c, slot, r(slot.rect), photo, index * perLabel + slot.photoIndex, ink, job)
        }
        drawOverlays(behind = false)
        for (text in t.texts) drawText(c, text, r(text.rect), resolve(text.text, job, index, t.labelsPerRun), ink)

        if (t.border.enabled) {
            val b = t.border
            val line = (b.width * w).coerceAtLeast(1f)
            val inset = b.inset * w + line / 2
            val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = ink; style = Paint.Style.STROKE; strokeWidth = line }
            c.drawRoundRect(RectF(inset, inset, w - inset, h - inset), b.cornerRadius * w, b.cornerRadius * w, p)
        }
        t.cutGuide?.let { drawCut(c, it, w.toFloat(), h.toFloat(), ink) }

        val lastLabel = index == t.labelsPerRun - 1
        if (!job.qr.isNullOrEmpty() && (!t.qrOnLastLabelOnly || lastLabel)) {
            for (q in t.qrBoxes) Qr.draw(c, job.qr, r(q.rect))
        }

        if (job.thermal) Thermal.threshold(sheet)
        return sheet
    }

    /** Several labels one under another, as they come off the roll. */
    fun strip(labels: List<Bitmap>, gap: Int = 14, gapColor: Int = Color.rgb(214, 210, 200)): Bitmap {
        if (labels.size == 1) return labels[0]
        val w = labels.maxOf { it.width }
        val h = labels.sumOf { it.height } + gap * (labels.size - 1)
        val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val c = Canvas(out)
        c.drawColor(gapColor)
        var y = 0
        for (b in labels) {
            c.drawBitmap(b, 0f, y.toFloat(), null)
            y += b.height + gap
        }
        return out
    }

    fun preview(t: PrintTemplate, s: BoothSettings, branding: Branding) =
        strip(session(t, emptyList(), Job(s, branding, qr = "https://snapbox.example/s/preview/")))

    // MARK: - Pieces

    private fun drawSlot(c: Canvas, slot: TemplateSlot, rect: RectF, photo: Bitmap?, number: Int, ink: Int, job: Job) {
        val w = rect.width().toInt().coerceAtLeast(1)
        val h = rect.height().toInt().coerceAtLeast(1)
        val src = photo ?: placeholder(w, h, number)
        var img = if (slot.cropMode == CropMode.FILL) centerCrop(src, w, h) else fit(src, w, h)
        if (job.thermal) img = Thermal.ditherPhoto(img, job.settings.brightness, job.settings.dither)

        c.save()
        c.rotate(slot.rotation, rect.centerX(), rect.centerY())
        val radius = slot.cornerRadius * minOf(rect.width(), rect.height())
        if (radius > 0) c.clipPath(Path().apply { addRoundRect(rect, radius, radius, Path.Direction.CW) })
        c.drawBitmap(img, rect.left, rect.top, null)
        if (slot.outline) {
            val stroke = (3f * job.scale)
            val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = ink; style = Paint.Style.STROKE; strokeWidth = stroke }
            val inner = RectF(rect).apply { inset(stroke / 2, stroke / 2) }
            c.drawRoundRect(inner, radius, radius, p)
        }
        c.restore()
    }

    private fun drawOverlay(c: Canvas, o: TemplateOverlay, rect: RectF, ink: Int, job: Job) {
        c.save()
        c.rotate(o.rotation, rect.centerX(), rect.centerY())
        if (o.file == Defaults.RULE) {
            c.drawRect(rect, Paint().apply { color = if (o.inverted) inverse(ink) else ink })
            c.restore()
            return
        }
        val art = job.branding.load(o.file)
        if (art == null) {
            // A missing file is shown, not silently dropped.
            val p = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = ink; style = Paint.Style.STROKE; strokeWidth = 2f
                pathEffect = DashPathEffect(floatArrayOf(8f, 6f), 0f)
            }
            c.drawRect(rect, p)
            c.restore()
            return
        }
        // Aspect-fit: the operator sized the box, and a squashed logo is worse than air around it.
        val scale = minOf(rect.width() / art.width, rect.height() / art.height)
        val dw = art.width * scale
        val dh = art.height * scale
        val dest = RectF(rect.centerX() - dw / 2, rect.centerY() - dh / 2, rect.centerX() + dw / 2, rect.centerY() + dh / 2)
        val paint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG).apply {
            alpha = (o.opacity.coerceIn(0f, 1f) * 255).toInt()
            if (o.inverted) colorFilter = ColorMatrixColorFilter(ColorMatrix(floatArrayOf(
                -1f, 0f, 0f, 0f, 255f, 0f, -1f, 0f, 0f, 255f, 0f, 0f, -1f, 0f, 255f, 0f, 0f, 0f, 1f, 0f,
            )))
        }
        if (job.thermal && o.dither) {
            // Photographic artwork: composite it over white, then dither like a photograph.
            val tmp = Bitmap.createBitmap(dw.toInt().coerceAtLeast(1), dh.toInt().coerceAtLeast(1), Bitmap.Config.ARGB_8888)
            Canvas(tmp).apply {
                drawColor(Color.WHITE)
                drawBitmap(art, null, RectF(0f, 0f, dw, dh), paint)
            }
            val d = Thermal.ditherPhoto(tmp, job.settings.brightness, job.settings.dither)
            c.drawBitmap(d, dest.left, dest.top, null)
        } else {
            c.drawBitmap(art, null, dest, paint)
        }
        c.restore()
    }

    private fun drawText(c: Canvas, t: TemplateText, rect: RectF, text: String, ink: Int) {
        if (text.isBlank()) return
        c.save()
        c.rotate(t.rotation, rect.centerX(), rect.centerY())
        if (t.inverted) c.drawRect(rect, Paint().apply { color = ink })
        val face = Typeface.create(if (t.mono) Typeface.MONOSPACE else Typeface.DEFAULT, if (t.bold) Typeface.BOLD else Typeface.NORMAL)
        val p = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            typeface = face
            color = if (t.inverted) inverse(ink) else ink
            letterSpacing = t.tracking
            textSize = rect.height() * 0.86f
        }
        val pad = if (t.inverted) rect.height() * 0.2f else 0f
        val room = rect.width() - pad * 2
        val measured = p.measureText(text)
        if (measured > room) p.textSize *= room / measured
        val fm = p.fontMetrics
        val baseline = rect.centerY() - (fm.ascent + fm.descent) / 2
        val x = when (t.align) {
            TextAlign.LEFT -> { p.textAlign = Paint.Align.LEFT; rect.left + pad }
            TextAlign.CENTRE -> { p.textAlign = Paint.Align.CENTER; rect.centerX() }
            TextAlign.RIGHT -> { p.textAlign = Paint.Align.RIGHT; rect.right - pad }
        }
        c.drawText(text, x, baseline, p)
        c.restore()
    }

    private fun drawCut(c: Canvas, g: CutGuide, w: Float, h: Float, ink: Int) {
        val long = maxOf(w, h)
        val p = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = ink; style = Paint.Style.STROKE; strokeWidth = (g.width * w).coerceAtLeast(1f)
            pathEffect = DashPathEffect(floatArrayOf(g.dash * long, g.gap * long), 0f)
        }
        if (g.vertical) {
            val x = g.position * w
            c.drawLine(x, g.inset * h, x, h - g.inset * h, p)
        } else {
            val y = g.position * h
            c.drawLine(g.inset * w, y, w - g.inset * w, y, p)
        }
    }

    fun resolve(text: String, job: Job, index: Int, of: Int): String {
        val s = job.settings
        return text
            .replace("{TITLE}", s.eventTitle)
            .replace("{FOOTER}", s.footer)
            .replace("{DATE}", SimpleDateFormat("dd.MM.yyyy", Locale.US).format(job.date))
            .replace("{TIME}", SimpleDateFormat("HH:mm", Locale.US).format(job.date))
            .replace("{DAY}", SimpleDateFormat("EEE", Locale.US).format(job.date))
            .replace("{N}", "${index + 1}")
            .replace("{OF}", "$of")
            .uppercase(Locale.US)
    }

    fun centerCrop(src: Bitmap, w: Int, h: Int): Bitmap {
        val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val scale = maxOf(w.toFloat() / src.width, h.toFloat() / src.height)
        val m = Matrix().apply {
            postScale(scale, scale)
            postTranslate((w - src.width * scale) / 2, (h - src.height * scale) / 2)
        }
        Canvas(out).drawBitmap(src, m, Paint(Paint.FILTER_BITMAP_FLAG))
        return out
    }

    private fun fit(src: Bitmap, w: Int, h: Int): Bitmap {
        val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val c = Canvas(out)
        c.drawColor(Color.WHITE)
        val scale = minOf(w.toFloat() / src.width, h.toFloat() / src.height)
        val m = Matrix().apply {
            postScale(scale, scale)
            postTranslate((w - src.width * scale) / 2, (h - src.height * scale) / 2)
        }
        c.drawBitmap(src, m, Paint(Paint.FILTER_BITMAP_FLAG))
        return out
    }

    /** A grey sitter with the shot's number, so a layout reads before anyone has stood in it. */
    private fun placeholder(w: Int, h: Int, i: Int): Bitmap {
        val b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val c = Canvas(b)
        val tone = 205 - (i % 4) * 14
        c.drawColor(Color.rgb(tone, tone, tone))
        val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(60, 60, 60) }
        val unit = minOf(w, h) / 10f
        val cx = w / 2f
        c.drawCircle(cx, h * 0.42f, unit * 1.9f, p)
        c.drawRoundRect(cx - unit * 3.6f, h * 0.42f + unit * 2.3f, cx + unit * 3.6f, h + unit * 3f, unit * 2.4f, unit * 2.4f, p)
        p.color = Color.WHITE
        p.textSize = unit * 1.6f
        p.typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
        c.drawText("${i + 1}", unit * 0.6f, unit * 2f, p)
        return b
    }

    private fun parseColor(hex: String) = runCatching { Color.parseColor(hex) }.getOrDefault(Color.WHITE)
    private fun luminance(c: Int) = (0.299f * Color.red(c) + 0.587f * Color.green(c) + 0.114f * Color.blue(c)) / 255f
    private fun inverse(c: Int) = if (c == Color.BLACK) Color.WHITE else Color.BLACK

    /** Calibration label: its outline, a grey ramp and the settings it was printed with. */
    fun testSheet(paper: Paper, s: BoothSettings): Bitmap {
        val w = paper.widthDots
        val h = paper.heightDots
        val sheet = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val c = Canvas(sheet)
        c.drawColor(Color.WHITE)
        val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.BLACK; style = Paint.Style.STROKE; strokeWidth = 4f }
        c.drawRect(2f, 2f, w - 2f, h - 2f, line)
        // The centre mark sits below the text, where the small label has room for it.
        val cy = if (paper == Paper.STICKER) h * 0.86f else h / 2f
        c.drawLine(w / 2f - 14, cy, w / 2f + 14, cy, line)
        c.drawLine(w / 2f, cy - 14, w / 2f, cy + 14, line)

        val ramp = Bitmap.createBitmap(w - 120, h / 10, Bitmap.Config.ARGB_8888)
        val rc = Canvas(ramp)
        for (x in 0 until ramp.width) {
            val v = 255 * x / ramp.width
            rc.drawLine(x.toFloat(), 0f, x.toFloat(), ramp.height.toFloat(), Paint().apply { color = Color.rgb(v, v, v) })
        }
        c.drawBitmap(Thermal.ditherPhoto(ramp, s.brightness, s.dither, autoLevels = false), 60f, h * 0.66f, null)

        val big = if (paper == Paper.STICKER) 30f else 64f
        val small = if (paper == Paper.STICKER) 15f else 28f
        val lines = listOf(
            "SNAPBOX TEST" to big,
            "${paper.widthMm} × ${paper.heightMm} MM · ${w}×${h} DOTS" to small,
            "${s.language.label} · DENSITY ${s.density}" to small,
            "SHIFT X ${signed(s.tune(paper).shiftX)} · Y ${signed(s.tune(paper).shiftY)} · GAP ${s.tune(paper).gapMm}" to small,
        )
        var y = if (paper == Paper.STICKER) h * 0.24f else h * 0.22f
        for ((text, size) in lines) {
            val p = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.BLACK; textSize = size; textAlign = Paint.Align.CENTER; letterSpacing = 0.06f
                typeface = Typeface.create(if (size == big) Typeface.DEFAULT else Typeface.MONOSPACE, Typeface.BOLD)
            }
            val m = p.measureText(text)
            // Clear of the rulers' numbers down both sides.
            if (m > w - 120f) p.textSize *= (w - 120f) / m
            c.drawText(text, w / 2f, y, p)
            y += size * 1.5f
        }
        drawRulers(c, w, h)
        Thermal.threshold(sheet)
        return sheet
    }

    /**
     * A millimetre ruler along every edge, numbered every 5 mm from that edge.
     * Whatever the printer cuts off, or leaves blank, can be read straight off
     * the label and typed into the shift.
     */
    private fun drawRulers(c: Canvas, w: Int, h: Int) {
        val p = Paint().apply { color = Color.BLACK; strokeWidth = 2f }
        val num = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.BLACK; textSize = 14f; typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
        }
        val wMm = w / DOTS_PER_MM
        val hMm = h / DOTS_PER_MM
        for (mm in 0..wMm) {
            val x = (mm * DOTS_PER_MM).toFloat().coerceAtMost(w - 1f)
            val len = if (mm % 5 == 0) 22f else 10f
            c.drawLine(x, 0f, x, len, p)
            c.drawLine(x, h - len, x, h.toFloat(), p)
            if (mm % 5 == 0 && mm in 1 until wMm) {
                num.textAlign = Paint.Align.CENTER
                c.drawText("$mm", x, 38f, num)
                c.drawText("$mm", x, h - 28f, num)
            }
        }
        for (mm in 0..hMm) {
            val y = (mm * DOTS_PER_MM).toFloat().coerceAtMost(h - 1f)
            val len = if (mm % 5 == 0) 22f else 10f
            c.drawLine(0f, y, len, y, p)
            c.drawLine(w - len, y, w.toFloat(), y, p)
            if (mm % 5 == 0 && mm in 1 until hMm) {
                num.textAlign = Paint.Align.LEFT
                c.drawText("$mm", 26f, y + 5f, num)
                num.textAlign = Paint.Align.RIGHT
                c.drawText("$mm", w - 26f, y + 5f, num)
            }
        }
    }

    private fun signed(v: Float) = (if (v >= 0) "+" else "") + "%.1f".format(Locale.US, v)
}
