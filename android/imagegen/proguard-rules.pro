# Keep Retrofit service signatures readable for reflection-based adapters.
-keepattributes Signature
-keepattributes RuntimeVisibleAnnotations,RuntimeVisibleParameterAnnotations

# Gson maps these models by JSON field names at runtime.
-keep class com.gujiu.imagegen.data.comfy.** { *; }
-keep class com.gujiu.imagegen.data.update.** { *; }
-keep class com.gujiu.imagegen.data.workflow.** { *; }
