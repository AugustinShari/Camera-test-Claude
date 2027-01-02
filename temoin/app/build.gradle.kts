// L'application : écrans, service, diagnostic. La version d'essai s'installe à côté de la 0.9.1.
plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

// ./gradlew -Pcaptures :temoin:app:testDebugUnitTest --tests '*ScreensTest' : rend chaque écran en image, sans téléphone.
val captures = providers.gradleProperty("captures").isPresent

// ./gradlew -Pdefinitif … : la version distribuée, « Témoin », qui s'installe par-dessus la 0.9.1 (numéro 14). Les noms
// internes (org.temoin.essai) restent : les changer ferait perdre le bouton du volet et la touche latérale.
val definitif = providers.gradleProperty("definitif").isPresent

android {
    namespace = "org.temoin.essai"
    compileSdk = 36
    defaultConfig {
        applicationId = if (definitif) "org.temoin" else "org.temoin.essai"
        minSdk = 30
        targetSdk = 36 // à partir de 37, joindre l'ordinateur en Wi-Fi demande une autorisation (ACCESS_LOCAL_NETWORK)
        versionCode = if (definitif) 15 else 13
        versionName = if (definitif) "1.0" else "étape 7, essai 2"
        buildConfigField("boolean", "DEFINITIF", "$definitif")
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }
    // Clé de TEST publique, pour le téléphone virtuel seulement. Ce qui est distribué est signé à part.
    signingConfigs {
        getByName("debug") {
            storeFile = rootProject.file("keystore/debug.keystore")
            storePassword = "android"
            keyAlias = "androiddebugkey"
            keyPassword = "android"
        }
    }
    buildTypes {
        release { // non « débogable » : sinon un simple câble USB permettrait de lire les vidéos
            isMinifyEnabled = false
            if (!providers.gradleProperty("sansSignature").isPresent) signingConfig = signingConfigs.getByName("debug")
        }
    }
    testBuildType = if (captures) "debug" else "release" // l'essai porte sur l'application distribuée
    // Les ressources d'un type de compilation passent devant celles de src/main.
    if (definitif) listOf("debug", "release").forEach { sourceSets.getByName(it).res.srcDir("src/definitif/res") }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    buildFeatures { compose = true; buildConfig = true }
    dependenciesInfo { includeInApk = false; includeInBundle = false }
    if (captures) {
        testOptions.unitTests.isIncludeAndroidResources = true
        sourceSets.getByName("test").java.srcDir("src/captures/kotlin")
        testOptions.unitTests.all {
            it.systemProperty("robolectric.dependency.repo.url", "https://maven-central.storage-download.googleapis.com/maven2")
            it.systemProperty("robolectric.dependency.repo.id", "miroir-google")
            it.systemProperty("roborazzi.test.record", "true")
        }
    }
}

kotlin {
    jvmToolchain(21)
    compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) }
}

dependencies {
    implementation(project(":temoin:capture"))
    implementation(project(":temoin:envoi"))
    val composeBom = platform("androidx.compose:compose-bom:2025.10.01")
    implementation(composeBom)
    implementation("androidx.core:core-ktx:1.17.0")
    implementation("androidx.activity:activity-compose:1.11.0")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.9.4")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.ui:ui")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.10.2")
    // Aperçu de la caméra dans tous les sens, sans déformation : le composant de Google plutôt qu'un calcul maison.
    implementation("androidx.camera.viewfinder:viewfinder-compose:1.7.0")
    // Lecture du code QR de l'ordinateur : caméra de Google (CameraX) et ZXing, sans aucun service en ligne.
    val camerax = "1.7.0"
    implementation("androidx.camera:camera-camera2:$camerax")
    implementation("androidx.camera:camera-lifecycle:$camerax")
    implementation("androidx.camera:camera-view:$camerax")
    implementation("com.google.zxing:core:3.5.3")
    // Avis de l'ordinateur, Témoin fermé : norme « Web Push » par le canal de Google, sans compte ni projet (D16).
    implementation("org.unifiedpush.android:connector:3.3.6")
    implementation("org.unifiedpush.android:embedded-fcm-distributor:3.1.0")
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20250517")
    androidTestImplementation("androidx.test:runner:1.7.0")
    androidTestImplementation("androidx.test.ext:junit:1.3.0")
    androidTestImplementation("androidx.test.uiautomator:uiautomator:2.3.0")
    if (captures) {
        testImplementation("org.robolectric:robolectric:4.16")
        testImplementation("io.github.takahirom.roborazzi:roborazzi:1.46.1")
        testImplementation("io.github.takahirom.roborazzi:roborazzi-compose:1.46.1")
        testImplementation(composeBom)
        testImplementation("androidx.compose.ui:ui-test-junit4")
        debugImplementation("androidx.compose.ui:ui-test-manifest")
    }
}
