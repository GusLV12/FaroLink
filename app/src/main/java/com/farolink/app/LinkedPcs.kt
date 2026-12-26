package com.farolink.app

import java.util.Base64

/** A PC that this phone may connect to. [pin] is the fingerprint of its key: the name is only a label. */
data class LinkedPc(val pin: String, val name: String, val key: String = "")

/** Pure rules for the list of linked PCs, kept apart from Android so they can be unit tested. */
internal object LinkedPcs {
    const val MAX_NAME = 48
    private val fingerprint = Regex("[0-9a-f]{64}")

    fun encode(pcs: List<LinkedPc>): String = pcs.joinToString("\n") {
        "${it.pin}|${it.key}|${Base64.getEncoder().encodeToString(it.name.toByteArray(Charsets.UTF_8))}"
    }

    /** An entry that cannot be read is left out: a damaged fingerprint must never be used to connect. */
    fun decode(stored: String): List<LinkedPc> = stored.lines().mapNotNull { line ->
        val parts = line.split('|')
        if (parts.size != 3 || !fingerprint.matches(parts[0])) return@mapNotNull null
        val name = runCatching { String(Base64.getDecoder().decode(parts[2]), Charsets.UTF_8) }.getOrNull()
        name?.takeIf(String::isNotBlank)?.let { LinkedPc(parts[0], it, parts[1]) }
    }.distinctBy(LinkedPc::pin)

    /** Up to 0.2.18 the phone kept a single PC under its own keys. */
    fun load(stored: String?, oldPin: String?, oldKey: String?): List<LinkedPc> = when {
        stored != null -> decode(stored)
        oldPin != null && fingerprint.matches(oldPin) -> link(emptyList(), oldPin, oldKey.orEmpty())
        else -> emptyList()
    }

    /** Linking a known PC again keeps its place and its name. */
    fun link(pcs: List<LinkedPc>, pin: String, key: String): List<LinkedPc> =
        if (pcs.any { it.pin == pin }) pcs.map { if (it.pin == pin) it.copy(key = key) else it }
        else pcs + LinkedPc(pin, freeName(pcs), key)

    fun rename(pcs: List<LinkedPc>, pin: String, name: String): List<LinkedPc> {
        val value = name.trim().take(MAX_NAME)
        return if (value.isEmpty()) pcs else pcs.map { if (it.pin == pin) it.copy(name = value) else it }
    }

    fun forget(pcs: List<LinkedPc>, pin: String): List<LinkedPc> = pcs.filterNot { it.pin == pin }

    private fun freeName(pcs: List<LinkedPc>): String =
        generateSequence(1) { it + 1 }.map { "PC $it" }.first { name -> pcs.none { it.name == name } }
}
