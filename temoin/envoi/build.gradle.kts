// Envoi vers l'ordinateur relié : connexion chiffrée, ordre et reprise des envois (docs/ECHANGE.md). Sans Android : ces
// mêmes classes sont éprouvées ici contre le vrai logiciel d'ordinateur.
plugins { id("org.jetbrains.kotlin.jvm") }

kotlin {
    jvmToolchain(21)
    compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) }
}
java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}

dependencies {
    api(project(":temoin:contrat"))
    api("org.jetbrains.kotlinx:kotlinx-coroutines-core:1.10.2")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20250517")
    testImplementation("com.squareup.okhttp3:mockwebserver:4.12.0")
    testImplementation("com.squareup.okhttp3:okhttp-tls:4.12.0")
    testImplementation(project(":desktop")) // le vrai récepteur, celui de la version 1.4.0
}

// Le logiciel d'ordinateur est compilé pour Java 21 ; seuls les essais s'en servent.
listOf("testCompileClasspath", "testRuntimeClasspath").forEach {
    configurations.named(it) { attributes.attribute(TargetJvmVersion.TARGET_JVM_VERSION_ATTRIBUTE, 21) }
}
