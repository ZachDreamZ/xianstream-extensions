plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "app.xianstream.extension.all.donghuakai"
    compileSdk = 35

    defaultConfig {
        applicationId = "app.xianstream.extension.all.donghuakai"
        minSdk = 26
        targetSdk = 35
        versionCode = 15
        versionName = "2.0.15"
    }

    signingConfigs {
        create("release") {
            val ksPath = System.getenv("XIANSTREAM_KEYSTORE_PATH")
            val requireSigning = System.getenv("XIANSTREAM_REQUIRE_SIGNING") == "true"
            if (!ksPath.isNullOrBlank()) {
                val storePass = System.getenv("XIANSTREAM_KEYSTORE_PASSWORD")
                val alias = System.getenv("XIANSTREAM_KEY_ALIAS")
                val keyPass = System.getenv("XIANSTREAM_KEY_PASSWORD")
                if (storePass.isNullOrBlank() || alias.isNullOrBlank() || keyPass.isNullOrBlank()) {
                    throw GradleException("Release signing requires XIANSTREAM_KEYSTORE_PASSWORD, XIANSTREAM_KEY_ALIAS, and XIANSTREAM_KEY_PASSWORD")
                }
                storeFile = file(ksPath)
                storePassword = storePass
                keyAlias = alias
                keyPassword = keyPass
            } else if (requireSigning) {
                throw GradleException("Release signing requires XIANSTREAM_KEYSTORE_PATH")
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
            signingConfig = if (!System.getenv("XIANSTREAM_KEYSTORE_PATH").isNullOrBlank()) {
                signingConfigs.getByName("release")
            } else {
                null
            }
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
    implementation(project(":lib:extension-common"))
    testImplementation(project(":lib:source-api-stub"))
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20240303")
    // gradle.properties disables the default Kotlin stdlib so release APKs do not bundle it.
    testImplementation("org.jetbrains.kotlin:kotlin-stdlib:2.0.21")
}
