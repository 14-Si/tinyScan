package com.dsh.tinyscan

import android.app.Activity
import android.content.Context
import android.graphics.ImageFormat
import android.graphics.SurfaceTexture
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CameraManager
import android.media.ImageReader
import android.os.Handler
import android.os.HandlerThread
import android.util.Size
import android.view.Surface
import android.view.TextureView
import kotlin.math.abs

/**
 * Camera2 封装：负责预览、拍照，输出 JPEG 字节。
 * 只依赖系统 Camera2 API，不引入第三方相机库。
 */
class CameraEngine(
    private val activity: Activity,
    private val textureView: TextureView,
    private val onJpeg: (ByteArray) -> Unit,
    private val onError: (String) -> Unit
) : TextureView.SurfaceTextureListener {

    private val cameraManager = activity.getSystemService(Context.CAMERA_SERVICE) as CameraManager
    private val thread = HandlerThread("tinyscan-camera").apply { start() }
    private val handler = Handler(thread.looper)

    private var cameraId: String = ""
    private var device: CameraDevice? = null
    private var session: CameraCaptureSession? = null
    private var jpegReader: ImageReader? = null
    private var jpegSize: Size = Size(0, 0)
    private var sensorOrientation = 0
    private var facing = CameraCharacteristics.LENS_FACING_BACK
    private var opening = false

    fun start() {
        textureView.surfaceTextureListener = this
        if (textureView.isAvailable && device == null && !opening) {
            textureView.surfaceTexture?.let { open(it) }
        }
    }

    fun stop() {
        opening = false
        try { session?.close() } catch (_: Exception) {}
        try { device?.close() } catch (_: Exception) {}
        session = null
        device = null
        try { jpegReader?.close() } catch (_: Exception) {}
        jpegReader = null
    }

    fun shutdown() {
        stop()
        thread.quitSafely()
    }

    override fun onSurfaceTextureAvailable(st: SurfaceTexture, width: Int, height: Int) {
        open(st)
    }

    override fun onSurfaceTextureSizeChanged(st: SurfaceTexture, width: Int, height: Int) {}
    override fun onSurfaceTextureDestroyed(st: SurfaceTexture) = true
    override fun onSurfaceTextureUpdated(st: SurfaceTexture) {}

    private fun open(st: SurfaceTexture) {
        if (opening || device != null) return
        opening = true
        try {
            cameraId = pickBackCamera()
            val ch = cameraManager.getCameraCharacteristics(cameraId)
            sensorOrientation = ch.get(CameraCharacteristics.SENSOR_ORIENTATION) ?: 0
            facing = ch.get(CameraCharacteristics.LENS_FACING) ?: CameraCharacteristics.LENS_FACING_BACK
            val map = ch.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)
            val previewSizes = map?.getOutputSizes(SurfaceTexture::class.java) ?: emptyArray()
            val preview = choosePreviewSize(previewSizes)
            val jpegSizes = map?.getOutputSizes(ImageFormat.JPEG) ?: emptyArray()
            jpegSize = jpegSizes.maxByOrNull { it.width.toLong() * it.height } ?: Size(1920, 1080)

            st.setDefaultBufferSize(preview.width, preview.height)
            jpegReader = ImageReader.newInstance(jpegSize.width, jpegSize.height, ImageFormat.JPEG, 2).also { r ->
                r.setOnImageAvailableListener({ reader -> handleJpeg(reader) }, handler)
            }
            val surface = Surface(st)
            cameraManager.openCamera(cameraId, object : CameraDevice.StateCallback() {
                override fun onOpened(camera: CameraDevice) {
                    opening = false
                    device = camera
                    createSession(surface)
                }
                override fun onDisconnected(camera: CameraDevice) {
                    opening = false
                    camera.close()
                    device = null
                    postError("相机已断开")
                }
                override fun onError(camera: CameraDevice, error: Int) {
                    opening = false
                    camera.close()
                    device = null
                    postError("相机打开失败（$error）")
                }
            }, handler)
        } catch (e: Exception) {
            opening = false
            postError("相机初始化失败：${e.message}")
        }
    }

    private fun createSession(previewSurface: Surface) {
        val dev = device ?: return
        val reader = jpegReader ?: return
        try {
            dev.createCaptureSession(arrayListOf(previewSurface, reader.surface),
                object : CameraCaptureSession.StateCallback() {
                    override fun onConfigured(s: CameraCaptureSession) {
                        session = s
                        try {
                            val b = dev.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW)
                            b.addTarget(previewSurface)
                            b.set(android.hardware.camera2.CaptureRequest.CONTROL_AF_MODE,
                                android.hardware.camera2.CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE)
                            s.setRepeatingRequest(b.build(), null, handler)
                        } catch (e: Exception) {
                            postError("预览启动失败：${e.message}")
                        }
                    }
                    override fun onConfigureFailed(s: CameraCaptureSession) {
                        postError("预览会话创建失败")
                    }
                }, handler)
        } catch (e: Exception) {
            postError("预览创建异常：${e.message}")
        }
    }

    fun capture() {
        val s = session
        val d = device
        val reader = jpegReader
        if (s == null || d == null || reader == null) {
            postError("相机还没准备好")
            return
        }
        try {
            val b = d.createCaptureRequest(CameraDevice.TEMPLATE_STILL_CAPTURE)
            b.addTarget(reader.surface)
            b.set(android.hardware.camera2.CaptureRequest.CONTROL_AF_MODE,
                android.hardware.camera2.CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE)
            b.set(android.hardware.camera2.CaptureRequest.JPEG_ORIENTATION, jpegRotation())
            s.capture(b.build(), null, handler)
        } catch (e: Exception) {
            postError("拍照失败：${e.message}")
        }
    }

    private fun handleJpeg(reader: ImageReader) {
        val image = try { reader.acquireNextImage() } catch (e: Exception) { null } ?: return
        try {
            val buffer = image.planes[0].buffer
            val bytes = ByteArray(buffer.remaining())
            buffer.get(bytes)
            activity.runOnUiThread { onJpeg(bytes) }
        } finally {
            image.close()
        }
    }

    private fun jpegRotation(): Int {
        val rotation = activity.windowManager.defaultDisplay.rotation
        val degrees = when (rotation) {
            Surface.ROTATION_90 -> 90
            Surface.ROTATION_180 -> 180
            Surface.ROTATION_270 -> 270
            else -> 0
        }
        return if (facing == CameraCharacteristics.LENS_FACING_FRONT) {
            (sensorOrientation + degrees) % 360
        } else {
            (sensorOrientation - degrees + 360) % 360
        }
    }

    private fun pickBackCamera(): String {
        for (id in cameraManager.cameraIdList) {
            val ch = cameraManager.getCameraCharacteristics(id)
            if (ch.get(CameraCharacteristics.LENS_FACING) == CameraCharacteristics.LENS_FACING_BACK) return id
        }
        return cameraManager.cameraIdList.first()
    }

    private fun choosePreviewSize(sizes: Array<Size>): Size {
        if (sizes.isEmpty()) return Size(1280, 720)
        val target = 4.0 / 3.0
        val candidates = sizes.filter {
            it.width <= 1920 && abs(it.width.toDouble() / it.height - target) < 0.1
        }
        return candidates.maxByOrNull { it.width } ?: sizes.minByOrNull { abs(it.width - 1280) } ?: sizes[0]
    }

    private fun postError(msg: String) {
        activity.runOnUiThread { onError(msg) }
    }
}
