package com.farolink.desktop

import java.awt.RenderingHints
import java.awt.geom.AffineTransform
import java.awt.image.BufferedImage
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import javax.imageio.IIOImage
import javax.imageio.ImageIO
import javax.imageio.ImageWriteParam

/** An upright picture that takes the place of the room. */
class BackgroundPicture(internal val image: BufferedImage) {
    /**
     * Fills an image of the sensor of [width] x [height] with red, green and blue bytes. The picture is cut, not stretched,
     * and turned against [rotation], so that it is upright once the image is.
     */
    internal fun fill(width: Int, height: Int, rotation: Int): ByteArray {
        val turned = rotation == 90 || rotation == 270
        val across = if (turned) height else width; val down = if (turned) width else height
        val scale = maxOf(across.toDouble() / image.width, down.toDouble() / image.height)
        val upright = draw(across, down, AffineTransform(scale, 0.0, 0.0, scale, (across - image.width * scale) / 2, (down - image.height * scale) / 2), image)
        val pixels = upright.getRGB(0, 0, across, down, null, 0, across)
        val result = ByteArray(width * height * 3)
        for (y in 0 until height) for (x in 0 until width) {
            val pixel = when (rotation) {
                90 -> pixels[x * across + height - 1 - y]
                180 -> pixels[(height - 1 - y) * across + width - 1 - x]
                270 -> pixels[(width - 1 - x) * across + y]
                else -> pixels[y * across + x]
            }
            val place = (y * width + x) * 3
            result[place] = (pixel shr 16).toByte(); result[place + 1] = (pixel shr 8).toByte(); result[place + 2] = pixel.toByte()
        }
        return result
    }

    internal companion object {
        /** Transparent parts become white. */
        fun draw(width: Int, height: Int, change: AffineTransform, source: BufferedImage) = BufferedImage(width, height, BufferedImage.TYPE_INT_RGB).also { target ->
            target.createGraphics().apply {
                color = java.awt.Color.WHITE; fillRect(0, 0, width, height)
                setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC)
                drawImage(source, change, null)
                dispose()
            }
        }
    }
}

/** Keeps a copy of the chosen picture, so it still works if the original is moved or deleted. */
interface BackgroundPictures {
    /** The picture chosen last, or null if there is none. */
    fun load(): BackgroundPicture?
    fun choose(source: Path): BackgroundPicture
}

object NoBackgroundPictures : BackgroundPictures {
    override fun load(): BackgroundPicture? = null
    override fun choose(source: Path): BackgroundPicture = throw IOException("No se puede guardar la imagen.")
}

internal class FileBackgroundPictures(private val file: Path = localData("background-image.jpg")) : BackgroundPictures {
    override fun load(): BackgroundPicture? = if (Files.exists(file)) BackgroundPicture(read(file)) else null

    override fun choose(source: Path): BackgroundPicture {
        val original = read(source)
        val image = reduced(original, orientation(source))
        Files.createDirectories(file.parent)
        val partial = file.resolveSibling("${file.fileName}.tmp")
        try {
            write(image, partial)
            Files.move(partial, file, StandardCopyOption.REPLACE_EXISTING)
        } finally { Files.deleteIfExists(partial) }
        return BackgroundPicture(image)
    }

    /** Looks at the size before decoding: a small file can hold an image that does not fit in memory. */
    private fun read(source: Path): BufferedImage = ImageIO.createImageInputStream(source.toFile())?.use { input ->
        val reader = ImageIO.getImageReaders(input).asSequence().firstOrNull() ?: throw IOException(UNSUPPORTED)
        try {
            reader.input = input
            if (reader.getWidth(0).toLong() * reader.getHeight(0) > MAX_PIXELS) throw IOException("La imagen es demasiado grande. Usa una de hasta 60 megapíxeles.")
            try { reader.read(0) } catch (e: Exception) { throw IOException(UNSUPPORTED, e) }
        } finally { reader.dispose() }
    } ?: throw IOException("No se pudo abrir la imagen.")

    /** Upright and no larger than the largest image of the camera, in either position. */
    private fun reduced(image: BufferedImage, orientation: Int): BufferedImage {
        var source = image
        // Halving keeps the detail that a single large reduction would skip.
        while (maxOf(source.width, source.height) >= SIDE * 2) source = BackgroundPicture.draw(source.width / 2, source.height / 2, AffineTransform.getScaleInstance(source.width / 2 / source.width.toDouble(), source.height / 2 / source.height.toDouble()), source)
        val scale = minOf(1.0, SIDE.toDouble() / maxOf(source.width, source.height))
        val width = maxOf(1, (source.width * scale).toInt()); val height = maxOf(1, (source.height * scale).toInt())
        val w = width.toDouble(); val h = height.toDouble()
        // What each value of the tag asks for; the even ones that mirror the photo come only from editors.
        val turn = when (orientation) {
            2 -> AffineTransform(-1.0, 0.0, 0.0, 1.0, w, 0.0)
            3 -> AffineTransform(-1.0, 0.0, 0.0, -1.0, w, h)
            4 -> AffineTransform(1.0, 0.0, 0.0, -1.0, 0.0, h)
            5 -> AffineTransform(0.0, 1.0, 1.0, 0.0, 0.0, 0.0)
            6 -> AffineTransform(0.0, 1.0, -1.0, 0.0, h, 0.0)
            7 -> AffineTransform(0.0, -1.0, -1.0, 0.0, h, w)
            8 -> AffineTransform(0.0, -1.0, 1.0, 0.0, 0.0, w)
            else -> AffineTransform()
        }
        turn.scale(w / source.width, h / source.height)
        return if (orientation in 5..8) BackgroundPicture.draw(height, width, turn, source) else BackgroundPicture.draw(width, height, turn, source)
    }

    private fun write(image: BufferedImage, target: Path) {
        val writer = ImageIO.getImageWritersByFormatName("jpg").next()
        try {
            ImageIO.createImageOutputStream(target.toFile()).use { output ->
                writer.output = output
                writer.write(null, IIOImage(image, null, null), writer.defaultWriteParam.apply { compressionMode = ImageWriteParam.MODE_EXPLICIT; compressionQuality = .92f })
            }
        } finally { writer.dispose() }
    }

    internal companion object {
        private const val SIDE = 1920
        private const val MAX_PIXELS = 60_000_000L
        private const val UNSUPPORTED = "No se pudo leer la imagen. Usa un archivo JPG, PNG o BMP."

        /** Phones store photos as the sensor sees them and note in the file, from 1 to 8, how to turn them. */
        fun orientation(source: Path): Int = runCatching {
            val start = Files.newInputStream(source).use { it.readNBytes(256 * 1024) }
            val data = ByteBuffer.wrap(start)
            if (data.getShort(0) != 0xFFD8.toShort()) return 1
            var place = 2
            while (data.get(place) == 0xFF.toByte()) {
                val marker = data.get(place + 1).toInt() and 255; val length = data.getShort(place + 2).toInt() and 0xFFFF
                if (marker == 0xDA || length < 2) return 1
                if (marker == 0xE1 && String(start, place + 4, 4, Charsets.US_ASCII) == "Exif") {
                    val tiff = place + 10
                    data.order(if (start[tiff] == 'I'.code.toByte()) ByteOrder.LITTLE_ENDIAN else ByteOrder.BIG_ENDIAN)
                    val tags = tiff + data.getInt(tiff + 4)
                    for (i in 0 until (data.getShort(tags).toInt() and 0xFFFF)) {
                        val tag = tags + 2 + i * 12
                        if (data.getShort(tag) == 0x0112.toShort()) return data.getShort(tag + 8).toInt().takeIf { it in 1..8 } ?: 1
                    }
                    return 1
                }
                place += 2 + length
            }
            1
        }.getOrDefault(1)
    }
}
