package com.snapbox.photobooth

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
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

/** A photograph's place on the sheet, in printer dots. */
data class Slot(val x: Int, val y: Int, val w: Int, val h: Int) {
    val aspect get() = w.toFloat() / h
}

enum class PrintLayout(
    val id: String,
    val title: String,
    val subtitle: String,
    val paper: Paper,
    val slots: List<Slot>,
) {
    // 800 × 1200 dots. A 32-dot margin all round, the caption under the photographs.
    WAYBILL_CLASSIC(
        "waybill-classic", "CLASSIC", "1 SHOT", Paper.WAYBILL,
        listOf(Slot(32, 32, 736, 860)),
    ),
    WAYBILL_GRID(
        "waybill-grid", "GRID", "4 SHOTS", Paper.WAYBILL,
        listOf(
            Slot(32, 32, 360, 422), Slot(408, 32, 360, 422),
            Slot(32, 470, 360, 422), Slot(408, 470, 360, 422),
        ),
    ),
    WAYBILL_STRIP(
        "waybill-strip", "STRIP", "3 SHOTS", Paper.WAYBILL,
        listOf(Slot(32, 32, 736, 276), Slot(32, 324, 736, 276), Slot(32, 616, 736, 276)),
    ),

    // 400 × 320 dots — small enough that the caption is one line and a date.
    STICKER(
        "sticker", "STICKER", "1 SHOT", Paper.STICKER,
        listOf(Slot(12, 12, 376, 248)),
    );

    val shots get() = slots.size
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

/**
 * Draws a sheet at the printer's own resolution and returns it already in one bit:
 * every pixel is pure black or pure white, so the screen shows exactly what the
 * head will burn and the encoder has nothing left to decide.
 */
object SheetRenderer {
    private val black = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.BLACK }

    fun render(layout: PrintLayout, photos: List<Bitmap>, s: BoothSettings, date: Date = Date()): Bitmap {
        val p = layout.paper
        val sheet = Bitmap.createBitmap(p.widthDots, p.heightDots, Bitmap.Config.ARGB_8888)
        val c = Canvas(sheet)
        c.drawColor(Color.WHITE)

        layout.slots.forEachIndexed { i, slot ->
            val src = photos.getOrNull(i) ?: placeholder(slot.w, slot.h, i)
            val fitted = centerCrop(src, slot.w, slot.h)
            c.drawBitmap(Thermal.ditherPhoto(fitted, s.brightness, s.dither), slot.x.toFloat(), slot.y.toFloat(), null)
            val stroke = Paint(black).apply { style = Paint.Style.STROKE; strokeWidth = 3f }
            c.drawRect(slot.x + 1.5f, slot.y + 1.5f, slot.x + slot.w - 1.5f, slot.y + slot.h - 1.5f, stroke)
        }

        if (p == Paper.STICKER) stickerCaption(c, layout, s, date) else waybillCaption(c, layout, s, date)
        Thermal.threshold(sheet)
        return sheet
    }

    fun preview(layout: PrintLayout, s: BoothSettings) = render(layout, emptyList(), s)

    private fun waybillCaption(c: Canvas, layout: PrintLayout, s: BoothSettings, date: Date) {
        val bottom = layout.slots.maxOf { it.y + it.h }
        val w = Paper.WAYBILL.widthDots
        c.drawRect(32f, bottom + 26f, w - 32f, bottom + 30f, black)

        centered(c, s.eventTitle.uppercase(), w / 2f, bottom + 112f, 72f, Typeface.create(Typeface.DEFAULT, Typeface.BOLD), w - 64f, 0.02f)
        centered(c, s.footer.uppercase(), w / 2f, bottom + 170f, 30f, Typeface.create(Typeface.MONOSPACE, Typeface.BOLD), w - 64f, 0.12f)
        val stamp = "● REC  " + SimpleDateFormat("dd.MM.yyyy EEE  HH:mm", Locale.US).format(date).uppercase()
        centered(c, stamp, w / 2f, bottom + 230f, 24f, Typeface.MONOSPACE, w - 64f, 0.14f)
    }

    private fun stickerCaption(c: Canvas, layout: PrintLayout, s: BoothSettings, date: Date) {
        val bottom = layout.slots.maxOf { it.y + it.h }
        val w = Paper.STICKER.widthDots
        centered(c, s.eventTitle.uppercase(), w / 2f, bottom + 30f, 28f, Typeface.create(Typeface.DEFAULT, Typeface.BOLD), w - 24f, 0.02f)
        val stamp = SimpleDateFormat("dd.MM.yyyy", Locale.US).format(date)
        centered(c, stamp, w / 2f, bottom + 52f, 17f, Typeface.create(Typeface.MONOSPACE, Typeface.BOLD), w - 24f, 0.14f)
    }

    /** Centred text that shrinks rather than runs off the paper. */
    private fun centered(c: Canvas, text: String, cx: Float, baseline: Float, size: Float, face: Typeface, maxW: Float, tracking: Float) {
        if (text.isBlank()) return
        val paint = Paint(black).apply {
            typeface = face; textSize = size; letterSpacing = tracking; textAlign = Paint.Align.CENTER
        }
        val measured = paint.measureText(text)
        if (measured > maxW) paint.textSize = size * maxW / measured
        c.drawText(text, cx, baseline, paint)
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

    /** A grey sitter, so the format picker shows what a print will look like. */
    private fun placeholder(w: Int, h: Int, i: Int): Bitmap {
        val b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val c = Canvas(b)
        val tone = 196 - i * 10
        c.drawColor(Color.rgb(tone, tone, tone))
        val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(70, 70, 70) }
        val unit = minOf(w, h) / 10f
        val cx = w / 2f + (i - 1.5f) * unit * 0.6f
        c.drawCircle(cx, h * 0.42f, unit * 1.9f, p)
        c.drawRoundRect(cx - unit * 3.6f, h * 0.42f + unit * 2.3f, cx + unit * 3.6f, h + unit * 3f, unit * 2.4f, unit * 2.4f, p)
        return b
    }

    /** Calibration sheet: the outline of the label, a grey ramp and the settings it printed with. */
    fun testSheet(paper: Paper, s: BoothSettings): Bitmap {
        val w = paper.widthDots
        val h = paper.heightDots
        val sheet = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val c = Canvas(sheet)
        c.drawColor(Color.WHITE)
        val line = Paint(black).apply { style = Paint.Style.STROKE; strokeWidth = 4f }
        c.drawRect(2f, 2f, w - 2f, h - 2f, line)
        c.drawLine(w / 2f - 20, h / 2f, w / 2f + 20, h / 2f, line)
        c.drawLine(w / 2f, h / 2f - 20, w / 2f, h / 2f + 20, line)

        val ramp = Bitmap.createBitmap(w - 48, h / 8, Bitmap.Config.ARGB_8888)
        val rc = Canvas(ramp)
        for (x in 0 until ramp.width) {
            val v = 255 * x / ramp.width
            rc.drawLine(x.toFloat(), 0f, x.toFloat(), ramp.height.toFloat(), Paint().apply { color = Color.rgb(v, v, v) })
        }
        c.drawBitmap(Thermal.ditherPhoto(ramp, s.brightness, s.dither, autoLevels = false), 24f, h * 0.62f, null)

        val big = if (paper == Paper.STICKER) 30f else 64f
        val small = if (paper == Paper.STICKER) 15f else 28f
        val mono = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
        centered(c, "SNAPBOX TEST", w / 2f, h * 0.22f, big, Typeface.create(Typeface.DEFAULT, Typeface.BOLD), w - 32f, 0.02f)
        centered(c, "${paper.widthMm} × ${paper.heightMm} MM · ${w}×${h} DOTS", w / 2f, h * 0.22f + small * 1.8f, small, mono, w - 32f, 0.08f)
        centered(c, "${s.language.label} · DENSITY ${s.density} · GAP ${s.gapMm}MM", w / 2f, h * 0.22f + small * 3.3f, small, mono, w - 32f, 0.08f)
        Thermal.threshold(sheet)
        return sheet
    }
}
