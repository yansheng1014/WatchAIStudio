-keepattributes *Annotation*,Signature,InnerClasses,EnclosingMethod

# kotlinx.serialization
-keepattributes RuntimeVisibleAnnotations,AnnotationDefault
-keepclassmembers class kotlinx.serialization.json.** { *** Companion; }
-keepclasseswithmembers class kotlinx.serialization.json.** { kotlinx.serialization.KSerializer serializer(...); }
-keep,includedescriptorclasses class com.yansheng.watchaistudio.**$$serializer { *; }
-keepclassmembers class com.yansheng.watchaistudio.** { *** Companion; }
-keepclasseswithmembers class com.yansheng.watchaistudio.** { kotlinx.serialization.KSerializer serializer(...); }
-keep class com.yansheng.watchaistudio.data.** { *; }
-keep class com.yansheng.watchaistudio.service.AccountImportServer$* { *; }

# NanoHTTPD
-dontwarn fi.iki.elonen.**
-keep class fi.iki.elonen.** { *; }

# ZXing
-dontwarn com.google.zxing.**

# Wear OS Tiles, Ongoing & Services
-keep class com.yansheng.watchaistudio.tile.** { *; }
-keep class com.yansheng.watchaistudio.service.** { *; }
