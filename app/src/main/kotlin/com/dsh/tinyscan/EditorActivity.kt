package com.dsh.tinyscan

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
import android.os.Build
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

        val bmp = ImageLoader.decode(sourceFile, 2048)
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

        if (Build.VERSION.SDK_INT <= 28 &&
            checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.WRITE_EXTERNAL_STORAGE), REQ_STORAGE)
        }

        Thread {
            val det = DocumentDetector.detect(this, bmp)
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                editor.quad = det.quad
                editor.invalidate()
                status.text = if (det.ok) "已自动识别四角，可拖动微调"
                              else "没识别到纸张（${det.reason}），请拖动四角"
            }
        }.start()
    }

    private fun process() {
        if (busy) return
        if (Build.VERSION.SDK_INT <= 28 &&
            checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.WRITE_EXTERNAL_STORAGE), REQ_STORAGE)
            Toast.makeText(this, "请先允许存储权限，再点完成", Toast.LENGTH_LONG).show()
            return
        }
        setBusy(true)
        val quad = editor.quad.copy()
        Thread {
            try {
                val full = ImageLoader.decode(sourceFile, ScanConfig.maxProcessDim)
                    ?: throw IllegalStateException("图片读取失败")
                val rectified = ImageProcessor.warp(full, quad)
                if (full !== display) full.recycle()
                val enhanced = ImageProcessor.enhance(rectified)
                rectified.recycle()

                val stamp = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date())
                var img = PublicStore.saveImage(this, "scan-$stamp.jpg") { out ->
                    Exporter.writeJpeg(enhanced, out)
                }
                val imgError = PublicStore.lastError
                var pdf = PublicStore.savePdf(this, "scan-$stamp.pdf") { out ->
                    Exporter.writePdf(enhanced, out)
                }
                if (img == null) {
                    img = PublicStore.saveFallbackImage(this, "scan-$stamp.jpg") { out ->
                        Exporter.writeJpeg(enhanced, out)
                    }
                }

                runOnUiThread {
                    if (isFinishing || isDestroyed) return@runOnUiThread
                    if (img == null && pdf == null) {
                        setBusy(false)
                        Toast.makeText(this, "保存失败（SDK ${Build.VERSION.SDK_INT}）：${imgError ?: PublicStore.lastError ?: "未知原因"}", Toast.LENGTH_LONG).show()
                    } else {
                        showResult(enhanced, img, pdf)
                    }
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

    private fun showResult(bmp: Bitmap, img: PublicStore.Saved?, pdf: PublicStore.Saved?) {
        val root = FrameLayout(this).apply { setBackgroundColor(Color.parseColor("#F7F6F2")) }
        val image = ImageView(this).apply {
            scaleType = ImageView.ScaleType.FIT_CENTER
            setImageBitmap(bmp)
        }
        root.addView(image, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))

        val sb = StringBuilder("已保存：\n")
        if (img != null) sb.append("图片 ${img.label}\n")
        if (pdf != null) sb.append("PDF ${pdf.label}\n")
        if (img == null) sb.append("图片保存失败\n")
        if (pdf == null) sb.append("PDF 保存失败\n")

        val info = TextView(this).apply {
            textSize = 13f
            setTextColor(Color.parseColor("#2F2B24"))
            text = sb.toString()
            setPadding(40, 120, 40, 24)
            setBackgroundColor(Color.argb(235, 255, 255, 255))
        }
        root.addView(info, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP))

        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setGravity(Gravity.CENTER)
            setPadding(40, 24, 40, 48)
        }
        val done = Button(this).apply {
            text = "完成"
            setOnClickListener { finish() }
        }
        bar.addView(done, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        if (img != null) {
            val open = Button(this).apply {
                text = "打开图片"
                setOnClickListener { openUri(img.uri, "image/jpeg") }
            }
            bar.addView(open, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        }
        root.addView(bar, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM))

        setContentView(root)
    }

    private fun openUri(uri: Uri, mime: String) {
        try {
            startActivity(Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, mime)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            })
        } catch (e: Throwable) {
            Toast.makeText(this, "没有可以打开它的应用", Toast.LENGTH_SHORT).show()
        }
    }

    private fun setBusy(v: Boolean) {
        busy = v
        doneBtn.isEnabled = !v
        retakeBtn.isEnabled = !v
        if (v) status.text = "正在校正与增强…"
    }

    override fun onDestroy() {
        super.onDestroy()
        display?.recycle()
        display = null
    }

    companion object {
        const val EXTRA_PATH = "path"
        private const val REQ_STORAGE = 2001
    }
}
