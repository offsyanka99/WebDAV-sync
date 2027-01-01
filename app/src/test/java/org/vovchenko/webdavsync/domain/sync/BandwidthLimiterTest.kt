package org.vovchenko.webdavsync.domain.sync

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test
import java.io.ByteArrayInputStream

class BandwidthLimiterTest {

    private var now = 0L
    private val sleeps = mutableListOf<Long>()
    private fun limiter(bytesPerSecond: Long) = BandwidthLimiter(
        bytesPerSecond,
        nanoTime = { now },
        sleepNanos = { nanos ->
            sleeps += nanos
            now += nanos
        },
    )

    @Test
    fun `bytes are paced to the configured rate`() {
        val limiter = limiter(1_000)
        limiter.acquire(500)
        limiter.acquire(500)
        assertEquals(listOf(500_000_000L, 500_000_000L), sleeps)
    }

    @Test
    fun `an idle gap earns only a short burst`() {
        val limiter = limiter(1_000)
        limiter.acquire(1_000)
        sleeps.clear()
        now += 10_000_000_000L
        limiter.acquire(1_000)
        assertEquals(listOf(750_000_000L), sleeps)
    }

    @Test
    fun `nothing read means no wait`() {
        val limiter = limiter(1_000)
        limiter.acquire(0)
        limiter.acquire(-1)
        assertEquals(emptyList<Long>(), sleeps)
    }

    @Test
    fun `throttled stream passes the bytes through and charges them`() {
        val data = ByteArray(2_048) { it.toByte() }
        val read = ByteArrayInputStream(data).throttled(limiter(1_024)).use { it.readBytes() }
        assertArrayEquals(data, read)
        assertEquals(2_000_000_000L, sleeps.sum())
    }

    @Test
    fun `zero means unlimited`() {
        assertNull(BandwidthLimiter.forKiBps(0))
        assertNull(BandwidthLimiter.forKiBps(-5))
        assertNotNull(BandwidthLimiter.forKiBps(256))
        val input = ByteArrayInputStream(ByteArray(1))
        assertSame(input, input.throttled(null))
    }
}
