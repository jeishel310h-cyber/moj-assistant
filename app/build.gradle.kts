import java.util.Base64

plugins {
    id("com.android.application") version "8.7.3"
    id("org.jetbrains.kotlin.android") version "2.0.21"
}

android {
    namespace = "com.moj.assistant"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.moj.assistant"
        minSdk = 29
        targetSdk = 34
        versionCode = 4
        versionName = "0.4"
        ndk { abiFilters += listOf("arm64-v8a", "armeabi-v7a") }
    }

    signingConfigs {
        getByName("debug") {
            storeFile = file(System.getProperty("user.home") + "/.android/debug.keystore")
            storePassword = "android"
            keyAlias = "androiddebugkey"
            keyPassword = "android"
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
}

// the icon picture is kept as text in the repository and turned back into an image here
val iconDir = layout.buildDirectory.dir("generated/icon").get().asFile
File(iconDir, "drawable-xxxhdpi/ic_orb.webp").apply {
    parentFile.mkdirs()
    writeBytes(Base64.getDecoder().decode(file("icon.b64").readText().trim()))
}
android.sourceSets.getByName("main").res.srcDir(iconDir)

dependencies {
    implementation("net.java.dev.jna:jna:5.13.0@aar")
    implementation("com.alphacephei:vosk-android:0.3.47@aar")
}
