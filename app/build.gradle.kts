import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
}

android {
    namespace = "com.sm.ganjeh"
    compileSdk = 37
    defaultConfig {
        applicationId = "com.sm.ganjeh"
        minSdk = 30
        targetSdk = 36
        versionCode = (project.findProperty("code") as String?)?.toInt() ?: 19
        versionName = (project.findProperty("ver") as String?) ?: "1.2" // -Pver and -Pcode: a newer test copy for the updater
        androidResources.localeFilters += listOf("fa", "en")
        ndk { abiFilters += "arm64-v8a" } // every phone with Android 11+ that matters is 64-bit
    }
    // site: the copy of Sajjad Store, with its own updater (src/site). store: for app stores, which forbid one.
    flavorDimensions += "from"
    productFlavors {
        create("site") { dimension = "from" }
        create("store") { dimension = "from" }
    }
    // The release key lives in android/ (never in git) and is never made again.
    val keyProps = Properties().apply {
        rootProject.file("android/key.properties").takeIf { it.exists() }?.inputStream()?.use { load(it) }
    }
    val hasKey = keyProps.getProperty("storeFile") != null
    signingConfigs {
        if (hasKey) create("release") {
            storeFile = rootProject.file("android/" + keyProps.getProperty("storeFile"))
            storePassword = keyProps.getProperty("storePassword")
            keyAlias = keyProps.getProperty("keyAlias")
            keyPassword = keyProps.getProperty("keyPassword")
        }
    }
    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = signingConfigs.getByName(if (hasKey) "release" else "debug")
            vcsInfo { include = false }
        }
        debug {
            // -Pganjeh.id=files installs next to the other builders' copies on the one emulator
            applicationIdSuffix = "." + ((project.findProperty("ganjeh.id") as String?) ?: "dev")
            if (hasKey) signingConfig = signingConfigs.getByName("release")
            ndk { abiFilters += "x86_64" }
        }
        // release code for the emulator (speed measurements)
        create("bench") {
            initWith(getByName("release"))
            matchingFallbacks += "release"
            applicationIdSuffix = ".bench"
            ndk { abiFilters += "x86_64" }
        }
    }
    compileOptions { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
    buildFeatures { compose = true; buildConfig = true }
    packaging {
        dex.useLegacyPackaging = true // compressed: less than half of the size, no difference after the install
        resources.excludes += listOf("META-INF/**", "kotlin/**", "**.kotlin_builtins", "DebugProbesKt.bin")
    }
    androidResources.noCompress += "facet" // the model of the photo search is mapped where it lies
    lint { checkReleaseBuilds = false; abortOnError = false }
    dependenciesInfo { includeInApk = false; includeInBundle = false }
}

dependencies {
    implementation(project(":files"))
    implementation(project(":gallery"))
    implementation(project(":music"))
    implementation(project(":video"))
    implementation(project(":design"))
    implementation("androidx.profileinstaller:profileinstaller:1.4.1")
}
