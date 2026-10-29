package com.snapbox.photobooth

import android.graphics.Bitmap
import java.io.ByteArrayOutputStream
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
    fun encode(sheet: Bitmap, paper: Paper, copies: Int, s: BoothSettings): ByteArray = when (s.language) {
        Language.TSPL -> tspl(sheet, paper, copies, s)
        Language.ESCPOS -> escpos(sheet, copies, s)
    }

    /**
     * TSPL: describe the label, clear the buffer, send the picture as one BITMAP
     * and print it. In a TSPL bitmap a 0 bit burns a dot, so black is zero.
     */
    private fun tspl(sheet: Bitmap, paper: Paper, copies: Int, s: BoothSettings): ByteArray {
        val (bpr, data) = Thermal.pack(sheet, blackIsOne = false)
        val out = ByteArrayOutputStream()
        fun cmd(line: String) = out.write("$line\r\n".toByteArray(Charsets.US_ASCII))
        cmd("SIZE ${paper.widthMm} mm,${paper.heightMm} mm")
        cmd("GAP ${s.gapMm} mm,0 mm")
        cmd("DIRECTION ${if (s.flip) 0 else 1},0")
        cmd("REFERENCE ${s.offsetXmm * DOTS_PER_MM},${s.offsetYmm * DOTS_PER_MM}")
        cmd("OFFSET 0 mm")
        cmd("DENSITY ${s.density.coerceIn(0, 15)}")
        cmd("SET TEAR ON")
        cmd("CLS")
        out.write("BITMAP 0,0,$bpr,${sheet.height},0,".toByteArray(Charsets.US_ASCII))
        out.write(data)
        out.write("\r\n".toByteArray(Charsets.US_ASCII))
        cmd("PRINT 1,${copies.coerceAtLeast(1)}")
        return out.toByteArray()
    }

    /** ESC/POS raster (GS v 0), sent in bands so a small printer buffer is never overrun. */
    private fun escpos(sheet: Bitmap, copies: Int, s: BoothSettings): ByteArray {
        val (bpr, data) = Thermal.pack(sheet, blackIsOne = true, rotate180 = s.flip)
        val h = sheet.height
        val out = ByteArrayOutputStream()
        repeat(copies.coerceAtLeast(1)) {
            out.write(byteArrayOf(0x1B, 0x40))                    // ESC @  initialise
            out.write(byteArrayOf(0x1B, 0x61, 0x01))              // ESC a 1 centre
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
        return out.toByteArray()
    }
}
