package com.farolink.protocol

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class UvcCompatibilityPolicyTest {
    @Test fun `android versions prior to 14 cannot offer uvc guidance`() {
        assertEquals(UvcCompatibility.UnsupportedAndroid(30), UvcCompatibilityPolicy.evaluate(30))
    }

    @Test fun `android 14 is eligible but still needs OEM support`() {
        assertTrue(UvcCompatibilityPolicy.evaluate(34) is UvcCompatibility.Available)
    }
}
