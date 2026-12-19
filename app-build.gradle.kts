plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}
android {
    namespace = "com.example.bedrocklauncher"
    compileSdk = 34
    defaultConfig {
        applicationId = "com.example.bedrocklauncher"
        minSdk = 24
        targetSdk = 34
        versionCode = 1
        versionName = "1.0"
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
    // keep the shader pack and tiers.bin stored as-is inside the APK
    androidResources { noCompress.addAll(listOf("mcpack", "bin")) }
}
