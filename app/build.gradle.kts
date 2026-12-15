// App-level build file
import java.io.File
import java.security.KeyStore
plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
    id("com.google.gms.google-services")
}

android {
    namespace = "com.nursestore.inventory"
    compileSdk = 34

    defaultConfig {
        applicationId = "com.nursestore.inventory"
        minSdk = 26
        targetSdk = 34
        versionCode = 1
        versionName = "1.0.0"
    }

    // Release signing: supports CI/Play bundler env vars, Gradle properties, or root release.keystore.
    fun readConfigValue(vararg keys: String): String? =
        keys.firstNotNullOfOrNull { key ->
            System.getenv(key)?.takeIf { it.isNotBlank() }
                ?: (project.findProperty(key) as? String)?.takeIf { it.isNotBlank() }
        }

    val keystorePath: String? = readConfigValue(
        "KEYSTORE_PATH",
        "KEYSTORE_FILE",
        "RELEASE_KEYSTORE_PATH",
        "RELEASE_STORE_FILE",
        "STORE_FILE",
        "ANDROID_KEYSTORE_PATH",
        "ANDROID_KEYSTORE_FILE",
        "SIGNING_STORE_FILE",
        "UPLOAD_KEYSTORE_PATH",
    ) ?: listOf("release.keystore", "upload.keystore")
        .map { rootProject.file(it) }
        .firstOrNull { it.exists() }
        ?.absolutePath

    val releaseStoreFile = keystorePath?.let { path ->
        val raw = File(path)
        when {
            raw.isAbsolute -> raw
            rootProject.file(path).exists() -> rootProject.file(path)
            else -> file(path)
        }
    }

    val releaseStorePassword = readConfigValue(
        "KEYSTORE_PASSWORD",
        "STORE_PASSWORD",
        "RELEASE_STORE_PASSWORD",
        "RELEASE_KEYSTORE_PASSWORD",
        "KEYSTORE_STORE_PASSWORD",
        "KEYSTORE_PASS",
        "ANDROID_KEYSTORE_PASSWORD",
        "SIGNING_STORE_PASSWORD",
        "UPLOAD_KEYSTORE_PASSWORD",
    ) ?: "android"

    val releaseKeyAlias = readConfigValue(
        "KEY_ALIAS",
        "KEYSTORE_ALIAS",
        "KEYSTORE_KEY_ALIAS",
        "RELEASE_KEY_ALIAS",
        "ANDROID_KEY_ALIAS",
        "SIGNING_KEY_ALIAS",
        "UPLOAD_KEY_ALIAS",
        "ALIAS",
    ) ?: releaseStoreFile?.takeIf { it.isFile }?.let { ksFile ->
        runCatching {
            val ks = KeyStore.getInstance(ksFile, releaseStorePassword.toCharArray())
            ks.aliases().toList().firstOrNull { ks.isKeyEntry(it) }
        }.getOrNull()
    } ?: "release"

    val releaseKeyPassword = readConfigValue(
        "KEY_PASSWORD",
        "KEYSTORE_KEY_PASSWORD",
        "RELEASE_KEY_PASSWORD",
        "ANDROID_KEY_PASSWORD",
        "SIGNING_KEY_PASSWORD",
        "UPLOAD_KEY_PASSWORD",
        "KEY_PASS",
    ) ?: releaseStorePassword

    signingConfigs {
        create("debugConfig") {
            storeFile = file("${rootDir}/debug.keystore")
            storePassword = "android"
            keyAlias = "androiddebugkey"
            keyPassword = "android"
        }
        create("release") {
            if (releaseStoreFile != null) {
                storeFile = releaseStoreFile
                storePassword = releaseStorePassword
                keyAlias = releaseKeyAlias
                keyPassword = releaseKeyPassword
            }
        }
    }

    buildTypes {
        debug {
            signingConfig = signingConfigs.getByName("debugConfig")
        }
        release {
            // Turn on after testing on a device; Firestore model classes then need keep rules.
            isMinifyEnabled = false
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = if (releaseStoreFile != null) signingConfigs.getByName("release") else null
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    buildFeatures { compose = true }
    packaging {
        resources.excludes += "/META-INF/{AL2.0,LGPL2.1}"
        jniLibs {
            useLegacyPackaging = false
        }
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
    }
}

dependencies {
    // Compose
    implementation(platform("androidx.compose:compose-bom:2024.09.00"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-graphics")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-core")
    debugImplementation("androidx.compose.ui:ui-tooling")

    // AndroidX
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.activity:activity-compose:1.9.2")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.6")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.6")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.6")
    implementation("androidx.navigation:navigation-compose:2.8.0")
    implementation("androidx.work:work-runtime-ktx:2.9.1")

    // Firebase
    implementation(platform("com.google.firebase:firebase-bom:33.3.0"))
    implementation("com.google.firebase:firebase-firestore")
    implementation("com.google.firebase:firebase-auth")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-play-services:1.8.1")

    // Credential Manager + Google Sign-In
    implementation("androidx.credentials:credentials:1.3.0")
    implementation("androidx.credentials:credentials-play-services-auth:1.3.0")
    implementation("com.google.android.libraries.identity.googleid:googleid:1.1.1")

    // 16 KB aligned graphics-path for Compose
    implementation("androidx.graphics:graphics-path:1.0.1")

    // CameraX (1.4.2+ for 16 KB alignment) + unbundled Google Play Services ML Kit barcode & OCR
    val cameraX = "1.4.2"
    implementation("androidx.camera:camera-core:$cameraX")
    implementation("androidx.camera:camera-camera2:$cameraX")
    implementation("androidx.camera:camera-lifecycle:$cameraX")
    implementation("androidx.camera:camera-view:$cameraX")
    implementation("com.google.guava:guava:32.1.3-android")
    implementation("com.google.android.gms:play-services-mlkit-barcode-scanning:18.3.1")
    implementation("com.google.android.gms:play-services-mlkit-text-recognition:19.0.1")

    // Runtime permission helper
    implementation("com.google.accompanist:accompanist-permissions:0.36.0")

    // Unit testing
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.8.1")
}
