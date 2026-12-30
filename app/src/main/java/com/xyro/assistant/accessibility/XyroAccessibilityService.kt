package com.xyro.assistant.accessibility

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.graphics.Path
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import com.xyro.assistant.core.XyroPrefs
import com.xyro.assistant.model.ScrollDirection
import java.util.Locale

/**
 * AccessibilityService enabling Xyro to automate other apps:
 * - Scroll, tap by text, home/back/recents/notifications/quick settings, lock, screenshot
 * - Reels & Shorts voice controls: Next/Prev, Like, Open/Close Comments, Share / Share to WhatsApp,
 *   Save/Bookmark, Follow/Subscribe, Play/Pause
 * - Auto-Skip Ads on YouTube, Instagram, and Facebook (with strict debounce cooldown)
 */
class XyroAccessibilityService : AccessibilityService() {

    private val mainHandler = Handler(Looper.getMainLooper())
    private var lastAutoSkipMs = 0L
    private var lastEventCheckMs = 0L
    private var prefs: XyroPrefs? = null

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
        prefs = XyroPrefs(this)
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        val pkg = event?.packageName?.toString() ?: return
        if (pkg.isBlank() || pkg == packageName) return
        lastForegroundPackage = pkg

        // Auto-skip ads ONLY on YouTube, Instagram, and Facebook when enabled
        val enabled = prefs?.autoSkipAds ?: false
        if (!enabled) return
        if (pkg !in adTargetPackages) return

        val now = System.currentTimeMillis()
        // Throttle tree scans so battery & UI stay silky smooth
        if (now - lastEventCheckMs < 700L || now - lastAutoSkipMs < AUTO_SKIP_COOLDOWN_MS) return
        lastEventCheckMs = now

        tryAutoSkipAd(pkg)
    }

    override fun onInterrupt() {}

    override fun onDestroy() {
        mainHandler.removeCallbacksAndMessages(null)
        if (instance === this) instance = null
        super.onDestroy()
    }

    fun goHome(): Boolean = performGlobalAction(GLOBAL_ACTION_HOME)

    fun goBack(): Boolean = performGlobalAction(GLOBAL_ACTION_BACK)

    fun openRecents(): Boolean = performGlobalAction(GLOBAL_ACTION_RECENTS)

    fun openNotifications(): Boolean = performGlobalAction(GLOBAL_ACTION_NOTIFICATIONS)

    fun openQuickSettings(): Boolean = performGlobalAction(GLOBAL_ACTION_QUICK_SETTINGS)

    fun lockScreen(): Boolean =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) performGlobalAction(GLOBAL_ACTION_LOCK_SCREEN) else false

    fun takeScreenshot(): Boolean =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) performGlobalAction(GLOBAL_ACTION_TAKE_SCREENSHOT) else false

    /**
     * Reads visible text on the current screen so Jarvis can summarize and speak it aloud.
     */
    fun readScreenText(maxChars: Int = 360): String {
        val root = rootInActiveWindow ?: return ""
        val parts = LinkedHashSet<String>()
        collectVisibleText(root, parts, depth = 0, limit = 28)
        if (parts.isEmpty()) return ""
        val joined = parts.joinToString(". ")
        return if (joined.length > maxChars) joined.take(maxChars).substringBeforeLast(" ").ifBlank { joined.take(maxChars) } + "..." else joined
    }

    private fun collectVisibleText(node: AccessibilityNodeInfo?, out: LinkedHashSet<String>, depth: Int, limit: Int) {
        if (node == null || depth > 18 || out.size >= limit) return
        if (node.isVisibleToUser) {
            val txt = node.text?.toString()?.trim().orEmpty()
            val desc = node.contentDescription?.toString()?.trim().orEmpty()
            val best = when {
                txt.length >= 2 -> txt
                desc.length >= 3 -> desc
                else -> ""
            }
            if (best.isNotEmpty() && best.length <= 180) {
                out.add(best)
            }
        }
        for (i in 0 until node.childCount) {
            if (out.size >= limit) return
            collectVisibleText(node.getChild(i), out, depth + 1, limit)
        }
    }

    fun scroll(direction: ScrollDirection): Boolean {
        if (direction == ScrollDirection.TOP || direction == ScrollDirection.BOTTOM) {
            val stepDir = if (direction == ScrollDirection.TOP) ScrollDirection.UP else ScrollDirection.DOWN
            var anyOk = false
            repeat(4) { if (dispatchSwipe(stepDir, 260L)) anyOk = true }
            return anyOk
        }
        if (dispatchSwipe(direction, 260L)) return true
        val root = rootInActiveWindow ?: return false
        val action = when (direction) {
            ScrollDirection.DOWN, ScrollDirection.RIGHT -> AccessibilityNodeInfo.ACTION_SCROLL_FORWARD
            else -> AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD
        }
        return findAndScroll(root, action)
    }

    // --- Reels / Shorts / Feed Controls ---

    fun nextReel(): Boolean = dispatchSwipe(ScrollDirection.DOWN, 170L)

    fun previousReel(): Boolean = dispatchSwipe(ScrollDirection.UP, 170L)

    fun likeCurrentReel(): Boolean {
        val root = rootInActiveWindow
        if (root != null) {
            val clicked = clickFirstMatching(
                root,
                terms = listOf("like button", "like this", "like", "double tap to like", "thumbs up", "लाइक"),
                viewIdHints = listOf("like_button", "row_feed_button_like", "like_icon", "reel_like")
            )
            if (clicked) return true
        }
        // Fallback: crisp double-tap on center of screen (likes Reels/Shorts/TikTok-style feeds!)
        return dispatchDoubleTapCenter()
    }

    fun openComments(): Boolean {
        val root = rootInActiveWindow ?: return false
        return clickFirstMatching(
            root,
            terms = listOf("comment", "comments", "view all comments", "कमेंट", "टिप्पणी"),
            viewIdHints = listOf("comment_button", "row_feed_button_comment", "comments_count", "reel_comment")
        )
    }

    fun closeComments(): Boolean = goBack()

    fun shareCurrentReel(targetApp: String? = null): Boolean {
        val root = rootInActiveWindow ?: return false
        val openedShare = clickFirstMatching(
            root,
            terms = listOf("share", "send", "शेयर"),
            viewIdHints = listOf("share_button", "row_feed_button_share", "reel_share", "direct_share")
        )
        if (openedShare && !targetApp.isNullOrBlank()) {
            val dest = targetApp.trim().lowercase(Locale.ROOT)
            mainHandler.postDelayed({
                runCatching {
                    val shareRoot = rootInActiveWindow ?: return@runCatching
                    clickFirstMatching(
                        shareRoot,
                        terms = listOf(dest),
                        viewIdHints = listOf(dest)
                    )
                }
            }, 580L)
        }
        return openedShare
    }

    fun saveCurrentReel(): Boolean {
        val root = rootInActiveWindow ?: return false
        return clickFirstMatching(
            root,
            terms = listOf("save", "bookmark", "add to saved", "सेव"),
            viewIdHints = listOf("save_button", "row_feed_button_save", "bookmark")
        )
    }

    fun followOrSubscribe(): Boolean {
        val root = rootInActiveWindow ?: return false
        return clickFirstMatching(
            root,
            terms = listOf("follow", "subscribe", "फ़ॉलो", "फॉलो", "सदस्यता"),
            viewIdHints = listOf("subscribe_button", "follow_button", "follow")
        )
    }

    fun playPauseMedia(): Boolean {
        val root = rootInActiveWindow
        if (root != null) {
            val ok = clickFirstMatching(
                root,
                terms = listOf("pause video", "play video", "pause", "play"),
                viewIdHints = listOf("player_control_play_pause_replay_button", "play_pause")
            )
            if (ok) return true
        }
        return dispatchTapCenter()
    }

    fun skipAdNow(): Boolean {
        val pkg = lastForegroundPackage.orEmpty()
        return tryAutoSkipAd(pkg, force = true)
    }

    private fun tryAutoSkipAd(pkg: String, force: Boolean = false): Boolean {
        val root = rootInActiveWindow ?: return false

        // 1. Always look for explicit Skip Ad button first (YouTube, Facebook, video players)
        val clickedSkip = clickFirstMatching(
            root,
            terms = listOf(
                "skip ad", "skip ads", "skip video", "skip",
                "विज्ञापन छोड़ें", "स्किप करें", "स्किप"
            ),
            viewIdHints = listOf("skip_ad_button", "skip_ad_button_text", "ad_skip"),
            strictShortButton = true
        )
        if (clickedSkip) {
            lastAutoSkipMs = System.currentTimeMillis()
            return true
        }

        // 2. On Instagram & Facebook Reels/Feed: detect "Sponsored" ad badge and swipe past it
        if (force || pkg.contains("instagram") || pkg.contains("facebook")) {
            val hasSponsored = containsExactLabel(
                root,
                listOf("sponsored", "paid partnership", "प्रायोजित", "ad ·")
            )
            if (hasSponsored) {
                val swiped = dispatchSwipe(ScrollDirection.DOWN, 160L)
                if (swiped) {
                    lastAutoSkipMs = System.currentTimeMillis()
                    return true
                }
            }
        }
        return false
    }

    fun tapByText(query: String): Boolean {
        val root = rootInActiveWindow ?: return false
        val target = query.trim().lowercase(Locale.ROOT)
        if (target.isEmpty()) return false
        val matches = root.findAccessibilityNodeInfosByText(target)
        for (node in matches) {
            if (clickSelfOrParent(node)) return true
        }
        return findAndClickRecursive(root, listOf(target), emptyList(), strictShortButton = false)
    }

    private fun clickFirstMatching(
        root: AccessibilityNodeInfo,
        terms: List<String>,
        viewIdHints: List<String>,
        strictShortButton: Boolean = true
    ): Boolean {
        // First pass: exact/prefix & viewId match (fastest & avoids tapping captions/titles)
        if (findAndClickRecursive(root, terms, viewIdHints, strictShortButton = strictShortButton)) return true
        // Second pass: Android indexed text search WITH same strict & negative guards
        for (term in terms) {
            val nodes = runCatching { root.findAccessibilityNodeInfosByText(term) }.getOrNull().orEmpty()
            for (n in nodes) {
                val label = n.text?.toString()?.trim()?.lowercase(Locale.ROOT).orEmpty()
                val desc = n.contentDescription?.toString()?.trim()?.lowercase(Locale.ROOT).orEmpty()
                if (matchesButtonText(label, desc, listOf(term), strictShortButton) &&
                    !isNegativeActionNode(label, desc, terms)
                ) {
                    if (clickSelfOrParent(n)) return true
                }
            }
        }
        return false
    }

    private fun findAndClickRecursive(
        node: AccessibilityNodeInfo?,
        terms: List<String>,
        viewIdHints: List<String>,
        depth: Int = 0,
        strictShortButton: Boolean = true
    ): Boolean {
        if (node == null || depth > 18) return false
        val label = node.text?.toString()?.trim()?.lowercase(Locale.ROOT).orEmpty()
        val desc = node.contentDescription?.toString()?.trim()?.lowercase(Locale.ROOT).orEmpty()
        val id = node.viewIdResourceName?.lowercase(Locale.ROOT).orEmpty()

        val idHit = viewIdHints.isNotEmpty() && id.isNotEmpty() && viewIdHints.any { id.contains(it) }
        val textHit = matchesButtonText(label, desc, terms, strictShortButton)

        if ((idHit || textHit) && !isNegativeActionNode(label, desc, terms)) {
            if (clickSelfOrParent(node)) return true
        }

        for (i in 0 until node.childCount) {
            if (findAndClickRecursive(node.getChild(i), terms, viewIdHints, depth + 1, strictShortButton)) return true
        }
        return false
    }

    private fun matchesButtonText(
        label: String,
        desc: String,
        terms: List<String>,
        strictShortButton: Boolean
    ): Boolean {
        if (label.isEmpty() && desc.isEmpty()) return false
        return terms.any { term ->
            val t = term.lowercase(Locale.ROOT)
            val isMultiWord = t.contains(" ")
            val labelOk = label.isNotEmpty() && (!strictShortButton || label.length <= 32) && (
                label == t ||
                    label.startsWith("$t ") ||
                    label.startsWith("$t(") ||
                    label.startsWith("$t,") ||
                    (isMultiWord && label.contains(t)) ||
                    (!strictShortButton && t.length >= 4 && label.contains(t))
                )
            val descOk = desc.isNotEmpty() && (!strictShortButton || desc.length <= 40) && (
                desc == t ||
                    desc.startsWith("$t ") ||
                    desc.startsWith("$t(") ||
                    desc.startsWith("$t,") ||
                    (isMultiWord && desc.contains(t)) ||
                    (!strictShortButton && t.length >= 4 && desc.contains(t))
                )
            labelOk || descOk
        }
    }

    private fun isNegativeActionNode(label: String, desc: String, terms: List<String>): Boolean {
        val hasFollow = terms.contains("follow")
        val hasSub = terms.contains("subscribe")
        val hasLike = terms.contains("like")
        val hasSave = terms.contains("save")
        return (hasFollow && (label.contains("following") || desc.contains("following") || label.contains("followers") || desc.contains("followers"))) ||
            (hasSub && (label.contains("subscribed") || desc.contains("subscribed") || label.contains("subscribers") || desc.contains("subscribers"))) ||
            (hasLike && (label.contains("dislike") || desc.contains("dislike") || label.contains("unlike") || desc.contains("unlike"))) ||
            (hasSave && (label == "saved" || desc.contains("unsave") || label.contains("unsave")))
    }

    private fun containsExactLabel(node: AccessibilityNodeInfo?, labels: List<String>, depth: Int = 0): Boolean {
        if (node == null || depth > 14) return false
        val text = node.text?.toString()?.trim()?.lowercase(Locale.ROOT).orEmpty()
        val desc = node.contentDescription?.toString()?.trim()?.lowercase(Locale.ROOT).orEmpty()
        if (labels.any { lbl -> text == lbl || desc == lbl || text.startsWith("$lbl ") || desc.startsWith("$lbl ") }) {
            return true
        }
        for (i in 0 until node.childCount) {
            if (containsExactLabel(node.getChild(i), labels, depth + 1)) return true
        }
        return false
    }

    private fun clickSelfOrParent(start: AccessibilityNodeInfo?): Boolean {
        var current = start
        var depth = 0
        while (current != null && depth < 5) {
            if (current.isClickable) {
                return current.performAction(AccessibilityNodeInfo.ACTION_CLICK)
            }
            current = current.parent
            depth++
        }
        return false
    }

    private fun findAndScroll(node: AccessibilityNodeInfo?, action: Int, depth: Int = 0): Boolean {
        if (node == null || depth > 14) return false
        if (node.isScrollable && node.performAction(action)) return true
        for (i in 0 until node.childCount) {
            if (findAndScroll(node.getChild(i), action, depth + 1)) return true
        }
        return false
    }

    private fun dispatchSwipe(direction: ScrollDirection, durationMs: Long): Boolean {
        val metrics = resources.displayMetrics
        val w = metrics.widthPixels.toFloat()
        val h = metrics.heightPixels.toFloat()
        val path = Path()
        when (direction) {
            ScrollDirection.DOWN, ScrollDirection.BOTTOM -> {
                path.moveTo(w * 0.5f, h * 0.78f)
                path.lineTo(w * 0.5f, h * 0.20f)
            }
            ScrollDirection.UP, ScrollDirection.TOP -> {
                path.moveTo(w * 0.5f, h * 0.26f)
                path.lineTo(w * 0.5f, h * 0.80f)
            }
            ScrollDirection.LEFT -> {
                path.moveTo(w * 0.2f, h * 0.5f)
                path.lineTo(w * 0.8f, h * 0.5f)
            }
            ScrollDirection.RIGHT -> {
                path.moveTo(w * 0.8f, h * 0.5f)
                path.lineTo(w * 0.2f, h * 0.5f)
            }
        }
        val stroke = GestureDescription.StrokeDescription(path, 0L, durationMs)
        return dispatchGesture(GestureDescription.Builder().addStroke(stroke).build(), null, null)
    }

    private fun dispatchTapCenter(): Boolean {
        val metrics = resources.displayMetrics
        val p = Path().apply { moveTo(metrics.widthPixels * 0.5f, metrics.heightPixels * 0.5f) }
        val stroke = GestureDescription.StrokeDescription(p, 0L, 60L)
        return dispatchGesture(GestureDescription.Builder().addStroke(stroke).build(), null, null)
    }

    private fun dispatchDoubleTapCenter(): Boolean {
        val metrics = resources.displayMetrics
        val x = metrics.widthPixels * 0.5f
        val y = metrics.heightPixels * 0.48f
        val p1 = Path().apply { moveTo(x, y) }
        val p2 = Path().apply { moveTo(x, y) }
        val g = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(p1, 0L, 45L))
            .addStroke(GestureDescription.StrokeDescription(p2, 110L, 45L))
            .build()
        return dispatchGesture(g, null, null)
    }

    companion object {
        private const val AUTO_SKIP_COOLDOWN_MS = 2500L

        private val adTargetPackages = setOf(
            "com.google.android.youtube",
            "com.instagram.android",
            "com.facebook.katana",
            "com.facebook.lite"
        )

        @Volatile
        var instance: XyroAccessibilityService? = null
            private set

        @Volatile
        var lastForegroundPackage: String? = null
            private set

        fun isEnabled(): Boolean = instance != null
    }
}
