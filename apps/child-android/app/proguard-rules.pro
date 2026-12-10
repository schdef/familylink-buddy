# Add project specific ProGuard rules here.
# By default, the active-compiler flags in proguard-android-optimize.txt are used.

# WebRTC uses JNI reflection; keep all org.webrtc classes, methods, and fields in release builds
-keep class org.webrtc.** { *; }
-dontwarn org.webrtc.**
