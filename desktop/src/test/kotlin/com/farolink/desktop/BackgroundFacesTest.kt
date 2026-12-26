package com.farolink.desktop

import org.junit.Assert.*
import org.junit.Test
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong

class BackgroundFacesTest {
    private val now = AtomicLong(5_000)
    private val frame = detailedFrame()
    private val looks = LinkedBlockingQueue<Unit>()
    private fun finder(faces: Int = 1) = object : FaceFinder {
        override fun find(image: UprightImage): List<Face> { looks.add(Unit); return List(faces) { Face(16f, 12f, 32f, 24f, .9f, FloatArray(10)) } }
        override fun close() = Unit
    }
    private fun BackgroundFaces.await(check: (List<FaceMark>?) -> Boolean): List<FaceMark>? {
        repeat(500) { val seen = near(frame, 0); if (check(seen)) return seen; Thread.sleep(10) }
        throw AssertionError("nothing found")
    }

    @Test fun `nothing is confirmed until the first look and then the face has its place`() {
        BackgroundFaces({ finder() }, clock = now::get).use { faces ->
            assertEquals(emptyList<FaceMark>(), faces.near(frame, 0))
            assertEquals(FaceMark(.25f, .25f, .5f, .5f, null), faces.await { !it.isNullOrEmpty() }!!.single())
        }
    }

    @Test fun `it looks only now and then`() {
        BackgroundFaces({ finder() }, clock = now::get).use { faces ->
            faces.await { !it.isNullOrEmpty() }
            repeat(10) { now.addAndGet(33); faces.near(frame, 0) }
            looks.clear(); now.addAndGet(100); faces.near(frame, 0)
            assertNotNull(looks.poll(5, TimeUnit.SECONDS)); assertNull(looks.poll(100, TimeUnit.MILLISECONDS))
        }
    }

    @Test fun `after a pause the old faces are forgotten`() {
        BackgroundFaces({ finder() }, clock = now::get).use { faces ->
            faces.await { !it.isNullOrEmpty() }
            now.addAndGet(5_000)
            assertEquals(emptyList<FaceMark>(), faces.near(frame, 0))
        }
    }

    @Test fun `without the model the background goes on alone`() {
        val log = LinkedBlockingQueue<String>()
        BackgroundFaces({ throw UnsatisfiedLinkError("library") }, clock = now::get, log = log::add).use { faces ->
            assertNull(faces.await { it == null })
            assertTrue("UnsatisfiedLinkError" in log.poll(5, TimeUnit.SECONDS)!!)
        }
    }
}
