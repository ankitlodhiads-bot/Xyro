package com.xyro.assistant.nlu

import com.xyro.assistant.model.AdjustAction
import com.xyro.assistant.model.LanguageMode
import com.xyro.assistant.model.ParsedCommand
import com.xyro.assistant.model.ResearchSource
import com.xyro.assistant.model.ScrollDirection
import com.xyro.assistant.model.SettingTarget
import com.xyro.assistant.model.ToggleState
import com.xyro.assistant.model.XyroIntent
import java.util.Locale

/**
 * Pure Kotlin offline NLU engine supporting English, Devanagari Hindi, and Hinglish.
 * Zero network or API key required.
 */
object XyroNluEngine {

    private val devanagariPhraseMap = listOf(
        "लाइट चालू कर दो" to "light chalu kar do",
        "लाइट ऑन कर दो" to "light on kar do",
        "लाइट बंद कर दो" to "light band kar do",
        "लाइट ऑफ कर दो" to "light off kar do",
        "टॉर्च चालू करो" to "torch chalu karo",
        "टॉर्च चालू कर दो" to "torch chalu kar do",
        "टॉर्च बंद करो" to "torch band karo",
        "टॉर्च बंद कर दो" to "torch band kar do",
        "बत्ती जलाओ" to "batti jalao",
        "बत्ती बुझाओ" to "batti bujhao",
        "फ़्लैशलाइट" to "flashlight",
        "फ्लैशलाइट" to "flashlight",
        "टॉर्च" to "torch",
        "लाइट" to "light",
        "रोशनी" to "roshni",
        "बत्ती" to "batti",
        "वाई-फाई" to "wifi",
        "वाईफाई" to "wifi",
        "वाइफाई" to "wifi",
        "ब्लूटूथ" to "bluetooth",
        "हॉटस्पॉट" to "hotspot",
        "मोबाइल डेटा" to "mobile data",
        "इंटरनेट" to "internet",
        "एयरप्लेन मोड" to "airplane mode",
        "फ्लाइट मोड" to "flight mode",
        "डू नॉट डिस्टर्ब" to "dnd",
        "साइलेंट" to "silent",
        "म्यूट" to "mute",
        "अनम्यूट" to "unmute",
        "आवाज़" to "awaaz",
        "आवाज" to "awaaz",
        "वॉल्यूम" to "volume",
        "साउंड" to "sound",
        "ब्राइटनेस" to "brightness",
        "चमक" to "chamak",
        "ऑटो रोटेट" to "auto rotate",
        "बैटरी" to "battery",
        "लोकेशन" to "location",
        "जीपीएस" to "gps",
        "स्टोरेज" to "storage",
        "डिस्प्ले" to "display",
        "डार्क मोड" to "dark mode",
        "सेटिंग्स" to "settings",
        "सेटिंग" to "setting",
        "नोटिफिकेशन" to "notification",
        "एक्सेसिबिलिटी" to "accessibility",
        "सिक्योरिटी" to "security",
        "स्क्रॉल" to "scroll",
        "नीचे" to "niche",
        "ऊपर" to "upar",
        "बाएं" to "left",
        "दाएं" to "right",
        "होम" to "home",
        "घर" to "home",
        "बैक" to "back",
        "पीछे" to "peeche",
        "रिसेंट" to "recents",
        "स्क्रीन लॉक" to "lock screen",
        "लॉक" to "lock",
        "स्क्रीनशॉट" to "screenshot",
        "स्क्रीन शॉट" to "screenshot",
        "कॉल" to "call",
        "फोन" to "phone",
        "फ़ोन" to "phone",
        "डायल" to "dial",
        "मैसेज" to "message",
        "संदेश" to "message",
        "भेजो" to "bhejo",
        "अलार्म" to "alarm",
        "टाइमर" to "timer",
        "सुबह" to "subah",
        "शाम" to "shaam",
        "रात" to "raat",
        "दोपहर" to "dopahar",
        "बजे" to "baje",
        "मिनट" to "minute",
        "सेकंड" to "second",
        "घंटे" to "hour",
        "घंटा" to "hour",
        "आज" to "aaj",
        "कल" to "kal",
        "हैबिट" to "habit",
        "आदत" to "habit",
        "टास्क" to "task",
        "काम" to "task",
        "कैलेंडर" to "calendar",
        "मीटिंग" to "meeting",
        "इवेंट" to "event",
        "रिमाइंडर" to "reminder",
        "मैप" to "map",
        "रास्ता" to "rasta",
        "नेविगेट" to "navigate",
        "सर्च" to "search",
        "खोजो" to "search",
        "रिसर्च" to "research",
        "यूट्यूब" to "youtube",
        "व्हाट्सएप" to "whatsapp",
        "व्हाट्सऐप" to "whatsapp",
        "इंस्टाग्राम" to "instagram",
        "क्रोम" to "chrome",
        "कैमरा" to "camera",
        "गैलरी" to "gallery",
        "गूगल" to "google",
        "विकिपीडिया" to "wikipedia",
        "कैलकुलेटर" to "calculator",
        "खोलो" to "kholo",
        "खोल" to "khol",
        "चालू" to "chalu",
        "ऑन" to "on",
        "बंद" to "band",
        "ऑफ" to "off",
        "जलाओ" to "jalao",
        "जला" to "jala",
        "बुझाओ" to "bujhao",
        "बढ़ाओ" to "badhao",
        "बढाओ" to "badhao",
        "कम" to "kam",
        "धीमा" to "kam",
        "ज्यादा" to "zyada",
        "ज़्यादा" to "zyada",
        "फुल" to "full",
        "पूरा" to "full",
        "जोड़ो" to "jodo",
        "जोड़" to "jod",
        "ऐड" to "add",
        "दिखाओ" to "dikhao",
        "बताओ" to "batao",
        "क्या है" to "kya hai",
        "के बारे में" to "ke baare me",
        "लगाओ" to "lagao",
        "लगा" to "laga",
        "करो" to "karo",
        "कर दो" to "kar do",
        "दो" to "do",
        "को" to "ko",
        "का" to "ka",
        "की" to "ki",
        "के" to "ke",
        "पर" to "par",
        "पे" to "pe",
        "में" to "me",
        "मम्मी" to "mummy",
        "पापा" to "papa",
        "भैया" to "bhaiya",
        "दीदी" to "didi",
        "दोस्त" to "dost",
        "समय" to "time",
        "टाइम" to "time",
        "तारीख" to "date",
        "नमस्ते" to "namaste",
        "हैलो" to "hello",
        "हाय" to "hi",
        "मदद" to "help",
        "जाओ" to "jao",
        "चलो" to "chalo",
        "दबाओ" to "dabao",
        "क्लिक" to "click",
        "टैप" to "tap",
        "ओपन" to "open",
        "क्लोज" to "close",
        "विज्ञापन छोड़ें" to "skip ad",
        "विज्ञापन" to "ad",
        "स्किप" to "skip",
        "कमेंट्स" to "comments",
        "कमेंट" to "comment",
        "रील्स" to "reels",
        "रील" to "reel",
        "शॉर्ट्स" to "shorts",
        "अगला" to "agla",
        "अगली" to "agli",
        "पिछला" to "pichla",
        "पिछली" to "pichli",
        "लाइक" to "like",
        "शेयर" to "share",
        "सेव" to "save",
        "बुकमार्क" to "bookmark",
        "फ़ॉलो" to "follow",
        "फॉलो" to "follow",
        "सब्सक्राइब" to "subscribe",
        "नेक्स्ट" to "next",
        "प्रीवियस" to "previous",
        "पॉज़" to "pause",
        "रोको" to "ruko",
        "रुको" to "ruko",
        "प्ले" to "play",
        "चलाओ" to "chalao",
        "हटाओ" to "hatao",
        "छोड़ो" to "chhodo",
        "और" to "and",
        "एंड" to "and",
        "तथा" to "and",
        "फिर" to "then",
        "करके" to "aur",
        "प्लीज" to "please",
        "स्क्रीन" to "screen",
        "पढ़ो" to "padho",
        "पडो" to "pado",
        "पढ़" to "padh",
        "याद" to "yaad",
        "दिला" to "dila",
        "देना" to "dena",
        "दिख" to "dikh",
        "रहा" to "raha",
        "ये" to "ye",
        "इसे" to "ise",
        "साढ़े" to "sadhe",
        "साडे" to "sadhe",
        "सवा" to "sawa",
        "पौने" to "paune",
        "बाद" to "baad",
        "जगा" to "jaga",
        "उठा" to "utha",
        "सेंड" to "send",
        "वॉट्सऐप" to "whatsapp",
        "वाट्सऐप" to "whatsapp"
    )

    private val hinglishMarkers = setOf(
        "kar", "karo", "kardo", "kholo", "khol", "band", "bund", "chalu", "chaalu",
        "jalao", "jala", "bujhao", "bujha", "badhao", "ghatao", "kam", "zyada",
        "ko", "ka", "ki", "ke", "pe", "me", "mein", "batao", "dikhao", "lagao",
        "laga", "bhejo", "jodo", "niche", "upar", "peeche", "aaj", "kal", "subah",
        "shaam", "raat", "baje", "awaaz", "awaz", "batti", "roshni", "rasta",
        "mera", "meri", "mere", "yaar", "bhai", "suno", "zara", "dijiye", "chahiye",
        "dabao", "kya", "hai", "baare", "jao", "chalo", "namaste", "shukriya", "dhanyavad",
        "agla", "agli", "pichla", "pichli", "ruko", "roko", "hatao", "chhodo", "chalao"
    )

    private val devanagariRegex = Regex("[\\u0900-\\u097F]")
    private val percentRegex = Regex("(\\d{1,3})\\s*(%|percent|pratishat|फीसदी)?")
    private val timeRegex = Regex("(\\d{1,2})(?::(\\d{2}))?\\s*(am|pm|a\\.m\\.|p\\.m\\.)?", RegexOption.IGNORE_CASE)
    private val timerRegex = Regex("(\\d+)\\s*(second|sec|s|minute|min|m|hour|hr|h|ghante|ghanta)", RegexOption.IGNORE_CASE)
    private val urlRegex = Regex("(https?://\\S+|\\b[a-z0-9-]+\\.(com|in|org|net|io|co|edu|gov)(/\\S*)?)", RegexOption.IGNORE_CASE)

    fun parse(rawInput: String): ParsedCommand {
        val trimmed = rawInput.trim()
        if (trimmed.isEmpty()) {
            return ParsedCommand(trimmed, "", LanguageMode.ENGLISH, XyroIntent.Help, 0f)
        }

        val language = detectLanguage(trimmed)
        val normalized = normalize(trimmed)
        val tokens = normalized.split(Regex("\\s+")).filter { it.isNotEmpty() }.toSet()

        // Ordered from highest-specificity intents to broader fallback intents
        val (intent, confidence) = matchIntent(trimmed, normalized, tokens)

        return ParsedCommand(
            rawText = trimmed,
            normalizedText = normalized,
            detectedLanguage = language,
            intent = intent,
            confidence = confidence
        )
    }

    fun detectLanguage(input: String): LanguageMode {
        if (devanagariRegex.containsMatchIn(input)) return LanguageMode.HINDI
        val words = input.lowercase(Locale.ROOT).split(Regex("[^a-z0-9]+")).filter { it.isNotEmpty() }
        val markerCount = words.count { it in hinglishMarkers }
        return if (markerCount >= 1) LanguageMode.HINGLISH else LanguageMode.ENGLISH
    }

    fun normalize(input: String): String {
        var text = input.lowercase(Locale.ROOT).trim()
        // Replace Devanagari phrases first (longest first)
        for ((hi, en) in devanagariPhraseMap) {
            if (text.contains(hi)) {
                text = text.replace(hi, " $en ")
            }
        }
        // Normalize ampersand, punctuation & stray dots (preserve dots inside domains/numbers like google.com or 7.5)
        text = text.replace("&", " and ")
            .replace(Regex("[,!?;:।–—]+"), " ")
            .replace(Regex("(?<![a-z0-9])\\.|\\.(?![a-z0-9])"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()
        text = text.replace(Regex("^(hey|hi|ok|hello|suno|please|plz|zara|xyro|xyra|jiro)\\s+"), "")
            .replace(Regex("^(xyro|xyra|jiro)\\s+"), "")
            .trim()
        // Normalize colloquial Hinglish variations safely using word boundaries
        text = text
            .replace(Regex("\\bband\\s+kar(?:\\s*do|o)?\\b"), "band")
            .replace(Regex("\\bchalu\\s+kar(?:\\s*do|o)?\\b"), "chalu")
            .replace(Regex("\\bon\\s+kar(?:\\s*do|o)?\\b"), "on")
            .replace(Regex("\\boff\\s+kar(?:\\s*do|o)?\\b"), "off")
            .replace(Regex("\\bkar\\s+do\\b"), "kardo")
            .replace("wi fi", "wifi")
            .replace("wi-fi", "wifi")
            .replace("blue tooth", "bluetooth")
            .replace("air plane", "airplane")
            .replace("flight mode", "airplane mode")
            .replace("you tube", "youtube")
            .replace("whats app", "whatsapp")
            .replace("insta gram", "instagram")
            .replace("flash light", "flashlight")
            .replace("do not disturb", "dnd")
            .replace("auto-rotate", "auto rotate")
            .replace("screen shot", "screenshot")
            .replace("g pay", "gpay")
            .replace("google pay", "gpay")
            .replace("phone pe", "phonepe")
            .replace("chaalu", "chalu")
            .replace("awaz", "awaaz")
            .replace("bund", "band")
            .replace(Regex("\\s+"), " ")
            .trim()
        return text
    }

    private fun matchIntent(raw: String, n: String, tokens: Set<String>): Pair<XyroIntent, Float> {
        // 0. Assistant Mute / Unmute (check raw BEFORE wake-word stripping and media volume mute!)
        if (WakeWordMatcher.isUnmuteCommand(raw)) {
            return XyroIntent.UnmuteAssistant to 0.99f
        }
        if (WakeWordMatcher.isMuteCommand(raw)) {
            return XyroIntent.MuteAssistant to 0.99f
        }

        // 1. Greeting
        if (n in setOf("hi", "hello", "hey", "namaste", "namaskar", "good morning", "good evening", "good afternoon", "good night", "kaise ho", "kya haal hai")) {
            return XyroIntent.Greeting to 0.96f
        }

        // 2. Help / capabilities
        if (n in setOf("help", "madad", "commands", "what can you do", "kya kar sakte ho", "kya kar sakti ho", "features")) {
            return XyroIntent.Help to 0.95f
        }

        // 2b. Auto-Skip Ads & manual Skip Ad (YouTube, Instagram, Facebook)
        if (containsAny(n, "auto skip on", "auto skip ad on", "auto skip ads on", "autoskip on", "auto skip chalu", "ad skip chalu", "auto skip enable")) {
            return XyroIntent.SetAutoSkipAds(true) to 0.97f
        }
        if (containsAny(n, "auto skip off", "auto skip ad off", "auto skip ads off", "autoskip off", "auto skip band", "ad skip band", "auto skip disable")) {
            return XyroIntent.SetAutoSkipAds(false) to 0.97f
        }
        if (n == "skip" || containsAny(n, "skip ad", "skip ads", "skip the ad", "ad skip", "ad ko skip", "add skip", "skip add", "skip this ad", "ad hatao", "ad chhodo")) {
            return XyroIntent.SkipAdNow to 0.96f
        }

        // 2c. Reels / Shorts / Feed Voice Controls (placed before OpenApp so "open comment" doesn't try to launch an app)
        if (containsAny(n, "close comment", "close comments", "hide comment", "hide comments", "comment band", "comments band")) {
            return XyroIntent.ReelComment(open = false) to 0.96f
        }
        if (n in setOf("comment", "comments", "comment section") ||
            containsAny(n, "open comment", "open comments", "show comment", "show comments", "comment dikhao", "comments dikhao", "comment kholo", "comments kholo", "comment khol do", "comments khol do", "read comment", "read comments")
        ) {
            return XyroIntent.ReelComment(open = true) to 0.96f
        }
        val isDirectMessage = containsAny(n, " ko ", "message", "msg", "sms")
        if (!isDirectMessage && containsAny(n, "share to whatsapp", "share on whatsapp", "whatsapp pe share", "whatsapp par share", "whatsapp pe bhejo", "whatsapp par bhejo", "send to whatsapp", "send on whatsapp")) {
            return XyroIntent.ReelShare("whatsapp") to 0.97f
        }
        val shareTargetMatch = Regex("^(?:share|send)(?:\\s+(?:this|that|it|reel|video|short|post)){0,2}\\s+(?:to|on|pe|par)\\s+(whatsapp|instagram|insta|facebook|fb|telegram|snapchat|twitter|x|gmail|email|messages|sms|copy link|copy)$").find(n)
            ?: Regex("^(whatsapp|instagram|insta|facebook|fb|telegram|snapchat|twitter|gmail)\\s+(?:pe|par)\\s+(?:share|bhejo)(?:\\s+(?:karo|kardo))?$").find(n)
        if (shareTargetMatch != null) {
            val rawTarget = shareTargetMatch.groupValues[1].trim()
            val normalizedTarget = when (rawTarget) {
                "insta" -> "instagram"
                "fb" -> "facebook"
                "email" -> "gmail"
                else -> rawTarget
            }
            return XyroIntent.ReelShare(normalizedTarget) to 0.95f
        }
        if (n in setOf("share", "share karo", "share kardo", "share kar", "share reel", "share this", "share video", "share this reel", "share this video", "share short", "share post")) {
            return XyroIntent.ReelShare(null) to 0.94f
        }
        if (n in setOf("like", "like karo", "like kardo", "like kar", "like this", "like reel", "like this reel", "like video", "like this video", "like short", "heart", "heart it", "double tap", "double tap like")) {
            return XyroIntent.ReelLike to 0.95f
        }
        if (n in setOf("save", "save karo", "save kardo", "save reel", "save this reel", "save video", "save this video", "bookmark", "bookmark karo", "bookmark this")) {
            return XyroIntent.ReelSave to 0.94f
        }
        if (n in setOf("follow", "follow karo", "follow kardo", "follow him", "follow her", "follow this", "subscribe", "subscribe karo", "subscribe kardo", "subscribe channel")) {
            return XyroIntent.ReelFollow to 0.94f
        }
        if (n in setOf("next", "up", "next reel", "next reels", "next short", "next shorts", "next video", "next one", "reel next", "reel next karo", "agla", "agla wala", "agla reel", "agla video", "agla short", "agli reel", "agli video", "aage badhao")) {
            return XyroIntent.ReelNext to 0.96f
        }
        if (n in setOf("previous", "prev", "previous reel", "prev reel", "previous short", "previous video", "last reel", "last video", "pichla", "pichla wala", "pichla reel", "pichla video", "pichli reel", "pichli video")) {
            return XyroIntent.ReelPrevious to 0.96f
        }
        if (n in setOf("pause", "pause video", "pause reel", "pause karo", "pause kardo", "video pause karo", "video roko", "reel roko", "ruko", "roko", "play", "play video", "play reel", "resume", "resume video", "resume reel", "video chalao", "reel chalao", "chalao", "unpause")) {
            return XyroIntent.MediaPlayPause to 0.94f
        }

        // 2d. Screen Reading (Jarvis: "screen par kya dikh raha hai ye padho", "read my screen")
        if (containsAny(
                n,
                "screen par kya", "screen pe kya", "screen me kya", "what is on my screen", "what is on screen",
                "whats on my screen", "what's on my screen", "read screen", "read my screen", "read this screen",
                "screen padho", "screen pado", "screen read", "ye padho", "ye pado", "ise padho", "ise pado",
                "read this", "read aloud", "kya dikh raha hai"
            )
        ) {
            return XyroIntent.ReadScreen to 0.97f
        }

        // 3. Torch / Flashlight (highest user priority example: "light chalu kar do")
        if (containsAnyWord(tokens, "torch", "flashlight", "flash", "batti", "light", "roshni") &&
            !containsAnyWord(tokens, "brightness", "chamak", "display", "screen", "airplane", "flight")
        ) {
            val isLightAmbiguous = "light" in tokens && !containsAnyWord(tokens, "torch", "flashlight", "flash", "batti")
            val hasToggleHint = hasOnSignal(n, tokens) || hasOffSignal(n, tokens) || "toggle" in tokens
            if (!isLightAmbiguous || hasToggleHint) {
                val state = resolveToggleState(n, tokens)
                return XyroIntent.Torch(state) to 0.97f
            }
        }

        // 4. Screenshot & Lock Screen
        if (n.contains("screenshot") || n.contains("screen capture") || n.contains("photo lo screen")) {
            return XyroIntent.TakeScreenshot to 0.95f
        }
        if (n.contains("lock screen") || n == "lock" || n.contains("screen lock") || n.contains("phone lock")) {
            return XyroIntent.LockScreen to 0.93f
        }

        // 5. Scroll automation
        if (n.contains("scroll") || n.contains("niche jao") || n.contains("upar jao") || n.contains("neeche jao") || n.contains("swipe")) {
            val direction = when {
                containsAny(n, "top", "sabse upar", "start") -> ScrollDirection.TOP
                containsAny(n, "bottom", "end", "sabse niche", "sabse neeche") -> ScrollDirection.BOTTOM
                containsAny(n, "up", "upar", "above") -> ScrollDirection.UP
                containsAny(n, "left", "baaye", "baayein", "baen") -> ScrollDirection.LEFT
                containsAny(n, "right", "daaye", "daayein", "daen") -> ScrollDirection.RIGHT
                else -> ScrollDirection.DOWN
            }
            return XyroIntent.Scroll(direction) to 0.95f
        }

        // 6. Tap / Click text on screen
        val tapMatch = Regex("^(?:tap|click|press|select|dabao)\\s+(?:on\\s+|pe\\s+|par\\s+)?(.+)$").find(n)
            ?: Regex("^(.+?)\\s+(?:pe|par)\\s+(?:tap|click|dabao)(?:\\s+karo|\\s+kardo)?$").find(n)
        if (tapMatch != null) {
            val target = tapMatch.groupValues[1].replace(Regex("\\s+(karo|kardo|button|pe|par)$"), "").trim()
            if (target.isNotEmpty() && target !in setOf("it", "this")) {
                return XyroIntent.TapText(target) to 0.88f
            }
        }

        // 7. System Navigation (Home / Back / Recents / Notifications / Quick Settings / Close App)
        if (containsAny(n, "notification panel", "notifications kholo", "show notifications", "open notifications", "notification dikhao", "notification bar")) {
            return XyroIntent.OpenNotifications to 0.94f
        }
        if (containsAny(n, "quick settings", "control center", "control panel", "quick panel")) {
            return XyroIntent.OpenQuickSettings to 0.94f
        }
        if (containsAny(n, "recents", "recent apps", "recent kholo", "app switcher", "background apps")) {
            return XyroIntent.OpenRecents to 0.93f
        }
        if (n in setOf("home", "go home", "home jao", "home screen", "home screen pe jao", "home par jao") || n.contains("home screen kholo")) {
            return XyroIntent.GoHome to 0.95f
        }
        if (n in setOf("back", "go back", "peeche", "peeche jao", "piche jao", "wapas jao", "wapis jao")) {
            return XyroIntent.GoBack to 0.95f
        }
        if (containsAny(n, "close app", "app band", "close this", "exit app", "app close", "ye app band", "current app close")) {
            return XyroIntent.CloseApp to 0.92f
        }

        // 8. Volume control
        if (containsAnyWord(tokens, "volume", "awaaz", "sound", "mute", "unmute", "chup", "speaker") &&
            !containsAny(n, "sound setting", "sound settings", "sound panel")
        ) {
            val action = parseAdjustAction(n, tokens)
            val pct = if (action.first == AdjustAction.SET_PERCENT) action.second else null
            return XyroIntent.Volume(action.first, pct) to 0.94f
        }

        // 9. Brightness control
        if (containsAnyWord(tokens, "brightness", "chamak") || n.contains("screen light") || n.contains("display light")) {
            val action = parseAdjustAction(n, tokens)
            val pct = if (action.first == AdjustAction.SET_PERCENT) action.second else null
            return XyroIntent.Brightness(action.first, pct) to 0.94f
        }

        // 10. Direct DND & Auto-Rotate toggles
        if (containsAny(n, "dnd", "do not disturb", "disturb mat")) {
            if (containsAny(n, "setting", "settings", "open")) {
                return XyroIntent.OpenSetting(SettingTarget.DND) to 0.90f
            }
            return XyroIntent.SetDnd(resolveToggleState(n, tokens)) to 0.94f
        }
        if (containsAny(n, "auto rotate", "rotation", "screen rotate")) {
            return XyroIntent.SetAutoRotate(resolveToggleState(n, tokens)) to 0.93f
        }

        // 11. Settings panel & toggle intents
        val settingTarget = detectSettingTarget(n, tokens)
        if (settingTarget != null) {
            val reqState = when {
                hasOffSignal(n, tokens) -> ToggleState.OFF
                hasOnSignal(n, tokens) && !containsAny(n, "setting", "settings", "open setting") -> ToggleState.ON
                else -> null
            }
            return XyroIntent.OpenSetting(settingTarget, reqState) to 0.92f
        }

        // 12. Time / Date / Battery status
        if (containsAny(n, "what time", "time kya", "kitne baje", "samay", "aaj ki date", "today date", "date kya", "kya tareekh", "tarikh")) {
            return XyroIntent.ShowTimeDate to 0.92f
        }
        if (containsAny(n, "battery", "charge kitna", "charging status", "battery kitni")) {
            return XyroIntent.ShowBattery to 0.92f
        }

        // 13. Timer
        if (n.contains("timer")) {
            val m = timerRegex.find(n)
            val seconds = if (m != null) {
                val value = m.groupValues[1].toIntOrNull() ?: 60
                val unit = m.groupValues[2].lowercase(Locale.ROOT)
                when {
                    unit.startsWith("h") || unit.startsWith("ghant") -> value * 3600
                    unit.startsWith("m") -> value * 60
                    else -> value
                }
            } else 60
            return XyroIntent.SetTimer(seconds, "Xyro Timer") to 0.93f
        }

        // 14. Alarm (supports "kal subah 7 baje ka alarm", "sadhe 6 baje", "sawa 7", "paune 8")
        if (n.contains("alarm") || n.contains("jaga dena") || n.contains("utha dena") || n.contains("jaga do") || n.contains("utha do")) {
            val (hour24, minute) = parseTime(n)
            val daysFromNow = if (containsAny(n, "kal", "tomorrow")) 1 else 0
            val label = if (containsAny(n, "gym", "workout", "study", "office", "medicine", "dawai", "namaz", "yoga")) {
                extractAlarmLabel(n)
            } else "Xyro Alarm"
            return XyroIntent.SetAlarm(hour24, minute, label, daysFromNow) to 0.94f
        }

        // 15. Phone Call
        val callIntent = parseCallIntent(raw, n, tokens)
        if (callIntent != null) return callIntent to 0.94f

        // 16. SMS / WhatsApp Message
        val msgIntent = parseMessageIntent(raw, n)
        if (msgIntent != null) return msgIntent to 0.93f

        // Quick tap "send" / "bhej do" when already inside WhatsApp or Messages
        if (n in setOf("send", "send karo", "send kardo", "bhej do", "bhejo")) {
            return XyroIntent.TapText("send") to 0.90f
        }

        // 17. Habits
        if (containsAnyWord(tokens, "habit", "habits", "aadat")) {
            return parseHabitIntent(raw, n) to 0.92f
        }

        // 18. Tasks / Todos
        if (containsAnyWord(tokens, "task", "tasks", "todo", "todos", "kaam") &&
            !containsAny(n, "ek kaam karo", "kya kaam")
        ) {
            return parseTaskIntent(raw, n) to 0.91f
        }

        // 19. Calendar / Real Reminders / Meetings
        if (containsAnyWord(tokens, "calendar", "event", "events", "meeting", "schedule", "appointment", "reminder", "remind", "yaad")) {
            return parseCalendarIntent(n) to 0.93f
        }

        // 20. Maps & Navigation
        if (containsAny(n, "navigate", "directions", "route", "rasta", "kahan hai", "map pe", "maps pe", "open map", "google maps", "nearest", "nearby", "nazdeek", "paas me")) {
            val dest = cleanDestination(n)
            val isNav = containsAny(n, "navigate", "directions", "route", "rasta")
            return XyroIntent.MapAction(dest.ifEmpty { "current location" }, isNav) to 0.91f
        }

        // 20b. Google-suite app launching BEFORE WebResearch so "google chrome kholo" / "open google photos" never hijacks to Google Search!
        val hasSearchVerb = containsAnyWord(tokens, "search", "find", "research", "khojo", "play", "chalao")
        if (!hasSearchVerb) {
            val googleSuiteApp = Regex("^(?:open|launch|start|chalu)\\s+(google\\s+(?:chrome|photos|drive|meet|docs|keep|calendar|translate|files|pay)|gpay|chrome|youtube|gmail)$").find(n)?.groupValues?.get(1)
                ?: Regex("^(google\\s+(?:chrome|photos|drive|meet|docs|keep|calendar|translate|files|pay)|gpay|chrome|youtube|gmail)\\s+(?:kholo|khol|open|launch|chalu)(?:\\s+karo|\\s+kardo)?$").find(n)?.groupValues?.get(1)
            if (googleSuiteApp != null) {
                return XyroIntent.OpenApp(googleSuiteApp.trim()) to 0.95f
            }
        }

        // 21. Direct URL browsing (skip if user ALSO asked to search/play, e.g. "open google.com and search python")
        val urlMatch = if (!hasSearchVerb) urlRegex.find(raw) else null
        if (urlMatch != null) {
            var url = urlMatch.value
            if (!url.startsWith("http://") && !url.startsWith("https://")) {
                url = "https://$url"
            }
            return XyroIntent.WebBrowse(url) to 0.94f
        }

        // 22. Compound & Research / Search (YouTube, Wikipedia, Google)
        // Strict: NEVER hijack local phone/screen/app/reminder questions to Google!
        val searchStopWords = listOf(
            "research", "search", "google", "google.com", "chrome", "browser", "browse", "wikipedia", "wiki", "youtube",
            "khojo", "find", "look up", "open", "launch", "go to", "kholo", "khol", "play", "chalao", "lagao",
            "and", "end", "an", "aur", "then", "phir", "fir", "or", "और", "एंड", "फिर", "तथा",
            "please", "plz", "zara", "do", "just", "for", "about", "on", "in", "to", "par", "pe", "me", "mein", "karo", "kardo", "batao", "dikhao",
            "ke baare me", "kya hai"
        )

        val compoundEn = Regex("^(?:(?:open|launch|go to)\\s+)?(google|google\\.com|chrome|browser|youtube|wikipedia|wiki)\\s+(?:par\\s+|pe\\s+|me\\s+)?(?:and|end|an|then|aur|phir|fir)\\s+(?:(?:please|plz|just|do|open|go to)\\s+)*(?:search|find|play|research|look up|browse|google|chalao)?\\s*(?:for|about|on|pe|par)?\\s*(.+)$").find(n)
        if (compoundEn != null) {
            val site = compoundEn.groupValues[1]
            val q = scrubSearchQuery(compoundEn.groupValues[2], searchStopWords)
            val src = when (site) {
                "youtube" -> ResearchSource.YOUTUBE
                "wikipedia", "wiki" -> ResearchSource.WIKIPEDIA
                else -> ResearchSource.GOOGLE
            }
            if (q.isNotEmpty()) {
                return XyroIntent.WebResearch(q, src) to 0.96f
            }
        }

        val compoundHi = Regex("^(google|google\\.com|chrome|browser|youtube|wikipedia|wiki)\\s+(?:kholo|khol|open|par|pe)\\s+(?:(?:and|end|an|aur|phir|fir|ke baad)\\s+)?(.+)$").find(n)
        if (compoundHi != null && (hasSearchVerb || containsAny(n, "par ", "pe ", "aur ", "and ", "end "))) {
            val site = compoundHi.groupValues[1]
            val q = scrubSearchQuery(compoundHi.groupValues[2], searchStopWords)
            val src = when (site) {
                "youtube" -> ResearchSource.YOUTUBE
                "wikipedia", "wiki" -> ResearchSource.WIKIPEDIA
                else -> ResearchSource.GOOGLE
            }
            if (q.isNotEmpty()) {
                return XyroIntent.WebResearch(q, src) to 0.96f
            }
        }

        // Standalone "open google" / "google kholo" (no search query!)
        if (n in setOf("open google", "google kholo", "google khol", "google", "launch google")) {
            return XyroIntent.WebBrowse("https://www.google.com") to 0.94f
        }

        if (containsAny(n, "youtube pe", "youtube par", "play on youtube", "search youtube", "youtube search", "youtube and play", "youtube and search")) {
            val q = scrubSearchQuery(n, searchStopWords + listOf("youtube pe", "youtube par", "play on youtube", "search youtube", "youtube search"))
            return XyroIntent.WebResearch(q.ifEmpty { n }, ResearchSource.YOUTUBE) to 0.92f
        }
        if (containsAnyWord(tokens, "wikipedia", "wiki")) {
            val q = scrubSearchQuery(n, searchStopWords)
            return XyroIntent.WebResearch(q.ifEmpty { n }, ResearchSource.WIKIPEDIA) to 0.92f
        }

        val hasLocalPhoneWord = containsAnyWord(
            tokens,
            "screen", "display", "notification", "notifications", "message", "messages", "msg",
            "battery", "time", "date", "samay", "alarm", "timer", "reminder", "remind",
            "task", "tasks", "habit", "habits", "calendar", "event", "meeting",
            "setting", "settings", "app", "phone", "call", "contact", "dikh", "padho", "pado", "yaad"
        )
        val explicitSearch = containsAnyWord(tokens, "search", "research", "khojo", "browse") ||
            containsAny(n, "google pe", "google par", "on google", "google search")
        val factualQuestion = !hasLocalPhoneWord && containsAny(n, "who is", "what is", "how to", "kaise banaye", "ke baare me", "kya hai")

        if (explicitSearch || factualQuestion) {
            val q = scrubSearchQuery(n, searchStopWords)
            val src = if (containsAny(n, "research", "what is", "who is", "kya hai", "ke baare me")) ResearchSource.WIKIPEDIA else ResearchSource.GOOGLE
            if (q.isNotEmpty()) {
                return XyroIntent.WebResearch(q, src) to 0.89f
            }
        }

        // 23. Open App (English + Hinglish "whatsapp kholo", "open instagram")
        val openAppMatch = Regex("^(?:open|launch|start|chalu)\\s+(.+)$").find(n)
            ?: Regex("^(.+?)\\s+(?:kholo|khol|open|launch|chalu)(?:\\s+karo|\\s+kardo)?$").find(n)
        if (openAppMatch != null) {
            val appName = openAppMatch.groupValues[1]
                .replace(Regex("\\b(app|application|mera|meri|mere|ko|karo|kardo)\\b"), "")
                .replace(Regex("\\s+"), " ")
                .trim()
            if (appName.isNotEmpty() && appName !in setOf("ye", "this", "it", "wo")) {
                return XyroIntent.OpenApp(appName) to 0.87f
            }
        }

        return XyroIntent.Unknown(raw) to 0.25f
    }

    private fun resolveToggleState(n: String, tokens: Set<String>): ToggleState {
        return when {
            hasOffSignal(n, tokens) -> ToggleState.OFF
            hasOnSignal(n, tokens) -> ToggleState.ON
            else -> ToggleState.TOGGLE
        }
    }

    private fun hasOnSignal(n: String, tokens: Set<String>): Boolean {
        return containsAnyWord(tokens, "on", "chalu", "enable", "start", "jala", "jalao", "jalo", "khol", "kholo", "open", "lagao", "laga") ||
            n.contains("turn on") || n.contains("switch on")
    }

    private fun hasOffSignal(n: String, tokens: Set<String>): Boolean {
        return containsAnyWord(tokens, "off", "band", "disable", "stop", "bujha", "bujhao", "close", "hata", "hatao", "shutdown") ||
            n.contains("turn off") || n.contains("switch off")
    }

    private fun parseAdjustAction(n: String, tokens: Set<String>): Pair<AdjustAction, Int?> {
        val pctMatch = percentRegex.find(n)
        if (pctMatch != null) {
            val p = pctMatch.groupValues[1].toIntOrNull()
            if (p != null && p in 0..100) {
                return AdjustAction.SET_PERCENT to p
            }
        }
        return when {
            containsAnyWord(tokens, "unmute") -> AdjustAction.UNMUTE to null
            containsAnyWord(tokens, "mute", "silent", "chup", "band") -> AdjustAction.MUTE to null
            containsAnyWord(tokens, "max", "full", "highest", "zyada") && containsAnyWord(tokens, "full", "max", "highest", "100") -> AdjustAction.MAX to 100
            containsAnyWord(tokens, "min", "lowest", "zero") -> AdjustAction.MIN to 0
            containsAnyWord(tokens, "up", "increase", "badhao", "badha", "zyada", "high", "raise", "upar", "louder", "brighter", "tez") -> AdjustAction.UP to null
            containsAnyWord(tokens, "down", "decrease", "kam", "ghatao", "low", "lower", "dim", "niche", "quieter", "slow") -> AdjustAction.DOWN to null
            else -> AdjustAction.UP to null
        }
    }

    private fun detectSettingTarget(n: String, tokens: Set<String>): SettingTarget? {
        return when {
            containsAnyWord(tokens, "wifi", "wireless") -> SettingTarget.WIFI
            containsAnyWord(tokens, "bluetooth", "bt") -> SettingTarget.BLUETOOTH
            containsAny(n, "mobile data", "cellular", "data roaming", "sim data") || ("data" in tokens && (hasOnSignal(n, tokens) || hasOffSignal(n, tokens))) -> SettingTarget.MOBILE_DATA
            containsAnyWord(tokens, "hotspot", "tethering") -> SettingTarget.HOTSPOT
            containsAny(n, "airplane", "flight mode", "aeroplane") -> SettingTarget.AIRPLANE_MODE
            containsAnyWord(tokens, "location", "gps") -> SettingTarget.LOCATION
            containsAny(n, "battery saver", "power saver", "battery setting") -> SettingTarget.BATTERY
            containsAny(n, "dark mode", "night mode", "display setting", "display settings", "screen timeout", "wallpaper") -> SettingTarget.DISPLAY
            containsAny(n, "sound setting", "sound settings", "vibration setting", "ringtone") -> SettingTarget.SOUND
            containsAnyWord(tokens, "storage", "memory space") -> SettingTarget.STORAGE
            containsAny(n, "app settings", "manage apps", "all apps") -> SettingTarget.APPS
            containsAny(n, "notification setting", "notification settings") -> SettingTarget.NOTIFICATIONS
            containsAnyWord(tokens, "accessibility") -> SettingTarget.ACCESSIBILITY
            containsAnyWord(tokens, "security", "privacy", "fingerprint", "biometric") -> SettingTarget.SECURITY
            containsAny(n, "date and time", "time setting") -> SettingTarget.DATE_TIME
            containsAnyWord(tokens, "language", "bhasha") -> SettingTarget.LANGUAGE
            containsAnyWord(tokens, "cast", "mirror") -> SettingTarget.CAST
            containsAnyWord(tokens, "nfc") -> SettingTarget.NFC
            containsAnyWord(tokens, "vpn") -> SettingTarget.VPN
            containsAny(n, "developer option", "developer settings", "usb debugging") -> SettingTarget.DEVELOPER
            containsAnyWord(tokens, "settings", "setting") -> SettingTarget.GENERAL
            else -> null
        }
    }

    private fun parseTime(n: String): Pair<Int, Int> {
        // Handle Hindi spoken times: "sadhe 6" (6:30), "sawa 7" (7:15), "paune 8" (7:45)
        val sadhe = Regex("\\bsadhe\\s+(\\d{1,2})\\b").find(n)
        val sawa = Regex("\\bsawa\\s+(\\d{1,2})\\b").find(n)
        val paune = Regex("\\bpaune\\s+(\\d{1,2})\\b").find(n)

        var hour: Int
        val minute: Int
        var ampm = ""

        when {
            sadhe != null -> {
                hour = sadhe.groupValues[1].toIntOrNull() ?: 7
                minute = 30
            }
            sawa != null -> {
                hour = sawa.groupValues[1].toIntOrNull() ?: 7
                minute = 15
            }
            paune != null -> {
                val base = paune.groupValues[1].toIntOrNull() ?: 7
                hour = if (base <= 1) 12 else base - 1
                minute = 45
            }
            else -> {
                val spaced = Regex("\\b(\\d{1,2})\\s+(\\d{2})\\s*(am|pm)?\\b", RegexOption.IGNORE_CASE).find(n)
                val m = timeRegex.find(n)
                if (spaced != null && (spaced.groupValues[2].toIntOrNull() ?: 99) in 0..59) {
                    hour = spaced.groupValues[1].toIntOrNull() ?: 7
                    minute = spaced.groupValues[2].toIntOrNull() ?: 0
                    ampm = spaced.groupValues[3].lowercase(Locale.ROOT)
                } else if (m != null) {
                    hour = m.groupValues[1].toIntOrNull() ?: 7
                    minute = m.groupValues[2].toIntOrNull() ?: 0
                    ampm = m.groupValues[3].lowercase(Locale.ROOT).replace(".", "")
                } else {
                    return 7 to 0
                }
            }
        }

        when {
            ampm == "pm" && hour < 12 -> hour += 12
            ampm == "am" && hour == 12 -> hour = 0
            containsAny(n, "shaam", "evening", "raat", "night", "dopahar", "afternoon") && hour in 1..11 -> {
                if (!(containsAny(n, "raat") && hour == 12)) hour += 12
            }
            containsAny(n, "subah", "morning") && hour == 12 -> hour = 0
        }
        return hour.coerceIn(0, 23) to minute.coerceIn(0, 59)
    }

    private fun extractAlarmLabel(n: String): String {
        return when {
            "gym" in n || "workout" in n -> "Gym"
            "study" in n -> "Study"
            "office" in n -> "Office"
            "medicine" in n || "dawai" in n -> "Medicine"
            "yoga" in n -> "Yoga"
            "namaz" in n -> "Prayer"
            else -> "Xyro Alarm"
        }
    }

    private fun parseCallIntent(raw: String, n: String, tokens: Set<String>): XyroIntent.CallContact? {
        val hasCallWord = containsAnyWord(tokens, "call", "dial", "phone", "ring") || n.contains("phone lagao") || n.contains("call lagao")
        if (!hasCallWord || n.contains("phone settings") || n.contains("call history")) return null

        // Hinglish: "mummy ko call karo" / "rahul ko phone lagao"
        val hiMatch = Regex("^(.+?)\\s+(?:ko|pe|par)\\s+(?:call|phone|dial|ring)(?:\\s+(?:karo|kardo|lagao|laga|milao|mila))?$").find(n)
        if (hiMatch != null) {
            val target = hiMatch.groupValues[1].trim()
            if (target.isNotEmpty()) return XyroIntent.CallContact(target)
        }

        // English: "call mom" / "dial 9876543210"
        val enMatch = Regex("^(?:make a\\s+)?(?:call|dial|ring|phone)\\s+(?:to\\s+)?(.+)$").find(n)
        if (enMatch != null) {
            val target = enMatch.groupValues[1]
                .replace(Regex("\\s+(karo|kardo|lagao|please|ko|pe|par)$"), "")
                .trim()
            if (target.isNotEmpty()) return XyroIntent.CallContact(target)
        }

        // Phone number anywhere in raw command
        val numMatch = Regex("(\\+?\\d[\\d\\s-]{5,14}\\d)").find(raw)
        if (numMatch != null) {
            return XyroIntent.CallContact(numMatch.value.replace(Regex("[\\s-]"), ""))
        }

        return null
    }

    private fun parseMessageIntent(raw: String, n: String): XyroIntent.SendMessage? {
        val viaWa = containsAny(n, "whatsapp", "watsapp")
        val hasMsgCue = containsAny(n, "message", "msg", "sms", "text ") || (viaWa && containsAny(n, "bhejo", "send", "karo", "kardo"))
        if (!hasMsgCue) return null

        // Hinglish: "whatsapp par rahul ko message bhejo hello" / "rahul ko whatsapp pe hello bhejo" / "ye message rahul ko send kar do"
        val cleanedPrefix = n
            .replace(Regex("^(?:whatsapp|watsapp)\\s+(?:par|pe|me)\\s+"), "")
            .replace(Regex("^(?:ye|this|ek)\\s+(?:message|msg|sms)\\s+"), "")
            .trim()

        // Pattern A: "rahul ko message/whatsapp (par/pe) send/bhejo <body>"
        val hiA = Regex("^(.+?)\\s+ko\\s+(?:whatsapp\\s+(?:par|pe|me)\\s+)?(?:message|msg|sms|text)?\\s*(?:bhejo|bhej\\s*do|send|karo|kardo)(?:\\s+(.+))?$").find(cleanedPrefix)
        if (hiA != null) {
            val recipient = hiA.groupValues[1].replace(Regex("\\b(ko|pe|par|whatsapp|watsapp|message|msg|sms)\\b"), "").trim()
            val body = hiA.groupValues[2]
                .replace(Regex("^(?:on|par|pe)\\s+whatsapp\\s*"), "")
                .replace(Regex("^(?:karo|kardo|kar\\s*do|do)$"), "")
                .replace(Regex("\\s+(?:karo|kardo|kar\\s*do)$"), "")
                .trim()
            if (recipient.isNotEmpty() && recipient !in setOf("ye", "this", "it")) {
                return XyroIntent.SendMessage(recipient, body, viaWa)
            }
        }

        // Pattern B: "rahul ko <body words> whatsapp par/pe bhejo" or "rahul ko <body words> bhejo"
        val hiB = Regex("^([a-z0-9+]+)\\s+ko\\s+(.+?)\\s+(?:(?:whatsapp|watsapp)\\s+(?:par|pe|me)\\s+)?(?:bhejo|bhej\\s*do|send(?:\\s+karo|\\s+kardo)?)$").find(cleanedPrefix)
        if (hiB != null) {
            val recipient = hiB.groupValues[1].trim()
            val body = hiB.groupValues[2].replace(Regex("^(?:message|msg|sms)\\s*"), "").trim()
            if (recipient.isNotEmpty()) {
                return XyroIntent.SendMessage(recipient, body, viaWa)
            }
        }

        // Pattern C: "send <body words> to rahul on whatsapp"
        val enWa = Regex("^(?:send|message|msg|text)\\s+(.+?)\\s+to\\s+([a-z0-9 +]+?)(?:\\s+(?:on|via)\\s+(?:whatsapp|watsapp|sms))?$").find(n)
        if (enWa != null) {
            val body = enWa.groupValues[1].replace(Regex("^(?:a\\s+)?(?:message|msg|sms|text)\\s*"), "").trim()
            val recipient = enWa.groupValues[2].trim()
            if (recipient.isNotEmpty()) {
                return XyroIntent.SendMessage(recipient, body, viaWa)
            }
        }

        // Pattern D: "send message to mom saying call me" / "message rahul hello"
        val enMatch = Regex("^(?:send\\s+)?(?:message|msg|sms|text)\\s+(?:to\\s+)?([a-zA-Z0-9 +]+?)(?:\\s+(?:saying|that|msg|:|on whatsapp)\\s+(.+))?$").find(raw)
        if (enMatch != null) {
            val recipient = enMatch.groupValues[1].replace(Regex("\\s+(?:on|via)\\s+whatsapp$", RegexOption.IGNORE_CASE), "").trim()
            val body = enMatch.groupValues[2].trim()
            if (recipient.isNotEmpty()) return XyroIntent.SendMessage(recipient, body, viaWa)
        }
        return null
    }

    private fun parseHabitIntent(raw: String, n: String): XyroIntent {
        if (containsAny(n, "show", "list", "dikhao", "batao", "my habits", "meri habit")) {
            return XyroIntent.HabitList
        }
        if (containsAny(n, "complete", "done", "finish", "ho gaya", "ho gayi", "tick", "check", "mark")) {
            val q = cleanQuery(n, listOf("habit", "habits", "aadat", "complete", "done", "finish", "mark", "as", "ho gaya", "ho gayi", "karo", "kardo", "tick", "check", "ki", "ka", "ko"))
            return XyroIntent.HabitComplete(q)
        }
        val title = cleanQuery(n, listOf("add", "new", "create", "start", "habit", "habits", "aadat", "jodo", "jod", "banao", "bana", "karo", "kardo", "ki", "ka", "daily", "roz", "track", "my", "a", "to"))
            .ifEmpty { raw }
            .replaceFirstChar { if (it.isLowerCase()) it.titlecase(Locale.ROOT) else it.toString() }
        return XyroIntent.HabitAdd(title)
    }

    private fun parseTaskIntent(raw: String, n: String): XyroIntent {
        if (containsAny(n, "show", "list", "dikhao", "batao", "my tasks", "mere task", "pending")) {
            return XyroIntent.TaskList
        }
        if (containsAny(n, "complete", "done", "finish", "ho gaya", "ho gayi", "tick", "mark")) {
            val q = cleanQuery(n, listOf("task", "tasks", "todo", "kaam", "complete", "done", "finish", "mark", "as", "ho gaya", "ho gayi", "karo", "kardo"))
            return XyroIntent.TaskComplete(q)
        }
        val due = when {
            containsAny(n, "kal", "tomorrow") -> "Tomorrow"
            containsAny(n, "aaj", "today") -> "Today"
            else -> "Today"
        }
        val priority = when {
            containsAny(n, "urgent", "important", "high", "zaroori", "jaruri") -> "High"
            else -> "Normal"
        }
        val title = cleanQuery(n, listOf("add", "new", "create", "task", "tasks", "todo", "todos", "kaam", "jodo", "jod", "banao", "bana", "karo", "kardo", "ki", "ka", "to", "a", "my", "for", "tomorrow", "today", "kal", "aaj", "urgent", "high", "important", "zaroori", "jaruri", "priority"))
            .ifEmpty { raw }
            .replaceFirstChar { if (it.isLowerCase()) it.titlecase(Locale.ROOT) else it.toString() }
        return XyroIntent.TaskAdd(title, due, priority)
    }

    private fun parseCalendarIntent(n: String): XyroIntent {
        val isCreate = containsAny(n, "yaad", "remind", "add", "jodo", "lagao", "banao", "schedule", "create", "set")
        if (!isCreate && containsAny(n, "show", "list", "dikhao", "batao", "what is on", "today schedule", "aaj ka schedule", "kya hai")) {
            return XyroIntent.CalendarList
        }

        val isTomorrow = containsAny(n, "kal", "tomorrow")
        var triggerAtMillis: Long? = null
        val relMatch = Regex("(?:in\\s+)?(\\d+)\\s*(minute|min|minutes|hour|hr|hours|ghante|ghanta)(?:\\s+(?:baad|me|later))?").find(n)
        val hasAbsoluteTime = timeRegex.find(n) != null || containsAny(n, "sadhe", "sawa", "paune")

        val timeLabel = if (relMatch != null && (containsAny(n, "baad", "later", "in "))) {
            val value = relMatch.groupValues[1].toIntOrNull() ?: 10
            val unit = relMatch.groupValues[2].lowercase(Locale.ROOT)
            val offsetMs = if (unit.startsWith("h") || unit.startsWith("ghant")) value * 3600_000L else value * 60_000L
            triggerAtMillis = System.currentTimeMillis() + offsetMs
            if (unit.startsWith("h") || unit.startsWith("ghant")) "In ${value}h" else "In ${value}m"
        } else {
            val cal = java.util.Calendar.getInstance()
            if (isTomorrow) cal.add(java.util.Calendar.DAY_OF_YEAR, 1)
            val (h, min) = if (hasAbsoluteTime) parseTime(n) else (9 to 0)
            cal.set(java.util.Calendar.HOUR_OF_DAY, h)
            cal.set(java.util.Calendar.MINUTE, min)
            cal.set(java.util.Calendar.SECOND, 0)
            cal.set(java.util.Calendar.MILLISECOND, 0)
            if (!isTomorrow && cal.timeInMillis <= System.currentTimeMillis()) {
                cal.add(java.util.Calendar.DAY_OF_YEAR, 1)
            }
            if (hasAbsoluteTime || isTomorrow) {
                triggerAtMillis = cal.timeInMillis
            }
            buildString {
                append(if (isTomorrow) "Tomorrow" else "Today")
                if (hasAbsoluteTime || isTomorrow) {
                    append(" ")
                    append(String.format(Locale.ROOT, "%02d:%02d", h, min))
                }
            }
        }

        val title = cleanQuery(
            n,
            listOf(
                "add", "create", "schedule", "calendar", "event", "reminder", "remind", "mujhe", "me", "to", "at", "on", "for",
                "pe", "par", "ko", "ka", "ki", "ke", "baje", "subah", "shaam", "raat", "kal", "aaj", "today", "tomorrow",
                "jodo", "jod", "lagao", "laga", "banao", "yaad", "dilana", "dila", "dena", "karna", "hai", "karo", "kardo",
                "am", "pm", "sadhe", "sawa", "paune", "baad", "later", "in", "minute", "minutes", "min", "hour", "hours", "ghante", "ghanta", "ye"
            )
        )
            .replace(Regex("\\b\\d{1,2}(:\\d{2})?\\b"), "")
            .replace(Regex("\\s+"), " ")
            .trim()
            .ifEmpty { "Scheduled Reminder" }
            .replaceFirstChar { if (it.isLowerCase()) it.titlecase(Locale.ROOT) else it.toString() }
        return XyroIntent.CalendarAdd(title, timeLabel, triggerAtMillis)
    }

    private fun cleanDestination(n: String): String {
        return cleanQuery(
            n,
            listOf(
                "navigate", "directions", "route", "rasta", "kahan hai", "where is",
                "map pe", "maps pe", "open map", "google maps", "map", "maps",
                "ka", "ki", "ke", "ko", "to", "for", "show", "dikhao", "batao",
                "find", "search", "me", "pe", "par", "mujhe", "karo", "kardo"
            )
        )
    }

    private fun scrubSearchQuery(input: String, removePhrases: List<String>): String {
        var result = cleanQuery(input, removePhrases)
        val leadingFillers = setOf(
            "and", "end", "an", "aur", "or", "then", "phir", "fir",
            "for", "about", "on", "in", "to", "par", "pe", "me", "mein",
            "open", "search", "find", "play", "please", "plz", "do", "just",
            "और", "एंड", "फिर", "तथा", "&"
        )
        val tokens = result.split(Regex("\\s+")).filter { it.isNotBlank() }.toMutableList()
        while (tokens.isNotEmpty() && tokens.first().lowercase(Locale.ROOT) in leadingFillers) {
            tokens.removeAt(0)
        }
        while (tokens.isNotEmpty() && tokens.last().lowercase(Locale.ROOT) in leadingFillers) {
            tokens.removeAt(tokens.lastIndex)
        }
        return tokens.joinToString(" ").trim()
    }

    private fun cleanQuery(n: String, removePhrases: List<String>): String {
        var result = " $n "
        for (phrase in removePhrases.sortedByDescending { it.length }) {
            // Use whitespace boundaries instead of \b so Devanagari words (e.g. और, एंड) are also stripped accurately!
            result = result.replace(Regex("(?<=^|\\s)${Regex.escape(phrase)}(?=\\s|$)", RegexOption.IGNORE_CASE), " ")
        }
        return result.replace(Regex("\\s+"), " ").trim()
    }

    private fun containsAny(text: String, vararg terms: String): Boolean {
        return terms.any { text.contains(it) }
    }

    private fun containsAnyWord(tokens: Set<String>, vararg words: String): Boolean {
        return words.any { it in tokens }
    }
}
