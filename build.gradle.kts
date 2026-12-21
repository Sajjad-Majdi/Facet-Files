import com.android.build.api.dsl.LibraryExtension

plugins {
    id("com.android.application") version "9.4.1" apply false
    id("com.android.library") version "9.4.1" apply false
    id("org.jetbrains.kotlin.plugin.compose") version "2.4.20" apply false
}

// All build output goes to D: (E: is nearly full). Each checkout (worktree) gets its own folder.
val out = (findProperty("ganjeh.out") as String?) ?: "D:/ganjeh-build/${rootDir.name.replace(Regex("[^A-Za-z0-9]+"), "-")}"
allprojects { layout.buildDirectory.set(file("$out/${if (path == ":") "root" else name}")) }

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
