# tinyScan · 手机文档扫描

Android 原生文档扫描应用：拍摄纸质文档 → 自动找四角 → 透视校正 → 增强 → 导出 JPEG/PDF。
**不含 OCR、文字识别、可搜索 PDF。**

当前版本 **0.6**：拍照 → 自动四角检测 → 拖动微调 → 透视校正 → 基础增强 → 保存到相册/下载目录（JPEG + A4 PDF）。
后续版本按 `docs/roadmap.md` 推进。

## 技术栈

- Kotlin（无 AndroidX，纯 framework API）
- Camera2：预览与拍照
- OpenCV 4.10（Apache-2.0，Maven Central 的 AAR）：检测、透视、增强
- 分割模型：u2netp（U-2-Net，Apache-2.0，4.6 MB ONNX，经 OpenCV DNN 本地推理），仅在边缘检测失败时启用
- PDF 用系统 `android.graphics.pdf.PdfDocument`
- 构建：仓库自带 `tools/build.sh`，不需要 Gradle / Android Studio

> 为什么不用 CameraX：CameraX 的 AAR 依赖链需要 Gradle 的资源合并，本项目的构建目标是"在手机上直接出包"。
> 相机层已隔离在 `CameraEngine`，以后切 CameraX 只改这一层。

## 安装（v0.3）

下载 [`dist/tinyScan.apk`](dist/tinyScan.apk)，允许安装未知来源后安装。
首次打开会申请相机权限；只支持 arm64 设备（当前 ABI）。

## 自己构建

```bash
sudo apt install aapt apksigner zipalign default-jdk android-sdk-platform-23 python3
bash tools/build.sh        # 产物 dist/tinyScan.apk
```

首次构建会下载 OpenCV AAR（约 107 MB）、Kotlin 编译器（约 82 MB）到 `.deps/`（已 gitignore），之后增量构建约 30 秒。

## 目录

```
app/AndroidManifest.xml
app/src/main/kotlin/com/dsh/tinyscan/
  MainActivity.kt      相机界面、拍照、结果回看
  CameraEngine.kt      Camera2 封装
docs/architecture.md   总体架构、模块、数据流、接口
docs/roadmap.md        分阶段计划
tools/build.sh         构建脚本
dist/tinyScan.apk      构建产物
```

## 隐私

所有处理都在本机完成，应用不申请网络权限，不上传任何图片。
