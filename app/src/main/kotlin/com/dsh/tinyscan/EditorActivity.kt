package com.dsh.tinyscan

import android.app.Activity
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.os.Bundle
import android.view.Gravity
import android.view.ViewGroup
import android.widget.Button
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** 拍摄后的四角微调 + 透视校正 + 增强 + 导出。 */
class EditorActivity : Activity() {

    private lateinit var editor: QuadEditorView
    private lateinit var status: TextView
    private lateinit var doneBtn: Button
    private lateinit var retakeBtn: Button
    private lateinit var sourceFile: File
    private var display: Bitmap? = null
    private var busy = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        OpenCv.ensure()
        val path = intent.getStringExtra(EXTRA_PATH)
        if (path == null) { finish(); return }
        sourceFile = File(path)
        if (!sourceFile.exists()) { finish(); return }

        val bmp = decodeSampled(sourceFile, 2048)
        if (bmp == null) { finish(); return }
        display = bmp

        val root = FrameLayout(this).apply { setBackgroundColor(Color.BLACK) }

        editor = QuadEditorView(this).apply { bitmap = bmp }
        root.addView(editor, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))

        status = TextView(this).apply {
            setTextColor(Color.WHITE)
            textSize = 14f
            text = "正在检测纸张边缘…"
            setPadding(40, 30, 40, 30)
            setBackgroundColor(Color.argb(110, 0, 0, 0))
        }
        root.addView(status, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP))

        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setGravity(Gravity.CENTER)
            setPadding(40, 24, 40, 48)
            setBackgroundColor(Color.argb(140, 0, 0, 0))
        }
        retakeBtn = Button(this).apply {
            text = "重拍"
            setOnClickListener { finish() }
        }
        doneBtn = Button(this).apply {
            text = "完成"
            setOnClickListener { process() }
        }
        bar.addView(retakeBtn, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        bar.addView(doneBtn, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        root.addView(bar, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM))

        setContentView(root)

        Thread {
            val quad = DocumentDetector.detect(bmp)
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                editor.quad = quad
                editor.invalidate()
                status.text = "拖动四角微调，满意后点「完成」"
            }
        }.start()
    }

    private fun process() {
        if (busy) return
        setBusy(true)
        val quad = editor.quad.copy()
        Thread {
            try {
                val full = decodeSampled(sourceFile, ScanConfig.maxProcessDim)
                    ?: throw IllegalStateException("图片读取失败")
                val rectified = ImageProcessor.warp(full, quad)
                if (full !== display) full.recycle()
                val enhanced = ImageProcessor.enhance(rectified)
                rectified.recycle()

                val dir = File(filesDir, "scans").apply { mkdirs() }
                val stamp = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date())
                val jpg = Exporter.saveJpeg(enhanced, File(dir, "scan-$stamp.jpg"))
                val pdf = Exporter.savePdf(enhanced, File(dir, "scan-$stamp.pdf"))

                runOnUiThread {
                    if (isFinishing || isDestroyed) return@runOnUiThread
                    showResult(enhanced, jpg, pdf)
                }
            } catch (e: Throwable) {
                runOnUiThread {
                    if (isFinishing || isDestroyed) return@runOnUiThread
                    setBusy(false)
                    Toast.makeText(this, "处理失败：${e.message}", Toast.LENGTH_LONG).show()
                }
            }
        }.start()
    }

    private fun showResult(bmp: Bitmap, jpg: File, pdf: File) {
        val root = FrameLayout(this).apply { setBackgroundColor(Color.parseColor("#F7F6F2")) }
        val image = ImageView(this).apply {
            scaleType = ImageView.ScaleType.FIT_CENTER
            setImageBitmap(bmp)
        }
        root.addView(image, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))

        val info = TextView(this).apply {
            textSize = 13f
            setTextColor(Color.parseColor("#4A463C"))
            text = "已保存\n${jpg.name}\n${pdf.name}"
            setPadding(40, 120, 40, 24)
        }
        root.addView(info, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP))

        val done = Button(this).apply {
            text = "完成"
            setOnClickListener { finish() }
        }
        val lp = FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
            Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL)
        lp.bottomMargin = 72
        root.addView(done, lp)

        setContentView(root)
    }

    private fun setBusy(v: Boolean) {
        busy = v
        doneBtn.isEnabled = !v
        retakeBtn.isEnabled = !v
        if (v) status.text = "正在校正与增强…"
    }

    private fun decodeSampled(file: File, maxDim: Int): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.absolutePath, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        var sample = 1
        while (bounds.outWidth / sample > maxDim || bounds.outHeight / sample > maxDim) sample *= 2
        val opts = BitmapFactory.Options().apply { inSampleSize = sample }
        return BitmapFactory.decodeFile(file.absolutePath, opts)
    }

    override fun onDestroy() {
        super.onDestroy()
        display?.recycle()
        display = null
    }

    companion object {
        const val EXTRA_PATH = "path"
    }
}
