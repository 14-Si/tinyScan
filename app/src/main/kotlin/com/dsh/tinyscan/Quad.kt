package com.dsh.tinyscan

import android.graphics.PointF
import org.opencv.core.Point

/**
 * 文档四角，坐标归一化到 0..1（相对图片宽高），顺序固定：左上、右上、右下、左下。
 */
class Quad(
    val tl: PointF = PointF(0.05f, 0.05f),
    val tr: PointF = PointF(0.95f, 0.05f),
    val br: PointF = PointF(0.95f, 0.95f),
    val bl: PointF = PointF(0.05f, 0.95f)
) {
    fun copy(): Quad = Quad(PointF(tl.x, tl.y), PointF(tr.x, tr.y), PointF(br.x, br.y), PointF(bl.x, bl.y))

    fun points(): Array<PointF> = arrayOf(tl, tr, br, bl)

    fun clamp() {
        listOf(tl, tr, br, bl).forEach {
            it.x = it.x.coerceIn(0f, 1f)
            it.y = it.y.coerceIn(0f, 1f)
        }
    }

    /** 转到像素坐标，用于 OpenCV。 */
    fun toPixelPoints(width: Int, height: Int): Array<Point> = arrayOf(
        Point(tl.x * width.toDouble(), tl.y * height.toDouble()),
        Point(tr.x * width.toDouble(), tr.y * height.toDouble()),
        Point(br.x * width.toDouble(), br.y * height.toDouble()),
        Point(bl.x * width.toDouble(), bl.y * height.toDouble())
    )

    companion object {
        fun defaultQuad(): Quad = Quad()
    }
}
