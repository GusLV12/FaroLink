package com.farolink.desktop

import java.awt.BasicStroke
import java.awt.Color
import java.awt.RenderingHints
import java.awt.geom.Ellipse2D
import java.awt.geom.Path2D
import java.awt.geom.RoundRectangle2D
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import javax.imageio.ImageIO

/** Draws the application icon, a lens with a beam of light, so no image file is kept in the repository. */
object AppIcon {
    private val sizes = listOf(16, 24, 32, 48, 64, 128, 256)

    fun render(size: Int): BufferedImage {
        val image = BufferedImage(size, size, BufferedImage.TYPE_INT_ARGB)
        val g = image.createGraphics()
        try {
            g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
            g.setRenderingHint(RenderingHints.KEY_STROKE_CONTROL, RenderingHints.VALUE_STROKE_PURE)
            g.scale(size / 32.0, size / 32.0)
            g.color = Color(0x12, 0x6B, 0x4D)
            g.fill(RoundRectangle2D.Double(1.0, 1.0, 30.0, 30.0, 9.0, 9.0))
            g.color = Color(0xFF, 0xD1, 0x66)
            g.fill(Path2D.Double().apply { moveTo(13.0, 18.0); lineTo(22.5, 4.5); lineTo(27.5, 9.5); closePath() })
            g.color = Color(0x12, 0x6B, 0x4D)
            g.fill(Ellipse2D.Double(4.0, 9.0, 18.0, 18.0))
            g.color = Color.WHITE
            g.stroke = BasicStroke(3f)
            g.draw(Ellipse2D.Double(6.5, 11.5, 13.0, 13.0))
            g.fill(Ellipse2D.Double(10.25, 15.25, 5.5, 5.5))
        } finally { g.dispose() }
        return image
    }

    /** Windows icon container with one PNG image per size. */
    fun ico(): ByteArray {
        val images = sizes.map { size -> ByteArrayOutputStream().also { check(ImageIO.write(render(size), "png", it)) }.toByteArray() }
        val header = ByteBuffer.allocate(6 + 16 * images.size).order(ByteOrder.LITTLE_ENDIAN)
        header.putShort(0).putShort(1).putShort(images.size.toShort())
        var offset = header.capacity()
        images.forEachIndexed { i, png ->
            val side = (if (sizes[i] == 256) 0 else sizes[i]).toByte()
            header.put(side).put(side).put(0).put(0).putShort(1).putShort(32).putInt(png.size).putInt(offset)
            offset += png.size
        }
        return images.fold(header.array()) { all, png -> all + png }
    }

    /** Build entry point: writes the icon used by the Windows installer. */
    @JvmStatic fun main(args: Array<String>) {
        val target = File(args.single())
        target.parentFile.mkdirs()
        target.writeBytes(ico())
    }
}
