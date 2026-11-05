package com.snapbox.photobooth

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.MediaMuxer
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.OutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt

/**
 * The two things a guest takes away besides the print, as the Mac booth makes them.
 *
 * The GIF: every photograph in turn, each filling a page dressed in the layout's
 * own branding, so the loop plainly came from the same booth as the print. It is
 * the one moving image that plays by itself in a message.
 *
 * The film: the live view while they posed, a flash at each shutter, each
 * photograph held, and the booth's card at the end — something to post.
 */
object SessionMedia {
    const val GIF = "session.gif"
    const val VIDEO = "session.mp4"

    /** One photograph per frame, in the layout's own dress. */
    fun gif(t: PrintTemplate, photos: List<Bitmap>, s: BoothSettings, branding: Branding, file: File) {
        if (photos.isEmpty()) return
        val page = fullPage(t)
        val longEdge = 480
        val frames = photos.map { p ->
            val scale = longEdge.toFloat() / maxOf(page.paper.widthDots, page.paper.heightDots)
            Renderer.label(page, listOf(p), 0, Renderer.Job(s, branding, thermal = false, scale = scale))
        }
        val delay = (s.gifSeconds.coerceIn(0.3f, 3f) * 100).roundToInt()
        file.outputStream().buffered().use { out ->
            GifWriter(out, frames[0].width, frames[0].height, delay).apply {
                frames.forEach(::frame)
                finish()
            }
        }
    }

    /**
     * The sheet with its photograph slots collapsed into one and the code taken
     * off — background, artwork and text exactly where the operator put them.
     */
    fun fullPage(t: PrintTemplate): PrintTemplate {
        val minX = t.slots.minOfOrNull { it.rect.x } ?: 0.08f
        val minY = t.slots.minOfOrNull { it.rect.y } ?: 0.08f
        val maxX = t.slots.maxOfOrNull { it.rect.right } ?: 0.92f
        val maxY = t.slots.maxOfOrNull { it.rect.bottom } ?: 0.8f
        val slot = (t.slots.firstOrNull() ?: TemplateSlot()).copy(
            rect = NormRect(minX, minY, maxOf(0.05f, maxX - minX), maxOf(0.05f, maxY - minY)),
            photoIndex = 0, rotation = 0f,
        )
        return t.copy(slots = listOf(slot), qrBoxes = emptyList(), cutGuide = null, labelsPerRun = 1,
            texts = t.texts.map { it.copy(text = it.text.replace("#{N}/{OF}", "").replace("{N}/{OF}", "")) })
    }

    /** What the live view looked like while a guest posed, kept small and compressed. */
    sealed interface Beat {
        class Live(val jpeg: ByteArray) : Beat
        class Shutter(val index: Int) : Beat
    }

    fun liveFrame(frame: Bitmap): ByteArray {
        val side = minOf(frame.width, frame.height)
        val sq = Bitmap.createBitmap(frame, (frame.width - side) / 2, (frame.height - side) / 2, side, side)
        val small = Bitmap.createScaledBitmap(sq, 360, 360, true)
        return ByteArrayOutputStream().also { small.compress(Bitmap.CompressFormat.JPEG, 78, it) }.toByteArray()
    }

    fun video(beats: List<Beat>, photos: List<Bitmap>, s: BoothSettings, file: File) {
        val size = 720
        val fps = 24
        val liveRepeat = fps / LIVE_FPS
        VideoWriter(file, size, size, fps).use { v ->
            for (b in beats) when (b) {
                is Beat.Live -> BitmapFactory.decodeByteArray(b.jpeg, 0, b.jpeg.size)?.let { v.frame(square(it, size), liveRepeat) }
                is Beat.Shutter -> {
                    v.frame(solid(size, Color.WHITE), 3)
                    photos.getOrNull(b.index)?.let { v.frame(square(it, size), (s.videoHold.coerceIn(0.3f, 3f) * fps).roundToInt()) }
                }
            }
            // Nothing live at all — a session with no camera still gets its photographs.
            if (beats.none { it is Beat.Shutter }) photos.forEach { v.frame(square(it, size), (s.videoHold * fps).roundToInt()) }
            v.frame(endCard(size, s), (fps * 1.6f).roundToInt())
        }
    }

    const val LIVE_FPS = 6

    private fun square(b: Bitmap, side: Int) = Renderer.centerCrop(b, side, side)

    private fun solid(side: Int, color: Int) = Bitmap.createBitmap(side, side, Bitmap.Config.ARGB_8888).apply { eraseColor(color) }

    /** The booth's card, so a clip posted by a guest says whose booth it came from. */
    private fun endCard(side: Int, s: BoothSettings): Bitmap {
        val b = solid(side, Color.rgb(4, 4, 5))
        val c = Canvas(b)
        val ink = Color.rgb(242, 242, 236)
        val mark = side * 0.22f
        val left = side / 2f - mark / 2
        val top = side * 0.26f
        val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = ink; style = Paint.Style.STROKE; strokeWidth = mark * 0.035f }
        c.drawRoundRect(RectF(left, top, left + mark, top + mark), mark * 0.04f, mark * 0.04f, p)
        p.strokeWidth = mark * 0.12f
        c.drawCircle(left + mark * 0.5f, top + mark * 0.52f, mark * 0.21f, p)
        p.style = Paint.Style.FILL
        c.drawCircle(left + mark * 0.76f, top + mark * 0.25f, mark * 0.045f, p)
        fun line(text: String, y: Float, size: Float, face: Typeface, color: Int) {
            val t = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                this.color = color; textSize = size; typeface = face; textAlign = Paint.Align.CENTER; letterSpacing = 0.08f
            }
            val m = t.measureText(text)
            if (m > side * 0.9f) t.textSize *= side * 0.9f / m
            c.drawText(text, side / 2f, y, t)
        }
        line(s.siteTitle.ifBlank { "SnapBox" }, side * 0.66f, side * 0.10f, Typeface.create(Typeface.DEFAULT, Typeface.BOLD), ink)
        line(s.eventTitle.uppercase(Locale.US), side * 0.75f, side * 0.045f, Typeface.create(Typeface.MONOSPACE, Typeface.BOLD), Color.rgb(255, 176, 0))
        line(SimpleDateFormat("dd.MM.yyyy", Locale.US).format(Date()), side * 0.81f, side * 0.035f, Typeface.MONOSPACE, Color.rgb(138, 139, 130))
        return b
    }
}

// MARK: - GIF

/**
 * A plain GIF89a writer: one shared 256-colour palette (a 6×7×6 colour cube and
 * four greys), Floyd–Steinberg into it, and LZW. Every frame is stored whole,
 * so the frame count and the pixels are the entire size.
 */
class GifWriter(private val out: OutputStream, private val w: Int, private val h: Int, private val delayCs: Int) {
    init {
        out.write("GIF89a".toByteArray())
        short(w); short(h)
        out.write(0xF7); out.write(0); out.write(0)            // global table of 256, background 0
        for (i in 0 until 256) {
            val (r, g, b) = paletteColour(i)
            out.write(r); out.write(g); out.write(b)
        }
        // Loop for ever.
        out.write(byteArrayOf(0x21, 0xFF.toByte(), 0x0B) + "NETSCAPE2.0".toByteArray() + byteArrayOf(3, 1, 0, 0, 0))
    }

    fun frame(b: Bitmap) {
        val src = if (b.width == w && b.height == h) b else Bitmap.createScaledBitmap(b, w, h, true)
        out.write(byteArrayOf(0x21, 0xF9.toByte(), 4, 0)); short(delayCs); out.write(0); out.write(0)
        out.write(0x2C); short(0); short(0); short(w); short(h); out.write(0)
        out.write(8)
        val data = lzw(quantise(src))
        var i = 0
        while (i < data.size) {
            val n = minOf(255, data.size - i)
            out.write(n); out.write(data, i, n)
            i += n
        }
        out.write(0)
    }

    fun finish() { out.write(0x3B); out.flush() }

    private fun short(v: Int) { out.write(v and 0xFF); out.write((v shr 8) and 0xFF) }

    private fun paletteColour(i: Int): Triple<Int, Int, Int> {
        if (i >= 252) { val g = listOf(32, 96, 160, 224)[i - 252]; return Triple(g, g, g) }
        val r = i / 42
        val g = (i / 6) % 7
        val b = i % 6
        return Triple(r * 51, (g * 42.5f).roundToInt(), b * 51)
    }

    private fun nearest(r: Int, g: Int, b: Int): Int {
        val ri = ((r.coerceIn(0, 255)) * 5 + 127) / 255
        val gi = ((g.coerceIn(0, 255)) * 6 + 127) / 255
        val bi = ((b.coerceIn(0, 255)) * 5 + 127) / 255
        return ri * 42 + gi * 6 + bi
    }

    private fun quantise(b: Bitmap): ByteArray {
        val px = IntArray(w * h)
        b.getPixels(px, 0, w, 0, 0, w, h)
        val er = IntArray(w * h); val eg = IntArray(w * h); val eb = IntArray(w * h)
        val idx = ByteArray(w * h)
        for (y in 0 until h) for (x in 0 until w) {
            val i = y * w + x
            val c = px[i]
            val r = ((c shr 16) and 0xFF) + er[i] / 16
            val g = ((c shr 8) and 0xFF) + eg[i] / 16
            val bl = (c and 0xFF) + eb[i] / 16
            val k = nearest(r, g, bl)
            idx[i] = k.toByte()
            val (pr, pg, pb) = paletteColour(k)
            val dr = r.coerceIn(0, 255) - pr
            val dg = g.coerceIn(0, 255) - pg
            val db = bl.coerceIn(0, 255) - pb
            fun spread(xx: Int, yy: Int, f: Int) {
                if (xx in 0 until w && yy < h) { val j = yy * w + xx; er[j] += dr * f; eg[j] += dg * f; eb[j] += db * f }
            }
            spread(x + 1, y, 7); spread(x - 1, y + 1, 3); spread(x, y + 1, 5); spread(x + 1, y + 1, 1)
        }
        return idx
    }

    /** Variable-length LZW as GIF wants it, codes packed least significant bit first. */
    private fun lzw(data: ByteArray): ByteArray {
        val clear = 256
        val eoi = 257
        val bytes = ByteArrayOutputStream()
        var acc = 0L
        var nbits = 0
        var size = 9
        var next = 258
        val dict = HashMap<Int, Int>(8192)
        fun emit(code: Int) {
            acc = acc or (code.toLong() shl nbits)
            nbits += size
            while (nbits >= 8) { bytes.write((acc and 0xFF).toInt()); acc = acc shr 8; nbits -= 8 }
            if (code == clear) size = 9
            else if (next > (1 shl size) - 1 && size < 12) size++
        }
        emit(clear)
        var prefix = data[0].toInt() and 0xFF
        for (i in 1 until data.size) {
            val k = data[i].toInt() and 0xFF
            val key = (prefix shl 8) or k
            val found = dict[key]
            if (found != null) { prefix = found; continue }
            emit(prefix)
            if (next < 4096) dict[key] = next++ else { emit(clear); dict.clear(); next = 258 }
            prefix = k
        }
        emit(prefix)
        emit(eoi)
        if (nbits > 0) bytes.write((acc and 0xFF).toInt())
        return bytes.toByteArray()
    }
}

// MARK: - MP4

/**
 * H.264 in an MP4, encoded off the screen: frames go in as YUV with explicit
 * timestamps, so a film is built faster than it plays and never depends on
 * what the display was doing.
 */
class VideoWriter(file: File, private val w: Int, private val h: Int, private val fps: Int) : AutoCloseable {
    private val codec = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC)
    private val muxer = MediaMuxer(file.path, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
    private var track = -1
    private var muxing = false
    private var frames = 0L
    private val info = MediaCodec.BufferInfo()

    init {
        val fmt = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, w, h).apply {
            setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Flexible)
            setInteger(MediaFormat.KEY_BIT_RATE, 3_000_000)
            setInteger(MediaFormat.KEY_FRAME_RATE, fps)
            setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)
        }
        codec.configure(fmt, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
        codec.start()
    }

    /** One picture, shown for `repeat` frames. Converted once, queued as often as needed. */
    fun frame(b: Bitmap, repeat: Int = 1) {
        val src = if (b.width == w && b.height == h) b else Renderer.centerCrop(b, w, h)
        val px = IntArray(w * h)
        src.getPixels(px, 0, w, 0, 0, w, h)
        val y = ByteArray(w * h)
        val u = ByteArray(w * h / 4)
        val v = ByteArray(w * h / 4)
        for (i in px.indices) {
            val c = px[i]
            val r = (c shr 16) and 0xFF; val g = (c shr 8) and 0xFF; val bl = c and 0xFF
            y[i] = (((66 * r + 129 * g + 25 * bl + 128) shr 8) + 16).toByte()
        }
        for (yy in 0 until h / 2) for (xx in 0 until w / 2) {
            val c = px[(yy * 2) * w + xx * 2]
            val r = (c shr 16) and 0xFF; val g = (c shr 8) and 0xFF; val bl = c and 0xFF
            u[yy * (w / 2) + xx] = (((-38 * r - 74 * g + 112 * bl + 128) shr 8) + 128).toByte()
            v[yy * (w / 2) + xx] = (((112 * r - 94 * g - 18 * bl + 128) shr 8) + 128).toByte()
        }
        repeat(repeat.coerceAtLeast(1)) { queue(y, u, v) }
    }

    private fun queue(y: ByteArray, u: ByteArray, v: ByteArray) {
        var index: Int
        while (true) {
            index = codec.dequeueInputBuffer(10_000)
            if (index >= 0) break
            drain(false)
        }
        val image = codec.getInputImage(index)!!
        val planes = image.planes
        fun put(plane: android.media.Image.Plane, data: ByteArray, pw: Int, ph: Int) {
            val buf = plane.buffer
            val row = plane.rowStride
            val pix = plane.pixelStride
            for (r in 0 until ph) for (c in 0 until pw) buf.put(r * row + c * pix, data[r * pw + c])
        }
        put(planes[0], y, w, h)
        put(planes[1], u, w / 2, h / 2)
        put(planes[2], v, w / 2, h / 2)
        codec.queueInputBuffer(index, 0, w * h * 3 / 2, frames * 1_000_000L / fps, 0)
        frames++
        drain(false)
    }

    private fun drain(end: Boolean) {
        var idle = 0
        while (true) {
            val out = codec.dequeueOutputBuffer(info, if (end) 10_000 else 0)
            when {
                out == MediaCodec.INFO_TRY_AGAIN_LATER -> { if (!end || ++idle > 200) return }
                out == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                    track = muxer.addTrack(codec.outputFormat); muxer.start(); muxing = true
                }
                out >= 0 -> {
                    val buf = codec.getOutputBuffer(out)!!
                    if (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG != 0) info.size = 0
                    if (info.size > 0 && muxing) {
                        buf.position(info.offset); buf.limit(info.offset + info.size)
                        muxer.writeSampleData(track, buf, info)
                    }
                    codec.releaseOutputBuffer(out, false)
                    if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) return
                }
            }
        }
    }

    override fun close() {
        try {
            var index: Int
            while (true) {
                index = codec.dequeueInputBuffer(10_000)
                if (index >= 0) break
                drain(false)
            }
            codec.queueInputBuffer(index, 0, 0, frames * 1_000_000L / fps, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
            drain(true)
        } finally {
            runCatching { codec.stop() }; codec.release()
            if (muxing) runCatching { muxer.stop() }
            muxer.release()
        }
    }
}
