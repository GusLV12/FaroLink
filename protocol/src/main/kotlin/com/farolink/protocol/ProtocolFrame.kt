package com.farolink.protocol

import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.EOFException

internal const val PROTOCOL_VERSION: Byte = 4
private const val MAX_PAYLOAD_BYTES = 64 * 1024

enum class FrameType(val code: Byte) {
    HELLO(1),
    PAIRING_PROOF(2),
    AUTHORIZATION_REQUEST(3),
    AUTHORIZATION_RESULT(4),
    VIDEO_CONFIG(5),
    VIDEO_DATA(6),
    STOP(7),
    ERROR(8),
    HEARTBEAT(9),
    STREAM_STARTED(10),
    PAIRED(11),
    VIDEO_CONFIG_RESULT(12), VIDEO_CONFIG_READY(13),
    AUDIO_DEVICES_REQUEST(14), AUDIO_DEVICES(15), AUDIO_SELECT(16), AUDIO_DATA(17), AUDIO_LOST(18), CLOCK_PING(19), CLOCK_PONG(20), PEER_INFO(21);

    companion object {
        fun from(code: Byte): FrameType? = entries.firstOrNull { it.code == code }
    }
}

data class ProtocolFrame(val type: FrameType, val payload: ByteArray = byteArrayOf())

/** Framing only. The caller must use an authenticated TLS 1.3 stream before this codec. */
object ProtocolFrameCodec {
    fun write(output: DataOutputStream, frame: ProtocolFrame) {
        require(frame.payload.size <= MAX_PAYLOAD_BYTES) { "Payload exceeds protocol limit" }
        output.writeByte(PROTOCOL_VERSION.toInt())
        output.writeByte(frame.type.code.toInt())
        output.writeInt(frame.payload.size)
        output.write(frame.payload)
        output.flush()
    }

    fun read(input: DataInputStream): ProtocolFrame {
        val version = try {
            input.readByte()
        } catch (_: EOFException) {
            throw ProtocolViolation("Transport closed")
        }
        if (version != PROTOCOL_VERSION) throw ProtocolViolation("Versión incompatible. Actualiza FaroLink en Android y Desktop.")
        val type = FrameType.from(input.readByte()) ?: throw ProtocolViolation("Unknown frame type")
        val size = input.readInt()
        if (size < 0 || size > MAX_PAYLOAD_BYTES) throw ProtocolViolation("Invalid frame length")
        return ProtocolFrame(type, ByteArray(size).also(input::readFully))
    }
}

class ProtocolViolation(message: String) : SecurityException(message)
