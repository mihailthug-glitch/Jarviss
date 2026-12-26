# Native model/runtime bindings and JNI entry points.
-keep class com.k2fsa.sherpa.onnx.** { *; }
-keep class org.webrtc.** { *; }
-keep class com.kumar.jarvis.wakeword.** { *; }
-keepclassmembers class * {
    native <methods>;
}

# Preserve metadata used by Android services, Kotlin reflection and callbacks.
-keepattributes Signature,InnerClasses,EnclosingMethod,RuntimeVisibleAnnotations,RuntimeInvisibleAnnotations,AnnotationDefault

# These libraries ship optional platform implementations not used on every device.
-dontwarn org.webrtc.**
