# kotlinx.serialization ships its own consumer rules; nothing extra needed for it.

# ML Kit barcode scanning (bundled model). With R8's full mode its obfuscated
# internals (com.google.mlkit.** and the gms "mlkit_*" zz-classes) are wired up
# through Firebase-style component registrars; shrinking them left an internal
# reference null and BarcodeScanning.getClient() crashed (2.0.0/2.0.1: every camera
# scan). Keep them whole. Costs ~1 MB of APK.
-keep class com.google.mlkit.** { *; }
-keep class com.google.android.gms.internal.mlkit_vision_barcode.** { *; }
-keep class com.google.android.gms.internal.mlkit_vision_barcode_bundled.** { *; }
-keep class com.google.android.gms.internal.mlkit_vision_common.** { *; }
-keep class com.google.android.gms.internal.mlkit_common.** { *; }
-keep class com.google.firebase.components.** { *; }
