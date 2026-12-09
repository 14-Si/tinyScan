package com.dsh.tinyscan

import android.content.Context
import android.graphics.Bitmap
import android.graphics.PointF
import org.opencv.android.Utils
import org.opencv.core.Core
import org.opencv.core.CvType
import org.opencv.core.Mat
import org.opencv.core.MatOfPoint
import org.opencv.core.MatOfPoint2f
import org.opencv.core.Scalar
import org.opencv.core.Size
import org.opencv.dnn.Dnn
import org.opencv.dnn.Net
import org.opencv.imgproc.Imgproc
import java.io.File

/**
 * 轻量分割兜底：u2netp（Apache-2.0，4.6MB）把纸张从背景里分出，
 * 再取最大轮廓的四边形。只在传统边缘检测失败时调用。
 */
object SegmentationDetector {

    private const val MODEL = "u2netp.onnx"
    private const val INPUT = 320
    private const val THRESHOLD = 0.5

    @Volatile
    private var net: Net? = null

    fun detect(ctx: Context, bitmap: Bitmap): Quad? {
        val modelPath = ensureModel(ctx) ?: return null
        val network = load(modelPath) ?: return null

        val work = DocumentDetector.downscale(bitmap, ScanConfig.detectMaxDim)
        val rgba = Mat()
        return try {
            Utils.bitmapToMat(work, rgba)
            val rgb = Mat()
            Imgproc.cvtColor(rgba, rgb, Imgproc.COLOR_RGBA2RGB)

            val f32 = Mat()
            rgb.convertTo(f32, CvType.CV_32F, 1.0 / 255.0)
            Core.subtract(f32, Scalar(0.485, 0.456, 0.406), f32)
            Core.divide(f32, Scalar(0.229, 0.224, 0.225), f32)

            val blob = Dnn.blobFromImage(f32, 1.0, Size(INPUT.toDouble(), INPUT.toDouble()),
                Scalar(0.0, 0.0, 0.0), false, false, CvType.CV_32F)
            network.setInput(blob)
            val out = network.forward()

            val mask = Mat(INPUT, INPUT, CvType.CV_32F)
            out.reshape(1, INPUT).copyTo(mask)
            out.release()

            val bin = Mat()
            Imgproc.threshold(mask, bin, THRESHOLD, 255.0, Imgproc.THRESH_BINARY)
            bin.convertTo(bin, CvType.CV_8U)
            Imgproc.resize(bin, bin, Size(rgba.cols().toDouble(), rgba.rows().toDouble()),
                0.0, 0.0, Imgproc.INTER_LINEAR)
            Imgproc.threshold(bin, bin, 127.0, 255.0, Imgproc.THRESH_BINARY)

            val kernel = Imgproc.getStructuringElement(Imgproc.MORPH_RECT, Size(5.0, 5.0))
            Imgproc.morphologyEx(bin, bin, Imgproc.MORPH_CLOSE, kernel)
            Imgproc.morphologyEx(bin, bin, Imgproc.MORPH_OPEN, kernel)

            val contours = ArrayList<MatOfPoint>()
            Imgproc.findContours(bin, contours, Mat(), Imgproc.RETR_EXTERNAL, Imgproc.CHAIN_APPROX_SIMPLE)
            val imgArea = rgba.cols().toDouble() * rgba.rows().toDouble()
            var best: Quad? = null
            var bestArea = 0.0
            for (c in contours) {
                val area = Imgproc.contourArea(c)
                if (area < imgArea * 0.08) continue
                if (area > imgArea * 0.96) continue
                val q = quadFromContour(c, rgba.cols(), rgba.rows()) ?: continue
                if (area > bestArea) { bestArea = area; best = q }
            }

            blob.release(); mask.release(); bin.release(); f32.release(); rgb.release()
            kernel.release()
            best
        } catch (e: Throwable) {
            null
        } finally {
            rgba.release()
            if (work !== bitmap) work.recycle()
        }
    }

    private fun quadFromContour(c: MatOfPoint, w: Int, h: Int): Quad? {
        val curve = MatOfPoint2f(*c.toArray())
        val peri = Imgproc.arcLength(curve, true)
        for (eps in doubleArrayOf(0.01, 0.02, 0.03, 0.05, 0.08)) {
            val approx = MatOfPoint2f()
            Imgproc.approxPolyDP(curve, approx, eps * peri, true)
            val pts = approx.toArray()
            approx.release()
            if (pts.size == 4) {
                val q = orderPoints(pts, w, h) ?: continue
                if (q != null) { curve.release(); return q }
            }
        }
        curve.release()
        return null
    }

    private fun orderPoints(pts: Array<org.opencv.core.Point>, w: Int, h: Int): Quad? {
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

    private fun ensureModel(ctx: Context): String? {
        return try {
            val file = File(ctx.filesDir, MODEL)
            if (!file.exists() || file.length() < 1024) {
                ctx.assets.open(MODEL).use { input ->
                    file.outputStream().use { output -> input.copyTo(output) }
                }
            }
            file.absolutePath
        } catch (e: Throwable) {
            null
        }
    }

    @Synchronized
    private fun load(path: String): Net? {
        net?.let { return it }
        return try {
            val n = Dnn.readNetFromONNX(path)
            n.setPreferableBackend(Dnn.DNN_BACKEND_OPENCV)
            n.setPreferableTarget(Dnn.DNN_TARGET_CPU)
            net = n
            n
        } catch (e: Throwable) {
            null
        }
    }
}
