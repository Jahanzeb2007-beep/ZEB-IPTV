-dontobfuscate

# for JNI interfacing
-keep class is.xyz.mpv.MPVLib {
	*;
}

# Zeb IPTV: org.json / reflection-free updater needs no extra rules
-dontwarn org.json.**
