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
    val installerPath = layout.buildDirectory.file("compose/binaries/main/msi/FaroLink-0.2.17.msi").get().asFile.absolutePath
    val projectPath = rootProject.projectDir
    doLast {
        val process = ProcessBuilder("powershell.exe", "-NoProfile", "-ExecutionPolicy", "Bypass", "-File", "scripts/configure-camera-msi.ps1", "-Msi", installerPath)
            .directory(projectPath).inheritIO().start()
        check(process.waitFor() == 0) { "No se pudo registrar la cámara virtual en el MSI" }
    }
}

// The icon is drawn by the application, so the repository holds no image files.
val windowsIcon = layout.buildDirectory.file("icon/FaroLink.ico")
val generateWindowsIcon = tasks.register<JavaExec>("generateWindowsIcon") {
    classpath = sourceSets["main"].runtimeClasspath
    mainClass.set("com.farolink.desktop.AppIcon")
    jvmArgs("-Djava.awt.headless=true")
    args(windowsIcon.get().asFile.absolutePath)
    outputs.file(windowsIcon)
}
tasks.matching { it.name in listOf("packageMsi", "createDistributable") }.configureEach { dependsOn(generateWindowsIcon) }

// The published engine carries the libraries of every system. Only those of Windows are installed, next to the other
// native files, so nothing has to be unpacked when FaroLink runs.
val onnxRuntime = configurations.create("onnxRuntime") { isTransitive = false }
val onnxClasses = tasks.register<Jar>("onnxClasses") {
    archiveBaseName.set("onnxruntime-classes")
    from({ onnxRuntime.map(::zipTree) }) { exclude("ai/onnxruntime/native/**", "META-INF/MANIFEST.MF") }
}
val onnxLibraries = tasks.register<Copy>("onnxLibraries") {
    from({ onnxRuntime.map(::zipTree) }) {
        include("ai/onnxruntime/native/win-x64/onnxruntime.dll", "ai/onnxruntime/native/win-x64/onnxruntime4j_jni.dll")
        eachFile { path = name }
        includeEmptyDirs = false
    }
    into(layout.buildDirectory.dir("onnxruntime"))
}
buildUsbNative.configure { dependsOn(onnxLibraries) }
tasks.test { dependsOn(onnxLibraries) }

dependencies {
    implementation(project(":protocol"))
    implementation(compose.desktop.currentOs)
    implementation(compose.material3)
    implementation(libs.kotlinx.coroutines.swing)
    implementation(libs.zxing.core)
    implementation(libs.jna.platform)
    implementation(libs.bc.pkix)
    onnxRuntime(libs.onnxruntime)
    implementation(files(onnxClasses))
    testImplementation(libs.junit)
    testImplementation(compose.desktop.uiTestJUnit4)
}

compose.desktop {
    application {
        providers.gradleProperty("farolink.jdk17").orElse(providers.environmentVariable("FAROLINK_JDK17")).orNull?.let { javaHome = it }
        mainClass = "com.farolink.desktop.MainKt"
        jvmArgs("-Dfarolink.build=0.2.17")
        nativeDistributions {
            appResourcesRootDir.set(layout.buildDirectory.dir("nativeResources"))
            targetFormats(
                org.jetbrains.compose.desktop.application.dsl.TargetFormat.Msi,
                org.jetbrains.compose.desktop.application.dsl.TargetFormat.Deb,
            )
            packageName = "FaroLink"
            packageVersion = "0.2.17"
            vendor = "FaroLink"
            description = "Cámara privada por USB"
            // jdk.accessibility holds the bridge that Windows screen readers use.
            modules("jdk.accessibility", "jdk.crypto.ec", "jdk.unsupported")
            windows {
                menu = true
                shortcut = true
                menuGroup = "FaroLink"
                iconFile.set(windowsIcon)
                upgradeUuid = "54B0D290-BD7A-32B9-A00D-46060FD079C7"
            }
        }
    }
}
