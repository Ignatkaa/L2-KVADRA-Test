package com.l2farm.kvadratest

import android.graphics.Bitmap
import android.media.Image
import android.os.SystemClock
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions

/**
 * Local OCR of the selected target title. The result is tied to the exact
 * binarized title pixels, never reused for a different visible title.
 * All calls and task listeners run on the service main thread.
 */
class TargetNameRecognizer : AutoCloseable {
    private val recognizer by lazy {
        TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
    }
    private var initialized = false
    private var closed = false
    private var busy = false
    private var pixels: IntArray? = null
    private var generation = 0L
    private var name: String? = null
    private var lastAttempt = -10000L
    var status: String = "Нет выбранной цели"
        private set

    fun clear() {
        if (pixels != null) generation++
        pixels = null
        name = null
        status = "Нет подтверждённой панели"
    }

    fun observe(image: Image, position: TargetBarPosition?,
                goldViewport: KvadraGoldHud.Viewport? = null): String? {
        if (closed || position == null) {
            clear()
            return null
        }
        // Calibrated to the two target panels in the user's 2000x1110 PNGs.
        // Exclude the gold border, HP strip, info and close buttons.
        val left = when (position) {
            TargetBarPosition.LEFT_755 -> 757
            TargetBarPosition.RIGHT_980 -> 983
            TargetBarPosition.KVADRA_GOLD -> 1057
        }
        val viewport = if(position == TargetBarPosition.KVADRA_GOLD)
            goldViewport ?: run { clear(); return null }
        else null
        val width = if(viewport == null) 320 else 270
        val height = 37
        val top = if(viewport == null) 27 else 33
        val plane = image.planes[0]
        val buffer = plane.buffer
        val mask = IntArray(width * height)
        var ink = 0
        for (y in 0 until height) {
            val py = viewport?.y(top+y) ?: ((top+y).toLong()*image.height/1110).toInt()
            for (x in 0 until width) {
                val px = viewport?.x(left+x) ?: ((left+x).toLong()*image.width/2000).toInt()
                val off = py.toLong()*plane.rowStride+px.toLong()*plane.pixelStride
                if (off < 0 || off+2 >= buffer.limit()) {
                    clear()
                    return null
                }
                val i = off.toInt()
                val r = buffer.get(i).toInt() and 255
                val g = buffer.get(i+1).toInt() and 255
                val b = buffer.get(i+2).toInt() and 255
                val light = minOf(r,g,b) >= 105 &&
                    maxOf(r,g,b)-minOf(r,g,b) <= 52
                mask[y*width+x] = if (light) {
                    ink++
                    0xff000000.toInt()
                } else 0xffffffff.toInt()
            }
        }
        if (ink < 12 || ink > mask.size/2) {
            clear()
            return null
        }
        if (pixels?.contentEquals(mask) != true) {
            generation++
            pixels = mask
            name = null
            status = "Распознаю название"
        }
        val now = SystemClock.elapsedRealtime()
        if (name != null || busy || now-lastAttempt < 500L) return name
        lastAttempt = now
        val token = generation
        var bmp: Bitmap? = null
        try {
            val small = Bitmap.createBitmap(mask,width,height,Bitmap.Config.ARGB_8888)
            val scaled = Bitmap.createScaledBitmap(small,width*2,height*2,false)
            if (small !== scaled) small.recycle()
            bmp = scaled
            busy = true
            initialized = true
            recognizer.process(InputImage.fromBitmap(scaled,0))
                .addOnCompleteListener { task ->
                    try {
                        if (!closed && token == generation) {
                            val lines = if(task.isSuccessful) task.result.textBlocks
                                .flatMap { it.lines }.map { it.text.trim() }
                                .filter { it.isNotBlank() } else emptyList()
                            name = lines.singleOrNull()?.takeIf {
                                it.length in 2..80 && it.any(Char::isLetter)
                            }
                            status = name ?: if(task.isSuccessful)
                                "Название не распознано" else "Ошибка OCR"
                        }
                    } finally {
                        busy = false
                        scaled.recycle()
                    }
                }
        } catch (_:Exception) {
            busy = false
            bmp?.recycle()
            status = "OCR недоступен на устройстве"
        }
        return name
    }

    override fun close() {
        closed = true
        clear()
        if (initialized) runCatching { recognizer.close() }
    }
}
