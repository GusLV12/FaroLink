plugins {
    alias(libs.plugins.kotlin.jvm)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.jetbrains.compose)
}

kotlin {
    jvmToolchain(17)
}

val buildUsbNative = tasks.register<Exec>("buildUsbNative") {
    workingDir(rootProject.projectDir)
    commandLine("powershell.exe", "-NoProfile", "-ExecutionPolicy", "Bypass", "-File", "scripts/build-native.ps1")
}
tasks.matching { it.name in listOf("prepareAppResources", "run", "packageMsi", "createDistributable") }.configureEach { dependsOn(buildUsbNative) }
tasks.matching { it.name == "packageMsi" }.configureEach {
    val installerPath = layout.buildDirectory.file("compose/binaries/main/msi/FaroLink-0.2.13.msi").get().asFile.absolutePath
    val projectPath = rootProject.projectDir
    doLast {
        val process = ProcessBuilder("powershell.exe", "-NoProfile", "-ExecutionPolicy", "Bypass", "-File", "scripts/configure-camera-msi.ps1", "-Msi", installerPath)
            .directory(projectPath).inheritIO().start()
        check(process.waitFor() == 0) { "No se pudo registrar la cámara virtual en el MSI" }
    }
}

dependencies {
    implementation(project(":protocol"))
    implementation(compose.desktop.currentOs)
    implementation(compose.material3)
    implementation(libs.kotlinx.coroutines.swing)
    implementation(libs.zxing.core)
    implementation(libs.jna.platform)
    implementation(libs.bc.pkix)
    testImplementation(libs.junit)
}

compose.desktop {
    application {
        providers.gradleProperty("farolink.jdk17").orElse(providers.environmentVariable("FAROLINK_JDK17")).orNull?.let { javaHome = it }
        mainClass = "com.farolink.desktop.MainKt"
        jvmArgs("-Dfarolink.build=0.2.13")
        nativeDistributions {
            appResourcesRootDir.set(layout.buildDirectory.dir("nativeResources"))
            targetFormats(
                org.jetbrains.compose.desktop.application.dsl.TargetFormat.Msi,
                org.jetbrains.compose.desktop.application.dsl.TargetFormat.Deb,
            )
            packageName = "FaroLink"
            packageVersion = "0.2.13"
            vendor = "FaroLink"
            description = "Cámara privada por USB"
            modules("jdk.crypto.ec", "jdk.unsupported")
            windows {
                menu = true
                shortcut = true
                menuGroup = "FaroLink"
                upgradeUuid = "54B0D290-BD7A-32B9-A00D-46060FD079C7"
            }
        }
    }
}
