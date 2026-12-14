package io.github.romanvht.byedpi.ui

import android.content.Context
import android.graphics.*
import android.util.AttributeSet
import android.view.View
import io.github.romanvht.byedpi.utility.ThemeFx
import io.github.romanvht.byedpi.utility.getPreferences
import kotlin.math.*

/** Lightweight native artwork. Each scene uses the same 320 × 216 coordinate space. */
class ConnectionScene(context: Context, attrs: AttributeSet) : View(context, attrs) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER }
    private val wave = Path()
    private val style = context.getPreferences().getString("app_theme", "system")
    private val colors = intArrayOf(0xffed3747.toInt(), 0xff326ee4.toInt(), 0xfff4b800.toInt(), 0xff249b5f.toInt())
    private var active = false
    private var endpoint = ""
    private var motion = false
    private var changed = 0L
    private val titles = when (style) {
        "orbit" -> "Орбита пуста" to "Орбита активна"
        "flow" -> "Поток остановлен" to "Поток идёт"
        "stamp" -> "Пропуск не оформлен" to "Доступ разрешён"
        "metro" -> "Линия закрыта" to "Линия открыта"
        "tuner" -> "Эфир заглушён" to "Станция найдена"
        "bricks" -> "Стена на месте" to "Стена пробита"
        "pixel" -> "WALL AHEAD" to "LEVEL CLEAR!"
        "doge" -> "Не подключено" to "Подключено!!"
        "win98" -> "ByeByeDPI.exe" to "ByeByeDPI.exe"
        "impact" -> "КОГДА ОБХОД ВЫКЛЮЧЕН" to "НЕ СЕГОДНЯ"
        "sigma" -> "ОБЫЧНЫЙ ЧЕЛОВЕК" to "СИГМА"
        "gauge" -> "Доступ закрыт" to "Доступ открыт"
        "dotmatrix" -> "ОТКЛЮЧЕНО" to "ПОДКЛЮЧЕНО"
        else -> null
    }

    fun update(on: Boolean, address: String): String? {
        visibility = if (titles == null) GONE else VISIBLE
        motion = ThemeFx.enabled(context)
        endpoint = address
        if (active != on) {
            active = on
            changed = android.os.SystemClock.uptimeMillis()
        }
        invalidate()
        return if (on) titles?.second else titles?.first
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val w = MeasureSpec.getSize(widthMeasureSpec)
        setMeasuredDimension(w, min(w * 216 / 320, (260 * resources.displayMetrics.density).toInt()))
    }

    private fun Canvas.dot(x: Float, y: Float, radius: Float, color: Int, line: Float = 0f) {
        paint.color = color
        paint.style = if (line == 0f) Paint.Style.FILL else Paint.Style.STROKE
        paint.strokeWidth = line
        drawCircle(x, y, radius, paint)
    }

    private fun Canvas.block(x: Float, y: Float, w: Float, h: Float, color: Int, r: Float = 0f) {
        paint.style = Paint.Style.FILL
        paint.color = color
        drawRoundRect(x, y, x+w, y+h, r, r, paint)
    }

    private fun Canvas.label(s: String, x: Float, y: Float, size: Float, color: Int) {
        paint.style = Paint.Style.FILL
        paint.color = color
        paint.textSize = size
        drawText(s, x, y, paint)
    }

    private fun Canvas.power(color: Int) {
        paint.color = color
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = 3.5f
        drawArc(144f, 92f, 176f, 124f, -60f, 300f, false, paint)
        drawLine(160f, 87f, 160f, 108f, paint)
    }

    override fun onDraw(canvas: Canvas) = with(canvas) {
        val scale = height / 216f
        translate((width - scale * 320) / 2, 0f)
        scale(scale, scale)
        val now = android.os.SystemClock.uptimeMillis()
        val phase = if (motion && active) (now % 24000) * (2 * PI / 24000).toFloat() else 0f
        val progress = if (motion) ((now - changed) / 430f).coerceIn(0f, 1f) else 1f
        val amount = if (active) progress else 1f - progress
        val ink = 0xff182033.toInt()
        val white = Color.WHITE
        val grey = 0xff9ba2b2.toInt()
        val red = colors[0]
        val teal = 0xff58e6d9.toInt()
        val gold = 0xffffbd48.toInt()
        when (style) {
            "orbit" -> {
                val lime = 0xffc6ff32.toInt()
                val tint = if (active) lime else 0xff646b98.toInt()
                for (r in listOf(73f, 103f)) {
                    repeat(80) {
                        val a = it * PI / 40
                        dot(160 + cos(a).toFloat()*r, 108 + sin(a).toFloat()*r, .85f, tint)
                    }
                    repeat(2) {
                        val a = (if (r > 90) phase + .8f else -phase - .35f) + it * PI
                        dot(160 + cos(a).toFloat()*r, 108 + sin(a).toFloat()*r, 6f, tint)
                    }
                }
                dot(160f,108f,46f,tint, if (active) 0f else 2f)
                power(if (active) ink else tint)
            }
            "flow" -> {
                block(0f,0f,320f,216f,0xff041b22.toInt(),22f)
                repeat(13) { row ->
                    wave.rewind()
                    for (i in 0..80) {
                        val y = 18 + row*15 + amount * 10 * sin(i*.125f+phase*4+row*.22f)
                        if (i == 0) wave.moveTo(0f,y) else wave.lineTo(i*4f,y)
                    }
                    paint.style = Paint.Style.STROKE
                    paint.strokeWidth = 1.6f
                    paint.color = teal
                    paint.alpha = if (active) 255 - abs(row-6)*31 else 55
                    drawPath(wave,paint)
                }
            }
            "bricks" -> repeat(42) { i ->
                val x = i % 6
                val y = i / 6
                val h = if (x in 2..3 && y in 1..4) 1-amount else 1f
                val color = colors[(x+y*3)%4]
                block(x*53f+21, y*31f, 12f, 6*h, color, 3f)
                block(x*53f+2, y*31f+4, 49f, 25*h, color, 5f)
            }
            "metro" -> {
                val tint = if (active) 0xffe5002d.toInt() else grey
                block(32f,18f,9f,180f,tint,5f)
                listOf("Телефон", "ByeByeDPI", "Интернет").forEachIndexed { i, name ->
                    val y = 38f + 70*i
                    dot(36f,y,18f,tint)
                    dot(36f,y,12f,white)
                    label(name,170f,y+6,21f,ink)
                }
                label(endpoint,170f,134f,13f,ink)
                if (active) block(23f,30f+phase*22f,26f,14f,tint,5f)
            }
            "stamp" -> {
                rotate(-12f*amount,160f,108f)
                val tint = if (active) 0xffc4372a.toInt() else grey
                dot(160f,108f,92f,tint,4f)
                if (active) dot(160f,108f,84f,tint,2f)
                label(if (active) "РАЗРЕШЕНО" else "здесь печать",160f,115f,22f,tint)
                if (active) label("★    ★    ★",160f,155f,16f,tint)
            }
            "tuner" -> {
                block(2f,5f,316f,98f,0xfff7ebc1.toInt(),12f)
                repeat(41) { block(20+it*7f,29f,1f,if (it%5==0) 18f else 9f,ink) }
                repeat(5) { label((80+10*it).toString(),20+70f*it,65f,12f,ink) }
                block(32+201*amount,16f,3f,74f,red)
                block(2f,110f,316f,34f,Color.BLACK,6f)
                label(if (active) "$endpoint    ON" else "-- --- --- ---    OFF",160f,134f,19f,gold)
                dot(160f,181f,32f,gold)
                translate(0f,73f)
                power(ink)
            }
            "pixel" -> {
                block(0f,0f,320f,216f,0xff143e91.toInt())
                repeat(16) { block(it*20f,184f,20f,32f,if (it%2==0) 0xff00b600.toInt() else 0xff008401.toInt()) }
                repeat(7) { if (!active) block(132f,72+it*16f,40f,15f,0xffae5615.toInt()) }
                block(55+172*amount,146f - 78*sin(amount*PI.toFloat()),34f,38f,Color.YELLOW)
            }
            "doge" -> {
                label("wow",48f,30f,22f,colors[1])
                label(if (active) "такой обход" else "очень грусть",239f,42f,18f,red)
                dot(164f,113f,63f,ink)
                dot(160f,108f,60f,if (active) colors[3] else white)
                power(if (active) white else ink)
                label(if (active) "много связи" else "много тишина",182f,206f,17f,colors[1])
            }
            "win98" -> {
                block(2f,24f,316f,168f,0xffc0c0c0.toInt())
                block(5f,27f,310f,27f,0xff000080.toInt())
                label("ByeByeDPI.exe",90f,46f,17f,white)
                dot(42f,95f,20f,if (active) colors[1] else red)
                label(if (active) "i" else "−",42f,104f,26f,white)
                label(if (active) "Подключение активно" else "Запустить подключение?",188f,100f,16f,ink)
                block(18f,137f,284f,39f,white)
                label(endpoint,160f,163f,17f,ink)
            }
            "impact" -> label(if (active) "😎" else "😭",160f,156f,125f,white)
            "sigma" -> {
                dot(160f,108f,88f,if (active) gold else grey,2f)
                label("Σ",160f,139f,92f,if (active) gold else grey)
            }
            "dotmatrix" -> {
                repeat(25) { x -> repeat(25) { y ->
                    val d = (x-12)*(x-12)+(y-12)*(y-12)
                    if (d in 47..144) dot(64+x*8f,12+y*8f,2.4f,if (active) red else grey)
                } }
                power(white)
            }
            "gauge" -> {
                block(0f,0f,320f,216f,0xff171b20.toInt(),20f)
                if (amount > 0) {
                    paint.shader = RadialGradient(160f,108f,150f*amount,gold,Color.TRANSPARENT,Shader.TileMode.CLAMP)
                    drawRect(0f,0f,320f,216f,paint)
                    paint.shader = null
                }
                repeat(14) { block(0f,5+it*15f,320f,6f,0xff101216.toInt()) }
            }
        }
        if (motion && isShown && windowVisibility == VISIBLE &&
            (progress < 1 || active && style in listOf("flow", "orbit", "metro"))) postInvalidateDelayed(40)
    }
}
