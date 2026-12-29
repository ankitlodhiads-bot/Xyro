package com.xyro.assistant.nlu

import java.util.Locale

data class WakeWordResult(
    val detected: Boolean,
    val matchedPhrase: String? = null,
    val remainderCommand: String = ""
)

/**
 * Pure Kotlin wake-word & assistant mute/unmute matcher for English, Hinglish, and Devanagari Hindi.
 * Handles broad Android SpeechRecognizer phonetic variants for "Xyro"
 * (e.g., "ziro", "zero", "gyro", "hero", "xylo", "cairo", "jairo", "zayro", "ज़ायारो", "जायरो", "जीरो").
 */
object WakeWordMatcher {

    private val defaultCanonicalAliases = listOf(
        // Multi-word English / Hinglish greetings first (longest wins)
        "hey xyro", "hi xyro", "ok xyro", "okay xyro", "hello xyro", "suno xyro", "oye xyro", "are xyro",
        "hey xero", "ok xero", "okay xero", "suno xero",
        "hey ziro", "ok ziro", "okay ziro", "suno ziro", "hi ziro",
        "hey zero", "ok zero", "okay zero", "suno zero", "hi zero", "hello zero", "a zero", "hey 0", "ok 0",
        "hey xyra", "ok xyra", "suno xyra",
        "hey xylo", "ok xylo", "suno xylo",
        "hey jiro", "ok jiro", "suno jiro",
        "hey jairo", "ok jairo", "suno jairo", "hi jairo",
        "hey gyro", "ok gyro", "suno gyro", "hi gyro",
        "hey zayro", "ok zayro", "suno zayro",
        "hey sairo", "ok sairo", "suno sairo",
        "hey cyro", "ok cyro", "hey zyro", "ok zyro", "hey cairo", "hey shiro", "hey hero",
        "hey x y r o", "ok x y r o",
        // Devanagari Hindi phrases
        "हाय ज़ायरो", "हे ज़ायरो", "सुनो ज़ायरो", "ओके ज़ायरो", "हैलो ज़ायरो", "अरे ज़ायरो",
        "हाय जायरो", "हे जायरो", "सुनो जायरो", "ओके जायरो", "हैलो जायरो",
        "हाय जाइरो", "हे जाइरो", "सुनो जाइरो", "ओके जाइरो",
        "हाय जीरो", "हे जीरो", "सुनो जीरो", "ओके जीरो", "है जीरो",
        "हाय ज़ीरो", "हे ज़ीरो", "सुनो ज़ीरो", "ओके ज़ीरो",
        "ज़ायरो", "जायरो", "जिरो", "जाइरो", "जीरो", "ज़ीरो", "साईरो", "एक्सरो", "ज़ाइरो", "ज़ेरो",
        // Single-word names
        "xyro", "xyra", "xero", "ziro", "zyro", "jiro", "jairo", "zayro", "xylo", "gyro", "sairo", "cyro", "cairo", "hexyro"
    )

    private val unmutePhrases = listOf(
        "unmute xyro", "xyro unmute", "unmute zero", "unmute ziro", "unmute gyro", "unmute jairo",
        "unmute assistant", "xyro suno", "suno xyro wapas", "wapas suno", "start listening",
        "resume listening", "wake up xyro", "xyro wake up", "xyro chalu ho jao", "xyro on",
        "अनम्यूट ज़ायरो", "ज़ायरो अनम्यूट", "ज़ायरो सुनो", "सुनो वापस", "अनम्यूट", "unmute"
    )

    private val mutePhrases = listOf(
        "mute xyro", "xyro mute", "mute zero", "mute ziro", "mute gyro", "mute jairo",
        "mute assistant", "xyro chup", "xyro chup ho jao", "stop listening", "pause listening",
        "xyro sleep", "go to sleep xyro", "chup ho jao xyro", "meri baat mat suno", "xyro band",
        "म्यूट ज़ायरो", "ज़ायरो म्यूट", "ज़ायरो चुप", "ज़ायरो चुप हो जाओ", "जाइरो म्यूट", "सुनना बंद करो"
    )

    fun isMuteCommand(rawTranscript: String): Boolean {
        val lower = cleanText(rawTranscript)
        if (lower.isEmpty()) return false
        // Avoid matching "unmute" as "mute"
        if (isUnmuteCommand(rawTranscript)) return false
        return mutePhrases.any { containsPhrase(lower, it) }
    }

    fun isUnmuteCommand(rawTranscript: String): Boolean {
        val lower = cleanText(rawTranscript)
        if (lower.isEmpty()) return false
        return unmutePhrases.any { containsPhrase(lower, it) }
    }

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

    private fun cleanText(raw: String): String {
        return raw.lowercase(Locale.ROOT)
            .replace(Regex("[,!?.।]+"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()
    }

    private fun containsPhrase(text: String, phrase: String): Boolean {
        return indexOfPhrase(text, phrase) >= 0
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
