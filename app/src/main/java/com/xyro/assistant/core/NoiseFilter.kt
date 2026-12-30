package com.xyro.assistant.core

import java.util.Locale

enum class NoiseFilterLevel(
    val minRmsAboveFloor: Float,
    val minConfidence: Float,
    val minVoicedFrames: Int,
    val label: String
) {
    LOW(1.2f, 0.22f, 1, "LOW (Quiet room)"),
    MEDIUM(2.8f, 0.40f, 2, "MEDIUM (Recommended)"),
    HIGH(4.5f, 0.55f, 3, "HIGH (Wind / Outdoor)");

    companion object {
        fun fromName(name: String?): NoiseFilterLevel {
            return entries.firstOrNull { it.name.equals(name, ignoreCase = true) } ?: MEDIUM
        }
    }
}

/**
 * Filters wind, fan hum, traffic background noise, and low-confidence ghost transcriptions.
 * Pure Kotlin so it is fully unit-testable.
 */
class NoiseGate(private var level: NoiseFilterLevel = NoiseFilterLevel.MEDIUM) {

    private var floorRms: Float = 0.5f
    private var voicedFrames: Int = 0
    private var peakRms: Float = -5f

    fun updateLevel(newLevel: NoiseFilterLevel) {
        level = newLevel
    }

    fun resetCycle() {
        voicedFrames = 0
        peakRms = -5f
    }

    /**
     * Feed incoming SpeechRecognizer RMS dB value. Returns true when energy looks like real speech.
     */
    fun onRms(rmsDb: Float): Boolean {
        val clamped = rmsDb.coerceIn(-4f, 14f)
        if (clamped > peakRms) peakRms = clamped

        // Slowly adapt ambient noise floor upward/downward only on quiet frames
        if (clamped < floorRms) {
            floorRms = floorRms * 0.85f + clamped * 0.15f
        } else if (clamped < floorRms + level.minRmsAboveFloor) {
            floorRms = floorRms * 0.96f + clamped * 0.04f
        }

        val threshold = floorRms + level.minRmsAboveFloor
        return if (clamped >= threshold) {
            voicedFrames++
            true
        } else {
            false
        }
    }

    fun hasSpeechEnergy(): Boolean = voicedFrames >= level.minVoicedFrames

    fun acceptTranscript(transcript: String, confidence: Float?): Boolean {
        val clean = transcript.trim().lowercase(Locale.ROOT)
            .replace(Regex("[^a-z0-9\\u0900-\\u097F\\s]"), "")
            .replace(Regex("\\s+"), " ")
            .trim()

        if (clean.length < 2) return false
        if (clean in fillerNoiseWords) return false

        // If confidence score is provided by SpeechRecognizer, filter very weak ghost noises
        if (confidence != null && confidence >= 0f && confidence < level.minConfidence) {
            return false
        }

        // If we observed plenty of RMS frames and NONE crossed the noise gate, treat as wind/hum
        if (peakRms > -4f && !hasSpeechEnergy() && clean.split(" ").size <= 1) {
            return false
        }

        return true
    }

    companion object {
        private val fillerNoiseWords = setOf(
            "uh", "um", "umm", "ah", "aah", "eh", "er", "hm", "hmm", "hmmm", "mm", "mmm",
            "sh", "shh", "ps", "ha", "ho", "oh", "the", "a", "an"
        )
    }
}
