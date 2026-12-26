package com.farolink.app.ui

import com.farolink.protocol.SessionReducer
import com.farolink.protocol.SessionState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class StartScreenTest {
    @Test fun `the title says that the camera is off while nothing is connecting`() {
        assertEquals("Cámara apagada", startTitle(SessionState.UNPAIRED, null))
        assertEquals("Cámara apagada", startTitle(SessionState.DISCONNECTED, "Casa"))
    }

    @Test fun `the title names the PC being connected`() {
        assertEquals("Conectando con Casa", startTitle(SessionState.AWAITING_APPROVAL, "Casa"))
        assertEquals("Esperando aprobación", startTitle(SessionState.AWAITING_APPROVAL, null))
    }

    @Test fun `a failure is not hidden behind the name of the PC`() {
        assertEquals("Error de seguridad", startTitle(SessionState.FAILED, "Casa"))
        assertEquals("Rechazado", startTitle(SessionState.REJECTED, "Casa"))
    }

    @Test fun `no new attempt can start while the camera may be open`() {
        SessionState.entries.filter(SessionReducer::mayOpenCamera).forEach { assertFalse("$it", it.isIdle()) }
    }
}
