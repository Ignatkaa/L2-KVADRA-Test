package com.l2farm.kvadratest

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.media.Image
import android.view.MotionEvent
import android.view.View
import java.io.File
import kotlin.math.abs
import kotlin.math.min
import kotlin.math.roundToInt

object SkillCalibration {
    const val FILE = "skill-reference.png"
    const val CAPTURE_PACKAGE = "skillReferencePackage"
    const val CAPTURE_STATUS = "skillReferenceStatus"
    fun key(game: String, slot: Int): String = "skillTemplate:$game:$slot"

    /** A packed RGB read which respects Y row padding and buffer size. */
    fun ready(image: Image, templates: Map<Int, SkillTemplate>, controls: GameControls?): Map<Int, GameControlPoint> {
        if (controls == null || templates.isEmpty()) return emptyMap()
        val p = image.planes.firstOrNull() ?: return emptyMap()
        val bytes = p.buffer
        fun rgb(x: Int, y: Int): Int? {
            if (x !in 0 until image.width || y !in 0 until image.height || p.pixelStride < 3)
                return null
            val offset = y.toLong() * p.rowStride + x.toLong() * p.pixelStride
            if (offset < 0 || offset + 2 >= bytes.limit()) return null
            val i = offset.toInt()
            return ((bytes[i].toInt() and 255) shl 16) or
                ((bytes[i+1].toInt() and 255) shl 8) or (bytes[i+2].toInt() and 255)
        }
        val points = LinkedHashMap<Int, GameControlPoint>()
        for ((slot,t) in templates) {
            val radius = maxOf(24, image.width / 40)
            fun near(p: GameControlPoint) = abs(p.x-t.x) < radius && abs(p.y-t.y) < radius
            if (near(controls.target) || near(controls.attack) ||
                points.values.any(::near) || !t.matches(image.width,image.height,::rgb)) continue
            points[slot] = GameControlPoint(t.x,t.y)
        }
        return points
    }

    fun choosePoint(activity: Activity, game: String, slot: Int, done: (String) -> Unit) {
        val prefs = activity.getSharedPreferences("diagnostics",Context.MODE_PRIVATE)
        val file = File(activity.cacheDir,FILE)
        val label = if (slot == 5) "Подбор" else "Навык $slot"
        if (prefs.getString(CAPTURE_PACKAGE,null) != game || !file.isFile) {
            AlertDialog.Builder(activity).setTitle(label)
                .setMessage("Для новой привязки сними приватный кадр. Прежний образец можно удалить сейчас.")
                .setNeutralButton("Удалить образец") { _,_ ->
                    prefs.edit().remove(key(game,slot)).apply(); done("$label: образец сброшен.")
                }.setNegativeButton("Закрыть",null).show()
            return
        }
        val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.path,opts)
        if (opts.outWidth !in 480..5000 || opts.outHeight !in 300..3000 ||
            opts.outWidth.toLong()*opts.outHeight > 10_000_000L) {
            done("Размер кадра не поддерживается."); return
        }
        val bitmap = BitmapFactory.decodeFile(file.path) ?: run { done("Не удалось открыть кадр."); return }
        var chosen: SkillTemplate? = null
        val window = object : View(activity) {
            val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
            var rect = RectF()
            override fun onDraw(canvas: Canvas) {
                val scale = min(width.toFloat()/bitmap.width,height.toFloat()/bitmap.height)
                val w = bitmap.width*scale
                val h = bitmap.height*scale
                rect = RectF((width-w)/2,(height-h)/2,(width+w)/2,(height+h)/2)
                canvas.drawBitmap(bitmap,null,rect,paint)
                chosen?.let { t ->
                    paint.color = Color.CYAN
                    paint.style = Paint.Style.STROKE
                    paint.strokeWidth = 3f
                    canvas.drawCircle(rect.left+t.x*scale,rect.top+t.y*scale,14f,paint)
                    paint.style = Paint.Style.FILL
                }
            }
            override fun performClick(): Boolean { super.performClick(); return true }
            override fun onTouchEvent(event: MotionEvent): Boolean {
                if (event.action == MotionEvent.ACTION_UP && rect.contains(event.x,event.y)) {
                    val x = ((event.x-rect.left)*bitmap.width/rect.width()).roundToInt()
                    val y = ((event.y-rect.top)*bitmap.height/rect.height()).roundToInt()
                    chosen = SkillTemplate.fromPixels(bitmap.width,bitmap.height,x,y) { a,b ->
                        bitmap.getPixel(a,b)
                    }
                    performClick()
                    invalidate()
                }
                return true
            }
        }
        val height = (activity.resources.displayMetrics.heightPixels * .62f).toInt()
        val frame = android.widget.FrameLayout(activity)
        frame.addView(window,android.widget.FrameLayout.LayoutParams(-1,height))
        val dialog = AlertDialog.Builder(activity)
            .setTitle("$label: отметь центр готовой кнопки")
            .setView(frame)
            .setPositiveButton("Сохранить",null)
            .setNeutralButton("Сбросить") { _,_ -> prefs.edit().remove(key(game,slot)).apply(); done("$label: образец сброшен.") }
            .setNegativeButton("Отмена",null)
            .create()
        dialog.setOnDismissListener { bitmap.recycle() }
        dialog.show()
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
            val t = chosen
            if (t == null) {
                android.widget.Toast.makeText(activity,"Выбери контрастную кнопку в нижней части кадра",android.widget.Toast.LENGTH_SHORT).show()
            } else {
                prefs.edit().putString(key(game,slot),t.encode()).apply()
                done("$label: образец сохранён.")
                dialog.dismiss()
            }
        }
    }
}
