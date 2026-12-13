package com.mediatek.FMRadio;

/* JNI bridge for libfmjni.so — must keep this exact package/class name,
   the native library hardcodes com/mediatek/FMRadio/FMRadioNative in JNI_OnLoad.
   All native methods are public so FrameActivity (different package) can call them. */
public final class FMRadioNative {
    static { System.loadLibrary("fmjni"); }
    private FMRadioNative() {}

    public static native short activeAF();
    public static native short activeTA();
    public static native short[] autoscan();
    public static native boolean closedev();
    public static native short deactiveTA();
    public static native short[] emcmd(short[] arg);
    public static native boolean emsetth(int a, int b);
    public static native short[] getAFList();
    public static native int[] getHardwareVersion();
    public static native byte[] getLRText();
    public static native short getPI();
    public static native byte[] getPS();
    public static native byte getPTY();
    public static native int getchipid();
    public static native int isFMPoweredUp();
    public static native int isRDSsupport();
    public static native boolean opendev();
    public static native boolean powerdown(int arg);
    public static native boolean powerup(float freq);
    public static native int rdsset(boolean arg);
    public static native short readCapArray();
    public static native short readRdsBler();
    public static native int readRssi();
    public static native short readrds();
    public static native short[] scannew(int a, int b, int c);
    public static native float seek(float freq, boolean dir);
    public static native int seeknew(int a, int b, int c, int d, int e, int f);
    public static native boolean setFMViaBTController(boolean arg);
    public static native boolean setStereoMono(boolean arg);
    public static native int setmute(boolean arg);
    public static native boolean stereoMono();
    public static native boolean stopscan();
    public static native int switchAntenna(int arg);
    public static native boolean tune(float freq);
    public static native boolean tunenew(int a, int b, int c, int d);
}
