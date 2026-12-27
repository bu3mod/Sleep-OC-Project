plugins {
    id("com.android.application")
}

android {
    namespace = "dev.nemurilink.practical"
    compileSdk = 34

    defaultConfig {
        applicationId = "dev.nemurilink.practical"
        minSdk = 26
        targetSdk = 34
        versionCode = 272
        versionName = "27.2"
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            // Signed with the debug key (same certificate as the
            // research app) so the APK installs directly; this is a
            // personal sideload app, not a store release.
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
    // No runtime dependencies: framework Views + NFC only.
    testImplementation("junit:junit:4.13.2")
}
