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
        versionCode = 8
        versionName = "1.7.0"
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            // Signed with the debug key so the APK installs directly;
            // this is a personal sideload app, not a store release.
            signingConfig = signingConfigs.getByName("debug")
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
