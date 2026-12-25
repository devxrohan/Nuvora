package dev.devxrohan.cs3engine.android.ui

import android.graphics.Color
import android.graphics.Point
import android.graphics.Rect
import android.graphics.drawable.GradientDrawable
import android.os.SystemClock
import android.view.FocusFinder
import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.webkit.WebView
import androidx.appcompat.view.WindowCallbackWrapper
import kotlin.math.roundToInt

/** Keep remote movement within the visible part of a native browser, even when the page scrolls. */
internal class TelevisionPagePointer private constructor(
    private val window: Window,
    private val root: View,
    original: Window.Callback,
) : WindowCallbackWrapper(original), View.OnAttachStateChangeListener {
    private val density = root.resources.displayMetrics.density
    private val radius = (9 * density).roundToInt().coerceAtLeast(1)
    private val marker = GradientDrawable().apply {
        shape = GradientDrawable.OVAL
        setColor(Color.WHITE)
        setStroke((2 * density).roundToInt(), Color.BLACK)
    }
    private val bounds = Rect()
    private val rootBounds = Rect()
    private val origin = Point()
    private val rootOrigin = Point()
    private var page: WebView? = null
    private var x = 0
    private var y = 0
    private var pointerMode = true

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (event.keyCode == KeyEvent.KEYCODE_MENU) {
            if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) {
                pointerMode = !pointerMode
                clear()
            }
            return true
        }
        if (!pointerMode) return super.dispatchKeyEvent(event)
        val focused = root.findFocus() as? WebView
        if (focused == null || !focused.getGlobalVisibleRect(bounds, origin)) {
            clear()
            return super.dispatchKeyEvent(event)
        }
        if (!root.getGlobalVisibleRect(rootBounds, rootOrigin) || !bounds.intersect(rootBounds) ||
            bounds.width() <= radius * 2 || bounds.height() <= radius * 2) {
            clear()
            return super.dispatchKeyEvent(event)
        }
        val step = ((if (event.repeatCount > 4) 36 else 16) * density).roundToInt()
        val dx = when (event.keyCode) {
            KeyEvent.KEYCODE_DPAD_LEFT -> -step
            KeyEvent.KEYCODE_DPAD_RIGHT -> step
            else -> 0
        }
        val dy = when (event.keyCode) {
            KeyEvent.KEYCODE_DPAD_UP -> -step
            KeyEvent.KEYCODE_DPAD_DOWN -> step
            else -> 0
        }
        if (dx == 0 && dy == 0) {
            if (page === focused && (event.keyCode in activationKeys)) {
                if (event.action == KeyEvent.ACTION_UP && !event.isCanceled && bounds.contains(x, y)) activate(focused)
                return true
            }
            return super.dispatchKeyEvent(event)
        }
        if (event.action != KeyEvent.ACTION_DOWN) return true
        if (page !== focused) {
            clear()
            page = focused
            x = bounds.centerX()
            y = bounds.centerY()
            root.overlay.add(marker)
        }
        val nextY = y + dy
        x = (x + dx).coerceIn(bounds.left + radius, bounds.right - radius)
        y = nextY.coerceIn(bounds.top + radius, bounds.bottom - radius)
        if (nextY != y) {
            val direction = if (dy > 0) View.FOCUS_DOWN else View.FOCUS_UP
            val target = (root as? ViewGroup)?.let { FocusFinder.getInstance().findNextFocus(it, focused, direction) }
            if (event.repeatCount == 0 && target != null && target !== focused && target.requestFocus(direction)) {
                clear()
                return true
            }
            if (focused.canScrollVertically(dy)) focused.scrollBy(0, dy)
        }
        val localX = x - rootOrigin.x
        val localY = y - rootOrigin.y
        marker.setBounds(localX - radius, localY - radius, localX + radius, localY + radius)
        return true
    }

    // Only a physical OK release activates the location chosen by the viewer.
    private fun activate(view: WebView) {
        val now = SystemClock.uptimeMillis()
        for (action in intArrayOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP)) {
            val touch = MotionEvent.obtain(now, now, action, (x - origin.x).toFloat(), (y - origin.y).toFloat(), 0)
            touch.source = InputDevice.SOURCE_TOUCHSCREEN
            try {
                view.dispatchTouchEvent(touch)
            } finally {
                touch.recycle()
            }
        }
    }

    private fun clear() {
        root.overlay.remove(marker)
        page = null
    }

    override fun onViewAttachedToWindow(view: View) = Unit

    override fun onViewDetachedFromWindow(view: View) {
        clear()
        root.removeOnAttachStateChangeListener(this)
        if (window.callback === this) window.callback = wrapped
    }

    companion object {
        private val activationKeys = setOf(KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_BUTTON_A,
            KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER)

        fun attach(root: View) {
            if (!root.isTelevisionWindow()) return
            if (!root.isAttachedToWindow) return
            val window = Dialogs.of(root)?.window ?: return
            val original = window.callback ?: return
            if (original is TelevisionPagePointer) return
            val pointer = TelevisionPagePointer(window, root, original)
            root.addOnAttachStateChangeListener(pointer)
            window.callback = pointer
        }
    }
}
