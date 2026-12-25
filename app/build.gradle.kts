plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}
android {
    namespace = "com.salman.tpauto"
    compileSdk = 34
    defaultConfig {
        applicationId = "com.salman.tpauto"
        minSdk = 26
        targetSdk = 34
        versionCode = (findProperty("buildNumber") as String?)?.toIntOrNull() ?: 1
        versionName = "1.0"
        ndk { abiFilters += listOf("arm64-v8a") }
    }
    signingConfigs {
        create("ci") {
            val ksPath = System.getenv("TP_KEYSTORE_PATH")
            if (ksPath != null) {
                storeFile = file(ksPath)
                storePassword = System.getenv("TP_KEYSTORE_PASSWORD")
                keyAlias = System.getenv("TP_KEY_ALIAS")
                keyPassword = System.getenv("TP_KEY_PASSWORD")
                storeType = "PKCS12"
            }
        }
    }
    buildTypes {
        release {
            isMinifyEnabled = false
            if (System.getenv("TP_KEYSTORE_PATH") != null) {
                signingConfig = signingConfigs.getByName("ci")
            }
        }
        debug {
            if (System.getenv("TP_KEYSTORE_PATH") != null) {
                signingConfig = signingConfigs.getByName("ci")
            }
        }
    }
    buildFeatures { buildConfig = true }
    compileOptions { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
    kotlinOptions { jvmTarget = "17" }
}
dependencies {
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.appcompat:appcompat:1.7.0")
    implementation("com.google.mlkit:text-recognition:16.0.1")
    testImplementation("junit:junit:4.13.2")
}
