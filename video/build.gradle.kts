dependencies {
    "implementation"(project(":design"))
    // m3u8 links: the player finds it by itself
    "implementation"("androidx.media3:media3-exoplayer-hls:1.9.5")
    "testImplementation"("junit:junit:4.13.2")
    // the real one: that of Android only throws in unit tests
    "testImplementation"("org.json:json:20240303")
}
