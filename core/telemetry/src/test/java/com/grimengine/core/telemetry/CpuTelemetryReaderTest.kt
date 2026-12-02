package com.grimengine.core.telemetry

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import com.grimengine.core.model.ReadingState
import org.junit.Test

class CpuTelemetryReaderTest {
    @Test
    fun parsesAggregateProcStatCounters() {
        val parsed = CpuTelemetryReader.parseAggregateCpuLine(
            "cpu 100 20 30 400 10 5 6 2 0 0"
        )
        assertNotNull(parsed)
        assertEquals(573L, parsed?.total)
        assertEquals(410L, parsed?.idle)
    }

    @Test
    fun rejectsMalformedOrNegativeCounters() {
        assertNull(CpuTelemetryReader.parseAggregateCpuLine("cpu"))
        assertNull(CpuTelemetryReader.parseAggregateCpuLine("cpu 1 2 3"))
        assertNull(CpuTelemetryReader.parseAggregateCpuLine("cpu 1 2 -3 4 5"))
    }

    @Test
    fun calculatesUsageFromCounterDeltas() {
        val previous = CpuCounters(total = 100L, idle = 80L)
        val current = CpuCounters(total = 200L, idle = 130L)
        assertEquals(50.0, CpuTelemetryReader.calculateUsagePercent(previous, current)!!, 0.001)
    }

    @Test
    fun rejectsCounterResetAndImpossibleIdleDelta() {
        assertNull(
            CpuTelemetryReader.calculateUsagePercent(
                CpuCounters(total = 200L, idle = 150L),
                CpuCounters(total = 100L, idle = 80L)
            )
        )
        assertNull(
            CpuTelemetryReader.calculateUsagePercent(
                CpuCounters(total = 100L, idle = 80L),
                CpuCounters(total = 120L, idle = 110L)
            )
        )
    }

    @Test
    fun usageIsBoundedToZeroThroughOneHundred() {
        val idle = CpuTelemetryReader.calculateUsagePercent(
            CpuCounters(total = 100L, idle = 80L),
            CpuCounters(total = 120L, idle = 100L)
        )
        assertEquals(0.0, idle!!, 0.001)
    }
    @Test
    fun acceptsFixedProcStatSampleFromShizukuSource() {
        val reader = CpuTelemetryReader(
            procStatFile = java.io.File("missing-proc-stat-for-test")
        )
        val first = reader.read("cpu 100 0 50 800 0 0 0 0")
        assertEquals("Waiting for a second CPU sample", first.load.reason)

        val second = reader.read("cpu 150 0 70 880 0 0 0 0")
        assertEquals(ReadingState.OBSERVED, second.load.state)
        assertEquals("Shizuku UserService /proc/stat (read-only)", second.load.source)
    }

    @Test
    fun malformedShizukuSampleNeverProducesCpuLoad() {
        val reader = CpuTelemetryReader(
            procStatFile = java.io.File("missing-proc-stat-for-test")
        )
        val result = reader.read("not-a-cpu-counter")
        assertEquals(ReadingState.UNAVAILABLE, result.load.state)
        assertNull(result.load.value)
    }

}
