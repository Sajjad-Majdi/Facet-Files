dependencies {
    "implementation"(project(":design"))
    "testImplementation"("junit:junit:4.13.2")
    // the real one: that of Android only throws in unit tests
    "testImplementation"("org.json:json:20240303")
}
