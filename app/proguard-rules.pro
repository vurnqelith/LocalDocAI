# Keep JNI bridge methods and callback classes
-keep class com.localdoc.ai.data.llm.LlamaEngine { *; }
-keep class com.localdoc.ai.data.llm.LlamaEngine$TokenCallback { *; }
-keep class com.localdoc.ai.data.llm.NativeModelInfo { *; }

# Keep Room entities & serialized models
-keep class com.localdoc.ai.data.local.db.** { *; }
-keepattributes *Annotation*, Signature, InnerClasses, EnclosingMethod
-keepclassmembers class * {
    @kotlinx.serialization.Serializable *;
}

# ONNX Runtime Mobile
-keep class ai.onnxruntime.** { *; }

# PDFBox-Android (uses reflection for fonts/resources)
-keep class com.tom_roush.pdfbox.** { *; }
-keep class com.tom_roush.fontbox.** { *; }
-keep class org.bouncycastle.** { *; }
-dontwarn java.awt.**
-dontwarn javax.swing.**
-dontwarn org.bouncycastle.**

# ML Kit Text Recognition (bundled offline)
-keep class com.google.mlkit.** { *; }

# Jsoup
-keep class org.jsoup.** { *; }

# Hilt / WorkManager
-keep class * extends androidx.work.ListenableWorker {
    public <init>(android.content.Context, androidx.work.WorkerParameters);
}
