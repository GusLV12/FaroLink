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

    @Test fun `Android launcher icon matches the brand colors and stays in the safe zone`() {
        val drawables = listOf(Path.of("app/src/main/res/drawable"), Path.of("../app/src/main/res/drawable")).first(Files::exists)
        val foreground = Files.readString(drawables.resolve("ic_launcher_foreground.xml"))
        val image = AppIcon.render(256)
        fun color(x: Int, y: Int) = "#%06X".format(image.getRGB(x, y) and 0xffffff)
        assertTrue(Files.readString(drawables.resolve("ic_launcher_background.xml")).contains(color(128, 230)))
        assertTrue(foreground.contains(color(190, 68)))
        // Launchers may crop everything outside a 66 dp circle centered in the 108 dp canvas.
        val paths = Regex("<path (.*?)/>").findAll(foreground).map { it.groupValues[1] }.toList()
        assertEquals(3, paths.size)
        paths.forEach { path ->
            val stroke = Regex("strokeWidth=\"(.*?)\"").find(path)?.groupValues?.get(1)?.toFloat() ?: 0f
            val measure = androidx.compose.ui.graphics.PathMeasure()
            measure.setPath(androidx.compose.ui.graphics.vector.PathParser().parsePathString(Regex("pathData=\"(.*?)\"").find(path)!!.groupValues[1]).toPath(), true)
            for (i in 0..100) {
                val point = measure.getPosition(measure.length * i / 100)
                assertTrue("$point", kotlin.math.hypot(point.x - 54f, point.y - 54f) + stroke / 2 <= 33f)
            }
        }
    }
}
