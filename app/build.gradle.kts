plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.example.medidorsom"
    compileSdk = 34

    defaultConfig {
        applicationId = "com.example.medidorsom"
        minSdk = 26
        targetSdk = 34
        versionCode = 6
        versionName = "3.2"
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions {
        jvmTarget = "17"
    }
}
