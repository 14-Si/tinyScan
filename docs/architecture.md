# tinyScan 架构（第二阶段）

## 1. 目标与边界

输入：手机相机拍摄的纸质文档。
输出：方正、清晰、无明显色偏/阴影的 JPEG/PNG，或多页 PDF。

明确不做：OCR、文字识别、可搜索 PDF、云同步、账号体系。

## 2. 分层与模块

```
ui/        相机界面、四角编辑界面、页面列表、导出设置
camera/    Camera2 封装（CameraEngine），可替换为 CameraX
scan/      DocumentDetector / QuadSorter / PerspectiveWarper / Enhancer
export/    JpegExporter / PdfExporter
store/     PageStore（页面元数据 + 原图/成品文件）
core/      纯 Kotlin 的几何与配置（可 JVM 单测）
```

依赖方向：`ui → camera/scan/export/store`，`scan` 不依赖 Android UI，只依赖 Bitmap 与 OpenCV。
`camera` 只产出 JPEG 字节，不关心后续处理。

## 3. 数据流

```
相机预览帧 (SurfaceTexture)
   └─(可选) 缩略帧 640px → DocumentDetector → Quad → 叠加层高亮
拍照 (JPEG)
   └─ 解码为 Bitmap（按需降采样）
      └─ DocumentDetector → Quad
         └─ 用户拖角修正 (Quad 编辑)
            └─ PerspectiveWarper.warp(原图, Quad) → 校正图
               └─ Enhancer.enhance(校正图, 模式) → 成品图
                  └─ PageStore 保存 → 导出 JPEG/PDF
```

检测与最终校正使用不同分辨率：检测用长边 640–720px，校正用原图（必要时降到 3000px 长边防 OOM）。

## 4. 关键接口

```kotlin
data class Quad(val tl: PointF, val tr: PointF, val br: PointF, val bl: PointF)

interface DocumentDetector {
    /** @param bitmap 已降采样的 RGBA 图；@return 归一化到 0..1 的四角，失败返回 null */
    fun detect(bitmap: Bitmap): Quad?
}

interface PerspectiveWarper {
    fun warp(src: Bitmap, quad: Quad, outWidth: Int, outHeight: Int): Bitmap
}

interface Enhancer {
    fun enhance(src: Bitmap, mode: EnhanceMode): Bitmap
}

enum class EnhanceMode { ORIGINAL, GRAY, SHARPEN, BINARIZE }
```

实现类：`OpenCvDocumentDetector`、`OpenCvWarper`、`OpenCvEnhancer`。
`Quad` 的坐标统一用"相对原图的 0..1"，避免分辨率耦合。

## 5. 检测算法（基线）

1. 灰度化 + 高斯模糊（5×5）。
2. 自适应阈值（block 31–51，C 5–10）与 Canny（50/150）各出一份边缘，取并集。
3. 形态学闭运算（5×5）连接断边。
4. `findContours`，按面积排序取前 5 个候选。
5. `approxPolyDP`（epsilon = 0.02 × 周长）取 4 点多边形。
6. 过滤：面积 ≥ 画面 15%、凸性、内角在 60°–120°。
7. 多帧稳定：连续 5 帧 IoU > 0.8 视为锁定，用于自动拍照。

失败回退：返回整图四角（留 5% 边距），直接进入手动拖角，不弹错误。

参数全部放在 `ScanConfig`（阈值、blockSize、epsilon、最小面积比、稳定帧数），不做硬编码。

## 6. 角点排序与校验

- 按 y 坐标分成上下两组，各取 x 最小/最大 → tl/tr/bl/br；再用叉积校验顺时针。
- 相邻边长度比 > 5 或面积 < 5% 视为无效，回退手动。
- 长宽比估计：用 warp 后四条边的平均长度比，限制在 0.3–3.0，避免极端拉伸。

## 7. 透视校正

`getPerspectiveTransform(quad, dstRect)` + `warpPerspective`。
输出尺寸 = 对边平均长度（取较大者），上限 3000px 长边；输出 8-bit RGB。
OOM 策略：原图解码用 `inSampleSize` 控制在 8MP 以内，warp 后再按需缩放。

## 8. 增强

先估计光照，再决定路线：
1. 转灰度做 32×32 分块均值，若块间标准差 > 阈值 → 判定光照不均，走去阴影。
2. 白平衡：灰度世界假设，逐通道增益限制在 0.8–1.25。
3. 去阴影：大核高斯/中值得到背景，`divide` 原图。
4. 局部对比度：CLAHE（clipLimit 2.0–3.0，tile 8×8）。
5. 锐化：unsharp mask（可选）。
6. 二值化（可选，默认关闭）：自适应阈值 + 去噪点。

不对所有图默认二值化；灰度与二值化作为用户可选项。

## 9. 导出

- JPEG：质量 90（可调 70–100），EXIF 方向归一。
- PDF：`PdfDocument`，A4 595×842pt，页面等比居中，白底；多页顺序与列表一致。
- 存储：Android 10+ 用 MediaStore（Pictures/tinyScan、Downloads），低版本写外部目录；不申请全盘存储权限。

## 10. 性能预算

| 环节 | 目标 | 兜底 |
| --- | --- | --- |
| 实时检测（640px） | < 50 ms/帧 | < 100 ms，降到 480px |
| 拍照到可编辑 | < 1.5 s | < 3 s |
| warp + 增强（8MP） | < 1.5 s | 降到 6MP |
| 导出单页 | < 2 s | — |
| 多页 PDF（10 页） | < 5 s | — |

低端机策略：`ScanConfig.lowEnd = true` 时检测 480px、输出 2000px、跳过去阴影。

## 11. 权限

- `CAMERA`（必需，运行时申请）。
- Android 10+ 导出走 MediaStore，无需存储权限；Android 9 及以下申请 `WRITE_EXTERNAL_STORAGE` 并声明 `maxSdkVersion=28`。
- 不申请网络权限。

## 12. MVP 范围（第三阶段）

相机预览 + 手动拍照 + 自动四角 + 手动拖角 + 透视校正 + 基础增强（白平衡/去阴影/灰度）+ 单页 JPEG/PDF 导出。
多页、自动捕捉、二值化、曲面矫正放到第四、五阶段。
