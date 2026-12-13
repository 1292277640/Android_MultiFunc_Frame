#!/bin/bash
# 构建画框 APK（无 Android Studio，手工链）
# 注意：Windows 上的 javac/aapt 只认 Windows 形式路径（C:/...），不能用 /c/... POSIX 路径
set -e
ROOT="C:/Users/linlin/WorkBuddy/2026-11-25-09-54-00"
FRAME="$ROOT/frame"
APK="$FRAME/apk"
BT="$FRAME/sdk/bt/android-9"
PLAT="$FRAME/sdk/plat19/android-4.4.2"
JAVA="/d/tools/jdk21/bin/java"
JAVAC="/d/tools/jdk21/bin/javac"
JAR="$ROOT/nanohttpd-2.2.0.jar"

cd "$APK"
rm -rf classes
mkdir -p classes build

echo "== 1. 展开 nanohttpd 的 class =="
cd classes
unzip -o -q "$JAR" 'fi/iki/elonen/*.class'
cd "$APK"
find classes -name '*.class' | head -3

echo "== 2. javac（FrameActivity + FMRadioNative，classpath 指向 nanohttpd jar） =="
MSYS_NO_PATHCONV=1 "$JAVAC" -source 8 -target 8 -encoding UTF-8 \
  -bootclasspath "$PLAT/android.jar" \
  -classpath "$JAR" \
  -d classes \
  src/com/example/frame/FrameActivity.java src/com/mediatek/FMRadio/FMRadioNative.java 2>&1 | grep -v "bootstrap class path" || true

[ -f classes/com/example/frame/FrameActivity.class ] || { echo "FrameActivity 编译失败"; exit 1; }
[ -f classes/com/mediatek/FMRadio/FMRadioNative.class ] || { echo "FMRadioNative 编译失败"; exit 1; }

echo "== 3. dx（整个 classes 目录 → classes.dex） =="
rm -f build/classes.dex
MSYS_NO_PATHCONV=1 "$JAVA" -cp "$BT/lib/dx.jar" com.android.dx.command.Main \
  --dex --output=build/classes.dex classes 2>&1 | tail -3
ls -la build/classes.dex

echo "== 4. aapt package =="
rm -f build/unsigned.apk build/aligned.apk build/frame.apk
MSYS_NO_PATHCONV=1 "$BT/aapt.exe" package -f \
  -M AndroidManifest.xml \
  -I "$PLAT/android.jar" \
  -F build/unsigned.apk 2>&1 | tail -3

echo "== 5. aapt add classes.dex（必须在 build 目录里 add，否则 zip 内路径变成 build/classes.dex） =="
cd build
MSYS_NO_PATHCONV=1 "$BT/aapt.exe" add unsigned.apk classes.dex 2>&1 | tail -2
cd "$APK"

echo "== 5b. aapt add lib/armeabi-v7a/libfmjni.so（FM JNI） =="
mkdir -p build/lib/armeabi-v7a
cp "$ROOT/fm_dec/lib/armeabi-v7a/libfmjni.so" build/lib/armeabi-v7a/libfmjni.so
cd build
MSYS_NO_PATHCONV=1 "$BT/aapt.exe" add unsigned.apk lib/armeabi-v7a/libfmjni.so 2>&1 | tail -2
cd "$APK"

echo "== 6. zipalign =="
MSYS_NO_PATHCONV=1 "$BT/zipalign.exe" -f 4 build/unsigned.apk build/aligned.apk

echo "== 7. sign =="
MSYS_NO_PATHCONV=1 "$JAVA" -jar "$BT/lib/apksigner.jar" sign \
  --ks build/frame.jks --ks-key-alias frame --ks-pass pass:123456 \
  --key-pass pass:123456 \
  --out build/frame.apk build/aligned.apk 2>&1 | tail -5

echo "== 8. 检查 zip 内容（classes.dex 必须在根） =="
unzip -l build/frame.apk

ls -la build/frame.apk
