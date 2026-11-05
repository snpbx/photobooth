package com.snapbox.photobooth

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.common.BitMatrix
import com.google.zxing.qrcode.QRCodeWriter
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel

/**
 * Guest codes, drawn module by module on whole dots: a thermal head cannot
 * print half a dot, and a module smeared across two is one a phone misreads.
 */
object Qr {
    fun matrix(payload: String): BitMatrix = QRCodeWriter().encode(
        payload, BarcodeFormat.QR_CODE, 0, 0,
        mapOf(EncodeHintType.MARGIN to 0, EncodeHintType.ERROR_CORRECTION to ErrorCorrectionLevel.M),
    )

    /** Square inside `box`, on a white quiet zone of one module, snapped to whole pixels. */
    fun draw(c: Canvas, payload: String, box: RectF) {
        val m = runCatching { matrix(payload) }.getOrNull() ?: return
        val n = m.width
        val side = minOf(box.width(), box.height())
        val module = maxOf(1, (side / (n + 2)).toInt())
        val drawn = module * (n + 2)
        val left = (box.centerX() - drawn / 2f).toInt()
        val top = (box.centerY() - drawn / 2f).toInt()
        val white = Paint().apply { color = Color.WHITE }
        val black = Paint().apply { color = Color.BLACK; isAntiAlias = false }
        c.drawRect(left.toFloat(), top.toFloat(), (left + drawn).toFloat(), (top + drawn).toFloat(), white)
        for (y in 0 until n) for (x in 0 until n) {
            if (m[x, y]) {
                val px = left + (x + 1) * module
                val py = top + (y + 1) * module
                c.drawRect(px.toFloat(), py.toFloat(), (px + module).toFloat(), (py + module).toFloat(), black)
            }
        }
    }

    /** For the screen: a crisp bitmap the size asked for. */
    fun bitmap(payload: String, side: Int): Bitmap? {
        val b = Bitmap.createBitmap(side, side, Bitmap.Config.ARGB_8888)
        val c = Canvas(b)
        c.drawColor(Color.WHITE)
        return runCatching { draw(c, payload, RectF(0f, 0f, side.toFloat(), side.toFloat())); b }.getOrNull()
    }
}
