package com.farolink.desktop

import androidx.compose.ui.graphics.vector.addPathNodes
import org.junit.Assert.*
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Files
import java.nio.file.Path
import javax.imageio.ImageIO

class AppIconTest {
    @Test fun `installer icon holds a readable image for every declared size`() {
        val bytes = AppIcon.ico()
        val ico = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        assertEquals(0, ico.short.toInt()); assertEquals(1, ico.short.toInt())
        val sizes = List(ico.short.toInt()) { i ->
            val entry = 6 + 16 * i
            val declared = (bytes[entry].toInt() and 0xff).let { if (it == 0) 256 else it }
            val image = ImageIO.read(bytes.copyOfRange(ico.getInt(entry + 12), ico.getInt(entry + 12) + ico.getInt(entry + 8)).inputStream())
            assertEquals(declared, image.width); assertEquals(declared, image.height)
            assertEquals("transparent corner", 0, image.getRGB(0, 0) ushr 24)
            assertEquals("opaque center", 255, image.getRGB(declared / 2, declared / 2) ushr 24)
            declared
        }
        assertEquals(listOf(16, 24, 32, 48, 64, 128, 256), sizes)
    }

    @Test fun `button icons keep the Android outlines`() {
        val drawables = listOf(Path.of("app/src/main/res/drawable"), Path.of("../app/src/main/res/drawable")).first(Files::exists)
        listOf(DesktopIcons.Settings, DesktopIcons.Usb, DesktopIcons.Reconnect, DesktopIcons.MicOff, DesktopIcons.Stop).forEach { icon ->
            val android = Regex("pathData=\"(.*?)\"").findAll(Files.readString(drawables.resolve("ic_action_${icon.name}.xml"))).map { addPathNodes(it.groupValues[1]) }.toList()
            assertEquals(icon.name, android, icon.root.map { (it as androidx.compose.ui.graphics.vector.VectorPath).pathData })
        }
    }
}
