# 宇宙漫画 Android ProGuard/R8 规则
# WebView JavaScript 桥接（window.javaObj）依赖反射，禁止裁剪/重命名
-keepattributes JavascriptInterface
-keepattributes *Annotation*
-keepclassmembers class com.julao.smanga.SmangaBridge {
    @android.webkit.JavascriptInterface <methods>;
}
-keep class com.julao.smanga.SmangaBridge { *; }
-keep class com.julao.smanga.SmangaBridge$Host { *; }

# WebView 回调
-keepclassmembers class * extends android.webkit.WebViewClient {
    public protected *;
}
-keepclassmembers class * extends android.webkit.WebChromeClient {
    public protected *;
}

# 保留行号，便于定位线上崩溃
-keepattributes SourceFile,LineNumberTable
-renamesourcefileattribute SourceFile
