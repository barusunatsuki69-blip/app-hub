plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

// Every CI build gets a higher version, so a new APK always installs over the old one.
val buildNo = System.getenv("GITHUB_RUN_NUMBER")?.toIntOrNull() ?: 1

android {
    namespace = "com.franco.apphub"
    compileSdk = 34

    defaultConfig {
        applicationId = "com.franco.apphub"
        minSdk = 26
        targetSdk = 34
        versionCode = buildNo
        versionName = "1.$buildNo"
    }
    // Fixed signing key so every build can update the previous one
    // (otherwise Android makes you uninstall first and your sections are lost).
    signingConfigs {
        getByName("debug") {
            storeFile = file("debug.keystore")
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
