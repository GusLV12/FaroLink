package com.farolink.protocol

import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.security.SecureRandom
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.util.Base64
import java.util.UUID

const val FAROLINK_QR_VERSION = 2
private const val QR_MAX_BYTES = 4096

data class PairingTicket(
    val sessionId: String,
    val token: String,
    val expiresAtEpochSeconds: Long,
    val desktopFingerprint: String,
)

sealed interface QrValidation {
    data class Valid(val ticket: PairingTicket) : QrValidation
    data class Invalid(val reason: String) : QrValidation
}

object PairingQr {
    fun encode(ticket: PairingTicket): String {
        val value = listOf(
            "farolink",
            FAROLINK_QR_VERSION.toString(),
            ticket.sessionId,
            ticket.token,
            ticket.expiresAtEpochSeconds.toString(),
            ticket.desktopFingerprint,
        ).joinToString("|")
        return Base64.getUrlEncoder().withoutPadding().encodeToString(value.toByteArray(StandardCharsets.UTF_8))
    }

    fun decode(raw: String, now: Instant = Instant.now()): QrValidation {
        if (raw.length > QR_MAX_BYTES) return QrValidation.Invalid("QR demasiado largo")
        val parts = runCatching {
            String(Base64.getUrlDecoder().decode(raw), StandardCharsets.UTF_8).split('|')
        }.getOrElse { return QrValidation.Invalid("QR no válido") }
        if (parts.size != 6 || parts[0] != "farolink" || parts[1] != FAROLINK_QR_VERSION.toString()) {
            return QrValidation.Invalid("Formato o versión no admitidos")
        }
        val expires = parts[4].toLongOrNull() ?: return QrValidation.Invalid("Vencimiento inválido")
        if (now.epochSecond >= expires) return QrValidation.Invalid("QR vencido")
        if (expires > now.epochSecond + 300) return QrValidation.Invalid("Vigencia QR inválida")
        if (!parts[2].isUuid() || parts[3].length !in 32..128 || !parts[5].isSha256Hex()) {
            return QrValidation.Invalid("Campos de seguridad inválidos")
        }
        return QrValidation.Valid(PairingTicket(parts[2], parts[3], expires, parts[5]))
    }

    private fun String.isUuid(): Boolean = runCatching { UUID.fromString(this) }.isSuccess
    private fun String.isSha256Hex(): Boolean = matches(Regex("[0-9a-f]{64}"))
}

/** Stable display and lookup value derived locally from verified key material. */
object KeyFingerprints {
    fun sha256(value: ByteArray): String = MessageDigest.getInstance("SHA-256")
        .digest(value).joinToString("") { "%02x".format(it) }
}

/** One-time token registry owned by the desktop endpoint. Never persist its contents. */
class PairingTicketRegistry(
    private val clock: Clock = Clock.systemUTC(),
    private val ttl: Duration = Duration.ofMinutes(5),
    private val random: SecureRandom = SecureRandom(),
) {
    private val openTickets = mutableMapOf<String, PairingTicket>()

    @Synchronized
    fun issue(desktopPublicKey: ByteArray): PairingTicket {
        openTickets.clear()
        purgeExpired()
        val ticket = PairingTicket(
            sessionId = UUID.randomUUID().toString(),
            token = randomToken(),
            expiresAtEpochSeconds = clock.instant().plus(ttl).epochSecond,
            desktopFingerprint = KeyFingerprints.sha256(desktopPublicKey),
        )
        openTickets[ticket.sessionId] = ticket
        return ticket
    }

    /** Consumes before comparing to make replay attempts permanently invalid. */
    @Synchronized
    fun consume(candidate: PairingTicket): Boolean {
        purgeExpired()
        val expected = openTickets.remove(candidate.sessionId) ?: return false
        return expected.expiresAtEpochSeconds > clock.instant().epochSecond &&
            expected.expiresAtEpochSeconds == candidate.expiresAtEpochSeconds &&
            constantTimeEquals(expected.token, candidate.token) &&
            constantTimeEquals(expected.desktopFingerprint, candidate.desktopFingerprint)
    }

    @Synchronized
    private fun purgeExpired() {
        val now = clock.instant().epochSecond
        openTickets.entries.removeIf { it.value.expiresAtEpochSeconds <= now }
    }

    @Synchronized fun invalidate() { openTickets.clear() }

    private fun randomToken(): String {
        val bytes = ByteArray(32)
        random.nextBytes(bytes)
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)
    }

    private fun constantTimeEquals(left: String, right: String): Boolean =
        MessageDigest.isEqual(left.toByteArray(StandardCharsets.UTF_8), right.toByteArray(StandardCharsets.UTF_8))
}

data class PairedDevice(
    val id: String,
    val displayName: String,
    val publicKeyFingerprint: String,
    val automaticallyApprove: Boolean = false,
    val publicKeyBase64: String = "",
)

interface SecurePairingStore {
    fun loadDevices(): List<PairedDevice>
    fun saveDevices(devices: List<PairedDevice>)
}
