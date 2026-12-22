package com.farolink.desktop

import java.io.IOException
import java.nio.channels.FileChannel
import java.nio.channels.OverlappingFileLockException
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardOpenOption

/**
 * Held while Desktop runs, because a second window cannot share the virtual camera or the USB session.
 * The operating system releases the lock if the process ends unexpectedly, so a leftover file never blocks.
 */
internal class SingleInstance private constructor(private val channel: FileChannel?) : AutoCloseable {
    override fun close() { channel?.close() }

    companion object {
        /** Returns null only when another instance holds the lock; a storage problem must not prevent opening. */
        fun acquire(file: Path? = defaultFile()): SingleInstance? {
            if (file == null) return SingleInstance(null)
            var channel: FileChannel? = null
            return try {
                Files.createDirectories(file.parent)
                channel = FileChannel.open(file, StandardOpenOption.CREATE, StandardOpenOption.WRITE)
                if (channel.tryLock() != null) SingleInstance(channel) else { channel.close(); null }
            } catch (_: OverlappingFileLockException) {
                channel?.close(); null
            } catch (_: IOException) {
                runCatching { channel?.close() }; SingleInstance(null)
            }
        }

        private fun defaultFile(): Path? = System.getenv("LOCALAPPDATA")?.let { Path.of(it, "FaroLink", "desktop-instance.lock") }
    }
}
