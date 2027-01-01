package org.vovchenko.webdavsync.domain.sync

import java.io.FilterInputStream
import java.io.InputStream

/**
 * A byte budget shared by every transfer of a pass (token bucket). Blocking: it is called from
 * the IO thread that moves the bytes, and each wait covers one read, so a cancelled transfer
 * stops within a chunk.
 */
class BandwidthLimiter(
    bytesPerSecond: Long,
    private val nanoTime: () -> Long = System::nanoTime,
    private val sleepNanos: (Long) -> Unit = { nanos -> Thread.sleep(nanos / 1_000_000, (nanos % 1_000_000).toInt()) },
) {
    private val nanosPerByte = 1_000_000_000.0 / bytesPerSecond.coerceAtLeast(1)
    private var nextFree = nanoTime()

    fun acquire(bytes: Int) {
        if (bytes <= 0) return
        val waitNanos = synchronized(this) {
            val now = nanoTime()
            // Unused budget carries over for at most BURST_NANOS, so an idle gap is not a long burst.
            nextFree = maxOf(nextFree, now - BURST_NANOS) + (bytes * nanosPerByte).toLong()
            nextFree - now
        }
        if (waitNanos > 0) sleepNanos(waitNanos)
    }

    companion object {
        private const val BURST_NANOS = 250_000_000L

        /** Null for 0, which means unlimited. */
        fun forKiBps(kibPerSecond: Int): BandwidthLimiter? =
            if (kibPerSecond > 0) BandwidthLimiter(kibPerSecond * 1024L) else null
    }
}

/** Charges every byte read from [input] to [limiter]. */
class ThrottledInputStream(input: InputStream, private val limiter: BandwidthLimiter) : FilterInputStream(input) {
    override fun read(): Int = super.read().also { if (it >= 0) limiter.acquire(1) }

    override fun read(b: ByteArray, off: Int, len: Int): Int = super.read(b, off, len).also { if (it > 0) limiter.acquire(it) }
}

fun InputStream.throttled(limiter: BandwidthLimiter?): InputStream =
    if (limiter == null) this else ThrottledInputStream(this, limiter)
