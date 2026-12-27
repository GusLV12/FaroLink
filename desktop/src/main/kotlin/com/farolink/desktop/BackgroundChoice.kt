package com.farolink.desktop

import java.nio.file.Files
import java.nio.file.Path

enum class BackgroundMode { REAL, BLUR, IMAGE }

/** How much the room is blurred: the cells to each side that are averaged, on an image 160 cells wide. */
enum class BlurStrength(internal val radius: Int) { NORMAL(4), STRONG(10), MAXIMUM(20) }

/** Remembers what the user wants to show behind the person. */
interface BackgroundChoice {
    fun read(): BackgroundMode
    fun write(mode: BackgroundMode)
    fun readStrength(): BlurStrength = BlurStrength.NORMAL
    fun writeStrength(strength: BlurStrength) = Unit
}

object ForgottenBackgroundChoice : BackgroundChoice {
    override fun read() = BackgroundMode.REAL
    override fun write(mode: BackgroundMode) = Unit
}

/** The folder where Desktop keeps the data of this Windows user. */
internal fun localData(name: String): Path = Path.of(System.getenv("LOCALAPPDATA") ?: throw SecurityException("LOCALAPPDATA no está disponible"), "FaroLink", name)

internal class FileBackgroundChoice(private val file: Path = localData("background-blur.txt"), private val strengthFile: Path = file.resolveSibling("background-strength.txt")) : BackgroundChoice {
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

    /** With a damaged file the strongest one is the safe mistake. */
    override fun readStrength(): BlurStrength {
        if (!Files.exists(strengthFile)) return BlurStrength.NORMAL
        val text = runCatching { Files.readString(strengthFile).trim() }.getOrNull()
        return BlurStrength.entries.firstOrNull { it.name.equals(text, ignoreCase = true) } ?: BlurStrength.MAXIMUM
    }

    override fun writeStrength(strength: BlurStrength) {
        Files.createDirectories(strengthFile.parent)
        Files.writeString(strengthFile, strength.name.lowercase(java.util.Locale.ROOT))
    }

    /** Older versions read anything that is not "off" as blurred, so the room stays hidden there too. */
    private companion object { val NAMES = mapOf(BackgroundMode.REAL to "off", BackgroundMode.BLUR to "on", BackgroundMode.IMAGE to "image") }
}
