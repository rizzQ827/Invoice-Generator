plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}
val vc = (System.getenv("VC") ?: "1").toInt()
android {
    namespace = "com.bricon.pendamping"
    compileSdk = 34
    defaultConfig {
        applicationId = "com.bricon.pendamping"
        minSdk = 24
        targetSdk = 34
        versionCode = vc
        versionName = "1.0.$vc"
    }
    signingConfigs {
        create("rel") {
            val ks = System.getenv("KS_FILE")
            if (ks != null) {
                storeFile = file(ks)
                storePassword = System.getenv("KS_PASS")
                keyAlias = "pendamping"
                keyPassword = System.getenv("KS_PASS")
            }
        }
    }
    buildTypes {
        getByName("release") {
            isMinifyEnabled = false
            signingConfig = if (System.getenv("KS_FILE") != null) signingConfigs.getByName("rel") else signingConfigs.getByName("debug")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
}
dependencies {
    // pembaca tulisan dari gambar, berjalan di HP (dipakai kalau WhatsApp tidak memberikan tulisannya)
    implementation("com.google.android.gms:play-services-mlkit-text-recognition:19.0.1")
}
