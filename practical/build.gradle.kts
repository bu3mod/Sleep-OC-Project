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
        versionCode = 273
        versionName = "27.3"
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
    testOptions { unitTests { isIncludeAndroidResources = true } }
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
    // Launch regression test (v27.2 crash-on-open): Robolectric
    // reproduces the PhoneWindow mDecor NPE on the host.
    testImplementation("org.robolectric:robolectric:4.14.1")
}
