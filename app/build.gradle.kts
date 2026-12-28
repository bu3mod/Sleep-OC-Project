plugins {
    id("com.android.application")
}

android {
    namespace = "dev.nemurilink.app"
    compileSdk = 34

    defaultConfig {
        applicationId = "dev.nemurilink.app"
        minSdk = 26
        targetSdk = 34
        versionCode = 9
        versionName = "1.8.0"
    }

    signingConfigs {
        create("sleepOc") {
            // Explicit keystore (not AGP's implicit debug config): CI
            // restores KEYSTORE_B64 to ~/.android/debug.keystore, and the
            // release APK must carry that exact certificate so it
            // overwrite-installs over local builds.
            val ks = System.getenv("SLEEPOC_KEYSTORE")?.let { file(it) }
                ?: file(System.getProperty("user.home") + "/.android/debug.keystore")
            if (ks.exists()) {
                storeFile = ks
                storePassword = "android"
                keyAlias = "androiddebugkey"
                keyPassword = "android"
            }
        }
    }
    buildTypes {
        release {
            isMinifyEnabled = false
            // Signed with the debug key so the APK installs directly;
            // this is a personal sideload app, not a store release.
            signingConfig = signingConfigs.getByName("sleepOc")
        }
        debug {
            isMinifyEnabled = false
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlin {
        compilerOptions {
            jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
        }
    }
}

dependencies {
    // QR encode/decode + corner detection for the paper sheet (OMR).
    implementation("com.google.zxing:core:3.5.3")
    testImplementation("junit:junit:4.13.2")
}
