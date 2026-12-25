import org.jetbrains.compose.desktop.application.dsl.TargetFormat

// Logiciel d'ordinateur Témoin (Windows, macOS, Linux) : reçoit les vidéos du téléphone sur le réseau local,
// vérifie les empreintes et l'horodatage, déchiffre les fichiers age, produit un rapport de vérification.
plugins {
    id("org.jetbrains.kotlin.jvm")
    id("org.jetbrains.kotlin.plugin.compose")
    id("org.jetbrains.compose")
}

kotlin { jvmToolchain(21) }

dependencies {
    implementation(project(":core"))
    implementation(compose.desktop.currentOs)
    implementation(compose.material3)
    implementation("org.bouncycastle:bcpkix-jdk18on:1.81")
    implementation("org.json:json:20250517")
    implementation("com.google.zxing:core:3.5.3") // QR code d'appairage (Apache-2.0)
    testImplementation("junit:junit:4.13.2")
    testImplementation("com.squareup.okhttp3:okhttp:4.12.0")
}

compose.desktop {
    application {
        mainClass = "org.temoin.desktop.MainKt"
        nativeDistributions {
            targetFormats(TargetFormat.Msi, TargetFormat.Dmg, TargetFormat.Deb)
            packageName = "Temoin"
            packageVersion = "1.4.0"
            description = "Témoin : réception, vérification et déchiffrement des vidéos"
            vendor = "Projet Témoin (open source, MPL-2.0)"
            licenseFile.set(rootProject.file("LICENSE"))
            modules("java.naming", "jdk.httpserver", "jdk.crypto.ec")
            windows { menuGroup = "Témoin"; upgradeUuid = "6f1d2c4e-8a3b-4f7e-9c2d-1b5a7e3f9d10"; shortcut = true }
        }
    }
}

// Images des écrans, pour les contrôler sans affichage. Paramètre -Petat=nom : suffixe de l'image « relier ».
tasks.register<JavaExec>("captures") {
    dependsOn("testClasses")
    classpath = sourceSets["test"].runtimeClasspath
    mainClass.set("org.temoin.desktop.DesktopScreens")
    args(providers.gradleProperty("etat").getOrElse("sans-tailscale"))
}

// Banc d'essai réseau (outils/banc) : liste des classes du logiciel.
tasks.register("cheminBanc") {
    dependsOn("classes")
    val cp = sourceSets["main"].runtimeClasspath
    doLast { println(cp.asPath) }
}

// Les classes de tests ne dépendent pas les unes des autres : les lancer en même temps.
tasks.test { testLogging { exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL }; maxParallelForks = (Runtime.getRuntime().availableProcessors() / 2).coerceIn(1, 4) }
