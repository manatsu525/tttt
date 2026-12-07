plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "io.manatsu.mockmap"
    compileSdk = 34

    defaultConfig {
        applicationId = "io.manatsu.mockmap"
        minSdk = 24
        targetSdk = 34
        versionCode = 2
        versionName = "1.1.0"
    }

    buildFeatures {
        viewBinding = true
    }

    signingConfigs {
        val keyStorePath = System.getenv("MOCKMAP_KEYSTORE")
        if (keyStorePath != null) {
            create("release") {
                storeFile = file(keyStorePath)
                storePassword = System.getenv("MOCKMAP_STORE_PASSWORD")
                keyAlias = System.getenv("MOCKMAP_KEY_ALIAS")
                keyPassword = System.getenv("MOCKMAP_KEY_PASSWORD")
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            // CI 用仓库 secret 里的固定签名；本地没配密钥时退回 debug 签名，保证产物可安装
            signingConfig = if (System.getenv("MOCKMAP_KEYSTORE") != null) {
                signingConfigs.getByName("release")
            } else {
                signingConfigs.getByName("debug")
            }
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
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
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.appcompat:appcompat:1.7.0")
    implementation("com.google.android.material:material:1.12.0")
    implementation("org.osmdroid:osmdroid-android:6.1.20")
}
