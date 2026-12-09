package com.dsh.tinyscan

import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.graphics.ImageFormat
import android.util.Size
import kotlin.math.abs

/** 相机尺寸选择：UI 和 CameraEngine 共用，保证预览比例一致。 */
object CameraSizes {

    fun pickBackCamera(manager: CameraManager): String {
        for (id in manager.cameraIdList) {
            val ch = manager.getCameraCharacteristics(id)
            if (ch.get(CameraCharacteristics.LENS_FACING) == CameraCharacteristics.LENS_FACING_BACK) return id
        }
        return manager.cameraIdList.first()
    }

    /** 预览优先 4:3、宽度不超过 1920；找不到就用最接近 1280 的。 */
    fun choosePreview(sizes: Array<Size>): Size {
        if (sizes.isEmpty()) return Size(1280, 720)
        val target = 4.0 / 3.0
        val candidates = sizes.filter {
            it.width <= 1920 && abs(it.width.toDouble() / it.height - target) < 0.1
        }
        return candidates.maxByOrNull { it.width }
            ?: sizes.minByOrNull { abs(it.width - 1280) }
            ?: sizes[0]
    }

    fun chooseJpeg(sizes: Array<Size>): Size =
        sizes.maxByOrNull { it.width.toLong() * it.height } ?: Size(1920, 1080)

    fun previewSizes(manager: CameraManager, cameraId: String): Array<Size> {
        val ch = manager.getCameraCharacteristics(cameraId)
        val map = ch.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)
        return map?.getOutputSizes(android.graphics.SurfaceTexture::class.java) ?: emptyArray()
    }

    fun jpegSizes(manager: CameraManager, cameraId: String): Array<Size> {
        val ch = manager.getCameraCharacteristics(cameraId)
        val map = ch.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)
        return map?.getOutputSizes(ImageFormat.JPEG) ?: emptyArray()
    }
}
