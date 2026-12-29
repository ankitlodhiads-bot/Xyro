package com.xyro.assistant.nlu

import java.util.Locale

data class WakeWordResult(
    val detected: Boolean,
    val matchedPhrase: String? = null,
    val remainderCommand: String = ""
)

/**
 * Pure Kotlin wake-word & assistant mute/unmute matcher for English, Hinglish, and Devanagari Hindi.
 *
 * Handles:
 * - Nukta normalization (ज़ <-> ज, फ़ <-> फ, क़ <-> क, etc.) so Google hi-IN transcripts always match.
 * - Broad phonetic ASR variants for "Xyro" across en-IN and hi-IN.
 * - Safe fuzzy matching (Levenshtein distance <= 1) after greeting words ("hey"/"hi"/"ok"/"suno").
 */
object WakeWordMatcher {

    private val greetingPrefixes = setOf(
        "hey", "hi", "hii", "ok", "okay", "hello", "suno", "oye", "are", "arrey", "a", "he", "hay",
        "हे", "है", "हाय", "सुनो", "ओके", "हैलो", "हेलो", "अरे", "ऐ"
    )

    private val fuzzyTargetRoots = setOf("xyro", "xero", "ziro", "zero", "zyro", "jiro", "jairo", "sairo", "syro", "gyro", "cyro")

    private val defaultCanonicalAliases = listOf(
        // Multi-word English / Hinglish greetings first (longest wins)
        "hey xyro", "hi xyro", "ok xyro", "okay xyro", "hello xyro", "suno xyro", "oye xyro", "are xyro",
        "hey xero", "ok xero", "okay xero", "suno xero", "hey xiro", "ok xiro", "suno xiro",
        "hey ziro", "ok ziro", "okay ziro", "suno ziro", "hi ziro",
        "hey zero", "ok zero", "okay zero", "suno zero", "hi zero", "hello zero", "a zero", "hey 0", "ok 0", "hay zero",
        "hey xyra", "ok xyra", "suno xyra",
        "hey xylo", "ok xylo", "suno xylo",
        "hey jiro", "ok jiro", "suno jiro",
        "hey jairo", "ok jairo", "suno jairo", "hi jairo",
        "hey gyro", "ok gyro", "suno gyro", "hi gyro",
        "hey zayro", "ok zayro", "suno zayro",
        "hey sairo", "ok sairo", "suno sairo", "hi sairo",
        "hey syro", "ok syro", "suno syro", "hi syro",
        "hey cyro", "ok cyro", "hey cairo", "hey shiro", "hey hero", "hey ciro", "hey zyro", "ok zyro",
        "hey x y r o", "ok x y r o", "hey eye row", "hey x row",
        // Devanagari Hindi phrases (written WITHOUT nukta — input nukta is stripped before matching!)
        "हाय जायरो", "हे जायरो", "है जायरो", "सुनो जायरो", "ओके जायरो", "हैलो जायरो", "हेलो जायरो", "अरे जायरो",
        "हाय जाइरो", "हे जाइरो", "है जाइरो", "सुनो जाइरो", "ओके जाइरो",
        "हाय सायरो", "हे सायरो", "है सायरो", "सुनो सायरो", "ओके सायरो",
        "हाय साइरो", "हे साइरो", "है साइरो", "सुनो साइरो", "ओके साइरो",
        "हाय जीरो", "हे जीरो", "है जीरो", "सुनो जीरो", "ओके जीरो", "हेलो जीरो", "ए जीरो",
        "हाय जिरो", "हे जिरो", "सुनो जिरो", "ओके जिरो",
        "हाय एक्सरो", "हे एक्सरो", "सुनो एक्सरो",
        "हाय हीरो", "हे हीरो", "सुनो हीरो",
        "हाय शायरो", "हे शायरो", "सुनो शायरो",
        "जायरो", "जाइरो", "जिरो", "जीरो", "जेरो", "सायरो", "साइरो", "सैरो", "एक्सरो", "एक्सायरो", "शायरो",
        // Single-word names
        "xyro", "xyra", "xero", "xiro", "ziro", "zyro", "jiro", "jairo", "zayro", "xylo", "gyro", "sairo", "syro", "cyro", "ciro", "cairo", "hexyro", "hexiro"
    )

    private val unmutePhrases = listOf(
        "unmute xyro", "xyro unmute", "unmute zero", "unmute ziro", "unmute gyro", "unmute jairo", "unmute sairo",
        "unmute assistant", "xyro suno", "suno xyro wapas", "wapas suno", "start listening",
        "resume listening", "wake up xyro", "xyro wake up", "xyro chalu ho jao", "xyro on",
        "अनम्यूट जायरो", "जायरो अनम्यूट", "जायरो सुनो", "अनम्यूट जीरो", "सुनो वापस", "अनम्यूट", "unmute"
    )

    private val mutePhrases = listOf(
        "mute xyro", "xyro mute", "mute zero", "mute ziro", "mute gyro", "mute jairo", "mute sairo",
        "mute assistant", "xyro chup", "xyro chup ho jao", "stop listening", "pause listening",
        "xyro sleep", "go to sleep xyro", "chup ho jao xyro", "meri baat mat suno",
        "म्यूट जायरो", "जायरो म्यूट", "जायरो चुप", "जायरो चुप हो जाओ", "म्यूट जीरो", "सुनना बंद करो"
    )

    fun isMuteCommand(rawTranscript: String): Boolean {
        val norm = cleanText(rawTranscript)
        if (norm.isEmpty()) return false
        if (isUnmuteCommand(rawTranscript)) return false
        return mutePhrases.any { containsPhrase(norm, it) }
    }

    fun isUnmuteCommand(rawTranscript: String): Boolean {
        val norm = cleanText(rawTranscript)
        if (norm.isEmpty()) return false
        return unmutePhrases.any { containsPhrase(norm, it) }
    }

    fun match(
        rawTranscript: String,
        customWakePhrase: String? = null,
        strictMode: Boolean = false
    ): WakeWordResult {
        val cleaned = rawTranscript
            .replace("\u093C", "") // strip Devanagari nukta (ज़ -> ज, फ़ -> फ)
            .replace(Regex("[\\u200B-\\u200D\\uFEFF]"), "") // strip zero-width chars
            .replace(Regex("[,!?.।:;]+"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()
        if (cleaned.isEmpty()) return WakeWordResult(false)

        val lower = cleaned.lowercase(Locale.ROOT)
        val candidates = buildCandidates(customWakePhrase, strictMode)

        // 1. Exact phrase / alias match (longest first)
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

        // 2. Fuzzy greeting + wake word match (non-strict mode only)
        if (!strictMode) {
            val words = cleaned.split(" ").filter { it.isNotBlank() }
            for (i in 0 until words.size - 1) {
                val w0 = words[i].lowercase(Locale.ROOT)
                val w1 = words[i + 1].lowercase(Locale.ROOT)
                if (w0 in greetingPrefixes && w1.length in 3..6 && isFuzzyWakeWord(w1)) {
                    val remainder = words.drop(i + 2).joinToString(" ").trim()
                    return WakeWordResult(
                        detected = true,
                        matchedPhrase = "$w0 $w1",
                        remainderCommand = remainder
                    )
                }
            }
        }

        return WakeWordResult(false)
    }

    private fun isFuzzyWakeWord(word: String): Boolean {
        if (word in setOf("hero", "here", "were", "more", "your", "zero", "girl", "sure", "sir", "bro", "you", "two", "one")) {
            return word == "zero"
        }
        return fuzzyTargetRoots.any { target -> levenshtein(word, target) <= 1 }
    }

    private fun levenshtein(a: String, b: String): Int {
        if (a == b) return 0
        if (a.isEmpty()) return b.length
        if (b.isEmpty()) return a.length
        val prev = IntArray(b.length + 1) { it }
        val curr = IntArray(b.length + 1)
        for (i in 1..a.length) {
            curr[0] = i
            for (j in 1..b.length) {
                val cost = if (a[i - 1] == b[j - 1]) 0 else 1
                curr[j] = minOf(
                    curr[j - 1] + 1,
                    prev[j] + 1,
                    prev[j - 1] + cost
                )
            }
            System.arraycopy(curr, 0, prev, 0, prev.size)
        }
        return prev[b.length]
    }

    private fun cleanText(raw: String): String {
        return raw.lowercase(Locale.ROOT)
            .replace("\u093C", "")
            .replace(Regex("[\\u200B-\\u200D\\uFEFF]"), "")
            .replace(Regex("[,!?.।:;]+"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()
    }

    private fun containsPhrase(text: String, phrase: String): Boolean {
        return indexOfPhrase(text, phrase) >= 0
    }

    private fun buildCandidates(customWakePhrase: String?, strictMode: Boolean): List<String> {
        val list = mutableListOf<String>()
        customWakePhrase?.trim()?.lowercase(Locale.ROOT)
            ?.replace("\u093C", "")
            ?.takeIf { it.isNotEmpty() }?.let { custom ->
                list.add(custom)
                if (!custom.startsWith("hey ")) list.add("hey $custom")
                if (!custom.startsWith("ok ")) list.add("ok $custom")
                if (!custom.startsWith("suno ")) list.add("suno $custom")
            }
        if (strictMode) {
            list.addAll(
                listOf(
                    "hey xyro", "ok xyro", "okay xyro", "hi xyro", "hello xyro", "suno xyro",
                    "हे जायरो", "सुनो जायरो",
                    "xyro", "जायरो"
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
