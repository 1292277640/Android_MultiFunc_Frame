package com.example.frame;

import android.app.Activity;
import android.app.Notification;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Matrix;
import android.media.AudioManager;
import android.media.ExifInterface;
import android.media.MediaPlayer;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.View;
import android.view.Window;
import android.view.WindowManager;
import android.webkit.JavascriptInterface;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import fi.iki.elonen.NanoHTTPD;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Map;

public class FrameActivity extends Activity {
    private WebView web;
    private FrameServer server;
    private static final int PORT = 8080;
    private static final String ROOT = "/sdcard/frame";
    private static final String MUSIC_DIR = ROOT + "/music";
    /* 城市名反查缓存：key = "lat,lon,lang"，避免每次切语言都打外网 */
    private final java.util.Map<String,String> cityCache = new java.util.HashMap<String,String>();

    /* ---------------- 持久化日志（整晚运行后 logcat 会被冲掉，这里是铁证） ----------------
       写到 /sdcard/frame/frame.log，每次启动追加一段，超过 256KB 自动截断保尾。 */
    private static void log(String tag, String msg) {
        try {
            String line = new java.text.SimpleDateFormat("MM-dd HH:mm:ss", Locale.US)
                    .format(new java.util.Date()) + " " + tag + " " + msg + "\n";
            java.io.File f = new java.io.File(ROOT, "frame.log");
            if (f.length() > 256 * 1024) {
                /* 保尾：读最后 128KB 重写，避免日志无限增长 */
                java.io.RandomAccessFile raf = new java.io.RandomAccessFile(f, "r");
                long skip = Math.max(0, raf.length() - 128 * 1024);
                raf.seek(skip);
                byte[] tail = new byte[(int) (raf.length() - skip)];
                raf.readFully(tail);
                raf.close();
                java.io.FileOutputStream fos = new java.io.FileOutputStream(f);
                fos.write(tail); fos.close();
            }
            java.io.FileOutputStream fos = new java.io.FileOutputStream(f, true);
            fos.write(line.getBytes("UTF-8"));
            fos.close();
        } catch (Throwable t) { }
    }

    /* ---------------- 音乐引擎 ---------------- */
    private MediaPlayer mp;
    private int mpIndex = -1;          // 当前曲目在列表中的下标
    private String mpName = "";         // 当前曲目文件名（直接存，避免索引反查错位）
    private int mpVolume = 100;        // 0..100
    private SharedPreferences prefs;   // 音量等设置持久化
    private boolean mpPrepared = false;
    private String[] mpList = new String[0];
    private AudioManager am;
    /* 目录轮询（FileObserver 在 sdcard/FUSE 上收不到事件，实测无效） */
    private final Handler dirHandler = new Handler(Looper.getMainLooper());
    private String lastPhotoSig = "", lastMusicSig = "";
    /* 文件稳定性跟踪：MTP 复制时文件先出现、大小持续增长。
       连续两次扫描大小一致才认定复制完成，避免列表里出现"半个文件"。 */
    private final java.util.Map<String,Integer> photoSeen = new java.util.HashMap<String,Integer>();
    private final java.util.Map<String,Integer> photoCounts = new java.util.HashMap<String,Integer>();
    private final java.util.Set<String> photoReady = new java.util.HashSet<String>();
    /* 照片按"相对 gellarys/ 的路径"跟踪（含子目录），mtime 单独一套 map，
       避免和音乐文件名串味；不同图库里的同名文件也不会互相覆盖。 */
    private final java.util.Map<String,Integer> photoMtSeen = new java.util.HashMap<String,Integer>();
    private final java.util.Map<String,Integer> musicSeen = new java.util.HashMap<String,Integer>();
    private final java.util.Map<String,Integer> mtSeen = new java.util.HashMap<String,Integer>();
    private final java.util.Map<String,Integer> musicCounts = new java.util.HashMap<String,Integer>();
    private final java.util.Set<String> musicReady = new java.util.HashSet<String>();
    private int mpErrorCount = 0;

    /* ---------------- FM 收音机（MTK /dev/fm via libfmjni.so） ---------------- */
    private MediaPlayer fmPlayer;
    private volatile boolean fmOn = false;
    private volatile float fmFreq = 100.1f;
    private static final float FM_MIN = 87.5f, FM_MAX = 108.0f, FM_STEP = 0.1f;

    private void fmLog(String s) { log("FM", s); }

    /* 打开 FM：JNI powerup + tune + 解除静音 + MTK FM 专用 MediaPlayer 出声 */
    private String fmStart(float freq) {
        try {
            if (fmOn) return fmStatusJson();
            if (!com.mediatek.FMRadio.FMRadioNative.opendev()) {
                return "{\"ok\":false,\"err\":\"opendev failed\"}";
            }
            if (!com.mediatek.FMRadio.FMRadioNative.powerup(freq)) {
                com.mediatek.FMRadio.FMRadioNative.closedev();
                return "{\"ok\":false,\"err\":\"powerup failed\"}";
            }
            /* 选耳机天线通路（天线焊在耳机 GND 节点）。1=耳机天线 */
            try { com.mediatek.FMRadio.FMRadioNative.switchAntenna(1); } catch (Throwable t) { }
            com.mediatek.FMRadio.FMRadioNative.tune(freq);
            com.mediatek.FMRadio.FMRadioNative.setmute(false);
            /* MTK 框架内置 FM 音源：MediaPlayer 走 STREAM_FM(10) */
            fmPlayer = new MediaPlayer();
            fmPlayer.setDataSource("MEDIATEK://MEDIAPLAYER_PLAYERTYPE_FM");
            fmPlayer.setAudioStreamType(10);
            fmPlayer.setVolume(1f, 1f);
            fmPlayer.prepare();
            fmPlayer.start();
            fmOn = true;
            fmFreq = freq;
            fmLog("started freq=" + freq);
        } catch (Throwable t) {
            fmLog("start fail " + t);
            fmStop();
            return "{\"ok\":false,\"err\":\"" + escape(String.valueOf(t)) + "\"}";
        }
        return fmStatusJson();
    }

    /* 关闭 FM：停 MediaPlayer + powerdown + 释放设备 */
    private String fmStop() {
        if (fmPlayer != null) {
            try { fmPlayer.stop(); } catch (Throwable t) { }
            try { fmPlayer.release(); } catch (Throwable t) { }
            fmPlayer = null;
        }
        try {
            if (com.mediatek.FMRadio.FMRadioNative.isFMPoweredUp() > 0) {
                com.mediatek.FMRadio.FMRadioNative.powerdown(0);
            }
            com.mediatek.FMRadio.FMRadioNative.closedev();
        } catch (Throwable t) { fmLog("stop jni " + t); }
        if (fmOn) fmLog("stopped");
        fmOn = false;
        return fmStatusJson();
    }

    private String fmTune(float freq) {
        if (!fmOn) return "{\"ok\":false,\"err\":\"not on\"}";
        if (freq < FM_MIN) freq = FM_MIN;
        if (freq > FM_MAX) freq = FM_MAX;
        boolean r = com.mediatek.FMRadio.FMRadioNative.tune(freq);
        if (r) { fmFreq = freq; com.mediatek.FMRadio.FMRadioNative.setmute(false); }
        fmLog("tune " + freq + " -> " + r);
        return fmStatusJson();
    }

    /* 搜台：dir=1 向上，-1 向下。seek 返回实际频率，0 表示失败/到头 */
    private String fmSeek(int dir) {
        if (!fmOn) return "{\"ok\":false,\"err\":\"not on\"}";
        try {
            float f = com.mediatek.FMRadio.FMRadioNative.seek(fmFreq, dir > 0);
            if (f >= FM_MIN && f <= FM_MAX) {
                fmFreq = f;
                com.mediatek.FMRadio.FMRadioNative.setmute(false);
                fmLog("seek -> " + f);
            }
        } catch (Throwable t) { fmLog("seek fail " + t); }
        return fmStatusJson();
    }

    private String fmStatusJson() {
        int rssi = -1;
        try { if (fmOn) rssi = com.mediatek.FMRadio.FMRadioNative.readRssi(); } catch (Throwable t) { }
        return "{\"on\":" + (fmOn ? "true" : "false")
             + ",\"freq\":" + Math.round(fmFreq * 10) / 10.0
             + ",\"rssi\":" + rssi
             + ",\"min\":" + FM_MIN + ",\"max\":" + FM_MAX + "}";
    }

    /* HTTP 接口分发：cmd=on|off|tune|seek|status，freq/seek 参数 */
    private String fmApi(Map<String, String> p) {
        String cmd = p != null && p.get("cmd") != null ? p.get("cmd") : "status";
        try {
            if ("on".equals(cmd)) {
                float f = 100.1f;
                if (p.get("freq") != null) f = Float.parseFloat(p.get("freq"));
                return fmStart(f);
            } else if ("off".equals(cmd)) {
                return fmStop();
            } else if ("tune".equals(cmd)) {
                float f = fmFreq;
                if (p.get("freq") != null) f = Float.parseFloat(p.get("freq"));
                return fmTune(f);
            } else if ("seek".equals(cmd)) {
                int d = 1;
                if (p.get("dir") != null) d = Integer.parseInt(p.get("dir"));
                return fmSeek(d);
            }
        } catch (Throwable t) {
            return "{\"ok\":false,\"err\":\"" + escape(String.valueOf(t)) + "\"}";
        }
        return fmStatusJson();
    }
    /* 状态快照：MediaPlayer 不是线程安全的，pause/resume 在主线程操作，
       而 JS 线程会直接调 state() —— 跨线程读会拿到错误值（暂停后仍报 playing=true）。
       所以统一由主线程采样写入 volatile 字段，JS 线程只读快照。 */
    private volatile boolean snapPlaying = false;
    private volatile int snapPos = 0;
    private volatile int snapDur = 0;
    private final Runnable stateSample = new Runnable() {
        public void run() {
            if (mp != null && mpPrepared) {
                try { snapPlaying = mp.isPlaying(); } catch (Throwable t) { snapPlaying = false; }
                try { snapPos = mp.getCurrentPosition(); } catch (Throwable t) { }
                try { snapDur = mp.getDuration(); } catch (Throwable t) { }
            } else {
                snapPlaying = false; snapPos = 0; snapDur = 0;
            }
            stateHandler.postDelayed(this, 500);
        }
    };
    private final Runnable dirPoll = new Runnable() {
        public void run() {
            try { scanDirOnce(); } catch (Throwable t) { }
            dirHandler.postDelayed(this, 1000);
        }
    };
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final Handler stateHandler = new Handler(Looper.getMainLooper());
    private final Runnable statePush = new Runnable() {
        public void run() {
            pushMusicState();
            stateHandler.postDelayed(this, 1000);
        }
    };
    /* 每 5 分钟记一次内存曲线 + 播放/照片状态，整晚可回溯 */
    private final Runnable memWatch = new Runnable() {
        public void run() {
            log("TICK", "mem=" + memInfo() + " playing=" + snapPlaying
                    + " photoDir=" + new File(ROOT, "gellarys").list().length + " music=" + musicReady.size()
                    + " uptimeS=" + (android.os.SystemClock.elapsedRealtime() / 1000L));
            stateHandler.postDelayed(this, 5 * 60 * 1000L);
        }
    };

    private final Handler hideNav = new Handler();
    private final Runnable hideNavRun = new Runnable() {
        public void run() {
            View decor = getWindow().getDecorView();
            decor.setSystemUiVisibility(
                View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                | View.SYSTEM_UI_FLAG_FULLSCREEN
                | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY);
        }
    };

    @Override
    public void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        log("BOOT", "onCreate pid=" + android.os.Process.myPid()
                + " mem=" + memInfo() + " ver=2(keepalive+thumb+log)");
        /* 常驻通知：Activity 不是 Service，用 NotificationManager 挂 ONGOING 通知，
           降低 Android 4.4 在休眠/低内存时回收 Activity 的概率。图标不占内容区。 */
        try {
            NotificationManager nm = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
            if (nm != null) nm.notify(7, makeNotification());
        } catch (Throwable t) { log("KEEP", "notify fail " + t); }
        requestWindowFeature(Window.FEATURE_NO_TITLE);
        getWindow().setFlags(WindowManager.LayoutParams.FLAG_FULLSCREEN,
                WindowManager.LayoutParams.FLAG_FULLSCREEN);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);

        // 本地 httpd：页面同源加载，文件列表/天气全走 /api/*
        // 注意：系统 http_proxy 需为 :0（普通 app 无权改 Settings.Global），
        //       否则 WebView 会把 127.0.0.1 也走代理导致本地服务连不上。
        try {
            server = new FrameServer(PORT);
            server.start();
        } catch (Throwable t) { }

        web = new WebView(this);
        setContentView(web);
        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setDatabaseEnabled(true);
        s.setAllowFileAccess(true);
        s.setCacheMode(WebSettings.LOAD_NO_CACHE);
        s.setLoadWithOverviewMode(true);
        s.setUseWideViewPort(true);
        web.setWebViewClient(new WebViewClient());
        web.addJavascriptInterface(new MusicBridge(), "AndroidMusic");
        web.addJavascriptInterface(new FmBridge(), "AndroidFM");
        web.loadUrl("http://127.0.0.1:" + PORT + "/frame.html");

        am = (AudioManager) getSystemService(Context.AUDIO_SERVICE);
        prefs = getSharedPreferences("frame_settings", Context.MODE_PRIVATE);
        final int bootVolLogged = prefs.getInt("music_volume", -1);
        log("VOLUME", "boot saved=" + bootVolLogged);
        stateHandler.postDelayed(statePush, 1000);
        dirHandler.postDelayed(dirPoll, 1500);
        stateHandler.postDelayed(stateSample, 500);
        stateHandler.postDelayed(memWatch, 5000);
        /* 启动恢复上次音量；-1 表示没存过，首次默认 50%（避免太吵）。
           之后用户调多少就记住多少，不再每次拉回 50%。 */
        final int bootVol = prefs.getInt("music_volume", -1);
        mainHandler.postDelayed(new Runnable() {
            public void run() { setVolume(bootVol < 0 ? 50 : bootVol); }
        }, 1200);

        hideNav.postDelayed(hideNavRun, 500);
        hideNav.postDelayed(hideNavRun, 2000);
    }

    /* 前台服务通知（API19 兼容写法） */
    private Notification makeNotification() {
        Intent i = new Intent(this, FrameActivity.class);
        i.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        PendingIntent pi = PendingIntent.getActivity(this, 0, i, PendingIntent.FLAG_UPDATE_CURRENT);
        Notification n = new Notification(android.R.drawable.ic_media_play, "画框运行中", System.currentTimeMillis());
        n.flags |= Notification.FLAG_ONGOING_EVENT | Notification.FLAG_NO_CLEAR;
        try {
            n.setLatestEventInfo(this, "电子画框", "照片轮播 · 音乐 · 天气", pi);
        } catch (Throwable t) { }
        return n;
    }

    /* 当前进程 PSS 近似（VmRSS KB），写日志用 */
    private String memInfo() {
        try {
            java.io.BufferedReader r = new java.io.BufferedReader(
                    new java.io.FileReader("/proc/" + android.os.Process.myPid() + "/status"));
            String line;
            while ((line = r.readLine()) != null) {
                if (line.startsWith("VmRSS:")) { r.close(); return line.trim(); }
            }
            r.close();
        } catch (Throwable t) { }
        return "?";
    }

    /* ---------------- 音乐引擎 ---------------- */

    /* 支持的音频扩展名（MT6582 / Android 4.4 的 stagefright 能解的容器）。
       判定只是"要不要列进列表"，真正能不能播由 MediaPlayer 试解码决定，
       播不了会自动跳下一首。 */
    private static final String[] AUDIO_EXT = {
        ".mp3", ".m4a", ".m4b", ".mp4", ".aac", ".ogg", ".oga", ".opus",
        ".wav", ".flac", ".mid", ".midi", ".amr", ".wma", ".mka", ".ape",
        ".aiff", ".aif", ".3ga"
    };

    private static boolean isAudioName(String lower) {
        for (int i = 0; i < AUDIO_EXT.length; i++) {
            if (lower.endsWith(AUDIO_EXT[i])) return true;
        }
        return false;
    }

    /* 扫描 /sdcard/frame/music/ 下的音频文件，返回文件名数组 */
    private synchronized String[] scanMusic() {
        List<String> names = new ArrayList<String>();
        File dir = new File(MUSIC_DIR);
        File[] files = dir.listFiles();
        if (files != null) {
            for (File f : files) {
                if (!f.isFile()) continue;
                String n = f.getName().toLowerCase();
                if (isAudioName(n)) names.add(f.getName());
            }
        }
        Collections.sort(names);
        return names.toArray(new String[0]);
    }

    /* 播放第 index 首；index<0 表示按当前列表随机/顺序下一首 */
    private void playIndex(final int index) {
        final String[] list = scanMusicReady();
        if (list.length == 0) return;
        final int i = (index < 0) ? (mpIndex + 1) % list.length : index % list.length;
        playFile(i, new File(MUSIC_DIR, list[i]));
    }

    /* 播放指定文件 */
    private void playFile(final int i, final File f) {
        if (f == null || !f.isFile()) return;
        final String fname = f.getName();
        mainHandler.post(new Runnable() {
            public void run() {
                try {
                    if (mp != null) {
                        try { mp.stop(); } catch (Throwable t) { }
                        mp.reset();
                        mp.release();
                        mp = null;
                    }
                    mp = new MediaPlayer();
                    mp.setAudioStreamType(AudioManager.STREAM_MUSIC);
                    /* 用 FileDescriptor：stagefright 自己探测容器，不靠扩展名猜 MIME，
                       mp4 / mka 这类容器更可靠 */
                    java.io.FileInputStream fis = new java.io.FileInputStream(f);
                    try {
                        mp.setDataSource(fis.getFD());
                    } finally {
                        try { fis.close(); } catch (Throwable t2) { }
                    }
                    mp.setOnPreparedListener(new MediaPlayer.OnPreparedListener() {
                        public void onPrepared(MediaPlayer p) {
                            mpPrepared = true;
                            mpIndex = i;
                            mpName = fname;
                            mpErrorCount = 0;
                            snapPlaying = true;
                            try {
                                // 实例音量保持 1.0，实际大小交给 STREAM_MUSIC 系统音量
                                p.setVolume(1f, 1f);
                                p.start();
                            } catch (Throwable t) { }
                            pushMusicState();
                        }
                    });
                    mp.setOnCompletionListener(new MediaPlayer.OnCompletionListener() {
                        public void onCompletion(MediaPlayer p) {
                            mpPrepared = false;
                            snapPlaying = false;
                            // 播完自动下一首
                            String[] l = scanMusicReady();
                            if (l.length > 0) playIndex((mpIndex + 1) % l.length);
                        }
                    });
                    mp.setOnErrorListener(new MediaPlayer.OnErrorListener() {
                        public boolean onError(MediaPlayer p, int what, int extra) {
                            mpPrepared = false;
                            snapPlaying = false;
                            pushMusicState();
                            /* 文件可能不完整/损坏 → 自动跳下一首（最多连跳 3 次） */
                            if (mpErrorCount < 3) {
                                mpErrorCount++;
                                String[] l = scanMusicReady();
                                if (l.length > 0) playIndex((mpIndex + 1) % l.length);
                            }
                            return true;
                        }
                    });
                    mp.prepareAsync();
                    mpIndex = i;
                    snapPlaying = false;
                    pushMusicState();
                } catch (Throwable t) {
                    mp = null;
                    mpPrepared = false;
                    pushMusicState();
                }
            }
        });
    }

    private void pauseMusic() {
        mainHandler.post(new Runnable() {
            public void run() {
                if (mp != null && mpPrepared) {
                    try { mp.pause(); } catch (Throwable t) { }
                }
                snapPlaying = false;
                pushMusicState();
            }
        });
    }

    private void resumeMusic() {
        mainHandler.post(new Runnable() {
            public void run() {
                if (mp != null && mpPrepared) {
                    try {
                        mp.start();
                        snapPlaying = true;
                    } catch (Throwable t) {
                        /* start 失败（状态异常）→ 重建播放器重播当前这首 */
                        snapPlaying = false;
                        playIndex(mpIndex < 0 ? 0 : mpIndex);
                    }
                } else {
                    /* 没有已就绪的实例（首次 / 播完后 / 暂停后状态丢失）→ 重建 */
                    playIndex(mpIndex < 0 ? 0 : mpIndex);
                }
                pushMusicState();
            }
        });
    }

    private void stopMusic() {
        mainHandler.post(new Runnable() {
            public void run() {
                if (mp != null) {
                    try { mp.stop(); } catch (Throwable t) { }
                    try { mp.release(); } catch (Throwable t) { }
                    mp = null;
                }
                mpPrepared = false;
                mpIndex = -1;
                mpName = "";
                snapPlaying = false;
                snapPos = 0;
                snapDur = 0;
                pushMusicState();
            }
        });
    }

    /* ---------------- 目录轮询 ----------------
       FileObserver 在 sdcard（FUSE）上实测收不到事件，FUSE 不透传 inotify。
       改为本地每秒扫一次目录 + 与上次结果比对：
         · 列表一致 → 什么都不做（不打扰页面，不重绘 DOM）
         · 有变化 → evaluateJavascript 把新列表推给页面，页面直接更新
       页面侧另保留 30 秒 HTTP 轮询兜底（WebView 重载后 Java 侧状态可能失步）。 */

    private void scanDirOnce() {
        updatePhotoStability();
        updateMusicStability();
        /* 照片签名用整个图库映射（含图库列表 + 每个图库的文件），
           这样新建子文件夹、拖入子文件夹的照片都能被感知。 */
        String pmap = galleryMapJson();
        if (!pmap.equals(lastPhotoSig)) {
            lastPhotoSig = pmap;
            pushList("onPhotosChanged", pmap);
        }
        String[] musics = scanMusicReady();
        String msig = joinSig(musics);
        if (!msig.equals(lastMusicSig)) {
            lastMusicSig = msig;
            pushList("onMusicChanged", musicJson(musics));
        }
    }

    /* 判断文件是否复制完成：连续两次扫描大小一致且 >0
       返回 true 表示本次认定已就绪（刚稳定的那次会同时加入 ready 集合）。 */
    private boolean checkStable(java.util.Map<String,Integer> seen,
                                java.util.Map<String,Integer> mtMap,
                                java.util.Map<String,Integer> counts,
                                java.util.Set<String> ready,
                                String name, long size, long mtime) {
        Integer prev = seen.get(name);
        seen.put(name, (int) size);
        if (size <= 0) {
            ready.remove(name);
            counts.remove(name);
            mtMap.remove(name);
            return false;
        }
        /* 用 size + mtime 双重判据：MTP 写入时 mtime 会同步更新，
           两者都连续 3 次不变才认定复制完成。
           mtMap 由调用方传入（照片/音乐各一套），避免文件名相同时串味。 */
        Integer prevMt = mtMap.get(name);
        mtMap.put(name, (int) mtime);
        boolean sameSize = (prev != null && prev.intValue() == (int) size);
        boolean sameTime = (prevMt != null && prevMt.intValue() == (int) mtime);
        if (sameSize && sameTime) {
            Integer c = counts.get(name);
            int n = (c == null ? 1 : c.intValue()) + 1;
            counts.put(name, n);
            if (n >= 3) ready.add(name);
        } else {
            counts.put(name, 1);
            ready.remove(name);   // 还在写 → 尚未复制完
        }
        return ready.contains(name);
    }

    private String joinSig(String[] arr) {
        if (arr == null || arr.length == 0) return "";
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < arr.length; i++) {
            if (i > 0) sb.append('|');
            sb.append(arr[i]);
        }
        return sb.toString();
    }

    /* 把 JSON 数组推给页面：window.onXChanged([...]) */
    private void pushList(final String fn, final String json) {
        mainHandler.post(new Runnable() {
            public void run() {
                if (web == null) return;
                try {
                    web.evaluateJavascript("window." + fn + " && window." + fn + "(" + json + ");", null);
                } catch (Throwable t) { }
            }
        });
    }

    /* ---------------- 多图库照片扫描 ----------------
       目录约定：/sdcard/frame/gellarys/ 下
         · 直接放的图片 → "全部照片"图库（key = ""）
         · 每个一级子目录 → 一个独立图库（key = 目录名，如 "旅行"）
       稳定性跟踪的 key 用"相对 gellarys/ 的路径"（如 "旅行/IMG_001.jpg"），
       这样不同图库里同名文件不会互相覆盖。 */

    private static boolean isImageName(String lower) {
        return lower.endsWith(".jpg") || lower.endsWith(".jpeg") || lower.endsWith(".png")
            || lower.endsWith(".webp") || lower.endsWith(".bmp");
    }

    /* 更新照片文件稳定性状态（只应在目录扫描时调用）。
       递归扫一级子目录，key = 相对 gellarys/ 的路径。 */
    private void updatePhotoStability() {
        File dir = new File(ROOT + "/gellarys");
        java.util.Set<String> alive = new java.util.HashSet<String>();
        collectPhotoRel(dir, "", alive, 0);
        for (String rel : alive) {
            File f = new File(dir, rel);
            checkStable(photoSeen, photoMtSeen, photoCounts, photoReady,
                    rel, f.length(), f.lastModified());
        }
        photoReady.retainAll(alive);
        photoSeen.keySet().retainAll(alive);
        photoCounts.keySet().retainAll(alive);
        photoMtSeen.keySet().retainAll(alive);
    }

    /* 递归收集图片文件的相对路径。depth=0 是 gellarys 根，depth>=1 进图库子目录。
       最多下探 2 层，防止误把嵌套目录也当图库（约定一级子目录即图库）。 */
    private void collectPhotoRel(File dir, String prefix, java.util.Set<String> out, int depth) {
        File[] files = dir.listFiles();
        if (files == null) return;
        for (File f : files) {
            if (f.isDirectory()) {
                if (f.getName().startsWith(".")) continue;   // 隐藏目录跳过
                if (depth >= 1) continue;                     // 只认一级子目录为图库
                collectPhotoRel(f, prefix + f.getName() + "/", out, depth + 1);
            } else if (f.isFile()) {
                if (isImageName(f.getName().toLowerCase())) out.add(prefix + f.getName());
            }
        }
    }

    /* 取"已确认复制完成"的照片相对路径（不改稳定性状态），字典序 */
    private String[] listPhotoRel() {
        List<String> names = new ArrayList<String>();
        for (String rel : photoReady) {
            if (new File(ROOT + "/gellarys", rel).isFile()) names.add(rel);
        }
        Collections.sort(names);
        return names.toArray(new String[0]);
    }

    /* 图库映射 JSON：{"order":["","旅行",...],"data":{"":[...],"旅行":[...]}}
       order 保证图库顺序稳定（"" = 根目录全部照片，排最前，其余按目录名字典序）。
       data[k] 里是带 "gellarys/" 前缀的 URL 路径，前端直接喂给轮播/缩略图。 */
    private String galleryMapJson() {
        String[] rels = listPhotoRel();
        /* 先收集所有图库 key：根目录（若有平铺照片）+ 所有一级子目录 */
        java.util.Set<String> keys = new java.util.TreeSet<String>();
        File dir = new File(ROOT + "/gellarys");
        File[] subs = dir.listFiles();
        if (subs != null) {
            for (File f : subs) {
                if (f.isDirectory() && !f.getName().startsWith(".")) keys.add(f.getName());
            }
        }
        for (String rel : rels) {
            int slash = rel.indexOf('/');
            if (slash > 0) keys.add(rel.substring(0, slash));
        }
        /* 每个图库的文件列表 */
        java.util.Map<String, List<String>> data = new java.util.LinkedHashMap<String, List<String>>();
        for (String k : keys) data.put(k, new ArrayList<String>());
        for (int i = 0; i < rels.length; i++) {
            String rel = rels[i];
            int slash = rel.indexOf('/');
            String key = slash > 0 ? rel.substring(0, slash) : "";
            List<String> l = data.get(key);
            if (l == null) { l = new ArrayList<String>(); data.put(key, l); }
            l.add("gellarys/" + rel);
        }
        StringBuilder sb = new StringBuilder("{\"order\":[");
        boolean first = true;
        /* "" 排最前（全部照片），其余照 keys 的字典序 */
        if (data.containsKey("")) { sb.append("\"\""); first = false; }
        for (String k : keys) {
            if (k.length() == 0) continue;
            if (!first) sb.append(',');
            sb.append('"').append(escape(k)).append('"'); first = false;
        }
        sb.append("],\"data\":{");
        first = true;
        if (data.containsKey("")) { appendGalleryEntry(sb, "", data.get("")); first = false; }
        for (String k : keys) {
            if (k.length() == 0) continue;
            if (!first) sb.append(',');
            appendGalleryEntry(sb, k, data.get(k)); first = false;
        }
        sb.append("}}");
        return sb.toString();
    }

    private void appendGalleryEntry(StringBuilder sb, String key, List<String> photos) {
        sb.append('"').append(escape(key)).append("\":[");
        for (int i = 0; i < photos.size(); i++) {
            if (i > 0) sb.append(',');
            sb.append('"').append(escape(photos.get(i))).append('"');
        }
        sb.append(']');
    }

    /* 更新音乐文件稳定性状态（只应在目录扫描时调用，会改 seen/ready） */
    private void updateMusicStability() {
        String[] all = scanMusic();
        java.util.Set<String> alive = new java.util.HashSet<String>();
        for (int i = 0; i < all.length; i++) {
            File f = new File(MUSIC_DIR, all[i]);
            if (!f.isFile()) continue;
            alive.add(all[i]);
            checkStable(musicSeen, mtSeen, musicCounts, musicReady, all[i], f.length(), f.lastModified());
        }
        musicReady.retainAll(alive);
        musicSeen.keySet().retainAll(alive);
        musicCounts.keySet().retainAll(alive);
        mtSeen.keySet().retainAll(alive);
    }

    /* 取"已确认复制完成"的音乐文件（不改稳定性状态） */
    private String[] scanMusicReady() {
        String[] all = scanMusic();
        List<String> names = new ArrayList<String>();
        for (int i = 0; i < all.length; i++) {
            if (!musicReady.contains(all[i])) continue;
            if (!new File(MUSIC_DIR, all[i]).isFile()) continue;
            names.add(all[i]);
        }
        Collections.sort(names);
        return names.toArray(new String[0]);
    }

    private String photoList() {
        /* 统一走图库映射：HTTP /api/photos 与 Java 推送用同一份数据。 */
        return galleryMapJson();
    }

    private String musicJson(String[] arr) {
        StringBuilder sb = new StringBuilder("[");
        for (int i = 0; i < arr.length; i++) {
            if (i > 0) sb.append(',');
            sb.append('"').append(escape(arr[i])).append('"');
        }
        sb.append(']');
        return sb.toString();
    }

    /* 设置音量。
       关键：光用 MediaPlayer.setVolume() 不够 —— 系统会按 "ALL 设备" 的音量档位缩放，
       蓝牙 A2DP 时会变很小。必须同时改 AudioManager 的 STREAM_MUSIC 系统音量，
       让系统按当前实际输出设备（蓝牙 80 / 扬声器 2）的档位来。 */
    private void setVolume(final int v) {
        mainHandler.post(new Runnable() {
            public void run() {
                mpVolume = Math.max(0, Math.min(100, v));
                /* 音量落盘：下次启动直接读回，不再强制回 50% */
                if (prefs != null) {
                    try { prefs.edit().putInt("music_volume", mpVolume).apply(); }
                    catch (Throwable t) { }
                }
                int max = 15;
                try {
                    if (am != null) max = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC);
                    if (max <= 0) max = 15;
                    int target = Math.round(max * mpVolume / 100f);
                    if (am != null) {
                        am.setStreamVolume(AudioManager.STREAM_MUSIC, target, 0);
                        /* FM 走 MTK 私有 STREAM_FM(10)，和音乐共享这个音量控件 */
                        try {
                            int fmMax = am.getStreamMaxVolume(10);
                            if (fmMax > 0) am.setStreamVolume(10, Math.round(fmMax * mpVolume / 100f), 0);
                        } catch (Throwable tf) { }
                    }
                } catch (Throwable t) { }
                if (mp != null) {
                    try { mp.setVolume(1f, 1f); } catch (Throwable t) { }
                }
            }
        });
    }

    /* 把播放状态推给页面（页面轮询更简单，这里保留备用通道） */
    private void pushMusicState() {
        if (web == null) return;
        final String[] list = scanMusic();
        final boolean playing = snapPlaying;
        final int idx = mpIndex;
        final String name = mpName;
        final int pos = snapPos, dur = snapDur;
        mainHandler.post(new Runnable() {
            public void run() {
                try {
                    web.evaluateJavascript(
                        "window.onMusicState && window.onMusicState("
                        + "{" + "\"playing\":" + (playing ? "true" : "false")
                        + ",\"index\":" + idx
                        + ",\"name\":\"" + name.replace("\\", "\\\\").replace("\"", "\\\"")
                        + "\",\"pos\":" + pos + ",\"dur\":" + dur + "});", null);
                } catch (Throwable t) { }
            }
        });
    }

    private String escape(String s) {
        if (s == null) return "";
        return s.replace("\\", "\\\\").replace("\"", "\\\"");
    }

    /* frame.html 的最后修改时间（页面用它检测自己是否被更新） */
    private long frameTime() {
        try {
            return new File(ROOT, "frame.html").lastModified();
        } catch (Throwable t) { return 0; }
    }

    /* 当前是否真在播放。
       注意：不能用 mpPrepared 判断 —— 暂停时 prepared 状态不变，
       会导致状态永远报 playing=true（按钮不变、再点又是暂停，永远恢复不了）。 */
    private boolean isPlayingNow() {
        if (mp == null || !mpPrepared) return false;
        try { return mp.isPlaying(); } catch (Throwable t) { return false; }
    }

    /* ---------------- JS 桥 ---------------- */
    private class MusicBridge {
        /* 音乐列表 JSON 数组 */
        @JavascriptInterface
        public String list() {
            String[] list = scanMusicReady();
            StringBuilder sb = new StringBuilder("[");
            for (int i = 0; i < list.length; i++) {
                if (i > 0) sb.append(',');
                sb.append('"').append(list[i].replace("\\", "\\\\").replace("\"", "\\\"")).append('"');
            }
            sb.append(']');
            return sb.toString();
        }

        @JavascriptInterface
        public void play(int index) { playIndex(index); }

        /* 按文件名播放（页面列表只含"已复制完成"的文件，用名字最稳，不会因索引错位） */
        @JavascriptInterface
        public void playName(String name) {
            if (name == null || name.length() == 0) return;
            File f = new File(MUSIC_DIR, name);
            if (!f.isFile()) return;
            String[] all = scanMusic();
            int idx = -1;
            for (int i = 0; i < all.length; i++) {
                if (all[i].equals(name)) { idx = i; break; }
            }
            if (idx < 0) return;
            playFile(idx, f);
        }

        @JavascriptInterface
        public void pause() { pauseMusic(); }

        @JavascriptInterface
        public void resume() { resumeMusic(); }

        @JavascriptInterface
        public void stop() { stopMusic(); }

        @JavascriptInterface
        public void next() { playIndex(-1); }

        @JavascriptInterface
        public void volume(int v) { setVolume(v); }

        /* 系统语言（给 frame.html 的 LANG='auto' 用） */
        @JavascriptInterface
        public String locale() {
            String l = Locale.getDefault().getLanguage();
            return l == null ? "" : l.toLowerCase();
        }

        /* 当前状态 JSON */
        @JavascriptInterface
        public String state() {
            String[] list = scanMusicReady();
            boolean playing = snapPlaying;
            int idx = mpIndex;
            String name = mpName;
            int pos = snapPos, dur = snapDur;
            int vol = 0, volMax = 15;
            try {
                if (am != null) {
                    volMax = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC);
                    if (volMax <= 0) volMax = 15;
                    vol = am.getStreamVolume(AudioManager.STREAM_MUSIC);
                }
            } catch (Throwable t) { }
            return "{\"playing\":" + (playing ? "true" : "false")
                 + ",\"index\":" + idx
                 + ",\"name\":\"" + name.replace("\\", "\\\\").replace("\"", "\\\"")
                 + "\",\"pos\":" + pos + ",\"dur\":" + dur
                 + ",\"count\":" + list.length
                 + ",\"vol\":" + vol + ",\"volmax\":" + volMax
                 + "}";
        }
    }

    /* FM 控制 bridge，供前端 tab 直接调（比走 HTTP 快） */
    private class FmBridge {
        @JavascriptInterface public String on(String freq) {
            try { return fmStart(Float.parseFloat(freq)); }
            catch (Throwable t) { return "{\"ok\":false,\"err\":\"bad freq\"}"; }
        }
        @JavascriptInterface public String off() { return fmStop(); }
        @JavascriptInterface public String tune(String freq) {
            try { return fmTune(Float.parseFloat(freq)); }
            catch (Throwable t) { return "{\"ok\":false,\"err\":\"bad freq\"}"; }
        }
        @JavascriptInterface public String seek(int dir) { return fmSeek(dir); }
        @JavascriptInterface public String status() { return fmStatusJson(); }
    }

    @Override
    protected void onDestroy() {
        log("LIFE", "onDestroy mem=" + memInfo());
        fmStop();
        stateHandler.removeCallbacks(statePush);
        dirHandler.removeCallbacks(dirPoll);
        stateHandler.removeCallbacks(stateSample);
        stateHandler.removeCallbacks(memWatch);
        if (mp != null) {
            try { mp.stop(); } catch (Throwable t) { }
            try { mp.release(); } catch (Throwable t) { }
            mp = null;
        }
        try {
            NotificationManager nm = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
            if (nm != null) nm.cancel(7);
        } catch (Throwable t) { }
        if (server != null) { server.stop(); server = null; }
        if (web != null) {
            try { web.clearCache(true); } catch (Throwable t) { }
            try { web.destroy(); } catch (Throwable t) { }
            web = null;
        }
        super.onDestroy();
    }

    @Override
    protected void onPause() {
        log("LIFE", "onPause mem=" + memInfo());
        super.onPause();
    }

    @Override
    protected void onResume() {
        super.onResume();
        log("LIFE", "onResume mem=" + memInfo());
    }

    @Override
    public void onLowMemory() {
        log("MEM", "onLowMemory mem=" + memInfo());
        super.onLowMemory();
    }

    @Override
    public void onTrimMemory(int level) {
        log("MEM", "onTrimMemory level=" + level + " mem=" + memInfo());
        super.onTrimMemory(level);
    }

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (hasFocus) hideNav.postDelayed(hideNavRun, 300);
    }

    @Override
    public void onBackPressed() { }

    /* ---------------- 本地 HTTP 服务 ---------------- */
    private class FrameServer extends NanoHTTPD {
        FrameServer(int port) throws java.io.IOException { super(port); }

        @Override
        public Response serve(IHTTPSession session) {
            String uri = session.getUri();
            try {
                if (uri.startsWith("/api/upload")) return uploadResp(session);
                if (uri.startsWith("/api/photos") || uri.startsWith("/api/gallery"))
                    return jsonResp(photoList());
                if (uri.startsWith("/api/music")) return jsonResp(musicListJson());
                if (uri.startsWith("/api/frametime")) return jsonResp(String.valueOf(frameTime()));
                if (uri.startsWith("/api/weather")) return jsonResp(fetchWeather(session.getParms()));
                if (uri.startsWith("/api/city")) return jsonResp(fetchCity(session.getParms()));
                if (uri.startsWith("/api/fm")) return jsonResp(fmApi(session.getParms()));
                /* 缩略图：轮播专用，阻止 207 张大图把 WebView 撑到 475MB */
                if (uri.startsWith("/api/thumb")) return thumbResp(session.getParms());
                if (uri.equals("/")) uri = "/frame.html";
                // /gellarys/ 目录 → 文件列表页；/gellarys/xxx.jpg → 图片内容
                if (uri.equals("/gellarys") || uri.equals("/gellarys/")
                        || uri.equals("/photos") || uri.equals("/photos/")) {
                    return newFixedLengthResponse(Response.Status.OK, "text/html; charset=UTF-8", photoPage());
                }
                String rel = java.net.URLDecoder.decode(uri.replaceFirst("^/", ""), "UTF-8");
                File f = new File(ROOT, rel);
                if (f.isFile()) return fileResp(f, mime(uri));
                if (f.isDirectory()) {
                    return newFixedLengthResponse(Response.Status.OK, "text/html; charset=UTF-8", dirPage(uri, f));
                }
                return newFixedLengthResponse(Response.Status.NOT_FOUND, "text/plain", "404");
            } catch (Throwable t) {
                return newFixedLengthResponse(Response.Status.INTERNAL_ERROR, "text/plain", String.valueOf(t));
            }
        }

        private Response jsonResp(String body) {
            return newFixedLengthResponse(Response.Status.OK, "application/json; charset=UTF-8", body);
        }

        /* 拖放上传：前端 XHR 用 application/octet-stream 直接发原始字节。
           参数走 query：?dir=photos|music&name=xxx。按 content-length 流式读，
           不触碰 multipart 那套临时文件逻辑（NanoHTTPD 2.2 的 parseBody 会把
           body 全读进内存/临时目录，大照片会 OOM）。 */
        private Response uploadResp(IHTTPSession session) {
            Map<String, String> p = session.getParms();
            String dir = p == null ? null : p.get("dir");
            String rawName = p == null ? null : p.get("name");
            if (dir == null || rawName == null)
                return newFixedLengthResponse(Response.Status.BAD_REQUEST, "text/plain", "dir & name required");
            File targetDir;
            if ("photos".equals(dir)) {
                targetDir = new File(ROOT + "/gellarys");
                /* 拖到选中的图库时带上 gallery=目录名，落到对应子文件夹。
                   只允许简单目录名（一层、无路径分隔、非 . / ..），防目录穿越。 */
                String gallery = p.get("gallery");
                if (gallery != null && gallery.length() > 0) {
                    if (gallery.indexOf('/') >= 0 || gallery.indexOf('\\') >= 0
                            || gallery.equals(".") || gallery.equals("..") || gallery.startsWith("."))
                        return newFixedLengthResponse(Response.Status.BAD_REQUEST, "text/plain", "bad gallery");
                    targetDir = new File(targetDir, gallery);
                }
            }
            else if ("music".equals(dir)) targetDir = new File(MUSIC_DIR);
            else return newFixedLengthResponse(Response.Status.BAD_REQUEST, "text/plain", "bad dir");
            /* 只要 basename：去掉路径前缀，拒绝 . / .. 和空名，防目录穿越 */
            String name = rawName;
            int slash = name.lastIndexOf('/');
            if (slash >= 0) name = name.substring(slash + 1);
            slash = name.lastIndexOf('\\');
            if (slash >= 0) name = name.substring(slash + 1);
            if (name.length() == 0 || name.equals(".") || name.equals(".."))
                return newFixedLengthResponse(Response.Status.BAD_REQUEST, "text/plain", "bad name");
            try {
                if (!targetDir.exists()) targetDir.mkdirs();
                File out = new File(targetDir, name);
                String lenHeader = session.getHeaders().get("content-length");
                long len = lenHeader == null ? -1 : Long.parseLong(lenHeader);
                /* 上限提到 2GB：合辑类 mp3 动辄 200~300MB，原来的 200MB
                   会把它们拒之门外（400），而网页端只显示"失败"看不到原因。
                   流式写入不占内存，放宽上限没有 OOM 风险。 */
                if (len < 0 || len > 2048L * 1024 * 1024)
                    return newFixedLengthResponse(Response.Status.BAD_REQUEST, "text/plain", "file too large (max 2GB)");
                java.io.OutputStream os = new java.io.FileOutputStream(out);
                InputStream in = session.getInputStream();
                byte[] buf = new byte[16384];
                long remain = len, total = 0;
                while (remain > 0) {
                    int want = (int) Math.min(buf.length, remain);
                    int n = in.read(buf, 0, want);
                    if (n < 0) break;
                    os.write(buf, 0, n);
                    remain -= n;
                    total += n;
                }
                os.close();
                log("UPLOAD", dir + "/" + name + " " + total + "B");
                return jsonResp("{\"ok\":true,\"dir\":\"" + dir + "\",\"name\":\"" + escape(name)
                        + "\",\"size\":" + total + "}");
            } catch (Throwable t) {
                return newFixedLengthResponse(Response.Status.INTERNAL_ERROR, "text/plain", String.valueOf(t));
            }
        }

        private Response fileResp(File f, String mime) throws Exception {
            InputStream in = new FileInputStream(f);
            return newFixedLengthResponse(Response.Status.OK, mime, in, (int) f.length());
        }

        /* 缩略图：先用 inJustDecodeBounds 读尺寸，再按目标边采样解码，
           原始 2736x3648 JPEG 解码占 38MB → 缩到 960 边长只占 ~1.2MB。
           decode 后立即 recycle()，不持有 Bitmap 引用。 */
        private Response thumbResp(Map<String, String> parms) {
            String name = parms == null ? null : parms.get("name");
            if (name == null || name.length() == 0) {
                return newFixedLengthResponse(Response.Status.NOT_FOUND, "text/plain", "no name");
            }
            File f = new File(ROOT, name.startsWith("gellarys/") ? name : "gellarys/" + name);
            if (!f.isFile()) {
                return newFixedLengthResponse(Response.Status.NOT_FOUND, "text/plain", "404");
            }
            Bitmap bm = null;
            try {
                BitmapFactory.Options o = new BitmapFactory.Options();
                o.inJustDecodeBounds = true;
                BitmapFactory.decodeFile(f.getPath(), o);
                int target = 900;
                int maxSide = Math.max(o.outWidth, o.outHeight);
                /* BitmapFactory 的 inSampleSize 会向下取到 2 的幂，
                   这里显式算 2 的幂，避免 3648/960=3 实际按 2 解码（仍占 10MB）。 */
                int sample = 1;
                while (maxSide / (sample * 2) >= target) sample *= 2;
                if (sample < 1) sample = 1;
                o.inJustDecodeBounds = false;
                o.inSampleSize = sample;
                bm = BitmapFactory.decodeFile(f.getPath(), o);
                if (bm == null) {
                    return newFixedLengthResponse(Response.Status.NOT_FOUND, "text/plain", "decode fail");
                }
                /* EXIF 方向：BitmapFactory 不读 EXIF，相机竖拍的照片物理像素是横的、
                   EXIF Orientation=6/8，直接显示会躺倒。读标签把旋转 bake 进像素，
                   压缩后再无方向标记，画框/电脑两边方向一致。 */
                int orientation = 1;
                try {
                    orientation = new ExifInterface(f.getPath()).getAttributeInt(
                            ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL);
                } catch (Throwable ignore) { }
                int degrees = 0;
                boolean flipH = false;
                switch (orientation) {
                    case ExifInterface.ORIENTATION_ROTATE_90:  degrees = 90;  break;
                    case ExifInterface.ORIENTATION_ROTATE_180: degrees = 180; break;
                    case ExifInterface.ORIENTATION_ROTATE_270: degrees = 270; break;
                    case ExifInterface.ORIENTATION_FLIP_HORIZONTAL: flipH = true; break;
                    case ExifInterface.ORIENTATION_TRANSVERSE: degrees = 90; flipH = true; break;
                    case ExifInterface.ORIENTATION_TRANSPOSE:  degrees = 270; flipH = true; break;
                    default: break;
                }
                if (degrees != 0 || flipH) {
                    Matrix m = new Matrix();
                    if (flipH) m.postScale(-1, 1);
                    if (degrees != 0) m.postRotate(degrees);
                    Bitmap rotated = Bitmap.createBitmap(bm, 0, 0, bm.getWidth(), bm.getHeight(), m, true);
                    if (rotated != bm) { bm.recycle(); bm = rotated; }
                }
                java.io.ByteArrayOutputStream bos = new java.io.ByteArrayOutputStream();
                bm.compress(Bitmap.CompressFormat.JPEG, 82, bos);
                byte[] data = bos.toByteArray();
                Response r = newFixedLengthResponse(Response.Status.OK, "image/jpeg",
                        new java.io.ByteArrayInputStream(data), data.length);
                /* 关键：no-store 不让 Chromium 把 207 张缩略图都堆进 image cache。
                   只保留当前显示的 1~2 张解码图，内存恒定不随时间累积。 */
                r.addHeader("Cache-Control", "no-store");
                r.addHeader("Pragma", "no-cache");
                return r;
            } catch (Throwable t) {
                return newFixedLengthResponse(Response.Status.INTERNAL_ERROR, "text/plain", String.valueOf(t));
            } finally {
                if (bm != null) { try { bm.recycle(); } catch (Throwable t) { } }
            }
        }

        private String mime(String uri) {
            String u = uri.toLowerCase();
            if (u.endsWith(".html")) return "text/html; charset=UTF-8";
            if (u.endsWith(".jpg") || u.endsWith(".jpeg")) return "image/jpeg";
            if (u.endsWith(".png")) return "image/png";
            if (u.endsWith(".webp")) return "image/webp";
            if (u.endsWith(".bmp")) return "image/bmp";
            if (u.endsWith(".css")) return "text/css; charset=UTF-8";
            if (u.endsWith(".js")) return "application/javascript; charset=UTF-8";
            if (u.endsWith(".json")) return "application/json; charset=UTF-8";
            return "application/octet-stream";
        }

        /* /gellarys/ 目录列表页：缩略图网格，点开看原图；中文名正常显示 */
        private String photoPage() {
            return dirPage("/gellarys/", new File(ROOT + "/gellarys"));
        }

        /* 通用目录列表：图片缩略图网格 + 文件链接 */
        private String dirPage(String baseUri, File dir) {
            File[] files = dir.listFiles();
            List<String> names = new ArrayList<String>();
            if (files != null) {
                for (File f : files) if (f.isFile()) names.add(f.getName());
            }
            Collections.sort(names);
            String prefix = baseUri.endsWith("/") ? baseUri : baseUri + "/";
            StringBuilder h = new StringBuilder();
            h.append("<!DOCTYPE html><html><head><meta charset=\"utf-8\">");
            h.append("<meta name=\"viewport\" content=\"width=device-width\">");
            h.append("<title>照片库 · ").append(names.size()).append(" 个文件</title>");
            h.append("<style>body{background:#10151c;color:#dde;font:16px sans-serif;margin:0;padding:16px}");
            h.append("h1{font-size:20px;font-weight:300;opacity:.8;margin:0 0 16px}");
            h.append(".g{display:flex;flex-wrap:wrap;gap:12px}.it{width:150px;text-align:center}");
            h.append(".it img{width:150px;height:110px;object-fit:cover;border-radius:6px;background:#222}");
            h.append(".it a{color:#cdd;font-size:13px;word-break:break-all;text-decoration:none}");
            h.append(".it a:hover{text-decoration:underline}</style></head><body>");
            h.append("<h1>照片库 · ").append(names.size()).append(" 个文件</h1><div class=\"g\">");
            for (String n : names) {
                String path = prefix + enc(n);
                String low = n.toLowerCase();
                boolean img = low.endsWith(".jpg") || low.endsWith(".jpeg") || low.endsWith(".png")
                           || low.endsWith(".webp") || low.endsWith(".bmp");
                h.append("<div class=\"it\">");
                if (img) h.append("<a href=\"").append(path).append("\"><img src=\"").append(path).append("\"></a>");
                h.append("<a href=\"").append(path).append("\">").append(html(n)).append("</a></div>");
            }
            h.append("</div></body></html>");
            return h.toString();
        }

        /* URI 编码（保留路径分隔符） */
        private String enc(String s) {
            String out = "";
            byte[] b = s.getBytes(java.nio.charset.Charset.forName("UTF-8"));
            String hex = "0123456789ABCDEF";
            for (int i = 0; i < b.length; i++) {
                int v = b[i] & 0xFF;
                if ((v >= 'A' && v <= 'Z') || (v >= 'a' && v <= 'z') || (v >= '0' && v <= '9')
                        || v == '-' || v == '_' || v == '.' || v == '~') out += (char) v;
                else out += '%' + hex.charAt(v >> 4) + hex.charAt(v & 15);
            }
            return out;
        }

        private String html(String s) {
            return s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;");
        }

        /* 扫描照片目录，返回图库映射（与 Java 推送一致） */
        private String photoList() {
            return galleryMapJson();
        }

        /* 音乐列表 JSON（浏览器打开时的兜底；APK 走 JS 桥） */
        private String musicListJson() {
            String[] list = scanMusicReady();
            StringBuilder sb = new StringBuilder("[");
            for (int i = 0; i < list.length; i++) {
                if (i > 0) sb.append(',');
                sb.append('"').append(escape(list[i])).append('"');
            }
            sb.append(']');
            return sb.toString();
        }

        /* Java 层抓 open-meteo，绕过 WebView 的证书/CORS 限制 */        private String fetchWeather(Map<String, String> parms) {
            String lat = parms != null && parms.get("lat") != null ? parms.get("lat") : "22.271";
            String lon = parms != null && parms.get("lon") != null ? parms.get("lon") : "113.576";
            String url = "http://api.open-meteo.com/v1/forecast?latitude=" + lat + "&longitude=" + lon
                + "&current=temperature_2m,relative_humidity_2m,apparent_temperature,weather_code,wind_speed_10m,wind_direction_10m"
                + "&hourly=temperature_2m,precipitation_probability,weather_code"
                + "&daily=weather_code,temperature_2m_max,temperature_2m_min,precipitation_probability_max"
                /* 小时数据只要未来 24 条（画框只画 24H 曲线）。不限制的话 API 按整天返回，
                   16 天 = 384 条，响应从 ~2KB 膨胀到 ~12KB。daily 15 天不受影响。
                   forecast_hours=未来 N 小时；past_hours 是回溯过去，这里不需要。 */
                + "&forecast_hours=24"
                + "&timezone=Asia%2FShanghai&forecast_days=16";
            HttpURLConnection conn = null;
            try {
                conn = (HttpURLConnection) new URL(url).openConnection();
                conn.setConnectTimeout(12000);
                conn.setReadTimeout(12000);
                conn.setRequestMethod("GET");
                InputStream in = conn.getInputStream();
                ByteArrayOutputStream out = new ByteArrayOutputStream();
                byte[] buf = new byte[8192];
                int n;
                while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
                in.close();
                return out.toString("UTF-8");
            } catch (Throwable t) {
                return "{\"error\":\"" + escape(String.valueOf(t)) + "\"}";
            } finally {
                if (conn != null) conn.disconnect();
            }
        }

        /* 坐标 → 城市名，走 BigDataCloud 免费反向地理编码（无需 key，原生 zh/en/ja/ko）。
           天气接口 open-meteo 不返回城市名，所以单独走这个；失败回空串由前端兜底。 */
        private String fetchCity(Map<String, String> parms) {
            String lat = parms != null && parms.get("lat") != null ? parms.get("lat") : "22.271";
            String lon = parms != null && parms.get("lon") != null ? parms.get("lon") : "113.576";
            String lang = parms != null && parms.get("lang") != null ? parms.get("lang") : "zh";
            if (!("zh".equals(lang) || "en".equals(lang) || "ja".equals(lang) || "ko".equals(lang)))
                lang = "zh";
            String key = lat + "," + lon + "," + lang;
            synchronized (cityCache) {
                String cached = cityCache.get(key);
                if (cached != null) return "{\"city\":\"" + escape(cached) + "\"}";
            }
            String url = "https://api.bigdatacloud.net/data/reverse-geocode-client?latitude=" + lat
                    + "&longitude=" + lon + "&localityLanguage=" + lang;
            HttpURLConnection conn = null;
            try {
                conn = (HttpURLConnection) new URL(url).openConnection();
                conn.setConnectTimeout(10000);
                conn.setReadTimeout(10000);
                conn.setRequestMethod("GET");
                /* Android 4.4 的 HttpsURLConnection 默认只开 TLS 1.0，
                   BigDataCloud(Cloudflare) 要求 1.2 → 握手直接失败。强制启用 1.2。 */
                if (conn instanceof javax.net.ssl.HttpsURLConnection) {
                    ((javax.net.ssl.HttpsURLConnection) conn).setSSLSocketFactory(tls12Factory());
                }
                InputStream in = conn.getInputStream();
                ByteArrayOutputStream out = new ByteArrayOutputStream();
                byte[] buf = new byte[8192];
                int n;
                while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
                in.close();
                String json = out.toString("UTF-8");
                /* 取 city 字段；没有就退回 locality / principalSubdivision */
                String city = jsonString(json, "city");
                if (city == null || city.length() == 0) city = jsonString(json, "locality");
                if (city == null || city.length() == 0) city = jsonString(json, "principalSubdivision");
                if (city != null && city.length() > 0) {
                    synchronized (cityCache) { cityCache.put(key, city); }
                    return "{\"city\":\"" + escape(city) + "\"}";
                }
                return "{\"city\":\"\"}";
            } catch (Throwable t) {
                return "{\"city\":\"\",\"error\":\"" + escape(String.valueOf(t)) + "\"}";
            } finally {
                if (conn != null) conn.disconnect();
            }
        }

        /* Android 4.4 默认 TLS 1.0，很多现代 HTTPS 站点（Cloudflare 等）已禁用。
           包装系统 SSLSocketFactory，在每个 socket 上显式启用 TLSv1.2。 */
        private javax.net.ssl.SSLSocketFactory tls12Factory() throws Exception {
            javax.net.ssl.SSLContext ctx = javax.net.ssl.SSLContext.getInstance("TLS");
            /* 这台 4.4 平板 CA 库太旧，Cloudflare 新证书找不到信任锚点。
               城市名是公开地理信息、非敏感，仅这条连接放行所有证书。 */
            javax.net.ssl.TrustManager[] trustAll = new javax.net.ssl.TrustManager[]{
                new javax.net.ssl.X509TrustManager() {
                    public void checkClientTrusted(java.security.cert.X509Certificate[] c, String a){}
                    public void checkServerTrusted(java.security.cert.X509Certificate[] c, String a){}
                    public java.security.cert.X509Certificate[] getAcceptedIssuers(){
                        return new java.security.cert.X509Certificate[0];
                    }
                }
            };
            ctx.init(null, trustAll, new java.security.SecureRandom());
            final javax.net.ssl.SSLSocketFactory base = ctx.getSocketFactory();
            return new javax.net.ssl.SSLSocketFactory() {
                private java.net.Socket enable(java.net.Socket s) {
                    if (s instanceof javax.net.ssl.SSLSocket)
                        ((javax.net.ssl.SSLSocket) s).setEnabledProtocols(new String[]{"TLSv1.2"});
                    return s;
                }
                public String[] getDefaultCipherSuites(){return base.getDefaultCipherSuites();}
                public String[] getSupportedCipherSuites(){return base.getSupportedCipherSuites();}
                public java.net.Socket createSocket(java.net.Socket s,String h,int p,boolean autoClose)throws java.io.IOException{return enable(base.createSocket(s,h,p,autoClose));}
                public java.net.Socket createSocket(String h,int p)throws java.io.IOException{return enable(base.createSocket(h,p));}
                public java.net.Socket createSocket(String h,int p,java.net.InetAddress l,int lp)throws java.io.IOException{return enable(base.createSocket(h,p,l,lp));}
                public java.net.Socket createSocket(java.net.InetAddress h,int p)throws java.io.IOException{return enable(base.createSocket(h,p));}
                public java.net.Socket createSocket(java.net.InetAddress h,int p,java.net.InetAddress l,int lp)throws java.io.IOException{return enable(base.createSocket(h,p,l,lp));}
            };
        }

        /* 从 JSON 里取一个字符串字段（够用即可，不引第三方库）。处理转义引号。 */
        private String jsonString(String json, String field) {
            if (json == null) return null;
            String needle = "\"" + field + "\"";
            int i = json.indexOf(needle);
            if (i < 0) return null;
            int colon = json.indexOf(':', i + needle.length());
            if (colon < 0) return null;
            int q = json.indexOf('"', colon + 1);
            if (q < 0) return null;
            StringBuilder sb = new StringBuilder();
            for (int j = q + 1; j < json.length(); j++) {
                char c = json.charAt(j);
                if (c == '"') break;
                if (c == '\\' && j + 1 < json.length()) {
                    j++;
                    c = json.charAt(j);
                    if (c == 'n') c = '\n'; else if (c == 'r') c = '\r'; else if (c == 't') c = '\t';
                }
                sb.append(c);
            }
            return sb.toString();
        }

        private String escape(String s) {
            if (s == null) return "";
            return s.replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", " ").replace("\r", " ");
        }
    }
}
