package com.dsh.tinyscan

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.pm.PackageManager
import android.hardware.camera2.CameraManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.os.Bundle
import android.view.Gravity
import android.view.TextureView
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

class MainActivity : Activity() {

    private lateinit var texture: TextureView
    private lateinit var engine: CameraEngine
    private lateinit var status: TextView
    private lateinit var shutter: Button
    private lateinit var root: FrameLayout
    private var resultLayer: ViewGroup? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        root = FrameLayout(this).apply { setBackgroundColor(Color.BLACK) }

        texture = TextureView(this)
        val screenWidth = resources.displayMetrics.widthPixels
        val preview = runCatching {
            val cm = getSystemService(Context.CAMERA_SERVICE) as CameraManager
            val id = CameraSizes.pickBackCamera(cm)
            CameraSizes.choosePreview(CameraSizes.previewSizes(cm, id))
        }.getOrNull()
        val textureLp = if (preview != null) {
            val ratio = maxOf(preview.width, preview.height).toFloat() / minOf(preview.width, preview.height)
            FrameLayout.LayoutParams(screenWidth, (screenWidth * ratio).toInt(), Gravity.CENTER)
        } else {
            FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        }
        root.addView(texture, textureLp)

        status = TextView(this).apply {
            setTextColor(Color.WHITE)
            textSize = 14f
            text = "对准纸张，点下方按钮拍照"
            setPadding(48, 32, 48, 32)
            setBackgroundColor(Color.argb(110, 0, 0, 0))
        }
        root.addView(status, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP))

        shutter = Button(this).apply {
            text = "拍照"
            setOnClickListener { takePhoto() }
        }
        val shutterLp = FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
            Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL)
        shutterLp.bottomMargin = 96
        root.addView(shutter, shutterLp)

        setContentView(root)

        engine = CameraEngine(
            activity = this,
            textureView = texture,
            onJpeg = { bytes -> onPhoto(bytes) },
            onError = { msg ->
                status.text = msg
                Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
            }
        )

        ensurePermission()
    }

    private fun ensurePermission() {
        if (checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) {
            engine.start()
        } else {
            requestPermissions(arrayOf(Manifest.permission.CAMERA), REQ_CAMERA)
        }
    }

    override fun onRequestPermissionsResult(code: Int, perms: Array<out String>, results: IntArray) {
        super.onRequestPermissionsResult(code, perms, results)
        if (code == REQ_CAMERA) {
            if (results.isNotEmpty() && results[0] == PackageManager.PERMISSION_GRANTED) {
                engine.start()
            } else {
                status.text = "没有相机权限，无法扫描"
            }
        }
    }

    private fun takePhoto() {
        if (resultLayer != null) return
        shutter.isEnabled = false
        status.text = "正在拍摄…"
        engine.capture()
        shutter.postDelayed({ shutter.isEnabled = true }, 800)
    }

    private fun onPhoto(bytes: ByteArray) {
        status.text = "已拍摄"
        val file = try {
            saveJpeg(bytes)
        } catch (e: Exception) {
            Toast.makeText(this, "保存失败：${e.message}", Toast.LENGTH_SHORT).show()
            return
        }
        val bmp = decodeSampled(bytes, 1600)
        showResult(bmp, file)
    }

    private fun showResult(bmp: Bitmap?, file: File) {
        val layer = FrameLayout(this).apply { setBackgroundColor(Color.parseColor("#F7F6F2")) }

        val preview = ImageView(this).apply {
            setImageBitmap(bmp)
            scaleType = ImageView.ScaleType.FIT_CENTER
        }
        layer.addView(preview, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))

        val info = TextView(this).apply {
            setTextColor(Color.parseColor("#4A463C"))
            textSize = 13f
            text = "已保存 ${file.name}\n（下一步：自动检测四角 + 透视校正）"
            setPadding(48, 150, 48, 0)
        }
        layer.addView(info, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP))

        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setGravity(Gravity.CENTER)
            setPadding(32, 24, 32, 40)
        }
        val again = Button(this).apply {
            text = "重拍"
            setOnClickListener { closeResult() }
        }
        val keep = Button(this).apply {
            text = "完成"
            setOnClickListener {
                Toast.makeText(this@MainActivity, "已保存到应用目录", Toast.LENGTH_SHORT).show()
                closeResult()
            }
        }
        bar.addView(again, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        bar.addView(keep, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        layer.addView(bar, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT,
            Gravity.BOTTOM))

        root.addView(layer, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        resultLayer = layer
    }

    private fun closeResult() {
        resultLayer?.let { root.removeView(it) }
        resultLayer = null
        status.text = "对准纸张，点下方按钮拍照"
    }

    private fun saveJpeg(bytes: ByteArray): File {
        val dir = File(filesDir, "scans").apply { mkdirs() }
        val name = "scan-" + SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date()) + ".jpg"
        val file = File(dir, name)
        file.writeBytes(bytes)
        return file
    }

    private fun decodeSampled(bytes: ByteArray, maxDim: Int): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        var sample = 1
        while (bounds.outWidth / sample > maxDim || bounds.outHeight / sample > maxDim) sample *= 2
        val opts = BitmapFactory.Options().apply { inSampleSize = sample }
        return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
    }

    override fun onResume() {
        super.onResume()
        if (checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) {
            engine.start()
        }
    }

    override fun onPause() {
        super.onPause()
        engine.stop()
    }

    override fun onDestroy() {
        super.onDestroy()
        engine.shutdown()
    }

    companion object {
        private const val REQ_CAMERA = 1001
    }
}
