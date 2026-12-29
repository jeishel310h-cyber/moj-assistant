plugins {
    id("com.android.application") version "8.7.3"
    id("org.jetbrains.kotlin.android") version "2.2.21"
}

android {
    namespace = "com.moj.assistant"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.moj.assistant"
        minSdk = 29
        targetSdk = 34
        versionCode = 11
        versionName = "0.11"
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
    packaging {
        jniLibs {
            useLegacyPackaging = true
            excludes += listOf("**/libsherpa-onnx-c-api.so", "**/libsherpa-onnx-cxx-api.so")
        }
    }
}

kotlin {
    compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) }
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

// the Persian male voice and its engine are downloaded while the app is being built
val voiceDir = layout.buildDirectory.dir("voice").get().asFile.apply { mkdirs() }
val releases = "https://github.com/k2-fsa/sherpa-onnx/releases/download"
fun tool(vararg command: String) {
    check(ProcessBuilder(*command).directory(voiceDir).inheritIO().start().waitFor() == 0) { command.joinToString(" ") }
}
val engineFile = File(voiceDir, "sherpa.aar")
if (!engineFile.exists()) {
    tool("curl", "-fsSL", "--retry", "3", "-o", "sherpa.tmp", "$releases/v1.12.15/sherpa-onnx-1.12.15.aar")
    File(voiceDir, "sherpa.tmp").renameTo(engineFile)
}
// "on" in app/slim makes a small update that reuses the voice files already on the phone
if (file("slim").let { it.exists() && it.readText().trim() == "on" }) {
    android.sourceSets.getByName("main").assets.setSrcDirs(emptyList<String>())
} else {
    val voiceName = "vits-piper-fa_IR-amir-medium-int8"
    val voiceAssets = File(voiceDir, "assets/voice")
    if (!File(voiceAssets, "model.onnx").exists()) {
        tool("curl", "-fsSL", "--retry", "3", "-o", "voice.tar.bz2", "$releases/tts-models/$voiceName.tar.bz2")
        tool("tar", "-xjf", "voice.tar.bz2")
        val source = File(voiceDir, voiceName)
        File(source, "tokens.txt").copyTo(File(voiceAssets, "tokens.txt"), true)
        // only the parts of espeak that Persian and English need
        for (name in listOf("phontab", "phondata", "phonindex", "intonations", "fa_dict", "en_dict", "lang", "voices")) {
            val part = File(source, "espeak-ng-data/$name")
            if (part.exists()) part.copyRecursively(File(voiceAssets, "espeak-ng-data/$name"), true)
        }
        File(source, "fa_IR-amir-medium.onnx").copyTo(File(voiceAssets, "model.onnx"), true)
    }
    android.sourceSets.getByName("main").assets.srcDir(File(voiceDir, "assets"))
}

dependencies {
    implementation(files(engineFile))
    implementation("net.java.dev.jna:jna:5.13.0@aar")
    implementation("com.alphacephei:vosk-android:0.3.47@aar")
    implementation("com.google.ai.edge.litertlm:litertlm-android:0.16.1")
}
