// AGP 9.1.1 + Gradle 9.3.1 + Kotlin 2.4.20: same stack already verified
// together on yuta for WatchLink. No Compose / AndroidX dependencies:
// this app uses only the Android framework (NFC + Views).
plugins {
    id("com.android.application") version "9.1.1" apply false
}
