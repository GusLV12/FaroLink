package com.farolink.protocol

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SessionStateTest {
    @Test fun `video needs explicit approval`() {
        val awaiting = SessionReducer.reduce(SessionState.USB_CONNECTED, SessionEvent.RequestAuthorization)
        assertEquals(SessionState.AWAITING_APPROVAL, awaiting)
        assertFalse(SessionReducer.mayOpenCamera(awaiting))
        assertEquals(SessionState.FAILED, SessionReducer.reduce(awaiting, SessionEvent.StartVideo))
    }

    @Test fun `rejection can never send video`() {
        val rejected = SessionReducer.reduce(SessionState.AWAITING_APPROVAL, SessionEvent.Reject)
        assertEquals(SessionState.REJECTED, rejected)
        assertFalse(SessionReducer.maySendVideo(rejected))
    }

    @Test fun `disconnect is terminal for media`() {
        val disconnected = SessionReducer.reduce(SessionState.TRANSMITTING, SessionEvent.TransportLost)
        assertEquals(SessionState.DISCONNECTED, disconnected)
        assertFalse(SessionReducer.mayOpenCamera(disconnected))
    }

    @Test fun `approved session may transmit after explicit start`() {
        val approved = SessionReducer.reduce(SessionState.AWAITING_APPROVAL, SessionEvent.Permit)
        assertTrue(SessionReducer.mayOpenCamera(approved))
        assertEquals(SessionState.TRANSMITTING, SessionReducer.reduce(approved, SessionEvent.StartVideo))
    }
}
