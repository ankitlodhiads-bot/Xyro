package com.xyro.assistant.nlu

import java.util.Locale

data class WakeWordResult(
    val detected: Boolean,
    val matchedPhrase: String? = null,
    val remainderCommand: String = ""
)

/**
 * Pure Kotlin wake-word matcher for English, Hinglish, and Devanagari Hindi.
 * Handles common Android SpeechRecognizer phonetic variants for "Xyro"
 * (e.g., "ziro", "zero", "xyra", "jiro", "sairo", "xero", "ज़ायरो", "जायरो").
 */
object WakeWordMatcher {

    private val defaultCanonicalAliases = listOf(
        // Multi-word greetings first (longest match wins)
        "hey xyro", "hi xyro", "ok xyro", "okay xyro", "hello xyro", "suno xyro", "oye xyro",
        "hey xero", "ok xero", "hey ziro", "ok ziro", "hey zero", "ok zero",
        "hey xyra", "ok xyra", "hey jiro", "ok jiro", "hey sairo", "ok sairo",
        "hey cyro", "ok cyro", "hey zyro", "ok zyro", "hey cairo",
        "suno ziro", "suno zero", "suno jiro", "suno xyra", "suno zyro",
        "हाय ज़ायरो", "हे ज़ायरो", "सुनो ज़ायरो", "ओके ज़ायरो",
        "हाय जायरो", "हे जायरो", "सुनो जायरो", "ओके जायरो",
        "ज़ायरो", "जायरो", "जिरो", "जाइरो", "साईरो", "एक्सरो",
        // Single word wake names
        "xyro", "xyra", "xero", "ziro", "zyro", "jiro", "sairo", "cyro"
    )

    fun match(
        rawTranscript: String,
        customWakePhrase: String? = null,
        strictMode: Boolean = false
    ): WakeWordResult {
        val cleaned = rawTranscript
            .replace(Regex("[,!?.।]+"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()
        if (cleaned.isEmpty()) return WakeWordResult(false)

        val lower = cleaned.lowercase(Locale.ROOT)
        val candidates = buildCandidates(customWakePhrase, strictMode)

        for (phrase in candidates) {
            val idx = indexOfPhrase(lower, phrase)
            if (idx >= 0) {
                val endIdx = idx + phrase.length
                val remainder = cleaned.substring(endIdx)
                    .replace(Regex("^[,:;\\s-]+"), "")
                    .trim()
                return WakeWordResult(
                    detected = true,
                    matchedPhrase = phrase,
                    remainderCommand = remainder
                )
            }
        }
        return WakeWordResult(false)
    }

    private fun buildCandidates(customWakePhrase: String?, strictMode: Boolean): List<String> {
        val list = mutableListOf<String>()
        customWakePhrase?.trim()?.lowercase(Locale.ROOT)?.takeIf { it.isNotEmpty() }?.let { custom ->
            list.add(custom)
            if (!custom.startsWith("hey ")) list.add("hey $custom")
            if (!custom.startsWith("ok ")) list.add("ok $custom")
            if (!custom.startsWith("suno ")) list.add("suno $custom")
        }
        if (strictMode) {
            list.addAll(
                listOf(
                    "hey xyro", "ok xyro", "okay xyro", "hi xyro", "hello xyro", "suno xyro",
                    "हे ज़ायरो", "सुनो ज़ायरो", "हे जायरो", "सुनो जायरो",
                    "xyro", "ज़ायरो", "जायरो"
                )
            )
        } else {
            list.addAll(defaultCanonicalAliases)
        }
        return list.distinct().sortedByDescending { it.length }
    }

    private fun indexOfPhrase(text: String, phrase: String): Int {
        // Devanagari characters don't play nicely with ASCII \b word boundaries
        val isDevanagari = phrase.any { it in '\u0900'..'\u097F' }
        if (isDevanagari) {
            val idx = text.indexOf(phrase)
            if (idx < 0) return -1
            val beforeOk = idx == 0 || text[idx - 1].isWhitespace()
            val afterIdx = idx + phrase.length
            val afterOk = afterIdx == text.length || text[afterIdx].isWhitespace()
            return if (beforeOk && afterOk) idx else -1
        }
        val regex = Regex("(?:^|\\s)(${Regex.escape(phrase)})(?=\\s|$)", RegexOption.IGNORE_CASE)
        val match = regex.find(text) ?: return -1
        return match.groups[1]?.range?.first ?: -1
    }
}
