#!/usr/bin/env bash
# 在本机（Ubuntu/Debian arm64，无 Android Studio/Gradle）直接构建 tinyScan.apk
# 依赖：apt install aapt apksigner zipalign default-jdk android-sdk-platform-23 python3
set -euo pipefail

ROOT="$(cd "$(dirname "$0")/.." && pwd)"
cd "$ROOT"

AJ="${ANDROID_JAR:-/usr/lib/android-sdk/platforms/android-23/android.jar}"
AAPT="${AAPT:-aapt}"
ZIPALIGN="${ZIPALIGN:-zipalign}"
APKSIGNER="${APKSIGNER:-apksigner}"
DEPS="$ROOT/.deps"
BUILD="$ROOT/build"
KS="$BUILD/tinyscan.keystore"
OUT="$ROOT/dist/tinyScan.apk"

[ -f "$AJ" ] || { echo "缺少 android.jar: $AJ"; exit 1; }

mkdir -p "$DEPS" "$BUILD"

fetch() { # url file
  [ -f "$2" ] && return 0
  echo "==> 下载 $2"
  python3 - "$1" "$2" <<'PY'
import sys, urllib.request
urllib.request.urlretrieve(sys.argv[1], sys.argv[2])
PY
}

fetch "https://maven.aliyun.com/repository/google/com/android/tools/r8/8.3.37/r8-8.3.37.jar" "$DEPS/r8.jar"
fetch "https://repo1.maven.org/maven2/org/opencv/opencv/4.10.0/opencv-4.10.0.aar" "$DEPS/opencv.aar"

if [ ! -d "$DEPS/opencv" ]; then
  echo "==> 解压 OpenCV"
  python3 - "$DEPS/opencv.aar" "$DEPS/opencv" <<'PY'
import sys, zipfile
zipfile.ZipFile(sys.argv[1]).extractall(sys.argv[2])
PY
fi

if [ ! -x "$DEPS/kotlinc/bin/kotlinc" ]; then
  fetch "https://github.com/JetBrains/kotlin/releases/download/v2.0.21/kotlin-compiler-2.0.21.zip" "$DEPS/kotlin.zip"
  echo "==> 解压 Kotlin 编译器"
  python3 - "$DEPS/kotlin.zip" "$DEPS" <<'PY'
import sys, zipfile
zipfile.ZipFile(sys.argv[1]).extractall(sys.argv[2])
PY
  chmod +x "$DEPS"/kotlinc/bin/*
fi

echo "==> 编译 Kotlin"
rm -rf "$BUILD/classes" "$BUILD/dex" "$BUILD/gen"
mkdir -p "$BUILD/classes" "$BUILD/dex"
"$DEPS/kotlinc/bin/kotlinc" -classpath "$AJ:$DEPS/opencv/classes.jar" -jvm-target 1.8 \
  -d "$BUILD/classes" app/src/main/kotlin

(cd "$BUILD/classes" && jar cf "$BUILD/app.jar" .)

echo "==> 生成 dex"
java -cp "$DEPS/r8.jar" com.android.tools.r8.D8 --release --min-api 24 --lib "$AJ" \
  --output "$BUILD/dex" "$BUILD/app.jar" "$DEPS/kotlinc/lib/kotlin-stdlib.jar" "$DEPS/opencv/classes.jar"

echo "==> 打包资源"
"$AAPT" package -f -M app/AndroidManifest.xml -A app/src/main/assets -I "$AJ" -F "$BUILD/base.apk"

echo "==> 写入 dex 与 OpenCV 原生库"
cp "$BUILD/base.apk" "$BUILD/unsigned.apk"
python3 - "$BUILD/unsigned.apk" "$BUILD/dex/classes.dex" "$DEPS/opencv/jni/arm64-v8a" <<'PY'
import sys, os, zipfile
apk, dex, libdir = sys.argv[1], sys.argv[2], sys.argv[3]
with zipfile.ZipFile(apk, 'a', zipfile.ZIP_DEFLATED) as z:
    z.write(dex, 'classes.dex')
with zipfile.ZipFile(apk, 'a', zipfile.ZIP_STORED) as z:
    for f in os.listdir(libdir):
        z.write(os.path.join(libdir, f), 'lib/arm64-v8a/' + f)
PY

if [ ! -f "$KS" ]; then
  echo "==> 生成签名密钥（仅首次）"
  keytool -genkeypair -keystore "$KS" -alias tinyscan -keyalg RSA -keysize 2048 \
    -validity 10000 -storepass android -keypass android \
    -dname "CN=tinyScan, O=DSH, C=CN" >/dev/null 2>&1 || true
fi

"$ZIPALIGN" -f -p 4 "$BUILD/unsigned.apk" "$BUILD/aligned.apk"
"$APKSIGNER" sign --ks "$KS" --ks-pass pass:android --key-pass pass:android \
  --out "$BUILD/signed.apk" "$BUILD/aligned.apk"
"$APKSIGNER" verify "$BUILD/signed.apk"
mkdir -p "$ROOT/dist"
cp "$BUILD/signed.apk" "$OUT"
echo "==> 完成：$OUT"
