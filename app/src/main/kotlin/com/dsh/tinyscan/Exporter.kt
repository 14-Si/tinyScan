package com.dsh.tinyscan

import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.pdf.PdfDocument
import java.io.File
import java.io.FileOutputStream
import java.io.OutputStream
import kotlin.math.min

object Exporter {

    fun saveJpeg(bitmap: Bitmap, file: File, quality: Int = ScanConfig.jpegQuality): File {
        file.parentFile?.mkdirs()
        FileOutputStream(file).use { bitmap.compress(Bitmap.CompressFormat.JPEG, quality, it) }
        return file
    }

    fun writeJpeg(bitmap: Bitmap, out: OutputStream, quality: Int = ScanConfig.jpegQuality) {
        bitmap.compress(Bitmap.CompressFormat.JPEG, quality, out)
    }

    /** A4 单页 PDF（多页版本在后续里程碑加入）。 */
    fun writePdf(bitmap: Bitmap, out: OutputStream) {
        val doc = PdfDocument()
        try {
            val pageInfo = PdfDocument.PageInfo.Builder(PAGE_W, PAGE_H, 1).create()
            val page = doc.startPage(pageInfo)
            val canvas = page.canvas
            canvas.drawColor(Color.WHITE)
            val scale = min(PAGE_W.toFloat() / bitmap.width, PAGE_H.toFloat() / bitmap.height)
            val w = bitmap.width * scale
            val h = bitmap.height * scale
            val left = (PAGE_W - w) / 2f
            val top = (PAGE_H - h) / 2f
            canvas.drawBitmap(bitmap, null, RectF(left, top, left + w, top + h),
                Paint(Paint.FILTER_BITMAP_FLAG))
            doc.finishPage(page)
            doc.writeTo(out)
        } finally {
            doc.close()
        }
    }

    private const val PAGE_W = 595
    private const val PAGE_H = 842
}
