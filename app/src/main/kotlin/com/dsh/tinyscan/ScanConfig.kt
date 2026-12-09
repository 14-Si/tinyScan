package com.dsh.tinyscan

/** 可调参数集中在这里，避免散落在算法代码里。 */
object ScanConfig {
    // 检测输入：长边缩到这个尺寸再做，兼顾速度与精度
    var detectMaxDim = 720

    // Canny
    var cannyLow = 50.0
    var cannyHigh = 150.0

    // 自适应阈值
    var adaptiveBlock = 31
    var adaptiveC = 10.0

    // 形态学闭运算核
    var closeKernel = 5

    // 多边形逼近精度（相对周长）
    var epsRatio = 0.02

    // 候选四边形最小面积占比
    var minAreaRatio = 0.15

    // 内角允许范围（度）
    var minAngle = 55.0
    var maxAngle = 125.0

    // 处理/导出
    var maxProcessDim = 3000
    var jpegQuality = 92

    // 低端机降级
    var lowEnd = false
}
