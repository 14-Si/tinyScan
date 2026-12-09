package com.dsh.tinyscan

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.hardware.camera2.CameraManager
import android.os.Bundle
import android.view.Gravity
import android.view.TextureView
import android.view.ViewGroup
import android.widget.Button
import android.widget.FrameLayout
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

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        OpenCv.ensure()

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
        shutter.isEnabled = false
        status.text = "正在拍摄…"
        engine.capture()
        shutter.postDelayed({ shutter.isEnabled = true }, 900)
    }

    private fun onPhoto(bytes: ByteArray) {
        status.text = "已拍摄"
        val file = try {
            saveJpeg(bytes)
        } catch (e: Exception) {
            Toast.makeText(this, "保存失败：${e.message}", Toast.LENGTH_SHORT).show()
            return
        }
        startActivity(Intent(this, EditorActivity::class.java)
            .putExtra(EditorActivity.EXTRA_PATH, file.absolutePath))
        status.text = "对准纸张，点下方按钮拍照"
    }

    private fun saveJpeg(bytes: ByteArray): File {
        val dir = File(filesDir, "scans").apply { mkdirs() }
        val name = "shot-" + SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date()) + ".jpg"
        val file = File(dir, name)
        file.writeBytes(bytes)
        return file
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
