plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "app.xianstream.extension.all.peertubeanimation"
    compileSdk = 35

    defaultConfig {
        applicationId = "app.xianstream.extension.all.peertubeanimation"
        minSdk = 26
        targetSdk = 35
        versionCode = 11
        versionName = "2.0.11"
    }

    signingConfigs {
        create("release") {
            val ksPath = System.getenv("XIANSTREAM_KEYSTORE_PATH")
            if (!ksPath.isNullOrBlank()) {
                storeFile = file(ksPath)
                storePassword = System.getenv("XIANSTREAM_KEYSTORE_PASSWORD") ?: ""
                keyAlias = System.getenv("XIANSTREAM_KEY_ALIAS") ?: "xianstream"
                keyPassword = System.getenv("XIANSTREAM_KEY_PASSWORD") ?: storePassword
            }
            enableV1Signing = true
            enableV2Signing = true
            enableV3Signing = true
        }
    }

    buildTypes {
        release {
            isDebuggable = false
            isMinifyEnabled = false
            isShrinkResources = false
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                rootProject.file("proguard-rules.pro"),
            )
            signingConfig = signingConfigs.getByName("release")
        }
    }

    packaging {
        resources {
            excludes += setOf(
                "META-INF/*.kotlin_module",
                "META-INF/LICENSE*",
                "META-INF/NOTICE*",
                "DebugProbesKt.bin",
            )
        }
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
    compileOnly(project(":lib:source-api-stub"))
}
