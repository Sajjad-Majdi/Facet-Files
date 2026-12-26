// the engine of the album "People" is a few files of C
configure<com.android.build.api.dsl.LibraryExtension> {
    ndkVersion = (findProperty("ganjeh.ndk") as String?) ?: "29.0.14206865" // another one that is on the disk: -Pganjeh.ndk=...
    defaultConfig { ndk { abiFilters += listOf("arm64-v8a", "x86_64") } }
    externalNativeBuild { ndkBuild { path = file("src/main/jni/Android.mk") } }
}

dependencies {
    "implementation"(project(":design"))
    // the one of the system drops the name of the lens
    "implementation"("androidx.exifinterface:exifinterface:1.4.2")
    // writes an edited video with the codecs of the phone
    "implementation"("androidx.media3:media3-transformer:1.9.5")
    "implementation"("androidx.media3:media3-effect:1.9.5")
    "testImplementation"("junit:junit:4.13.2")
}
