package com.farolink.desktop

import java.nio.file.Files
import java.nio.file.Path

enum class BackgroundMode { REAL, BLUR, IMAGE }

/** Remembers what the user wants to show behind the person. */
interface BackgroundChoice {
    fun read(): BackgroundMode
    fun write(mode: BackgroundMode)
}

object ForgottenBackgroundChoice : BackgroundChoice {
    override fun read() = BackgroundMode.REAL
    override fun write(mode: BackgroundMode) = Unit
}

/** The folder where Desktop keeps the data of this Windows user. */
internal fun localData(name: String): Path = Path.of(System.getenv("LOCALAPPDATA") ?: throw SecurityException("LOCALAPPDATA no está disponible"), "FaroLink", name)

internal class FileBackgroundChoice(private val file: Path = localData("background-blur.txt")) : BackgroundChoice {
    /** The real room only if nothing was ever chosen or the file says so: with a damaged file, hiding it is the safe mistake. */
    override fun read(): BackgroundMode {
        if (!Files.exists(file)) return BackgroundMode.REAL
        val text = runCatching { Files.readString(file).trim() }.getOrNull()
        return NAMES.entries.firstOrNull { it.value == text }?.key ?: BackgroundMode.BLUR
    }

    override fun write(mode: BackgroundMode) {
        Files.createDirectories(file.parent)
        Files.writeString(file, NAMES.getValue(mode))
    }

    /** Older versions read anything that is not "off" as blurred, so the room stays hidden there too. */
    private companion object { val NAMES = mapOf(BackgroundMode.REAL to "off", BackgroundMode.BLUR to "on", BackgroundMode.IMAGE to "image") }
}
