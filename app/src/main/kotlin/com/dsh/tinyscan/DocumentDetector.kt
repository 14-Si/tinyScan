package com.dsh.tinyscan

import android.content.Context
import android.graphics.Bitmap
import android.graphics.PointF
import org.opencv.android.Utils
import org.opencv.core.Core
import org.opencv.core.Mat
import org.opencv.core.MatOfPoint
import org.opencv.core.MatOfPoint2f
import org.opencv.core.Point
import org.opencv.core.Size
import org.opencv.imgproc.Imgproc
import kotlin.math.acos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

/**
 * 基于 OpenCV 的文档四角检测（基线：边缘 + 轮廓 + 多边形逼近）。
 * 检测失败时返回整图四角，交给手动拖拽，不抛异常。
 */
object DocumentDetector {

    class Detection(val quad: Quad, val ok: Boolean, val reason: String = "")

    fun detect(ctx: Context, bitmap: Bitmap): Detection {
        val work = downscale(bitmap, ScanConfig.detectMaxDim)
        val rgba = Mat()
        var q: Quad? = null
        try {
            Utils.bitmapToMat(work, rgba)
            q = detectMat(rgba)
        } catch (e: Throwable) {
            q = null
        } finally {
            rgba.release()
            if (work !== bitmap) work.recycle()
        }
        if (q != null) return Detection(q, true)

        // 传统边缘法失败时用轻量分割模型兜底
        val seg = try { SegmentationDetector.detect(ctx, bitmap) } catch (e: Throwable) { null }
        if (seg != null) return Detection(seg, true, "分割")

        return Detection(Quad.defaultQuad(), false, "未找到四边形")
    }

    private fun detectMat(rgba: Mat): Quad? {
        val gray = Mat()
        Imgproc.cvtColor(rgba, gray, Imgproc.COLOR_RGBA2GRAY)
        Imgproc.GaussianBlur(gray, gray, Size(5.0, 5.0), 0.0)

        val edges = Mat()
        Imgproc.Canny(gray, edges, ScanConfig.cannyLow, ScanConfig.cannyHigh)

        val adaptive = Mat()
        Imgproc.adaptiveThreshold(
            gray, adaptive, 255.0, Imgproc.ADAPTIVE_THRESH_GAUSSIAN_C,
            Imgproc.THRESH_BINARY_INV, ScanConfig.adaptiveBlock, ScanConfig.adaptiveC
        )
        Core.bitwise_or(edges, adaptive, edges)

        val k = ScanConfig.closeKernel
        val kernel = Imgproc.getStructuringElement(Imgproc.MORPH_RECT, Size(k.toDouble(), k.toDouble()))
        Imgproc.morphologyEx(edges, edges, Imgproc.MORPH_CLOSE, kernel, Point(-1.0, -1.0), 2)

        val edgeQuad = bestQuad(edges, rgba.cols(), rgba.rows(), Imgproc.RETR_LIST)

        // 白纸/浅色背景时边缘可能断开，用亮度分割兜底
        val otsu = Mat()
        Imgproc.threshold(gray, otsu, 0.0, 255.0, Imgproc.THRESH_BINARY + Imgproc.THRESH_OTSU)
        val bigKernel = Imgproc.getStructuringElement(Imgproc.MORPH_RECT, Size(15.0, 15.0))
        Imgproc.morphologyEx(otsu, otsu, Imgproc.MORPH_CLOSE, bigKernel)
        Imgproc.morphologyEx(otsu, otsu, Imgproc.MORPH_OPEN, bigKernel)
        val otsuQuad = bestQuad(otsu, rgba.cols(), rgba.rows(), Imgproc.RETR_EXTERNAL)

        gray.release(); edges.release(); adaptive.release(); otsu.release(); kernel.release(); bigKernel.release()

        return edgeQuad ?: otsuQuad
    }

    private fun bestQuad(mask: Mat, w: Int, h: Int, mode: Int): Quad? {
        val contours = ArrayList<MatOfPoint>()
        Imgproc.findContours(mask, contours, Mat(), mode, Imgproc.CHAIN_APPROX_SIMPLE)
        val imgArea = w.toDouble() * h.toDouble()
        var best: Quad? = null
        var bestArea = 0.0
        for (c in contours) {
            val area = Imgproc.contourArea(c)
            if (area < imgArea * ScanConfig.minAreaRatio) continue
            val curve = MatOfPoint2f(*c.toArray())
            if (curve.total() < 4) { curve.release(); continue }
            val approx = MatOfPoint2f()
            Imgproc.approxPolyDP(curve, approx, ScanConfig.epsRatio * Imgproc.arcLength(curve, true), true)
            val pts = approx.toArray()
            if (pts.size == 4) {
                val quad = orderPoints(pts, w, h)
                if (quad != null && goodAngles(quad) && area > bestArea) {
                    bestArea = area
                    best = quad
                }
            }
            curve.release()
            approx.release()
        }
        return best
    }

    private fun orderPoints(pts: Array<Point>, w: Int, h: Int): Quad? {
        if (pts.size != 4) return null
        var tl = pts[0]; var br = pts[0]; var tr = pts[0]; var bl = pts[0]
        var minSum = Double.MAX_VALUE; var maxSum = -Double.MAX_VALUE
        var minDiff = Double.MAX_VALUE; var maxDiff = -Double.MAX_VALUE
        for (p in pts) {
            val sum = p.x + p.y
            val diff = p.x - p.y
            if (sum < minSum) { minSum = sum; tl = p }
            if (sum > maxSum) { maxSum = sum; br = p }
            if (diff > maxDiff) { maxDiff = diff; tr = p }
            if (diff < minDiff) { minDiff = diff; bl = p }
        }
        if (listOf(tl, tr, br, bl).distinct().size != 4) return null
        return Quad(
            PointF((tl.x / w).toFloat(), (tl.y / h).toFloat()),
            PointF((tr.x / w).toFloat(), (tr.y / h).toFloat()),
            PointF((br.x / w).toFloat(), (br.y / h).toFloat()),
            PointF((bl.x / w).toFloat(), (bl.y / h).toFloat())
        )
    }

    private fun goodAngles(q: Quad): Boolean {
        val p = q.points()
        if (signedArea(q) < 0) return false
        for (i in 0 until 4) {
            val prev = p[(i + 3) % 4]
            val cur = p[i]
            val next = p[(i + 1) % 4]
            val v1x = (prev.x - cur.x).toDouble()
            val v1y = (prev.y - cur.y).toDouble()
            val v2x = (next.x - cur.x).toDouble()
            val v2y = (next.y - cur.y).toDouble()
            val m1 = hypot(v1x, v1y)
            val m2 = hypot(v2x, v2y)
            if (m1 < 1e-6 || m2 < 1e-6) return false
            val cos = ((v1x * v2x + v1y * v2y) / (m1 * m2)).coerceIn(-1.0, 1.0)
            val deg = Math.toDegrees(acos(cos))
            if (deg < ScanConfig.minAngle || deg > ScanConfig.maxAngle) return false
        }
        return true
    }

    private fun signedArea(q: Quad): Double {
        val p = q.points()
        var s = 0.0
        for (i in 0 until 4) {
            val a = p[i]
            val b = p[(i + 1) % 4]
            s += (a.x.toDouble() * b.y - b.x.toDouble() * a.y)
        }
        return s / 2.0
    }

    fun downscale(src: Bitmap, maxDim: Int): Bitmap {
        val longest = max(src.width, src.height)
        if (longest <= maxDim) return src
        val scale = maxDim.toFloat() / longest
        val w = max(1, (src.width * scale).toInt())
        val h = max(1, (src.height * scale).toInt())
        return Bitmap.createScaledBitmap(src, w, h, true)
    }
}
