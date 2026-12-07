-dontobfuscate

# Zeb IPTV: R8 was removing / renaming app classes that are reached only through
# JNI, the manifest, XML or reflection -> the app crashed on open / on play.
# Keep ALL app code (the big libraries are still shrunk, so the APK stays small).
-keep class is.xyz.mpv.** { *; }
-keepclassmembers class is.xyz.mpv.** { *; }
-keep interface is.xyz.mpv.** { *; }

# for JNI interfacing (called from libplayer.so)
-keep class is.xyz.mpv.MPVLib { *; }
-keep class is.xyz.mpv.MPVLib$* { *; }

# Chromecast: the options provider is only named in the manifest and is created by reflection
-keep class * implements com.google.android.gms.cast.framework.OptionsProvider { *; }
-keep class is.xyz.mpv.live.CastOptionsProvider { *; }

# Kotlin
-keep class kotlin.Metadata { *; }
-keepattributes *Annotation*,Signature,InnerClasses,EnclosingMethod,SourceFile,LineNumberTable

-dontwarn org.json.**
-dontwarn com.google.android.gms.**
