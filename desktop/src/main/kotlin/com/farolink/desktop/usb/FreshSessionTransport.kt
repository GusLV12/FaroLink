package com.farolink.desktop.usb

import com.farolink.protocol.DuplexTransport

/**
 * If Desktop closed during a transmission, the phone still holds encrypted bytes of that session and delivers them to the
 * next one. Skips everything before the TLS greeting of the phone, which always speaks first. It only decides where to
 * start: TLS still verifies who is there.
 *
 * A phone that gave up waiting leaves its greeting there too, and answering that one ends the new session. The phone says
 * nothing more until it is answered, so the last greeting before a short silence is the one that counts.
 */
internal class FreshSessionTransport(private val inner: DuplexTransport, private val silenceMillis: Long = 200) : DuplexTransport {
    private var started = false
    /** The end of the previous read, in case the greeting was split. */
    private var tail = ByteArray(0)
    /** The latest greeting and what followed it, held until the phone falls silent. */
    private var greeting: ByteArray? = null
    private var heardAt = 0L
    /** What did not fit in the last read. */
    private var ready = ByteArray(0)

    override fun read(destination: ByteArray): Int {
        if (ready.isNotEmpty()) return deliver(ready, destination)
        val count = inner.read(destination)
        if (started || count < 0) return count
        val held = greeting
        if (count == 0) {
            if (held == null || System.nanoTime() - heardAt < silenceMillis * 1_000_000) return 0
            started = true; greeting = null
            return deliver(held, destination)
        }
        heardAt = System.nanoTime()
        val seen = (held ?: tail) + destination.copyOf(count)
        val start = (seen.size - GREETING downTo 0).firstOrNull { greets(seen, it) }
        if (start == null) tail = seen.copyOfRange(maxOf(0, seen.size - GREETING + 1), seen.size)
        else { greeting = seen.copyOfRange(start, seen.size); tail = ByteArray(0) }
        return 0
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
