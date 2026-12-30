package com.xyro.assistant.nlu

import com.xyro.assistant.core.NoiseFilterLevel
import com.xyro.assistant.core.NoiseGate
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NoiseGateTest {

    @Test
    fun `rejects wind filler words and single characters`() {
        val gate = NoiseGate(NoiseFilterLevel.MEDIUM)
        assertFalse(gate.acceptTranscript("hmm", 0.9f))
        assertFalse(gate.acceptTranscript("uh", 0.8f))
        assertFalse(gate.acceptTranscript("a", 0.9f))
        assertFalse(gate.acceptTranscript("the", 0.7f))
    }

    @Test
    fun `rejects low confidence ghost noise`() {
        val gate = NoiseGate(NoiseFilterLevel.MEDIUM)
        assertFalse(gate.acceptTranscript("light on", 0.25f))
        assertTrue(gate.acceptTranscript("light chalu kar do", 0.72f))
    }

    @Test
    fun `ignores steady low wind rms but accepts real speech spike`() {
        val gate = NoiseGate(NoiseFilterLevel.HIGH)
        repeat(5) {
            assertFalse(gate.onRms(1.5f))
        }
        assertFalse(gate.hasSpeechEnergy())
        assertFalse(gate.acceptTranscript("torch", 0.6f))

        repeat(4) {
            assertTrue(gate.onRms(8.5f))
        }
        assertTrue(gate.hasSpeechEnergy())
        assertTrue(gate.acceptTranscript("torch on", 0.78f))
    }
}
