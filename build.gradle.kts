import com.android.build.api.dsl.LibraryExtension

plugins {
    id("com.android.application") version "9.4.1" apply false
    id("com.android.library") version "9.4.1" apply false
    id("org.jetbrains.kotlin.plugin.compose") version "2.4.20" apply false
}

// Build output goes to the usual build folders. -Pganjeh.out=<folder> (or a folder D:/ganjeh-build) takes it out of the source tree, one folder per checkout.
val out = (findProperty("ganjeh.out") as String?) ?: "D:/ganjeh-build/${rootDir.name.replace(Regex("[^A-Za-z0-9]+"), "-")}".takeIf { File("D:/ganjeh-build").isDirectory }
if (out != null) allprojects { layout.buildDirectory.set(file("$out/${if (path == ":") "root" else name}")) }

// Every library module is configured here, once.
subprojects {
    if (name == "app") return@subprojects
    apply(plugin = "com.android.library")
    if (name != "core") apply(plugin = "org.jetbrains.kotlin.plugin.compose")
    extensions.configure<LibraryExtension> {
        namespace = "com.sm.ganjeh.${this@subprojects.name}"
        compileSdk = 37
        defaultConfig { minSdk = 30 }
        compileOptions { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
        buildFeatures { compose = this@subprojects.name != "core" }
        testOptions { unitTests.isReturnDefaultValues = true }
        lint { abortOnError = false; checkReleaseBuilds = false }
    }
}
