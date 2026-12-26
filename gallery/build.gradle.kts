// the engine of the album "People" is a few files of C
configure<com.android.build.api.dsl.LibraryExtension> {
    ndkVersion = "29.0.14206865"
    defaultConfig { ndk { abiFilters += listOf("arm64-v8a", "x86_64") } }
    externalNativeBuild { ndkBuild { path = file("src/main/jni/Android.mk") } }
}

dependencies {
    "implementation"(project(":design"))
    // the one of the system drops the name of the lens
    "implementation"("androidx.exifinterface:exifinterface:1.4.2")
    "testImplementation"("junit:junit:4.13.2")
}
