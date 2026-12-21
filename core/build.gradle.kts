dependencies {
    "api"("androidx.core:core-ktx:1.19.1")
    "api"("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.11.0")
    "api"("androidx.media3:media3-exoplayer:1.9.5")
    "api"("androidx.media3:media3-session:1.9.5")
    if (providers.gradleProperty("ganjeh.ffmpeg").getOrElse("true") == "true") "implementation"("org.jellyfin.media3:media3-ffmpeg-decoder:1.9.0+1")
    "testImplementation"("junit:junit:4.13.2")
    "testImplementation"("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.8.1")
}
