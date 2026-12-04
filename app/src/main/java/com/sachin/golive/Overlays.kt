package com.sachin.golive

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.SurfaceTexture
import android.graphics.Typeface
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CameraManager
import android.net.Uri
import android.os.Handler
import android.os.HandlerThread
import android.view.Surface
import java.io.File
import java.io.FileOutputStream

object Overlays {
    val textColors: List<Int> = listOf(
        Color.WHITE,
        Color.parseColor("#FFEB3B"),
        Color.parseColor("#FF5252"),
        Color.parseColor("#69F0AE"),
        Color.parseColor("#40C4FF")
    )

    private const val TEXT_SIZE = 80f
    private const val PAD = 28f

    private fun logoFile(ctx: Context) = File(ctx.filesDir, "logo.png")

    fun hasLogo(ctx: Context) = logoFile(ctx).exists()

    fun loadLogo(ctx: Context): Bitmap? {
        val f = logoFile(ctx)
        if (!f.exists()) return null
        return BitmapFactory.decodeFile(f.absolutePath)
    }

    /** Copies the picked image into app storage (max 1024px) and stores its aspect ratio. */
    fun importLogo(ctx: Context, uri: Uri): Boolean {
        return try {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            ctx.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
            var sample = 1
            while (bounds.outWidth / sample > 1024 || bounds.outHeight / sample > 1024) sample *= 2
            val opts = BitmapFactory.Options().apply { inSampleSize = sample }
            val bmp = ctx.contentResolver.openInputStream(uri)?.use {
                BitmapFactory.decodeStream(it, null, opts)
            } ?: return false
            FileOutputStream(logoFile(ctx)).use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
            Prefs.setLogoRatio(ctx, bmp.height.toFloat() / bmp.width.toFloat())
            true
        } catch (e: Exception) {
            false
        }
    }

    private fun textPaint(color: Int) = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = TEXT_SIZE
        this.color = color
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
    }

    /** height / width of the rendered text bitmap */
    fun textRatio(text: String): Float {
        val p = textPaint(Color.WHITE)
        val w = p.measureText(text.ifBlank { " " }) + PAD * 2
        val fm = p.fontMetrics
        val h = (fm.descent - fm.ascent) + PAD * 2
        return h / w
    }

    fun textBitmap(text: String, color: Int): Bitmap {
        val t = text.ifBlank { " " }
        val p = textPaint(color)
        val fm = p.fontMetrics
        val w = (p.measureText(t) + PAD * 2).toInt().coerceAtLeast(2)
        val h = ((fm.descent - fm.ascent) + PAD * 2).toInt().coerceAtLeast(2)
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        val bg = Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = Color.argb(120, 0, 0, 0) }
        c.drawRoundRect(RectF(0f, 0f, w.toFloat(), h.toFloat()), 24f, 24f, bg)
        c.drawText(t, PAD, PAD - fm.ascent, p)
        return bmp
    }

    fun brbBitmap(w: Int, h: Int, text: String): Bitmap {
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        c.drawColor(Color.parseColor("#101018"))
        val p = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textAlign = Paint.Align.CENTER
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            textSize = minOf(w, h) * 0.12f
        }
        c.drawText(text, w / 2f, h / 2f + p.textSize / 3f, p)
        return bmp
    }
}

/** Front camera -> SurfaceTexture of the face-cam filter (Camera2). */
class FaceCam(private val ctx: Context) {
    private var thread: HandlerThread? = null
    private var device: CameraDevice? = null
    private var session: CameraCaptureSession? = null

    @SuppressLint("MissingPermission")
    fun start(texture: SurfaceTexture) {
        try {
            val cm = ctx.getSystemService(Context.CAMERA_SERVICE) as CameraManager
            val id = cm.cameraIdList.firstOrNull {
                cm.getCameraCharacteristics(it).get(CameraCharacteristics.LENS_FACING) ==
                        CameraCharacteristics.LENS_FACING_FRONT
            } ?: return
            texture.setDefaultBufferSize(640, 480)
            val surface = Surface(texture)
            val t = HandlerThread("golive-facecam")
            t.start()
            thread = t
            val h = Handler(t.looper)
            cm.openCamera(id, object : CameraDevice.StateCallback() {
                override fun onOpened(camera: CameraDevice) {
                    device = camera
                    try {
                        @Suppress("DEPRECATION")
                        camera.createCaptureSession(
                            listOf(surface),
                            object : CameraCaptureSession.StateCallback() {
                                override fun onConfigured(s: CameraCaptureSession) {
                                    session = s
                                    try {
                                        val req = camera.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW)
                                        req.addTarget(surface)
                                        s.setRepeatingRequest(req.build(), null, h)
                                    } catch (_: Exception) {
                                    }
                                }

                                override fun onConfigureFailed(s: CameraCaptureSession) {}
                            },
                            h
                        )
                    } catch (_: Exception) {
                    }
                }

                override fun onDisconnected(camera: CameraDevice) {
                    camera.close()
                }

                override fun onError(camera: CameraDevice, error: Int) {
                    camera.close()
                }
            }, h)
        } catch (_: Exception) {
        }
    }

    fun stop() {
        try { session?.close() } catch (_: Exception) {}
        try { device?.close() } catch (_: Exception) {}
        try { thread?.quitSafely() } catch (_: Exception) {}
        session = null
        device = null
        thread = null
    }
}
