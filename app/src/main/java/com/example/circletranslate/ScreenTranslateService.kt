package com.example.circletranslate

import android.app.*
import android.content.Context
import android.content.Intent
import android.graphics.*
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.Image
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.*
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import android.util.DisplayMetrics
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.Toast
import androidx.core.app.NotificationCompat
import com.google.mlkit.nl.translate.TranslateLanguage
import com.google.mlkit.nl.translate.Translation
import com.google.mlkit.nl.translate.Translator
import com.google.mlkit.nl.translate.TranslatorOptions
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.chinese.ChineseTextRecognizerOptions

class ScreenTranslateService : Service() {

    private var projection: MediaProjection? = null
    private var display: VirtualDisplay? = null
    private var reader: ImageReader? = null
    private var latest: Image? = null
    private var overlay: TranslationOverlayView? = null
    private val recognizer =
        TextRecognition.getClient(ChineseTextRecognizerOptions.Builder().build())
    private lateinit var translator: Translator
    private val handler = Handler(Looper.getMainLooper())
    private var busy = false
    private var ready = false
    private var destroyed = false

    private val tick = object : Runnable {
        override fun run() {
            val image = latest
            if (ready && !busy && image != null) {
                latest = null
                busy = true
                val bitmap = toBitmap(image)
                image.close()
                process(bitmap)
            }
            handler.postDelayed(this, 600)
        }
    }

    override fun onCreate() {
        super.onCreate()
        translator = Translation.getClient(
            TranslatorOptions.Builder()
                .setSourceLanguage(TranslateLanguage.CHINESE)
                .setTargetLanguage(TranslateLanguage.ENGLISH)
                .build()
        )
        translator.downloadModelIfNeeded()
            .addOnSuccessListener { ready = true }
            .addOnFailureListener {
                Toast.makeText(this, "Model download failed. Check internet and restart.",
                    Toast.LENGTH_LONG).show()
                stopSelf()
            }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        startNotification()
        if (projection != null) return START_NOT_STICKY

        @Suppress("DEPRECATION")
        val data: Intent? = intent?.getParcelableExtra("DATA")
        if (intent == null || data == null) {
            stopSelf()
            return START_NOT_STICKY
        }
        val manager = getSystemService(MediaProjectionManager::class.java)
        val newProjection = manager.getMediaProjection(
            intent.getIntExtra("RESULT_CODE", Activity.RESULT_CANCELED), data)
        if (newProjection == null) {
            stopSelf()
            return START_NOT_STICKY
        }
        projection = newProjection
        newProjection.registerCallback(object : MediaProjection.Callback() {
            override fun onStop() = stopSelf()
        }, handler)

        addOverlay()
        startCapture(newProjection)
        handler.post(tick)
        return START_NOT_STICKY
    }

    private fun addOverlay() {
        val view = TranslationOverlayView(this)
        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT
        )
        params.gravity = Gravity.TOP or Gravity.START
        params.alpha = 0.8f // lets touches pass through on Android 12+
        getSystemService(WindowManager::class.java).addView(view, params)
        overlay = view
    }

    @Suppress("DEPRECATION")
    private fun startCapture(source: MediaProjection) {
        val metrics = DisplayMetrics()
        getSystemService(WindowManager::class.java).defaultDisplay.getRealMetrics(metrics)
        val newReader = ImageReader.newInstance(
            metrics.widthPixels, metrics.heightPixels, PixelFormat.RGBA_8888, 3)
        newReader.setOnImageAvailableListener({
            val image = it.acquireLatestImage()
            if (image != null) {
                latest?.close()
                latest = image
            }
        }, handler)
        reader = newReader
        display = source.createVirtualDisplay(
            "ScreenTranslate", metrics.widthPixels, metrics.heightPixels, metrics.densityDpi,
            DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR, newReader.surface, null, handler)
    }

    private fun toBitmap(image: Image): Bitmap {
        val plane = image.planes[0]
        val padded = Bitmap.createBitmap(
            plane.rowStride / plane.pixelStride, image.height, Bitmap.Config.ARGB_8888)
        padded.copyPixelsFromBuffer(plane.buffer)
        return Bitmap.createBitmap(padded, 0, 0, image.width, image.height)
    }

    // Only Chinese text is translated, so the English overlay is never re-translated.
    private fun hasChinese(text: String) = text.any {
        Character.UnicodeScript.of(it.code) == Character.UnicodeScript.HAN
    }

    private fun process(bitmap: Bitmap) {
        recognizer.process(InputImage.fromBitmap(bitmap, 0))
            .addOnSuccessListener { result ->
                if (destroyed) return@addOnSuccessListener
                val blocks = result.textBlocks.filter {
                    it.boundingBox != null && hasChinese(it.text)
                }
                if (blocks.isEmpty()) {
                    finish(emptyList())
                    return@addOnSuccessListener
                }
                val items = mutableListOf<TranslatedBlock>()
                var pending = blocks.size
                for (block in blocks) {
                    translator.translate(block.text.replace("\n", ""))
                        .addOnSuccessListener {
                            items.add(TranslatedBlock(block.boundingBox!!, it))
                        }
                        .addOnCompleteListener { if (--pending == 0) finish(items) }
                }
            }
            .addOnFailureListener { busy = false }
    }

    private fun finish(items: List<TranslatedBlock>) {
        if (!destroyed) overlay?.update(items)
        busy = false
    }

    private fun startNotification() {
        val id = "screen_translate_channel"
        getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(id, "Screen Translate", NotificationManager.IMPORTANCE_LOW))
        startForeground(1, NotificationCompat.Builder(this, id)
            .setContentTitle("Real-time Translator Active")
            .setContentText("Translating on-screen text...")
            .setSmallIcon(android.R.drawable.ic_menu_view)
            .build())
    }

    override fun onDestroy() {
        destroyed = true
        handler.removeCallbacksAndMessages(null)
        reader?.setOnImageAvailableListener(null, null)
        display?.release()
        latest?.close()
        reader?.close()
        projection?.stop()
        overlay?.let { getSystemService(WindowManager::class.java).removeView(it) }
        recognizer.close()
        translator.close()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null
}

data class TranslatedBlock(val rect: Rect, val text: String)

class TranslationOverlayView(context: Context) : View(context) {
    private var blocks: List<TranslatedBlock> = emptyList()
    private val background = Paint().apply { color = Color.BLACK }
    private val textPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        textSize = 14f * resources.displayMetrics.scaledDensity
    }
    private val origin = IntArray(2)

    fun update(newBlocks: List<TranslatedBlock>) {
        blocks = newBlocks
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (width == 0) return
        getLocationOnScreen(origin)
        canvas.translate(-origin[0].toFloat(), -origin[1].toFloat())
        for (block in blocks) {
            val w = maxOf(block.rect.width(), width / 2).coerceAtMost(width)
            val layout = StaticLayout.Builder
                .obtain(block.text, 0, block.text.length, textPaint, w)
                .setAlignment(Layout.Alignment.ALIGN_NORMAL)
                .build()
            val x = block.rect.left.coerceIn(0, width - w).toFloat()
            // Draw above the original text, or below it near the top of the screen
            var y = block.rect.top - layout.height - 8
            if (y < 0) y = block.rect.bottom + 8
            canvas.drawRect(x, y.toFloat(), x + w, (y + layout.height).toFloat(), background)
            canvas.save()
            canvas.translate(x, y.toFloat())
            layout.draw(canvas)
            canvas.restore()
        }
    }
}
