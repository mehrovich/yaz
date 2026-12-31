-keep class com.k2fsa.sherpa.onnx.** { *; }
-dontwarn com.k2fsa.sherpa.onnx.**
-keep class com.vox.stt.data.** { *; }
-keep class com.vox.stt.engine.TinyAsrEngine {
    native <methods>;
}
