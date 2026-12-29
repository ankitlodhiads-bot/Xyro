package com.xyro.assistant.accessibility

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.graphics.Path
import android.os.Build
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import com.xyro.assistant.model.ScrollDirection

/**
 * AccessibilityService enabling Xyro to automate other apps:
 * scroll, tap by visible text, go home/back, open recents/notifications/quick settings,
 * lock screen, and take screenshots.
 */
class XyroAccessibilityService : AccessibilityService() {

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        // Track active package for contextual feedback
        event?.packageName?.toString()?.let { pkg ->
            if (pkg.isNotBlank() && pkg != packageName) {
                lastForegroundPackage = pkg
            }
        }
    }

    override fun onInterrupt() {
        // No continuous loop to interrupt
    }

    override fun onDestroy() {
        super.onDestroy()
        if (instance === this) {
            instance = null
        }
    }

    fun goHome(): Boolean = performGlobalAction(GLOBAL_ACTION_HOME)

    fun goBack(): Boolean = performGlobalAction(GLOBAL_ACTION_BACK)

    fun openRecents(): Boolean = performGlobalAction(GLOBAL_ACTION_RECENTS)

    fun openNotifications(): Boolean = performGlobalAction(GLOBAL_ACTION_NOTIFICATIONS)

    fun openQuickSettings(): Boolean = performGlobalAction(GLOBAL_ACTION_QUICK_SETTINGS)

    fun lockScreen(): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            performGlobalAction(GLOBAL_ACTION_LOCK_SCREEN)
        } else {
            false
        }
    }

    fun takeScreenshot(): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            performGlobalAction(GLOBAL_ACTION_TAKE_SCREENSHOT)
        } else {
            false
        }
    }

    fun scroll(direction: ScrollDirection): Boolean {
        // First try scrolling the active scrollable node for TOP/BOTTOM/UP/DOWN
        if (direction == ScrollDirection.TOP || direction == ScrollDirection.BOTTOM) {
            val repeats = 4
            var anyOk = false
            repeat(repeats) {
                val stepDir = if (direction == ScrollDirection.TOP) ScrollDirection.UP else ScrollDirection.DOWN
                if (dispatchSwipe(stepDir)) anyOk = true
            }
            return anyOk
        }

        // Try gesture swipe first — works smoothly on RecyclerViews, WebViews, Reels, etc.
        if (dispatchSwipe(direction)) return true

        // Fallback to AccessibilityNodeInfo scroll action
        val root = rootInActiveWindow ?: return false
        val action = when (direction) {
            ScrollDirection.DOWN, ScrollDirection.RIGHT -> AccessibilityNodeInfo.ACTION_SCROLL_FORWARD
            else -> AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD
        }
        return findAndScroll(root, action)
    }

    fun tapByText(query: String): Boolean {
        val root = rootInActiveWindow ?: return false
        val target = query.trim().lowercase()
        if (target.isEmpty()) return false

        val matches = root.findAccessibilityNodeInfosByText(target)
        for (node in matches) {
            if (clickSelfOrParent(node)) return true
        }

        // Fallback recursive scan matching contentDescription or partial text
        return findAndClickRecursive(root, target)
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

    private fun findAndClickRecursive(node: AccessibilityNodeInfo?, target: String): Boolean {
        if (node == null) return false
        val label = node.text?.toString()?.lowercase().orEmpty()
        val desc = node.contentDescription?.toString()?.lowercase().orEmpty()
        if (label.contains(target) || desc.contains(target)) {
            if (clickSelfOrParent(node)) return true
        }
        for (i in 0 until node.childCount) {
            if (findAndClickRecursive(node.getChild(i), target)) return true
        }
        return false
    }

    private fun findAndScroll(node: AccessibilityNodeInfo?, action: Int): Boolean {
        if (node == null) return false
        if (node.isScrollable && node.performAction(action)) return true
        for (i in 0 until node.childCount) {
            if (findAndScroll(node.getChild(i), action)) return true
        }
        return false
    }

    private fun dispatchSwipe(direction: ScrollDirection): Boolean {
        val metrics = resources.displayMetrics
        val w = metrics.widthPixels.toFloat()
        val h = metrics.heightPixels.toFloat()
        val path = Path()

        when (direction) {
            ScrollDirection.DOWN, ScrollDirection.BOTTOM -> {
                path.moveTo(w * 0.5f, h * 0.76f)
                path.lineTo(w * 0.5f, h * 0.24f)
            }
            ScrollDirection.UP, ScrollDirection.TOP -> {
                path.moveTo(w * 0.5f, h * 0.28f)
                path.lineTo(w * 0.5f, h * 0.78f)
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

        val stroke = GestureDescription.StrokeDescription(path, 0L, 280L)
        val gesture = GestureDescription.Builder().addStroke(stroke).build()
        return dispatchGesture(gesture, null, null)
    }

    companion object {
        @Volatile
        var instance: XyroAccessibilityService? = null
            private set

        @Volatile
        var lastForegroundPackage: String? = null
            private set

        fun isEnabled(): Boolean = instance != null
    }
}
