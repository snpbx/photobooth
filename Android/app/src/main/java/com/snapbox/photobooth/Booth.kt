package com.snapbox.photobooth

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import android.media.MediaActionSound
import android.os.Build
import android.provider.MediaStore
import androidx.camera.core.CameraSelector
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleOwner
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * The tablet's own camera as the booth's live view. The shot is taken from the
 * preview itself rather than a separate still capture: a 4×6 at 203 dpi is
 * 800 dots wide, the preview is already 1920, and the guest gets exactly the
 * picture they saw — mirrored, as the screen is.
 */
class BoothCamera(private val ctx: Context, private val owner: LifecycleOwner) {
    val view = PreviewView(ctx).apply {
        implementationMode = PreviewView.ImplementationMode.COMPATIBLE
        scaleType = PreviewView.ScaleType.FILL_CENTER
    }
    var available by mutableStateOf(false)
        private set

    fun bind(front: Boolean) {
        val future = ProcessCameraProvider.getInstance(ctx)
        future.addListener({
            available = try {
                val provider = future.get()
                provider.unbindAll()
                val wanted = if (front) CameraSelector.DEFAULT_FRONT_CAMERA else CameraSelector.DEFAULT_BACK_CAMERA
                val other = if (front) CameraSelector.DEFAULT_BACK_CAMERA else CameraSelector.DEFAULT_FRONT_CAMERA
                val selector = when {
                    provider.hasCamera(wanted) -> wanted
                    provider.hasCamera(other) -> other
                    else -> null
                }
                if (selector == null) false else {
                    val preview = Preview.Builder().build().also { it.setSurfaceProvider(view.surfaceProvider) }
                    provider.bindToLifecycle(owner, selector, preview)
                    true
                }
            } catch (e: Exception) {
                false
            }
        }, ContextCompat.getMainExecutor(ctx))
    }

    /** What is on screen right now. Main thread only. */
    fun frame(): Bitmap? = if (available) view.bitmap else null
}

sealed interface Phase {
    data object Idle : Phase
    data object Choose : Phase
    sealed interface Shooting : Phase { val shot: Int; val of: Int }
    data class Countdown(override val shot: Int, override val of: Int, val n: Int) : Shooting
    data class Flash(override val shot: Int, override val of: Int) : Shooting
    data class Captured(override val shot: Int, override val of: Int, val photo: Bitmap) : Shooting
    data object Developing : Phase
    data class Review(val sheet: Bitmap) : Phase
    data class Printing(val sheet: Bitmap) : Phase
    data class Done(val sheet: Bitmap, val ok: Boolean, val message: String) : Phase
}

/** One guest at a time: start, pick a format, the shots, the print, back to idle. */
class Booth(private val app: Context, val camera: BoothCamera, private val scope: CoroutineScope) {
    var settings by mutableStateOf(SettingsStore.load(app))
        private set
    var phase by mutableStateOf<Phase>(Phase.Idle)
        private set
    var layout by mutableStateOf(PrintLayout.WAYBILL_CLASSIC)
        private set
    var copies by mutableIntStateOf(1)
    var sessionStart by mutableLongStateOf(0L)
        private set
    var notice by mutableStateOf<String?>(null)

    private val shots = mutableListOf<Bitmap>()
    private var job: Job? = null
    private val sound = MediaActionSound().apply { load(MediaActionSound.SHUTTER_CLICK) }

    val layouts: List<PrintLayout>
        get() = PrintLayout.entries.filter { it.id in settings.enabledLayouts }.ifEmpty { PrintLayout.entries }

    fun update(s: BoothSettings) {
        val cameraChanged = s.frontCamera != settings.frontCamera
        settings = s
        SettingsStore.save(app, s)
        if (cameraChanged) camera.bind(s.frontCamera)
    }

    fun start() {
        if (phase != Phase.Idle) return
        val choices = layouts
        if (choices.size == 1) choose(choices[0]) else phase = Phase.Choose
    }

    fun choose(l: PrintLayout) {
        layout = l
        copies = 1
        sessionStart = System.currentTimeMillis()
        shoot()
    }

    fun retake() = shoot()

    private fun shoot() {
        job?.cancel()
        job = scope.launch {
            shots.clear()
            for (i in 0 until layout.shots) captureOne(i)
            develop()
        }
    }

    private suspend fun captureOne(i: Int) {
        val of = layout.shots
        for (n in settings.countdown downTo 1) {
            phase = Phase.Countdown(i + 1, of, n)
            delay(1000)
        }
        val frame = camera.frame() ?: demoFrame(i)
        sound.play(MediaActionSound.SHUTTER_CLICK)
        phase = Phase.Flash(i + 1, of)
        val shot = withContext(Dispatchers.Default) { cropToGuide(frame, layout.slots[i].aspect) }
        shots += shot
        delay(280)
        phase = Phase.Captured(i + 1, of, shot)
        delay(if (i == of - 1) 900 else 1400)
    }

    private suspend fun develop() {
        phase = Phase.Developing
        val sheet = withContext(Dispatchers.Default) { SheetRenderer.render(layout, shots.toList(), settings) }
        withContext(Dispatchers.IO) { saveToGallery(sheet) }
        if (settings.autoPrint) print(sheet) else phase = Phase.Review(sheet)
    }

    fun print() {
        val sheet = when (val p = phase) {
            is Phase.Review -> p.sheet
            is Phase.Done -> p.sheet
            else -> return
        }
        job?.cancel()
        job = scope.launch { print(sheet) }
    }

    private suspend fun print(sheet: Bitmap) {
        phase = Phase.Printing(sheet)
        val result = runCatching {
            val bytes = withContext(Dispatchers.Default) { PrinterJob.encode(sheet, layout.paper, copies, settings) }
            Printers.send(app, settings, bytes)
        }
        phase = Phase.Done(sheet, result.isSuccess, result.exceptionOrNull()?.message ?: "")
    }

    fun finish() {
        job?.cancel()
        shots.clear()
        sessionStart = 0L
        phase = Phase.Idle
    }

    suspend fun testPrint(paper: Paper): String = try {
        val bytes = withContext(Dispatchers.Default) {
            PrinterJob.encode(SheetRenderer.testSheet(paper, settings), paper, 1, settings)
        }
        Printers.send(app, settings, bytes)
        "TEST SENT · ${bytes.size / 1024} KB"
    } catch (e: Exception) {
        "FAILED · ${e.message}"
    }

    /** Every sheet goes into Pictures/SnapBox too, so nothing is lost to a paper jam. */
    private fun saveToGallery(sheet: Bitmap) {
        if (Build.VERSION.SDK_INT < 29) return
        runCatching {
            val values = ContentValues().apply {
                put(MediaStore.Images.Media.DISPLAY_NAME, "snapbox-${System.currentTimeMillis()}.png")
                put(MediaStore.Images.Media.MIME_TYPE, "image/png")
                put(MediaStore.Images.Media.RELATIVE_PATH, "Pictures/SnapBox")
            }
            val uri = app.contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values) ?: return
            app.contentResolver.openOutputStream(uri)?.use { sheet.compress(Bitmap.CompressFormat.PNG, 100, it) }
        }
    }

    /** No camera — a test card that says so, so it is never mistaken for a guest. */
    private fun demoFrame(i: Int): Bitmap {
        val w = camera.view.width.coerceAtLeast(1280)
        val h = camera.view.height.coerceAtLeast(800)
        val b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val c = Canvas(b)
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        p.shader = LinearGradient(0f, 0f, w.toFloat(), h.toFloat(), Color.rgb(120, 140, 110), Color.rgb(60, 110, 120), Shader.TileMode.CLAMP)
        c.drawRect(0f, 0f, w.toFloat(), h.toFloat(), p)
        p.shader = null
        p.color = Color.WHITE
        c.drawCircle(w * (0.35f + 0.1f * i), h * 0.45f, h * 0.12f, p)
        p.textSize = h * 0.12f
        p.textAlign = Paint.Align.CENTER
        p.isFakeBoldText = true
        c.drawText("DEMO", w / 2f, h * 0.8f, p)
        return b
    }
}
