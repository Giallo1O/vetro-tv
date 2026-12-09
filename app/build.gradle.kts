plugins {
    id("com.android.application") version "8.7.3"
    id("org.jetbrains.kotlin.android") version "2.0.21"
    id("org.jetbrains.kotlin.plugin.compose") version "2.0.21"
}

android {
    namespace = "it.tvlauncher.vetro"
    compileSdk = 35
    buildToolsVersion = "35.0.0"

    defaultConfig {
        applicationId = "it.tvlauncher.vetro"
        minSdk = 31 // la TV ha Android 12
        targetSdk = 35
        versionCode = 1
        versionName = "0.1"
    }

    buildTypes {
        release {
            // R8: toglie il codice inutilizzato e ottimizza Compose (molto più veloce della versione di prova)
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"))
            // ponytail: firmata con la chiave di debug locale (tools/android-user), basta per un'app installata a mano.
            // Stessa firma della versione di prova: si aggiorna sopra senza disinstallare e senza perdere l'indirizzo HA.
            signingConfig = signingConfigs.getByName("debug")
        }
    }

    buildFeatures { compose = true }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
}

dependencies {
    implementation(platform("androidx.compose:compose-bom:2024.12.01"))
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.tv:tv-material:1.0.0")
    implementation("com.google.zxing:core:3.5.3") // QR per collegare Home Assistant dal telefono
    implementation("com.squareup.okhttp3:okhttp:4.12.0") // login HA ed elenco dashboard (websocket)
}
