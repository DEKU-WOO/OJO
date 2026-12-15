# Keep kotlinx.serialization generated serializers
-keepattributes *Annotation*, InnerClasses
-dontnote kotlinx.serialization.AnnotationsKt
-keepclassmembers class kotlinx.serialization.json.** {
    *** Companion;
}
-keepclasseswithmembers class kotlinx.serialization.json.** {
    kotlinx.serialization.KSerializer serializer(...);
}
-keep,includedescriptorclasses class com.ojo.app.**$$serializer { *; }
-keepclassmembers class com.ojo.app.** {
    *** Companion;
}
-keepclasseswithmembers class com.ojo.app.** {
    kotlinx.serialization.KSerializer serializer(...);
}
