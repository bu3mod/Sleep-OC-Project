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
            // Signed with the debug key (same certificate as the
            // research app) so the APK installs directly; this is a
            // personal sideload app, not a store release.
            signingConfig = signingConfigs.getByName("sleepOc")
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

// Fail the build if the signing certificate is not the project one.
// CI once shipped APKs signed with a fresh auto-generated debug key
// (different every run), which cannot overwrite-install.
tasks.register("verifySigningCertificate") {
    doLast {
        val ks = System.getenv("SLEEPOC_KEYSTORE")?.let { file(it) }
            ?: file(System.getProperty("user.home") + "/.android/debug.keystore")
        if (!ks.exists()) {
            println("verifySigningCertificate: no keystore at $ks, skipping")
            return@doLast
        }
        val proc = ProcessBuilder(
            "keytool", "-list", "-v", "-keystore", ks.absolutePath,
            "-storepass", "android", "-alias", "androiddebugkey"
        ).redirectErrorStream(true).start()
        val out = proc.inputStream.bufferedReader().readText()
        proc.waitFor()
        val digest = Regex("SHA256:\\s*([0-9A-F:]+)").find(out)
            ?.groupValues?.get(1)?.replace(":", "")?.lowercase()
            ?: throw GradleException("verifySigningCertificate: keytool failed: $out")
        println("verifySigningCertificate: $digest")
        val expected = "b96db8835c27cbb159ef28bbd9ba77e4d9e76d8ee60bba9422b2d2162afb1bf4"
        if (System.getenv("CI") == "true" && digest != expected) {
            throw GradleException("Signing certificate $digest != expected $expected; KEYSTORE_B64 secret does not match the project keystore")
        }
    }
}
tasks.matching { it.name == "assembleRelease" }.configureEach { dependsOn("verifySigningCertificate") }
