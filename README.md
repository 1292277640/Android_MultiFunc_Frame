# Android Multi-Function Photo Frame

> 把闲置 Android 平板变成电子画框：照片轮播、音乐播放、实时天气、24H 曲线和七日预报，全部贴边排布，中间留给照片。
> Turn an idle Android tablet into a photo frame: photo slideshow, music player, live weather, 24h chart and 7-day forecast — all docked to the edges, leaving the center for your photos.

![Main screenshot](docs/screenshot-main.png)

[![APK](https://img.shields.io/badge/APK-download-brightgreen)](../../releases)
[![Platform](https://img.shields.io/badge/platform-Android%204.4%2B-blue)](https://www.android.com/)
[![License](https://img.shields.io/badge/license-MIT-orange)](LICENSE)

---

## ✨ Features / 功能

- 🖼️ **Photo slideshow / 照片轮播** — drop images into `/sdcard/frame/photos/`, auto-detected in ~1s, 15s interval with preloading (no flicker).
- 🎵 **Music player / 音乐播放** — native `MediaPlayer`, supports mp3 / m4a / mp4 / aac / ogg / wav / **flac** / mid / amr / wma / mka / opus / ape / aiff. Click to play, auto-next, and **system-level volume control** (works with Bluetooth speakers).
- 🌤️ **Live weather / 实时天气** — open-meteo API via local proxy, 24h temperature/rain chart, 7-day forecast, auto-refresh every 30 min with offline cache.
- 🕐 **Clock / 时钟** — large centered time with aligned seconds, date and weekday.
- 🌍 **Multilingual / 多语言** — 中文 / English / 日本語 / 한국어. Auto-detects system language; tap the language badge on the music title to cycle manually. Selection is remembered.
- 🔥 **Hot reload / 热更新** — edit `frame.html` and push it to the tablet; the page detects the change and offers a one-tap reload. No app restart needed.
- 📁 **Smart file scanning / 智能扫描** — files are only added after size + mtime stay stable for 3 scans, so partially-copied files never enter the list. Identical lists cause zero DOM changes.
- 🧠 **Memory-safe slideshow / 内存安全轮播** — large JPEGs are downscaled server-side to ~684×912 thumbnails (`no-store`), avoiding hundreds of MB of decoded bitmaps accumulating in WebView during all-night runs. A persistent notification keeps the process alive.
- 📝 **Persistent log / 持久日志** — lifecycle, memory every 5 min and low-memory events are appended to `/sdcard/frame/frame.log` (survives logcat buffer wrap).

## 📱 Screenshots / 截图

| English (auto) | 日本語 |
|---|---|
| ![EN](docs/screenshot-main.png) | ![JA](docs/screenshot-japanese.png) |

## 🚀 Quick start / 快速开始

### 1. Install / 安装

Download the APK from [Releases](../../releases) and install it on your Android 4.4+ tablet:

```bash
adb install -r android-frame.apk
```

### 2. Set up folders / 建目录

```bash
adb shell mkdir -p /sdcard/frame/photos /sdcard/frame/music
adb push frame.html /sdcard/frame/frame.html
adb push bg1.jpg bg2.jpg bg3.jpg bg4.jpg /sdcard/frame/
```

Then copy your photos and music into those folders (via MTP/USB or `adb push`):

```bash
adb push my_photo.jpg /sdcard/frame/photos/
adb push my_song.mp3  /sdcard/frame/music/
```

### 3. Launch / 启动

```bash
adb shell am start -n com.example.frame/.FrameActivity
```

The app starts in landscape fullscreen and hides the system bars. Photos and music appear automatically within ~1 second.

## ⚙️ Configuration / 配置

Everything you'd normally edit lives at the **top of `frame.html`** in a clearly marked config block:

```js
var CITY = '珠海';     // display name
var LAT  = 22.271;     // latitude
var LON  = 113.576;    // longitude
var LANG = 'auto';     // 'auto' | 'zh' | 'en' | 'ja' | 'ko'

var PX = {
  timeSize: 48, secSize: 18, dateSize: 13,
  weatherH: 124, musicW: 205, chartH: 124
};
var STYLE = {};         // CSS overrides, e.g. { '#time': 'color:#ff0;' }
var CSS_EXTRA = '';     // any extra CSS rules
```

After editing, verify and push:

```bash
python3 scripts/check_frame.py          # must print ✅
adb push frame.html /sdcard/frame/frame.html
```

A yellow bar appears on the tablet within 4 seconds — tap it to reload. **No app restart required.**

Language can also be forced per-session via URL: `http://127.0.0.1:8080/frame.html?lang=ja`

## 🛠️ Build from source / 从源码构建

The project builds without Android Studio, using a minimal JDK + SDK toolchain:

```bash
bash scripts/build_apk.sh
# output: build/frame.apk
```

You need: JDK (javac), Android 4.4.2 `android.jar`, build-tools (`aapt`, `dx`, `zipalign`, `apksigner`) and `nanohttpd-2.2.0.jar`. Adjust the paths at the top of `build_apk.sh` for your machine.

## 📂 Project structure / 目录结构

```
frame.html              # the only file you normally edit (UI + config + i18n)
app/
  FrameActivity.java    # WebView host, MediaPlayer engine, local HTTP server, dir polling
  AndroidManifest.xml
scripts/
  build_apk.sh          # manual APK build pipeline
  check_frame.py        # validate frame.html before pushing
  update_seed.py        # refresh offline weather seed only
  make_bg.py            # regenerate the 4 default wallpapers
bg1.jpg ~ bg4.jpg       # default wallpapers
docs/                   # screenshots
android-frame.apk       # prebuilt, signed APK
```

## 📝 Notes / 说明

- Tested on MT6582 / Android 4.4 tablets at 1200×1920 with Chrome 30 WebView.
- Layout uses fixed px sizing because `vw/vw` units were unreliable on the target device.
- The weather API needs internet; without it the app falls back to cached/seed data.
- Audio volume is controlled via `AudioManager.STREAM_MUSIC` (not `MediaPlayer.setVolume`), so Bluetooth A2DP output is correct.
- The app reads/writes only under `/sdcard/frame/`. No account, no cloud, no tracking.

## 📄 License

MIT — see [LICENSE](LICENSE).
