plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

// ./gradlew -Pcaptures … : rend chaque écran en image, hors appareil (contrôle visuel, tâche GitHub « captures »).
val captures = providers.gradleProperty("captures").isPresent

android {
    namespace = "org.temoin"
    compileSdk = 36
    defaultConfig {
        applicationId = "org.temoin"
        minSdk = 30
        targetSdk = 36
        versionCode = 13
        versionName = "0.9.0"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }
    // Clé de TEST publique, pour les essais seulement. L'APK distribué est signé à part, avec une clé privée : outils/signature/signer.sh
    signingConfigs {
        getByName("debug") {
            storeFile = rootProject.file("keystore/debug.keystore")
            storePassword = "android"; keyAlias = "androiddebugkey"; keyPassword = "android"
        }
    }
    buildTypes {
        // C'est la version distribuée : non « débogable », sinon un simple câble USB permettrait de lire les vidéos et les codes.
        // -PsansSignature : laissé sans signature, pour que rien de signé avec la clé publique ne soit jamais distribué.
        release { isMinifyEnabled = false; if (!providers.gradleProperty("sansSignature").isPresent) signingConfig = signingConfigs.getByName("debug") }
    }
    testBuildType = "release" // l'essai sur Android porte sur l'APK distribué, pas sur une version de développement
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlin { jvmToolchain(21) }
    if (captures) {
        testOptions { unitTests { isIncludeAndroidResources = true } }
        sourceSets.getByName("test").java.srcDir("src/captures/java")
        testOptions.unitTests.all {
            it.systemProperty("robolectric.dependency.repo.url", "https://maven-central.storage-download.googleapis.com/maven2")
            it.systemProperty("robolectric.dependency.repo.id", "miroir-google")
            it.systemProperty("roborazzi.test.record", "true")
        }
    }
    buildFeatures { compose = true; buildConfig = true }
    // Builds reproductibles (F-Droid) : pas de métadonnées de dépendances dans l'APK
    dependenciesInfo { includeInApk = false; includeInBundle = false }
}

kotlin { compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) } }

dependencies {
    if (captures) {
        testImplementation("org.robolectric:robolectric:4.16")
        testImplementation("io.github.takahirom.roborazzi:roborazzi:1.46.1")
        testImplementation("io.github.takahirom.roborazzi:roborazzi-compose:1.46.1")
        testImplementation(platform("androidx.compose:compose-bom:2025.10.01"))
        testImplementation("androidx.compose.ui:ui-test-junit4")
        debugImplementation("androidx.compose.ui:ui-test-manifest")
    }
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
    implementation("com.google.zxing:core:3.5.3") // QR codes : clé de secours et appairage (Apache-2.0)
    // Lecteur de QR code intégré (sans service Google) : aperçu et analyse d'images
    val camerax = "1.7.0"
    implementation("androidx.camera:camera-camera2:$camerax")
    implementation("androidx.camera:camera-lifecycle:$camerax")
    implementation("androidx.camera:camera-view:$camerax")
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20250517") // vraie implémentation pour les tests JVM (Android fournit la sienne)
    testImplementation("com.squareup.okhttp3:mockwebserver:4.12.0")
    testImplementation("com.squareup.okhttp3:okhttp-tls:4.12.0")
    // Essai sur un vrai Android (outils/banc/android.py) : jamais présent dans l'APK installé
    androidTestImplementation("androidx.test:runner:1.7.0")
    androidTestImplementation("androidx.test.ext:junit:1.3.0")
    androidTestImplementation("androidx.test.uiautomator:uiautomator:2.3.0")
}

// Banc d'essai réseau (outils/banc) : liste des classes du « téléphone » de test.
tasks.register("cheminBanc") {
    dependsOn((tasks.getByName("testDebugUnitTest") as Test).classpath) // compile tout ce que la liste contient
    doLast { println((tasks.getByName("testDebugUnitTest") as Test).classpath.asPath) }
}
