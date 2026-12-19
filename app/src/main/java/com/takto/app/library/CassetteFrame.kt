package com.takto.app.library

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import androidx.core.graphics.withSave
import com.takto.app.R

internal class CassetteFrame(context: Context) {
    private val carbon = context.getColor(R.color.takto_portrait_surface)
    private val graphite = context.getColor(R.color.player_graphite)
    private val ivory = context.getColor(R.color.takto_portrait_primary)
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)

    fun draw(canvas: Canvas) = with(canvas) {
        paint.style = Paint.Style.FILL
        paint.color = carbon
        drawRoundRect(-19f,-17f,1019f,1193f,46f,46f,paint)
        paint.color = graphite
        drawRoundRect(0f,0f,1000f,1176f,32f,32f,paint)
        paint.style = Paint.Style.STROKE
        paint.color = ivory
        paint.alpha = 155
        paint.strokeWidth = 4f
        drawRoundRect(2f,2f,998f,1174f,32f,32f,paint)
        paint.alpha = 66
        drawRoundRect(16f,16f,984f,1160f,23f,23f,paint)
        paint.style = Paint.Style.FILL
        paint.color = carbon
        drawRoundRect(30f,990f,970f,1144f,16f,16f,paint)
        paint.color = graphite
        drawRoundRect(368f,1032f,632f,1102f,10f,10f,paint)
        hub(canvas,255f)
        hub(canvas,745f)
    }

    private fun hub(canvas: Canvas, x: Float) = canvas.withSave {
        translate(x,1067f)
        paint.color = ivory
        drawCircle(0f,0f,54f,paint)
        paint.color = graphite
        drawCircle(0f,0f,50f,paint)
        paint.color = carbon
        drawCircle(0f,0f,30f,paint)
        paint.color = ivory
        repeat(6) {
            drawRect(-6f,24f,6f,44f,paint)
            rotate(60f)
        }
    }

}
