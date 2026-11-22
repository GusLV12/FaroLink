package com.farolink.app

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.farolink.protocol.VideoProfile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class CameraProfileDiscoveryTest {
    @Test fun reportedCandidatesAreBoundedAndUnique() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        for (facing in CameraFacing.entries) {
            val profiles = CameraProfileDiscovery.candidates(context, facing)
            assertEquals(profiles.size, profiles.distinct().size)
            assertTrue(profiles.all { it.width to it.height in VideoProfile.SUPPORTED_SIZES && it.fps in VideoProfile.SUPPORTED_RATES })
            assertTrue(profiles.all { CameraProfileDiscovery.encoderFor(it) != null })
        }
    }
}
