plugins { id("com.android.application") version "8.12.2" }
android {
    namespace = "app.shipiao"
    compileSdk = 36
    defaultConfig {
        applicationId = "app.shipiao"
        minSdk = 30
        targetSdk = 35
        versionCode = 1
        versionName = "1.0.0"
        testInstrumentationRunner = "app.shipiao.Checks"
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}
dependencies {
    implementation("com.google.mlkit:text-recognition-chinese:16.0.1")
}
