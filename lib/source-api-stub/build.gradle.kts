plugins {
    id("com.android.library")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "app.xianstream.sourceapi.stub"
    compileSdk = 35

    defaultConfig {
        minSdk = 26
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }
}

dependencies {
    api("org.jetbrains.kotlin:kotlin-stdlib:2.0.21")
    api("com.squareup.okhttp3:okhttp:4.12.0")
    api("androidx.preference:preference-ktx:1.2.1")
    api("org.jetbrains.kotlinx:kotlinx-coroutines-core:1.9.0")
}
