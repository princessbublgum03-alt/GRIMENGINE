package com.grimengine.core.telemetry

import com.grimengine.core.model.ReadingState
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.rules.TemporaryFolder

class GpuTelemetryReaderTest {
    private val folder = TemporaryFolder()

    @Test
    fun readsNamedGpuDevfreqNodeInHz() {
        folder.create()
        val device = File(folder.root, "gpu0").apply { mkdirs() }
        File(device, "name").writeText("mali")
        File(device, "cur_freq").writeText("750000000")

        val reading = GpuTelemetryReader(folder.root).read()

        assertEquals(ReadingState.OBSERVED, reading.state)
        assertEquals("750 MHz", reading.value)
        assertTrue(reading.source?.contains("devfreq") == true)
    }

    @Test
    fun ignoresNonGpuAndImplausibleNodes() {
        folder.create()
        val cpu = File(folder.root, "cpu0").apply { mkdirs() }
        File(cpu, "name").writeText("cpu")
        File(cpu, "cur_freq").writeText("1200000000")
        val gpu = File(folder.root, "gpu0").apply { mkdirs() }
        File(gpu, "name").writeText("mali")
        File(gpu, "cur_freq").writeText("950")

        val reading = GpuTelemetryReader(folder.root).read()

        assertEquals(ReadingState.UNAVAILABLE, reading.state)
        assertEquals(null, reading.value)
    }

    @Test
    fun missingDevfreqIsUnavailable() {
        folder.create()
        val reading = GpuTelemetryReader(File(folder.root, "missing")).read()
        assertEquals(ReadingState.UNAVAILABLE, reading.state)
    }
}
