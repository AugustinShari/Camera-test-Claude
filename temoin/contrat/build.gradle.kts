// Ce que le téléphone et l'ordinateur doivent dire pareil : noms, liste des morceaux, code de liaison (`core`, commun
// aux deux). Le format est écrit dans docs/ECHANGE.md. Sans Android.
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
    api(project(":core")) // PairingCode : le même code l'écrit sur l'ordinateur et le lit sur le téléphone
    compileOnly("org.json:json:20250517") // fourni par Android
    testImplementation("org.json:json:20250517")
    testImplementation("junit:junit:4.13.2")
}
