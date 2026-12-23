package com.farolink.app.usb

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ForeignGreetingTest {
    private fun foreign(bytes: ByteArray) = isForeignGreeting(bytes, bytes.size)

    @Test fun `the greeting of SuperDisplay is recognised`() {
        assertTrue(foreign("KELOCUBE_MIRR_004\u0000".toByteArray()))
        assertTrue(foreign("KELOCUBE_MIRR_005\u0000".toByteArray()))
    }

    @Test fun `FaroLink data is never dropped`() {
        assertFalse(foreign(byteArrayOf(0x17, 3, 3, 0, 0x27) + ByteArray(39)))
        assertFalse(foreign("KELOC".toByteArray()))
        assertFalse(foreign("KELOCUBE_MIRR_004".toByteArray() + ByteArray(200)))
        // Bytes left in the buffer by an earlier, longer read do not count.
        assertFalse(isForeignGreeting("KELOCUBE_MIRR_004".toByteArray(), 5))
    }
}
