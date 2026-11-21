package com.farolink.protocol

/** States are deliberately shared so neither endpoint can send video before consent. */
enum class SessionState {
    UNPAIRED,
    QR_VALIDATED,
    USB_CONNECTED,
    AWAITING_APPROVAL,
    APPROVED,
    REJECTED,
    TRANSMITTING,
    DISCONNECTED,
    FAILED,
}

sealed interface SessionEvent {
    data object QrValidated : SessionEvent
    data object UsbAttached : SessionEvent
    data object RequestAuthorization : SessionEvent
    data object Permit : SessionEvent
    data object Reject : SessionEvent
    data object StartVideo : SessionEvent
    data object Stop : SessionEvent
    data object TransportLost : SessionEvent
    data object SecurityFailure : SessionEvent
}

object SessionReducer {
    fun reduce(current: SessionState, event: SessionEvent): SessionState = when (event) {
        SessionEvent.QrValidated -> if (current == SessionState.UNPAIRED) SessionState.QR_VALIDATED else SessionState.FAILED
        SessionEvent.UsbAttached -> if (current == SessionState.QR_VALIDATED) SessionState.USB_CONNECTED else SessionState.FAILED
        SessionEvent.RequestAuthorization -> if (current == SessionState.USB_CONNECTED) SessionState.AWAITING_APPROVAL else SessionState.FAILED
        SessionEvent.Permit -> if (current == SessionState.AWAITING_APPROVAL) SessionState.APPROVED else SessionState.FAILED
        SessionEvent.Reject -> if (current == SessionState.AWAITING_APPROVAL) SessionState.REJECTED else SessionState.FAILED
        SessionEvent.StartVideo -> if (current == SessionState.APPROVED) SessionState.TRANSMITTING else SessionState.FAILED
        SessionEvent.Stop -> when (current) {
            SessionState.REJECTED, SessionState.FAILED, SessionState.DISCONNECTED -> current
            else -> SessionState.DISCONNECTED
        }
        SessionEvent.TransportLost -> SessionState.DISCONNECTED
        SessionEvent.SecurityFailure -> SessionState.FAILED
    }

    fun mayOpenCamera(state: SessionState): Boolean = state == SessionState.APPROVED || state == SessionState.TRANSMITTING

    fun maySendVideo(state: SessionState): Boolean = state == SessionState.TRANSMITTING
}
