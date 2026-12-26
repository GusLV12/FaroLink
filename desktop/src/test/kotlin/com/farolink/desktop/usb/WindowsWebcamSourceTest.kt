package com.farolink.desktop.usb

import com.farolink.desktop.CameraListener
import com.farolink.desktop.UvcCamera
import java.io.IOException
import java.util.concurrent.*
import org.junit.Assert.*
import org.junit.Test

class WindowsWebcamSourceTest {
    /** Blocks in [read] like a camera that sends nothing, until an image is given or it is cancelled. */
    private class Reader : WebcamReader {
        val events = CopyOnWriteArrayList<String>()
        val images = LinkedBlockingQueue<Any>()
        private var next = 0L
        @Synchronized override fun open(link: String): Long { events += "open $link"; if (link == "busy") throw IOException("en uso"); return ++next }
        override fun read(handle: Long): ByteArray? = when (val item = images.take()) { is ByteArray -> item; "skip" -> null; else -> throw IOException("$item") }
        override fun cancel(handle: Long) { events += "cancel $handle"; images += "cancelled" }
        override fun close(handle: Long) { events += "close $handle" }
    }
    private class Listener : CameraListener {
        val news = LinkedBlockingQueue<String>()
        override fun onVideo(id: Long, rgba: ByteArray, rotation: Int) { news += "$id video ${rgba.size}" }
        override fun onClosed(id: Long, reason: String) { news += "$id closed $reason" }
        fun next(): String? = news.poll(3, TimeUnit.SECONDS)
    }
    private val reader = Reader(); private val listener = Listener(); private val source = WindowsWebcamSource(reader)
    private fun await(condition: () -> Boolean) { val end = System.nanoTime() + 3_000_000_000; while (!condition() && System.nanoTime() < end) Thread.sleep(5); assertTrue("${reader.events}", condition()) }

    @Test fun `images arrive and skipped ones are not reported`() {
        source.open(1, UvcCamera("a", "A"), listener)
        reader.images += "skip"; reader.images += ByteArray(9)
        assertEquals("1 video 9", listener.next())
        source.close(); await { "close 1" in reader.events }
    }
    @Test fun `closing turns off a camera that sends nothing and reports no failure`() {
        source.open(1, UvcCamera("a", "A"), listener); await { reader.events.size == 1 }; Thread.sleep(50)
        source.close(); source.close()
        await { "close 1" in reader.events }; Thread.sleep(50)
        assertEquals(listOf("open a", "cancel 1", "close 1"), reader.events.toList())
        assertTrue(listener.news.isEmpty())
    }
    @Test fun `a lost camera is released before it is reported`() {
        source.open(4, UvcCamera("a", "A"), listener); reader.images += "desconectada"
        assertEquals("4 closed desconectada", listener.next())
        assertTrue("close 1" in reader.events)
    }
    @Test fun `a camera in use says so`() { source.open(2, UvcCamera("busy", "B"), listener); assertEquals("2 closed en uso", listener.next()) }
    @Test fun `the next camera waits until the previous one is off`() {
        source.open(1, UvcCamera("a", "A"), listener); await { reader.events.size == 1 }; Thread.sleep(50)
        source.open(2, UvcCamera("a", "A"), listener); await { reader.events.size == 4 }
        assertEquals(listOf("open a", "cancel 1", "close 1", "open a"), reader.events.toList())
        source.close(); await { "close 2" in reader.events }
    }
}
