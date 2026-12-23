import java.security.MessageDigest
import org.gradle.api.file.ConfigurableFileCollection
import org.gradle.api.file.DirectoryProperty
import org.gradle.api.tasks.*

plugins {
    alias(libs.plugins.kotlin.jvm)
}

kotlin {
    jvmToolchain(17)
}

val sourceRoot = rootProject.projectDir
val buildSources = rootProject.fileTree(sourceRoot) {
    include(
        "app/src/main/AndroidManifest.xml", "app/src/main/java/com/farolink/app/**",
        "app/src/main/java/com/gusslinaresv/farolink/MainActivity.kt",
        "app/src/main/res/drawable/*.xml", "app/src/main/res/mipmap-anydpi-v26/*.xml",
        "app/src/main/res/values/*.xml", "app/src/main/res/xml/*.xml",
        "app/src/androidTest/java/com/farolink/app/**",
        "desktop/src/**", "protocol/src/**", "native/usb-host/**", "native/virtual-camera/**", "scripts/**", "**/*.gradle.kts",
        "gradle/libs.versions.toml", "gradle/gradle-daemon-jvm.properties", "gradle/wrapper/gradle-wrapper.properties",
    )
    exclude("**/build/**")
}
val generatedBuildInfo = layout.buildDirectory.dir("generated/buildInfo")
abstract class GenerateBuildInfo : DefaultTask() {
    @get:InputFiles @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val sources: ConfigurableFileCollection
    @get:Internal abstract val sourceRoot: DirectoryProperty
    @get:OutputDirectory abstract val outputDirectory: DirectoryProperty
    @TaskAction fun generate() {
        val root = sourceRoot.get().asFile
        val digest = MessageDigest.getInstance("SHA-256")
        sources.files.sortedBy { it.relativeTo(root).invariantSeparatorsPath }.forEach {
            digest.update(it.relativeTo(root).invariantSeparatorsPath.toByteArray(Charsets.UTF_8))
            // Normalize checkout line endings to keep the ID stable on Windows and Linux.
            digest.update(0.toByte()); digest.update(it.readText(Charsets.UTF_8).replace("\r\n", "\n").toByteArray(Charsets.UTF_8)); digest.update(0.toByte())
        }
        val id = digest.digest().joinToString("") { "%02x".format(it) }.take(12)
        val output = outputDirectory.get().file("com/farolink/protocol/BuildInfo.kt").asFile
        output.parentFile.mkdirs()
        output.writeText("package com.farolink.protocol\nobject BuildInfo { const val VERSION = \"0.2.15\"; const val ID = \"$id\" }\n")
    }
}
val generateBuildInfo = tasks.register<GenerateBuildInfo>("generateBuildInfo") {
    sources.from(buildSources)
    sourceRoot.set(rootProject.layout.projectDirectory)
    outputDirectory.set(generatedBuildInfo)
}
kotlin.sourceSets.main { kotlin.srcDir(generatedBuildInfo) }
tasks.named("compileKotlin") { dependsOn(generateBuildInfo) }

dependencies {
    testImplementation(libs.junit)
}
