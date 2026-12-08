#!/bin/bash
# 构建画框 APK（无 Android Studio，手工链）
# 在仓库根目录运行： bash scripts/build_apk.sh
# 需要按你的机器改下面 4 个路径：JAVA / JAVAC / BT / PLAT / JAR
set -e
REPO="$(cd "$(dirname "$0")/.." && pwd)"
APP="$REPO/app"
BUILD="$REPO/build"

# ↓↓↓ 按你的环境改这几行 ↓↓↓
JAVA="${JAVA:-java}"
JAVAC="${JAVAC:-javac}"
BT="${BT:-$HOME/android-sdk/build-tools/19.1.0}"   # 含 aapt / dx / zipalign / apksigner.jar
PLAT="${PLAT:-$HOME/android-sdk/platforms/android-19}" # 含 android.jar
JAR="${JAR:-$REPO/lib/nanohttpd-2.2.0.jar}"        # nanohttpd jar
# ↑↑↑ 按你的环境改这几行 ↑↑↑

mkdir -p "$BUILD/classes"
cd "$BUILD"

echo "== 1. 展开 nanohttpd 的 class =="
cd classes
unzip -o -q "$JAR" 'fi/iki/elonen/*.class'
cd "$BUILD"

echo "== 2. javac =="
MSYS_NO_PATHCONV=1 "$JAVAC" -source 8 -target 8 -encoding UTF-8 \
  -bootclasspath "$PLAT/android.jar" \
  -classpath "$JAR" \
  -d classes \
  "$APP/FrameActivity.java" 2>&1 | grep -v "bootstrap class path" || true
[ -f classes/com/example/frame/FrameActivity.class ] || { echo "编译失败"; exit 1; }

echo "== 3. dx（classes → classes.dex） =="
rm -f classes.dex
MSYS_NO_PATHCONV=1 "$JAVA" -cp "$BT/lib/dx.jar" com.android.dx.command.Main \
  --dex --output=classes.dex classes 2>&1 | tail -3

echo "== 4. aapt package =="
rm -f unsigned.apk aligned.apk frame.apk
MSYS_NO_PATHCONV=1 "$BT/aapt.exe" package -f \
  -M "$APP/AndroidManifest.xml" \
  -I "$PLAT/android.jar" \
  -F unsigned.apk 2>&1 | tail -3

echo "== 5. aapt add classes.dex（必须在 build 目录里 add） =="
MSYS_NO_PATHCONV=1 "$BT/aapt.exe" add unsigned.apk classes.dex 2>&1 | tail -2

echo "== 6. zipalign =="
MSYS_NO_PATHCONV=1 "$BT/zipalign.exe" -f 4 unsigned.apk aligned.apk

echo "== 7. sign（首次会生成 keystore） =="
if [ ! -f frame.jks ]; then
  MSYS_NO_PATHCONV=1 "$JAVA" -jar "$BT/lib/apksigner.jar" \
    --ks frame.jks --ks-key-alias frame --ks-pass pass:123456 --key-pass pass:123456 \
    --out /dev/null 2>/dev/null || true
fi
MSYS_NO_PATHCONV=1 "$JAVA" -jar "$BT/lib/apksigner.jar" sign \
  --ks frame.jks --ks-key-alias frame --ks-pass pass:123456 \
  --key-pass pass:123456 \
  --out frame.apk aligned.apk 2>&1 | tail -5

echo "== 8. 检查 zip 内容 =="
unzip -l frame.apk
ls -la "$BUILD/frame.apk"
