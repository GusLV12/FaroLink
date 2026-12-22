package com.farolink.desktop

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.nio.file.Path
import java.util.concurrent.TimeUnit

class SingleInstanceTest {
    @get:Rule val folder = TemporaryFolder()

    @Test fun secondInstanceIsRejectedUntilTheFirstCloses() {
        val file = folder.root.toPath().resolve("nested/instance.lock")
        val first = SingleInstance.acquire(file)
        assertNotNull(first)
        assertNull(SingleInstance.acquire(file))
        first!!.close()
        SingleInstance.acquire(file).use { assertNotNull(it) }
    }

    @Test fun anotherProcessIsDetectedAndItsLockEndsWithIt() {
        val file = folder.root.toPath().resolve("instance.lock")
        val classpath = listOf(SingleInstance::class.java, SingleInstanceHolder::class.java, Unit::class.java)
            .map { File(it.protectionDomain.codeSource.location.toURI()).path }.distinct().joinToString(File.pathSeparator)
        val process = ProcessBuilder(Path.of(System.getProperty("java.home"), "bin", "java").toString(), "-cp", classpath,
            SingleInstanceHolder::class.java.name, file.toString()).redirectErrorStream(true).start()
        try {
            assertEquals("locked", process.inputStream.bufferedReader().readLine())
            assertNull(SingleInstance.acquire(file))
            process.destroyForcibly()
            assertTrue(process.waitFor(10, TimeUnit.SECONDS))
            // Windows may release the lock of a terminated process slightly after it exits.
            val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5)
            var next = SingleInstance.acquire(file)
            while (next == null && System.nanoTime() < deadline) { Thread.sleep(50); next = SingleInstance.acquire(file) }
            next.use { assertNotNull(it) }
        } finally { process.destroyForcibly() }
    }

    @Test fun unusableLocationDoesNotPreventOpening() {
        val parent = folder.newFile("not-a-directory").toPath()
        SingleInstance.acquire(parent.resolve("instance.lock")).use { assertNotNull(it) }
        SingleInstance.acquire(null).use { assertNotNull(it) }
    }
}

/** Holds the lock in a separate process until it is terminated. */
internal object SingleInstanceHolder {
    @JvmStatic fun main(args: Array<String>) {
        val instance = SingleInstance.acquire(Path.of(args.single()))
        println(if (instance == null) "busy" else "locked")
        Thread.sleep(30_000)
        instance?.close()
    }
}
