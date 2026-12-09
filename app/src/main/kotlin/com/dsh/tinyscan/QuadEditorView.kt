package com.dsh.tinyscan

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PointF
import android.graphics.RectF
import android.view.MotionEvent
import android.view.View
import kotlin.math.hypot
import kotlin.math.min

/** 显示照片与四角，支持拖动角点。 */
class QuadEditorView(context: Context) : View(context) {

    var bitmap: Bitmap? = null
    var quad: Quad = Quad.defaultQuad()
    var onQuadChanged: ((Quad) -> Unit)? = null

    private val linePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#4CAF50")
        style = Paint.Style.STROKE
        strokeWidth = dp(2f)
        strokeJoin = Paint.Join.ROUND
    }
    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#332F6B3A")
        style = Paint.Style.FILL
    }
    private val handleFill = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        style = Paint.Style.FILL
    }
    private val handleStroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#2F6B3A")
        style = Paint.Style.STROKE
        strokeWidth = dp(2.5f)
    }
    private val imagePaint = Paint(Paint.FILTER_BITMAP_FLAG)
    private val rect = RectF()
    private var active = -1

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val bmp = bitmap ?: return
        rect.set(fitRect(width, height, bmp.width, bmp.height))
        canvas.drawBitmap(bmp, null, rect, imagePaint)

        val pts = quad.points().map { toView(it) }
        val path = Path().apply {
            moveTo(pts[0].x, pts[0].y)
            lineTo(pts[1].x, pts[1].y)
            lineTo(pts[2].x, pts[2].y)
            lineTo(pts[3].x, pts[3].y)
            close()
        }
        canvas.drawPath(path, fillPaint)
        canvas.drawPath(path, linePaint)
        for (p in pts) {
            canvas.drawCircle(p.x, p.y, dp(11f), handleFill)
            canvas.drawCircle(p.x, p.y, dp(11f), handleStroke)
        }
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (bitmap == null) return false
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                active = nearestCorner(event.x, event.y)
                return active >= 0
            }
            MotionEvent.ACTION_MOVE -> {
                if (active >= 0) {
                    val p = quad.points()[active]
                    p.x = ((event.x - rect.left) / rect.width()).coerceIn(0f, 1f)
                    p.y = ((event.y - rect.top) / rect.height()).coerceIn(0f, 1f)
                    invalidate()
                }
                return active >= 0
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                if (active >= 0) onQuadChanged?.invoke(quad)
                active = -1
                invalidate()
                return true
            }
        }
        return false
    }

    private fun nearestCorner(x: Float, y: Float): Int {
        val pts = quad.points().map { toView(it) }
        var best = -1
        var bestDist = dp(36f)
        pts.forEachIndexed { i, p ->
            val d = hypot((p.x - x).toDouble(), (p.y - y).toDouble()).toFloat()
            if (d < bestDist) { bestDist = d; best = i }
        }
        return best
    }

    private fun toView(p: PointF) = PointF(
        rect.left + p.x * rect.width(),
        rect.top + p.y * rect.height()
    )

    private fun fitRect(vw: Int, vh: Int, bw: Int, bh: Int): RectF {
        if (bw == 0 || bh == 0) return RectF(0f, 0f, vw.toFloat(), vh.toFloat())
        val scale = min(vw.toFloat() / bw, vh.toFloat() / bh)
        val w = bw * scale
        val h = bh * scale
        val left = (vw - w) / 2f
        val top = (vh - h) / 2f
        return RectF(left, top, left + w, top + h)
    }

    private fun dp(v: Float): Float = v * resources.displayMetrics.density
}
