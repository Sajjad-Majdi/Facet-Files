# media3 and compose bring their own rules
# the native side of LiteRT finds its classes by name
-keep class org.tensorflow.lite.** { *; }
-dontwarn org.tensorflow.lite.**
