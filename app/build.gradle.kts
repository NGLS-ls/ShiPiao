plugins { id("com.android.application") version "8.12.2" }
android {
    namespace = "app.shipiao"
    compileSdk = 36
    defaultConfig {
        applicationId = "app.shipiao"
        val idSuffix = project.findProperty("appIdSuffix")?.toString()?.trim()
        if (!idSuffix.isNullOrEmpty()) {
            applicationIdSuffix = idSuffix
        }
        minSdk = 30
        targetSdk = 35
        versionCode = 13
        versionName = "1.1.2"
        testInstrumentationRunner = "app.shipiao.Checks"
    }
    signingConfigs {
        val ksPath = System.getenv("KEYSTORE_PATH")
        if (!ksPath.isNullOrBlank()) {
            create("release") {
                storeFile = file(ksPath)
                storePassword = System.getenv("STORE_PASSWORD") ?: ""
                keyAlias = System.getenv("KEY_ALIAS") ?: ""
                keyPassword = System.getenv("KEY_PASSWORD") ?: ""
            }
        }
    }
    buildTypes {
        release {
            val relSign = signingConfigs.findByName("release")
            if (relSign != null) {
                signingConfig = relSign
            }
            isMinifyEnabled = false
            ndk {
                abiFilters += "arm64-v8a"
            }
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}
dependencies {
    implementation("androidx.core:core:1.13.1")
    implementation("com.microsoft.onnxruntime:onnxruntime-android:1.32.0")
}
