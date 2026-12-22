package com.farolink.desktop

import java.time.LocalTime
import java.time.format.DateTimeFormatter

/**
 * Recent connection events, kept only in memory so a freeze or disconnection can be explained afterwards.
 * It never holds images, audio, keys, fingerprints or the phone's name.
 */
internal class ConnectionLog(
    private val capacity: Int = 200,
    private val home: String = System.getProperty("user.home").orEmpty(),
    private val time: () -> LocalTime = LocalTime::now,
) {
    private val lines = ArrayDeque<String>()
    @Synchronized fun add(event: String) {
        // Windows errors can quote a path, which would reveal the user name.
        val text = (if (home.isBlank()) event else event.replace(home, "~", ignoreCase = true)).replace(Regex("\\s+"), " ").trim()
        lines += "${time().format(FORMAT)} $text"
        while (lines.size > capacity) lines.removeFirst()
    }
    @Synchronized fun text(): String = if (lines.isEmpty()) "Sin eventos." else lines.joinToString("\n")
    private companion object { val FORMAT: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm:ss.SSS") }
}
