package com.farolink.desktop

import java.nio.file.Files
import java.nio.file.Path

/** Remembers whether the user wants the background blurred. */
interface BlurChoice {
    fun read(): Boolean
    fun write(enabled: Boolean)
}

object ForgottenBlurChoice : BlurChoice {
    override fun read() = false
    override fun write(enabled: Boolean) = Unit
}

internal class FileBlurChoice(private val file: Path = Path.of(System.getenv("LOCALAPPDATA") ?: throw SecurityException("LOCALAPPDATA no está disponible"), "FaroLink", "background-blur.txt")) : BlurChoice {
    /** Off only if nothing was ever chosen or the file says so: with a damaged file, hiding the room is the safe mistake. */
    override fun read(): Boolean = Files.exists(file) && runCatching { Files.readString(file).trim() }.getOrNull() != OFF

    override fun write(enabled: Boolean) {
        Files.createDirectories(file.parent)
        Files.writeString(file, if (enabled) ON else OFF)
    }

    private companion object { const val ON = "on"; const val OFF = "off" }
}
