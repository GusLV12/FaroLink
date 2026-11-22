package com.farolink.app.ui

import java.nio.ByteBuffer
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test

class YuvPlaneCopierTest {
    @Test fun copiesPaddedRowsWithoutMovingOriginalPositions() {
        val source = ByteBuffer.wrap(byteArrayOf(9, 1, 2, 0, 3, 4)).apply { position(1) }
        val result = ByteArray(8) { 7 }
        val target = ByteBuffer.wrap(result).apply { position(2) }
        YuvPlaneCopier.copy(source, 3, 1, target, 3, 1, 2, 2)
        assertArrayEquals(byteArrayOf(7, 7, 1, 2, 7, 3, 4, 7), result)
        assertEquals(1, source.position()); assertEquals(2, target.position())
    }

    @Test fun copiesInterleavedChromaWithoutOverwritingOtherComponent() {
        val source = ByteBuffer.wrap(byteArrayOf(1, 99, 2, 0, 3, 99, 4))
        val result = ByteArray(8) { 42 }
        YuvPlaneCopier.copy(source, 4, 2, ByteBuffer.wrap(result), 4, 2, 2, 2)
        assertArrayEquals(byteArrayOf(1, 42, 2, 42, 3, 42, 4, 42), result)
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsTruncatedPlane() {
        YuvPlaneCopier.copy(ByteBuffer.allocate(3), 2, 1, ByteBuffer.allocate(4), 2, 1, 2, 2)
    }
}
