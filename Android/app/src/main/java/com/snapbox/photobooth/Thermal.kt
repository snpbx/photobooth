package com.snapbox.photobooth

import android.graphics.Bitmap
import java.io.ByteArrayOutputStream
import kotlin.math.roundToInt
import kotlin.math.pow

/**
 * Turning a photograph into dots a thermal head can burn, and those dots into
 * the bytes the printer expects.
 */
object Thermal {
    private const val BLACK = 0xFF000000.toInt()
    private const val WHITE = 0xFFFFFFFF.toInt()

    /**
     * Grey, stretched, lightened and sharpened, then dithered. Thermal paper
     * spreads every dot a little, so midtones come out darker than they were:
     * the default gamma opens them up before the dither ever sees them.
     */
    fun ditherPhoto(src: Bitmap, brightness: Int, mode: Dither, autoLevels: Boolean = true): Bitmap {
        val w = src.width
        val h = src.height
        val px = IntArray(w * h)
        src.getPixels(px, 0, w, 0, 0, w, h)

        val lum = FloatArray(w * h)
        val hist = IntArray(256)
        for (i in px.indices) {
            val c = px[i]
            val l = 0.299f * ((c shr 16) and 0xFF) + 0.587f * ((c shr 8) and 0xFF) + 0.114f * (c and 0xFF)
            lum[i] = l
            hist[l.toInt().coerceIn(0, 255)]++
        }

        var lo = 0f
        var hi = 255f
        if (autoLevels) {
            lo = percentile(hist, px.size, 0.01f).toFloat()
            hi = percentile(hist, px.size, 0.99f).toFloat()
            if (hi - lo < 24) { lo = 0f; hi = 255f }
        }
        val gamma = (0.78f - brightness * 0.09f).coerceIn(0.35f, 1.6f)
        for (i in lum.indices) {
            val n = ((lum[i] - lo) / (hi - lo)).coerceIn(0f, 1f)
            lum[i] = 255f * n.pow(gamma)
        }

        // A light unsharp mask: dithering softens edges, this puts them back.
        val sharp = FloatArray(w * h)
        for (y in 0 until h) for (x in 0 until w) {
            val i = y * w + x
            val v = lum[i]
            val n = (if (x > 0) lum[i - 1] else v) + (if (x < w - 1) lum[i + 1] else v) +
                (if (y > 0) lum[i - w] else v) + (if (y < h - 1) lum[i + w] else v)
            sharp[i] = (v + 0.6f * (v - n / 4f)).coerceIn(0f, 255f)
        }

        when (mode) {
            Dither.ATKINSON -> atkinson(sharp, w, h)
            Dither.FLOYD -> floyd(sharp, w, h)
        }
        for (i in px.indices) px[i] = if (sharp[i] < 128f) BLACK else WHITE
        return Bitmap.createBitmap(px, w, h, Bitmap.Config.ARGB_8888)
    }

    private fun percentile(hist: IntArray, total: Int, p: Float): Int {
        val target = total * p
        var acc = 0
        for (v in 0..255) {
            acc += hist[v]
            if (acc >= target) return v
        }
        return 255
    }

    private fun atkinson(g: FloatArray, w: Int, h: Int) {
        for (y in 0 until h) for (x in 0 until w) {
            val i = y * w + x
            val old = g[i]
            val new = if (old < 128f) 0f else 255f
            g[i] = new
            val e = (old - new) / 8f
            add(g, w, h, x + 1, y, e); add(g, w, h, x + 2, y, e)
            add(g, w, h, x - 1, y + 1, e); add(g, w, h, x, y + 1, e); add(g, w, h, x + 1, y + 1, e)
            add(g, w, h, x, y + 2, e)
        }
    }

    private fun floyd(g: FloatArray, w: Int, h: Int) {
        for (y in 0 until h) for (x in 0 until w) {
            val i = y * w + x
            val old = g[i]
            val new = if (old < 128f) 0f else 255f
            g[i] = new
            val e = old - new
            add(g, w, h, x + 1, y, e * 7 / 16)
            add(g, w, h, x - 1, y + 1, e * 3 / 16)
            add(g, w, h, x, y + 1, e * 5 / 16)
            add(g, w, h, x + 1, y + 1, e / 16)
        }
    }

    private fun add(g: FloatArray, w: Int, h: Int, x: Int, y: Int, e: Float) {
        if (x in 0 until w && y < h) g[y * w + x] += e
    }

    /** Snaps antialiased text and lines to pure black and white, in place. */
    fun threshold(b: Bitmap) {
        val w = b.width
        val h = b.height
        val px = IntArray(w * h)
        b.getPixels(px, 0, w, 0, 0, w, h)
        for (i in px.indices) {
            val c = px[i]
            val l = (((c shr 16) and 0xFF) * 299 + ((c shr 8) and 0xFF) * 587 + (c and 0xFF) * 114) / 1000
            px[i] = if (l < 128) BLACK else WHITE
        }
        b.setPixels(px, 0, w, 0, 0, w, h)
    }

    /** One bit per dot, rows padded to whole bytes, most significant bit leftmost. */
    fun pack(b: Bitmap, blackIsOne: Boolean, rotate180: Boolean = false): Pair<Int, ByteArray> {
        val w = b.width
        val h = b.height
        val bpr = (w + 7) / 8
        val px = IntArray(w * h)
        b.getPixels(px, 0, w, 0, 0, w, h)
        val out = ByteArray(bpr * h) { if (blackIsOne) 0 else 0xFF.toByte() }
        for (y in 0 until h) for (x in 0 until w) {
            val src = if (rotate180) (h - 1 - y) * w + (w - 1 - x) else y * w + x
            val isBlack = (px[src] and 0xFF) < 128
            if (isBlack) {
                val i = y * bpr + x / 8
                val bit = 0x80 shr (x % 8)
                out[i] = if (blackIsOne) (out[i].toInt() or bit).toByte() else (out[i].toInt() and bit.inv()).toByte()
            }
        }
        return bpr to out
    }
}

/** The two dialects a thermal label printer is likely to speak. */
object PrinterJob {
    fun encode(sheet: Bitmap, paper: Paper, copies: Int, s: BoothSettings): ByteArray =
        encode(listOf(sheet), paper, copies, s)

    /**
     * A run of labels — one for most layouts, four for a sticker strip. A copy
     * is the whole run again, so a strip comes out in order every time rather
     * than as four of the first frame followed by four of the second.
     */
    fun encode(labels: List<Bitmap>, paper: Paper, copies: Int, s: BoothSettings): ByteArray = when (s.language) {
        Language.TSPL -> tspl(labels, paper, copies, s)
        Language.ESCPOS -> escpos(labels, paper, copies, s)
    }

    /**
     * TSPL: describe the label once, then for each one clear the buffer, send the
     * picture as a BITMAP and print it. In a TSPL bitmap a 0 bit burns a dot.
     *
     * The paper's shift moves the picture across and down the head. The label is
     * declared wide enough to reach the shifted picture's far edge, because some
     * printers clip everything outside SIZE — a 50 mm sticker centred on a 4″
     * head starts 27 mm in, and a 50 mm SIZE would cut it off entirely. A
     * negative shift crops the picture's own edge instead.
     */
    private fun tspl(labels: List<Bitmap>, paper: Paper, copies: Int, s: BoothSettings): ByteArray {
        val t = s.tune(paper)
        val dx = (t.shiftX * DOTS_PER_MM).roundToInt()
        val dy = (t.shiftY * DOTS_PER_MM).roundToInt()
        val packed = labels.map { val b = cropNegative(it, dx, dy); Thermal.pack(b, blackIsOne = false) to b.height }
        val out = ByteArrayOutputStream()
        fun cmd(line: String) = out.write("$line\r\n".toByteArray(Charsets.US_ASCII))
        header(::cmd, paper, s)
        cmd("DENSITY ${s.density.coerceIn(0, 15)}")
        cmd("SET TEAR ON")
        repeat(copies.coerceAtLeast(1)) {
            for ((p, height) in packed) {
                val (bpr, data) = p
                cmd("CLS")
                out.write("BITMAP ${maxOf(0, dx)},${maxOf(0, dy)},$bpr,$height,0,".toByteArray(Charsets.US_ASCII))
                out.write(data)
                out.write("\r\n".toByteArray(Charsets.US_ASCII))
                cmd("PRINT 1,1")
            }
        }
        return out.toByteArray()
    }

    private fun header(cmd: (String) -> Unit, paper: Paper, s: BoothSettings) {
        val t = s.tune(paper)
        cmd("SIZE ${mm(paper.widthMm + maxOf(0f, t.shiftX))} mm,${paper.heightMm} mm")
        cmd("GAP ${mm(t.gapMm)} mm,0 mm")
        cmd("DIRECTION ${if (t.flip) 0 else 1},0")
        cmd("REFERENCE 0,0")
        cmd("OFFSET 0 mm")
    }

    /**
     * Has the printer measure the gap between labels itself, then feed to the
     * start of the next one. After loading a new roll, this is what lines the
     * picture up with the label from top to bottom.
     */
    fun findGap(paper: Paper, s: BoothSettings): ByteArray = when (s.language) {
        Language.TSPL -> {
            val out = ByteArrayOutputStream()
            fun cmd(line: String) = out.write("$line\r\n".toByteArray(Charsets.US_ASCII))
            header(::cmd, paper, s)
            cmd("GAPDETECT")
            cmd("HOME")
            out.toByteArray()
        }
        Language.ESCPOS -> byteArrayOf(0x1D, 0x0C)
    }

    private fun mm(v: Float) = if (v == v.toInt().toFloat()) "${v.toInt()}" else "%.1f".format(java.util.Locale.US, v)

    /** The part of a picture still on the paper after a shift up or to the left. */
    private fun cropNegative(b: Bitmap, dx: Int, dy: Int): Bitmap {
        val cx = maxOf(0, -dx).coerceAtMost(b.width - 8)
        val cy = maxOf(0, -dy).coerceAtMost(b.height - 8)
        return if (cx == 0 && cy == 0) b else Bitmap.createBitmap(b, cx, cy, b.width - cx, b.height - cy)
    }

    /** A shift to the right or down, as white margin — ESC/POS has no coordinates. */
    private fun padPositive(b: Bitmap, dx: Int, dy: Int): Bitmap {
        val px = maxOf(0, dx)
        val py = maxOf(0, dy)
        if (px == 0 && py == 0) return b
        val out = Bitmap.createBitmap(b.width + px, b.height + py, Bitmap.Config.ARGB_8888)
        val c = android.graphics.Canvas(out)
        c.drawColor(android.graphics.Color.WHITE)
        c.drawBitmap(b, px.toFloat(), py.toFloat(), null)
        return out
    }

    /** ESC/POS raster (GS v 0), sent in bands so a small printer buffer is never overrun. */
    private fun escpos(labels: List<Bitmap>, paper: Paper, copies: Int, s: BoothSettings): ByteArray {
        val out = ByteArrayOutputStream()
        val t = s.tune(paper)
        val dx = (t.shiftX * DOTS_PER_MM).roundToInt()
        val dy = (t.shiftY * DOTS_PER_MM).roundToInt()
        val placed = labels.map { padPositive(cropNegative(it, dx, dy), dx, dy) }
        repeat(copies.coerceAtLeast(1)) { for (sheet in placed) escposLabel(out, sheet, t.flip) }
        return out.toByteArray()
    }

    private fun escposLabel(out: ByteArrayOutputStream, sheet: Bitmap, flip: Boolean) {
        val (bpr, data) = Thermal.pack(sheet, blackIsOne = true, rotate180 = flip)
        val h = sheet.height
        run {
            out.write(byteArrayOf(0x1B, 0x40))                    // ESC @  initialise
            out.write(byteArrayOf(0x1B, 0x61, 0x00))              // ESC a 0 left: the paper's shift places it
            var y = 0
            while (y < h) {
                val rows = minOf(128, h - y)
                out.write(byteArrayOf(0x1D, 0x76, 0x30, 0x00,
                    (bpr and 0xFF).toByte(), (bpr shr 8).toByte(),
                    (rows and 0xFF).toByte(), (rows shr 8).toByte()))
                out.write(data, y * bpr, rows * bpr)
                y += rows
            }
            out.write(byteArrayOf(0x1B, 0x64, 0x03))              // ESC d 3  feed to the tear bar
            out.write(byteArrayOf(0x1D, 0x0C))                    // GS FF  next label, ignored if not a label printer
        }
    }
}
