# ONNX Runtime calls back into these from native code.
-keep class ai.onnxruntime.** { *; }
-dontwarn ai.onnxruntime.**
