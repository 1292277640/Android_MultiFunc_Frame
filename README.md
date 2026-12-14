# Android Multi-Function Photo Frame

> 把闲置 Android 平板变成电子画框：照片轮播、音乐播放、实时天气、24H 曲线和七日预报，全部贴边排布，中间留给照片。
> Turn an idle Android tablet into a photo frame: photo slideshow, music player, live weather, 24h chart and 7-day forecast — all docked to the edges, leaving the center for your photos.

![Photo frame in action](docs/screenshot-main.png)

[![APK](https://img.shields.io/badge/APK-download-brightgreen)](../../releases)
[![Platform](https://img.shields.io/badge/platform-Android%204.4%2B-blue)](https://www.android.com/)
[![License](https://img.shields.io/badge/license-MIT-orange)](LICENSE)

---

## ✨ Features / 功能

- 🖼️ **Photo slideshow + galleries / 照片轮播与多图库** — drop images into `/sdcard/frame/gellarys/`; every first-level subfolder becomes a selectable gallery, shown as chips above the photo (current one remembered). Auto-detected in ~1s, 15s interval with preloading (no flicker). Photos fit completely and centered (`contain`, no cropping); EXIF orientation is baked into thumbnails so portrait shots display upright.
- 📤 **Browser drag-drop upload / 网页拖放上传** — open `http://<tablet-ip>:8080/` on a LAN computer; drop photos onto the background (into the currently selected gallery) or music onto the right panel. No MTP cable, up to 2 GB per file, multi-file and Chinese filenames supported; upload errors are shown on screen.
- 🎵 **Music player / 音乐播放** — native `MediaPlayer`, supports mp3 / m4a / mp4 / aac / ogg / wav / **flac** / mid / amr / wma / mka / opus / ape / aiff. Click to play, auto-next, and **system-level volume control** (works with Bluetooth speakers). Startup volume is set to 50% to avoid sudden loud music.
- 📻 **FM radio / 收音机** — tab next to Music, driven by MTK `libfmjni.so` + `/dev/fm`. Power on/off, tune 87.5–108 MHz, seek up/down, live signal-strength bar. No headset check required — works with a simple antenna wired to the headset-GND inductor node (software bypasses the wired-headset detection). Music and FM share the same volume slider (both `STREAM_MUSIC` and MTK `STREAM_FM`); switching to the FM tab auto-stops music.
- 🌤️ **Live weather / 实时天气** — open-meteo API via local proxy, 15-day forecast with temperature trend curve, auto-refresh every 30 min with offline cache.
- 🕐 **Clock / 时钟** — large centered time with aligned seconds, date and weekday.
- 🌍 **Multilingual / 多语言** — 中文 / English / 日本語 / 한국어. A dedicated language card above the weather panel lets you pick one directly; the choice is remembered across restarts. System language defaults to Chinese when unknown.
- 🔥 **Hot reload / 热更新** — edit `frame.html` and push it to the tablet; the page detects the change and offers a one-tap reload. No app restart needed.
- 📁 **Smart file scanning / 智能扫描** — files are only added after size + mtime stay stable for 3 scans, so partially-copied files never enter the list. Identical lists cause zero DOM changes.
- 🧠 **Memory-safe slideshow / 内存安全轮播** — large JPEGs are downscaled server-side to ~684×912 thumbnails (`no-store`), avoiding hundreds of MB of decoded bitmaps accumulating in WebView during all-night runs. A persistent notification keeps the process alive.
- 📝 **Persistent log / 持久日志** — lifecycle, memory every 5 min and low-memory events are appended to `/sdcard/frame/frame.log` (survives logcat buffer wrap). Capped at 256 KB: when exceeded, it keeps the newest 128 KB, so storage usage never grows unbounded (~25 KB/day in practice).

## 📱 Screenshots / 截图

| Butterfly | Grass |
|---|---|
| ![Butterfly wallpaper](docs/screenshot-main.png) | ![Grass wallpaper](docs/screenshot-grass.png) |

## 🚀 Quick start / 快速开始

### 1. Install / 安装

Download the APK from [Releases](../../releases) and install it on your Android 4.4+ tablet:

```bash
adb install -r android-frame.apk
```

### 2. Set up folders / 建目录

```bash
adb shell mkdir -p /sdcard/frame/gellarys /sdcard/frame/music
adb push frame.html /sdcard/frame/frame.html
adb push bg1.jpg bg2.jpg bg3.jpg bg4.jpg /sdcard/frame/
```

Then copy your photos and music into those folders (via MTP/USB or `adb push`):

```bash
adb push my_photo.jpg /sdcard/frame/gellarys/
adb push my_song.mp3  /sdcard/frame/music/
```

### 3. Launch / 启动

```bash
adb shell am start -n com.example.frame/.FrameActivity
```

The app starts in landscape fullscreen and hides the system bars. Photos and music appear automatically within ~1 second.

## 📁 Where to put photos & music / 照片和音乐放哪里

所有内容都放在平板内部存储的 **`/sdcard/frame/`** 目录下。用 USB 数据线连电脑（MTP 文件传输）打开这个目录，或者用 `adb push` 拷进去：

| 放什么 / What | 目录 / Folder | 支持格式 / Formats |
|---|---|---|
| 照片 / Photos | `/sdcard/frame/gellarys/<图库名>/` | `.jpg` `.jpeg` `.png` `.webp` `.bmp` |
| 音乐 / Music | `/sdcard/frame/music/` | `.mp3` `.m4a` `.mp4` `.aac` `.ogg` `.wav` `.flac` `.mid` `.amr` `.wma` `.mka` `.ape` `.aiff` |
| 页面 / UI | `/sdcard/frame/frame.html` | 主页面，改完直接覆盖即可热更新 |
| 壁纸 / Wallpapers | `/sdcard/frame/bg1.jpg` ~ `bg4.jpg` | 没有照片时的默认背景 |

### 🗂️ 分图库 / Galleries

`gellarys/` 下**每个一级子目录就是一个独立图库**，图库名直接用文件夹名（支持中文）：

```
/sdcard/frame/gellarys/
├── NASA/          ← 图库「NASA」
│   ├── 001.jpg
│   └── 002.jpg
├── PRIVATE/       ← 图库「PRIVATE」
│   └── 003.jpg
└── 旅行/          ← 图库「旅行」
    └── 004.jpg
```

- 照片上方会列出所有图库按钮（每个带张数），点一下切换轮播；当前图库记到 `localStorage`，重启后仍记得。
- 根目录平铺的照片归入「全部」图库；**只有一级子目录才算图库**，再往里套一层不生效。
- 空图库也会显示（点进去没照片时回退到默认壁纸）。
- 文件名可以任意（包括中文），无需按 `photo1.jpg` 编号。
- 文件复制完成后约 1 秒自动出现；复制过程中的"半个文件"不会进列表（大小 + 修改时间连续 3 次扫描稳定才收录）。
- 大照片自动在 App 端压成缩略图，不占 WebView 内存。

### 📤 网页拖放上传 / Drag-drop upload

平板连上 WiFi 后，在同一局域网的电脑浏览器打开 `http://<平板IP>:8080/`：

- **照片**拖到画面背景区域 → 存进**当前选中的图库**（没选则兜底到第一个图库，不会写进不显示的根目录）。
- **音乐**拖到右侧音乐栏 → 存进 `music/`。
- 松开即上传，可一次拖多个文件，中文文件名支持；**单文件上限 2 GB**（够放整张音乐合辑）。
- 上传完画面约 1 秒自动更新，不用重启 App。失败时屏幕会直接显示 HTTP 状态和服务器报错，方便定位。
- App 内置 HTTP 服务监听 `0.0.0.0:8080`（不只是本机），无需 MTP 数据线。

用 MTP 拖拽的路径：`此电脑 → 平板设备 → 内部存储 → frame → gellarys / music`

用命令行：
```bash
adb push 照片.jpg /sdcard/frame/gellarys/NASA/
adb push 歌曲.flac /sdcard/frame/music/
```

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
docs/                   # screenshots (butterfly + grass)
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
