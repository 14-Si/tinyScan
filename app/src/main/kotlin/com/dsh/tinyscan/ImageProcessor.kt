package com.dsh.tinyscan

import android.graphics.Bitmap
import org.opencv.android.Utils
import org.opencv.core.Core
import org.opencv.core.Mat
import org.opencv.core.MatOfPoint2f
import org.opencv.core.Point
import org.opencv.core.Size
import org.opencv.imgproc.Imgproc
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

object ImageProcessor {

    /** 透视校正：把四角映射成矩形。 */
    fun warp(src: Bitmap, quad: Quad, maxDim: Int = ScanConfig.maxProcessDim): Bitmap {
        val rgba = Mat()
        Utils.bitmapToMat(src, rgba)
        try {
            val p = quad.toPixelPoints(src.width, src.height)
            val w = max(dist(p[0], p[1]), dist(p[3], p[2])).toInt().coerceAtLeast(1)
            val h = max(dist(p[0], p[3]), dist(p[1], p[2])).toInt().coerceAtLeast(1)

            val srcPts = MatOfPoint2f(p[0], p[1], p[2], p[3])
            val dstPts = MatOfPoint2f(
                Point(0.0, 0.0), Point(w - 1.0, 0.0),
                Point(w - 1.0, h - 1.0), Point(0.0, h - 1.0)
            )
            val m = Imgproc.getPerspectiveTransform(srcPts, dstPts)
            val out = Mat()
            Imgproc.warpPerspective(
                rgba, out, m, Size(w.toDouble(), h.toDouble()),
                Imgproc.INTER_CUBIC, Core.BORDER_REPLICATE
            )
            var bmp = toBitmap(out)
            out.release(); m.release(); srcPts.release(); dstPts.release()

            val longest = max(bmp.width, bmp.height)
            if (longest > maxDim) {
                val s = maxDim.toFloat() / longest
                val scaled = Bitmap.createScaledBitmap(
                    bmp, max(1, (bmp.width * s).toInt()), max(1, (bmp.height * s).toInt()), true
                )
                bmp.recycle()
                bmp = scaled
            }
            return bmp
        } finally {
            rgba.release()
        }
    }

    /** 基础增强：灰度世界白平衡 + L 通道 CLAHE。 */
    fun enhance(src: Bitmap): Bitmap {
        val rgba = Mat()
        Utils.bitmapToMat(src, rgba)
        try {
            val rgb = Mat()
            Imgproc.cvtColor(rgba, rgb, Imgproc.COLOR_RGBA2RGB)

            val channels = ArrayList<Mat>()
            Core.split(rgb, channels)
            val means = DoubleArray(channels.size) { Core.mean(channels[it]).`val`[0] }
            val avg = means.average()
            for (i in channels.indices) {
                val gain = if (means[i] < 1.0) 1.0 else (avg / means[i]).coerceIn(0.8, 1.25)
                Core.convertScaleAbs(channels[i], channels[i], gain, 0.0)
            }
            Core.merge(channels, rgb)

            val lab = Mat()
            Imgproc.cvtColor(rgb, lab, Imgproc.COLOR_RGB2Lab)
            val labCh = ArrayList<Mat>()
            Core.split(lab, labCh)
            val clahe = Imgproc.createCLAHE(2.5, Size(8.0, 8.0))
            clahe.apply(labCh[0], labCh[0])
            Core.merge(labCh, lab)
            Imgproc.cvtColor(lab, rgb, Imgproc.COLOR_Lab2RGB)

            val out = Mat()
            Imgproc.cvtColor(rgb, out, Imgproc.COLOR_RGB2RGBA)
            val bmp = toBitmap(out)
            out.release(); lab.release(); rgb.release()
            return bmp
        } finally {
            rgba.release()
        }
    }

    private fun toBitmap(mat: Mat): Bitmap {
        val bmp = Bitmap.createBitmap(mat.cols(), mat.rows(), Bitmap.Config.ARGB_8888)
        Utils.matToBitmap(mat, bmp)
        return bmp
    }

    private fun dist(a: Point, b: Point): Double = hypot(a.x - b.x, a.y - b.y)
}
