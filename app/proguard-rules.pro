# Add project specific ProGuard rules here.
# You can control the set of applied configuration files using the
# proguardFiles setting in build.gradle.kts.
#
# For more details, see
#   http://developer.android.com/guide/developing/tools/proguard.html

# If your project uses WebView with JS, uncomment the following
# and specify the fully qualified class name to the JavaScript interface
# class:
#-keepclassmembers class fqcn.of.javascript.interface.for.webview {
#   public *;
#}

# Uncomment this to preserve the line number information for
# debugging stack traces.
#-keepattributes SourceFile,LineNumberTable

# If you keep the line number information, uncomment this to
# hide the original source file name.
#-renamesourcefileattribute SourceFile

# LiteRT-LM (on-device Gemma engine). Its native JNI bridge looks up and
# throws Kotlin classes (e.g. LiteRtLmJniException) and invokes JNI
# callback classes (Conversation/Session *JniCallbackImpl) by name.
# The AAR ships no consumer rules, so without this R8 strips/renames
# LiteRtLmJniException and the native side fails with
# "ClassNotFoundException: com.google.ai.edge.litertlm.LiteRtLmJniException"
# instead of the real underlying error.
-keep class com.google.ai.edge.litertlm.** { *; }
-dontwarn com.google.ai.edge.litertlm.**

