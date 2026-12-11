package com.example.screensolver

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.Intent
import android.graphics.Path
import android.graphics.Rect
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo

class TapService : AccessibilityService() {

    override fun onServiceConnected() {
        instance = this
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {}

    override fun onInterrupt() {}

    override fun onUnbind(intent: Intent?): Boolean {
        instance = null
        return super.onUnbind(intent)
    }

    /** Verilən piksel koordinatına toxunur. */
    fun tap(x: Float, y: Float, done: (Boolean) -> Unit) {
        val path = Path().apply { moveTo(x, y) }
        dispatch(path, 60, done)
    }

    /** Barmaqla sürüşdürür (scroll üçün). */
    fun swipe(x1: Float, y1: Float, x2: Float, y2: Float, done: (Boolean) -> Unit) {
        val path = Path().apply {
            moveTo(x1, y1)
            lineTo(x2, y2)
        }
        dispatch(path, 350, done)
    }

    private fun dispatch(path: Path, duration: Long, done: (Boolean) -> Unit) {
        val gesture = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(path, 0, duration))
            .build()
        val started = dispatchGesture(gesture, object : GestureResultCallback() {
            override fun onCompleted(g: GestureDescription?) = done(true)
            override fun onCancelled(g: GestureDescription?) = done(false)
        }, null)
        if (!started) done(false)
    }

    /**
     * Aktiv pəncərədəki (məs. Chrome) elementlər arasında mətni verilən sözlərə
     * uyğun gələn düyməni tapır və mərkəzinin koordinatını qaytarır.
     * Dəqiq uyğunluq üstündür; bərabər olduqda ekranda daha aşağıda olan seçilir.
     */
    fun findCenter(labels: List<String>): Pair<Float, Float>? {
        val root = rootInActiveWindow ?: return null
        var bestScore = 0
        var bestY = -1f
        var best: Pair<Float, Float>? = null
        val r = Rect()
        val stack = ArrayDeque<AccessibilityNodeInfo>()
        stack.add(root)
        var visited = 0
        while (stack.isNotEmpty() && visited < 5000) {
            val n = stack.removeLast()
            visited++
            val t = (n.text ?: n.contentDescription)?.toString()?.trim()?.lowercase()
            if (!t.isNullOrEmpty() && t.length <= 30 && n.isVisibleToUser) {
                val exact = labels.any { t == it }
                val part = !exact && labels.any { t.contains(it) }
                if (exact || part) {
                    n.getBoundsInScreen(r)
                    if (!r.isEmpty) {
                        val score = if (exact) 2 else 1
                        val cy = r.exactCenterY()
                        if (score > bestScore || (score == bestScore && cy > bestY)) {
                            bestScore = score
                            bestY = cy
                            best = Pair(r.exactCenterX(), cy)
                        }
                    }
                }
            }
            for (i in 0 until n.childCount) {
                n.getChild(i)?.let { stack.add(it) }
            }
        }
        return best
    }

    companion object {
        @Volatile
        var instance: TapService? = null
    }
}
