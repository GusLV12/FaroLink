package com.farolink.protocol

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant

class PairingTest {
    @Test fun `ticket is valid once only`() {
        val registry = PairingTicketRegistry()
        val ticket = registry.issue("desktop-key".encodeToByteArray())
        assertTrue(registry.consume(ticket))
        assertFalse(registry.consume(ticket))
    }

    @Test fun `tampered qr is rejected`() {
        val registry = PairingTicketRegistry()
        val ticket = registry.issue("desktop-key".encodeToByteArray())
        val raw = PairingQr.encode(ticket)
        assertTrue(PairingQr.decode(raw.dropLast(2) + "zz") is QrValidation.Invalid)
    }

    @Test fun `expired qr is rejected`() {
        val expired = PairingTicket("9c5f1db5-a64b-4d7f-9d8c-25142e44b304", "a".repeat(43), 1, "a".repeat(64))
        assertTrue(PairingQr.decode(PairingQr.encode(expired), Instant.ofEpochSecond(2)) is QrValidation.Invalid)
    }

    @Test fun `ticket is refused by the desktop once it expires`() {
        var now = Instant.ofEpochSecond(1_000)
        val clock = object : java.time.Clock() {
            override fun getZone(): java.time.ZoneId = java.time.ZoneOffset.UTC
            override fun withZone(zone: java.time.ZoneId) = this
            override fun instant() = now
        }
        val registry = PairingTicketRegistry(clock)
        val valid = registry.issue("desktop-key".encodeToByteArray())
        now = now.plusSeconds(299)
        assertTrue(registry.consume(valid))
        val expired = registry.issue("desktop-key".encodeToByteArray())
        now = now.plusSeconds(300)
        assertFalse(registry.consume(expired))
    }

    @Test fun `fingerprint mismatch consumes the ticket`() {
        val registry = PairingTicketRegistry()
        val ticket = registry.issue("desktop-key".encodeToByteArray())
        assertFalse(registry.consume(ticket.copy(desktopFingerprint = "b".repeat(64))))
        assertFalse(registry.consume(ticket))
    }
}
