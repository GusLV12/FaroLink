package com.farolink.app.usb

import android.os.ParcelFileDescriptor
import android.system.Os
import com.farolink.protocol.DuplexTransport
import java.io.IOException
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/** Accessory drivers may ignore O_NONBLOCK. Keep a read posted independently of writes. */
class AndroidAccessoryTransport(private val descriptor: ParcelFileDescriptor) : DuplexTransport {
    private val closed = AtomicBoolean(false)
    private val received = ArrayBlockingQueue<ByteArray>(8)
    @Volatile private var failure: IOException? = null
    private val reader = Thread({
        try {
            val buffer = ByteArray(65536)
            while (!closed.get()) {
                val count = Os.read(descriptor.fileDescriptor, buffer, 0, buffer.size)
                if (count <= 0) throw IOException("USB desconectado")
                received.put(buffer.copyOf(count))
            }
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
        } catch (e: Exception) {
            if (!closed.get()) failure = IOException("Lectura USB interrumpida", e)
        }
    }, "farolink-usb-reader").apply { isDaemon = true; start() }

    override fun read(destination: ByteArray): Int = read(destination, 20)
    override fun read(destination: ByteArray, timeoutMillis: Long): Int {
        require(destination.size >= 65536)
        if (closed.get()) return -1
        val data = received.poll(timeoutMillis.coerceIn(1, 20), TimeUnit.MILLISECONDS)
        if (data != null) { data.copyInto(destination); return data.size }
        failure?.let { throw it }
        return 0
    }
    override fun write(bytes: ByteArray) {
        var offset = 0
        while (offset < bytes.size) {
            if (closed.get()) throw IOException("USB cerrado")
            val count = Os.write(descriptor.fileDescriptor, bytes, offset, minOf(16384, bytes.size - offset))
            if (count <= 0) throw IOException("Escritura USB sin avance")
            offset += count
        }
    }
    override fun close() {
        if (closed.compareAndSet(false, true)) {
            reader.interrupt()
            descriptor.close()
            received.clear()
        }
    }
}
