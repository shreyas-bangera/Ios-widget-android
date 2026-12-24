package com.ioswidgets.calendar.app

import android.graphics.Rect
import android.graphics.RectF
import android.os.Bundle
import android.view.View
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityNodeProvider

/** Gives screen readers something to land on inside a view that draws its own content. */
class VirtualNodes(private val view: View, private val nodes: () -> List<Node>) : AccessibilityNodeProvider() {
    class Node(val bounds: RectF, val label: String, val selected: Boolean = false, val click: () -> Unit)

    private var focused = View.NO_ID

    override fun createAccessibilityNodeInfo(id: Int): AccessibilityNodeInfo? {
        val all = nodes()
        if (id == View.NO_ID) {
            return AccessibilityNodeInfo.obtain(view).also { info ->
                view.onInitializeAccessibilityNodeInfo(info)
                all.indices.forEach { info.addChild(view, it) }
            }
        }
        val node = all.getOrNull(id) ?: return null
        return AccessibilityNodeInfo.obtain(view, id).apply {
            packageName = view.context.packageName
            className = "android.widget.Button"
            contentDescription = node.label
            isSelected = node.selected
            isClickable = true
            isEnabled = true
            isVisibleToUser = view.isShown
            isAccessibilityFocused = focused == id
            setParent(view)
            val at = IntArray(2).also(view::getLocationOnScreen)
            setBoundsInScreen(Rect().also { node.bounds.roundOut(it); it.offset(at[0], at[1]) })
            addAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_CLICK)
            addAction(
                if (focused == id) AccessibilityNodeInfo.AccessibilityAction.ACTION_CLEAR_ACCESSIBILITY_FOCUS
                else AccessibilityNodeInfo.AccessibilityAction.ACTION_ACCESSIBILITY_FOCUS,
            )
        }
    }

    override fun performAction(id: Int, action: Int, arguments: Bundle?): Boolean {
        if (id == View.NO_ID) return view.performAccessibilityAction(action, arguments)
        when (action) {
            AccessibilityNodeInfo.ACTION_CLICK -> nodes().getOrNull(id)?.click?.invoke() ?: return false
            AccessibilityNodeInfo.ACTION_ACCESSIBILITY_FOCUS -> focus(id, AccessibilityEvent.TYPE_VIEW_ACCESSIBILITY_FOCUSED)
            AccessibilityNodeInfo.ACTION_CLEAR_ACCESSIBILITY_FOCUS ->
                focus(View.NO_ID, AccessibilityEvent.TYPE_VIEW_ACCESSIBILITY_FOCUS_CLEARED)
            else -> return false
        }
        return true
    }

    @Suppress("DEPRECATION")
    private fun focus(id: Int, type: Int) {
        val about = if (id == View.NO_ID) focused else id
        focused = id
        view.invalidate()
        val event = AccessibilityEvent.obtain(type)
        event.setSource(view, about)
        event.packageName = view.context.packageName
        view.parent?.requestSendAccessibilityEvent(view, event)
    }
}
