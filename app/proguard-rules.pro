# Keep JNI bridge class and its native method names intact for R8 release builds.
-keep class dev.deedles.simpleimageviewer.jxl.JxlNative {
    native <methods>;
}
