package com.farolink.desktop.usb

import com.farolink.protocol.DuplexTransport

/**
 * If Desktop closed during a transmission, the phone still holds encrypted bytes of that session and delivers them to the
 * next one. Skips everything before the TLS greeting of the phone, which always speaks first. It only decides where to
 * start: TLS still verifies who is there.
 */
internal class FreshSessionTransport(private val inner: DuplexTransport) : DuplexTransport {
    private var started = false
    /** The end of the previous read, in case the greeting was split. */
    private var tail = ByteArray(0)
    /** What did not fit in the last read. */
    private var ready = ByteArray(0)

    override fun read(destination: ByteArray): Int {
        if (ready.isNotEmpty()) return deliver(ready, destination)
        val count = inner.read(destination)
        if (started || count <= 0) return count
        val seen = tail + destination.copyOf(count)
        val start = (0..seen.size - GREETING).firstOrNull { greets(seen, it) }
        if (start == null) { tail = seen.copyOfRange(maxOf(0, seen.size - GREETING + 1), seen.size); return 0 }
        started = true; tail = ByteArray(0)
        return deliver(seen.copyOfRange(start, seen.size), destination)
    }
    override fun write(bytes: ByteArray) = inner.write(bytes)
    override fun close() = inner.close()

    private fun deliver(bytes: ByteArray, destination: ByteArray): Int {
        val count = minOf(bytes.size, destination.size)
        bytes.copyInto(destination, 0, 0, count)
        ready = bytes.copyOfRange(count, bytes.size)
        return count
    }

    internal companion object {
        private const val GREETING = 11

        /** A handshake record that holds exactly one ClientHello: encrypted data has practically no chance of imitating it. */
        fun greets(bytes: ByteArray, at: Int): Boolean {
            fun byte(i: Int) = bytes[at + i].toInt() and 255
            return byte(0) == 0x16 && byte(1) == 3 && byte(2) in 1..3 && byte(5) == 1 && byte(6) == 0 && byte(9) == 3 && byte(10) == 3 &&
                (byte(3) shl 8 or byte(4)) == (byte(7) shl 8 or byte(8)) + 4
        }
    }
}
