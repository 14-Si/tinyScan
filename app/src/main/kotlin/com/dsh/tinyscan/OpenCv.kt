package com.dsh.tinyscan

import org.opencv.android.OpenCVLoader

/** 确保 OpenCV 原生库已加载（幂等）。 */
object OpenCv {
    @Volatile
    private var ready = false

    fun ensure(): Boolean {
        if (ready) return true
        ready = try {
            OpenCVLoader.initLocal()
        } catch (e: Throwable) {
            false
        }
        return ready
    }
}
