# Keep Tesseract4Android & Leptonica JNI classes, fields, and native methods
-keep class com.googlecode.tesseract.android.** { *; }
-keep class com.googlecode.leptonica.android.** { *; }
-keepclasseswithmembernames class * {
    native <methods>;
}
-keepclassmembers class com.googlecode.tesseract.android.TessBaseAPI$ProgressNotifier {
    public void onProgressValues(com.googlecode.tesseract.android.TessBaseAPI$ProgressValues);
}
-keepclassmembers class com.googlecode.tesseract.android.TessBaseAPI {
    protected void onProgressValues(int, int, int, int, int, int, int, int, int);
}
