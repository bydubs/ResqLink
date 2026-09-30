package com.rescuecircle.ui.admin

import android.annotation.SuppressLint
import android.view.MotionEvent
import android.view.View

/**
 * Whether a short list sitting inside the page's own ScrollView should take a drag itself
 * instead of letting the page scroll. Pure so it can be unit-tested.
 *
 * @param dy   finger movement since the last event (positive = finger moving down, which
 *             scrolls the list towards its top)
 */
fun listShouldTakeDrag(dy: Float, canScrollUp: Boolean, canScrollDown: Boolean): Boolean = when {
    dy > 0f -> canScrollUp
    dy < 0f -> canScrollDown
    else    -> canScrollUp || canScrollDown
}

/**
 * Lets a vertically scrolling list that sits inside another ScrollView actually scroll. The
 * page's ScrollView would otherwise grab every vertical drag; this asks it to leave the drag
 * alone while the list can still move in that direction, and hands the drag back to the page
 * once the list is at its top or bottom edge.
 */
@SuppressLint("ClickableViewAccessibility")
fun View.claimListDrags() {
    var lastY = 0f
    setOnTouchListener { v, e ->
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                lastY = e.y
                v.parent?.requestDisallowInterceptTouchEvent(
                    listShouldTakeDrag(0f, v.canScrollVertically(-1), v.canScrollVertically(1)))
            }
            MotionEvent.ACTION_MOVE -> {
                val dy = e.y - lastY
                lastY = e.y
                v.parent?.requestDisallowInterceptTouchEvent(
                    listShouldTakeDrag(dy, v.canScrollVertically(-1), v.canScrollVertically(1)))
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL ->
                v.parent?.requestDisallowInterceptTouchEvent(false)
        }
        false   // the list still handles the touch itself
    }
}
