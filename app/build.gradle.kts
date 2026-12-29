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
        versionCode = 5
        versionName = "0.5"
        ndk { abiFilters += "arm64-v8a" }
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

// app/icon/ may hold the owner's own icon picture; without one the drawn icon is used
val iconOut = layout.buildDirectory.dir("generated/icon").get().asFile
iconOut.deleteRecursively()
val picture = file("icon").listFiles()?.firstOrNull { it.extension.lowercase() in listOf("png", "jpg", "jpeg", "webp") }
if (picture != null) {
    picture.copyTo(File(iconOut, "drawable-nodpi/ic_user.${picture.extension.lowercase()}"))
} else {
    File(iconOut, "drawable/ic_user.xml").apply {
        parentFile.mkdirs()
        writeText("<inset xmlns:android=\"http://schemas.android.com/apk/res/android\" android:drawable=\"@drawable/ic_fg\" />")
    }
}
android.sourceSets.getByName("main").res.srcDir(iconOut)

dependencies {
    implementation("net.java.dev.jna:jna:5.13.0@aar")
    implementation("com.alphacephei:vosk-android:0.3.47@aar")
}
