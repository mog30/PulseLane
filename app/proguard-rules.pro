# Add project specific ProGuard rules here.
# Keep kotlinx.serialization serializers for Sonolus/USC/SUS DTOs
-keepattributes *Annotation*, InnerClasses
-dontnote kotlinx.serialization.AnnotationsKt
-keepclassmembers class kotlinx.serialization.json.** {
    *** Companion;
}
-keepclasseswithmembers class kotlinx.serialization.json.** {
    kotlinx.serialization.KSerializer serializer(...);
}
-keep,includedescriptorclasses class com.mog30.pulselane.core.model.**$$serializer { *; }
-keepclassmembers class com.mog30.pulselane.core.model.** {
    *** Companion;
}
-keepclasseswithmembers class com.mog30.pulselane.core.model.** {
    kotlinx.serialization.KSerializer serializer(...);
}
