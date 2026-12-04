# SocialDL ProGuard Rules

# Keep Chaquopy
-keep class com.chaquo.python.** { *; }

# Keep kotlinx.serialization
-keepattributes *Annotation*, InnerClasses
-dontnote kotlinx.serialization.AnnotationsKt
-keepclassmembers class kotlinx.serialization.json.** { *** Companion; }
-keepclasseswithmembers class kotlinx.serialization.json.** { kotlinx.serialization.KSerializer serializer(...); }

# Keep Hilt
-keep class dagger.hilt.** { *; }

# Keep data classes used for serialization
-keep class com.socialdl.src.core.model.** { *; }

# Keep WebView JavascriptInterface bridges
-keepclassmembers class * {
    @android.webkit.JavascriptInterface <methods>;
}

# Keep Threads extractor bridge and serializable DTOs
-keep class com.socialdl.src.extraction.threads.** { *; }

# Keep in-app updater serializable DTOs and Hilt background worker
-keep class com.socialdl.src.core.python.updater.** { *; }
-keep class com.socialdl.src.update.** { *; }
