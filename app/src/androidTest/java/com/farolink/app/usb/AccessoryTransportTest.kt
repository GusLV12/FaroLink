package com.farolink.app.usb

import android.os.ParcelFileDescriptor
import android.system.Os
import android.system.OsConstants
import java.io.FileDescriptor
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test

class AccessoryTransportTest {
    /** Packets keep their limits, as USB transfers do. */
    @Test fun aGreetingFromAnotherProgramDoesNotReachTheSession() {
        val pc = FileDescriptor(); val phone = FileDescriptor()
        Os.socketpair(OsConstants.AF_UNIX, OsConstants.SOCK_SEQPACKET, 0, pc, phone)
        val transport = AndroidAccessoryTransport(ParcelFileDescriptor.dup(phone))
        try {
            val first = byteArrayOf(0x17, 3, 3, 0, 1, 7); val second = byteArrayOf(0x17, 3, 3, 0, 1, 9)
            for (packet in listOf(first, "KELOCUBE_MIRR_004\u0000".toByteArray(), second)) Os.write(pc, packet, 0, packet.size)
            assertArrayEquals(first, transport.next())
            assertArrayEquals(second, transport.next())
            assertEquals(0, transport.read(ByteArray(65536)))
        } finally { transport.close(); Os.close(phone); Os.close(pc) }
    }

    private fun AndroidAccessoryTransport.next(): ByteArray {
        val buffer = ByteArray(65536)
        repeat(100) { val count = read(buffer); if (count > 0) return buffer.copyOf(count) }
        error("No llegaron datos")
    }
}
