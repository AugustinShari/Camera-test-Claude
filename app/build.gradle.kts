plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

android {
    namespace = "org.temoin"
    compileSdk = 36
    defaultConfig {
        applicationId = "org.temoin"
        minSdk = 30
        targetSdk = 36
        versionCode = 10
        versionName = "0.6.0"
    }
    // Clé de TEST publique (versions debug uniquement) : la même partout, pour que l'APK compilé par
    // GitHub s'installe par-dessus les précédents. Ne jamais l'utiliser pour une version publiée.
    signingConfigs {
        getByName("debug") {
            storeFile = rootProject.file("keystore/debug.keystore")
            storePassword = "android"; keyAlias = "androiddebugkey"; keyPassword = "android"
        }
    }
    buildTypes {
        release { isMinifyEnabled = false }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlin { jvmToolchain(21) }
    buildFeatures { compose = true; buildConfig = true }
    // Builds reproductibles (F-Droid) : pas de métadonnées de dépendances dans l'APK
    dependenciesInfo { includeInApk = false; includeInBundle = false }
}

kotlin { compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) } }

dependencies {
    val composeBom = platform("androidx.compose:compose-bom:2025.10.01")
    implementation(composeBom)
    implementation("androidx.core:core-ktx:1.17.0")
    implementation("androidx.activity:activity-compose:1.11.0")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.9.4")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.ui:ui")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.10.2")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    // Cryptographie (age : X25519, ChaCha20-Poly1305, HKDF) et horodatage RFC 3161 — licence MIT
    implementation(project(":core")) // chiffrement age partagé avec le logiciel d'ordinateur
    implementation("org.bouncycastle:bcpkix-jdk18on:1.81")
    implementation("com.google.zxing:core:3.5.3") // QR code de la clé de secours (Apache-2.0)
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20250517") // vraie implémentation pour les tests JVM (Android fournit la sienne)
    testImplementation("com.squareup.okhttp3:mockwebserver:4.12.0")
    testImplementation("com.squareup.okhttp3:okhttp-tls:4.12.0")
}
