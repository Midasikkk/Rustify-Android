import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
    id("org.jetbrains.kotlin.plugin.serialization")
}

// the key is only on the computer of the author; without it everything is signed with the usual trial key
val keys = Properties().apply { rootProject.file("signing/keys.properties").takeIf { it.exists() }?.reader()?.use { load(it) } }

android {
    namespace = "rustify.phone"
    compileSdk { version = release(37) { minorApiLevel = 2 } }
    buildToolsVersion = "36.1.0"
    defaultConfig {
        applicationId = "rustify.phone"
        minSdk = 26
        targetSdk = 36
        versionCode = 15
        versionName = "0.1.4"
        // Spotify's sign-in library asks for these, although the browser is used here
        manifestPlaceholders += mapOf("redirectSchemeName" to "rustify", "redirectHostName" to "login")
    }
    signingConfigs {
        create("own") {
            if (keys.isEmpty) return@create
            storeFile = rootProject.file("signing/rustify.jks")
            storePassword = keys.getProperty("password")
            keyAlias = "rustify"
            keyPassword = keys.getProperty("password")
        }
    }
    buildTypes {
        debug {
            signingConfig = signingConfigs[if (keys.isEmpty) "debug" else "own"]; if (!project.hasProperty("real")) applicationIdSuffix = ".demo" // -Preal: with the measuring of Bench.kt over the real Spotify
            // -Ptight: the trial copy shrunk like the real one, to see that nothing needed was thrown away
            if (project.hasProperty("tight")) { isDebuggable = false; isMinifyEnabled = true; isShrinkResources = true; proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "rules.pro") }
        }
        release {
            signingConfig = signingConfigs[if (keys.isEmpty) "debug" else "own"]
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "rules.pro")
        }
    }
    buildFeatures { compose = true; buildConfig = true }
    compileOptions { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
    testOptions { unitTests.isReturnDefaultValues = true }
    packaging { resources.excludes += setOf("META-INF/**", "kotlin/**", "**/*.kotlin_builtins", "DebugProbesKt.bin") }
    lint { checkReleaseBuilds = false }
}

dependencies {
    implementation(files("libs/spotify-app-remote-release-0.8.0.aar"))
    implementation("com.google.code.gson:gson:2.15.0") // the kit of Spotify reads its messages with it
    implementation(platform("androidx.compose:compose-bom:2026.12.00"))
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.activity:activity-compose:1.13.1")
    implementation("com.squareup.okhttp3:okhttp:5.5.1")
    implementation("io.coil-kt.coil3:coil-compose:3.7.0")
    implementation("io.coil-kt.coil3:coil-network-okhttp:3.7.0")
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.13.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.11.0")
    testImplementation("junit:junit:4.13.2")
}
