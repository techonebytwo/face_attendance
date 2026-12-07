package com.faceattendance.kiosk.core.time

import android.os.SystemClock
import java.time.Instant
import java.time.ZoneId
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Abstraction over wall-clock and monotonic time so that business rules and clock-tamper
 * detection are deterministic in tests.
 */
interface AppClock {
    /** Wall clock, UTC epoch milliseconds. */
    fun nowUtcMillis(): Long
    /** Monotonic time since boot including deep sleep (SystemClock.elapsedRealtime). */
    fun elapsedRealtimeMillis(): Long
    fun zone(): ZoneId
    fun now(): Instant = Instant.ofEpochMilli(nowUtcMillis())
}

@Singleton
class SystemAppClock @Inject constructor() : AppClock {
    override fun nowUtcMillis(): Long = System.currentTimeMillis()
    override fun elapsedRealtimeMillis(): Long = SystemClock.elapsedRealtime()
    override fun zone(): ZoneId = ZoneId.systemDefault()
}

/** Mutable clock for tests and the developer spoof-test mode. */
class FakeClock(
    var wallMillis: Long = 1_700_000_000_000L,
    var elapsedMillis: Long = 10_000L,
    var zoneId: ZoneId = ZoneId.of("Asia/Kolkata"),
) : AppClock {
    override fun nowUtcMillis() = wallMillis
    override fun elapsedRealtimeMillis() = elapsedMillis
    override fun zone(): ZoneId = zoneId
    fun advance(ms: Long) { wallMillis += ms; elapsedMillis += ms }
}
