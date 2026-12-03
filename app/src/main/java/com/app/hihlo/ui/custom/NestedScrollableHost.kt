package com.app.hihlo.ui.custom

import android.content.Context
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.ViewConfiguration
import android.widget.FrameLayout
import androidx.viewpager2.widget.ViewPager2
import kotlin.math.absoluteValue

/**
 * Wraps a horizontal ViewPager2 that lives inside a vertically scrolling list
 * (the Home feed carousel) and settles the gesture axis Instagram-style.
 *
 * On finger down the vertical feed is told not to steal the gesture yet. As soon
 * as the finger travels past the touch slop the dominant axis wins and keeps the
 * gesture until the finger lifts:
 *  - horizontal → only the carousel pages, the feed stays perfectly still;
 *  - vertical   → the feed scrolls, the carousel does not move.
 *
 * Without this, a slightly diagonal swipe on a carousel was intercepted by the
 * feed first, so the post jumped up and down while the user swiped sideways.
 */
class NestedScrollableHost @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
) : FrameLayout(context, attrs) {

    private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop
    private var initialX = 0f
    private var initialY = 0f
    private var axisDecided = false
    private var verticalGesture = false

    private val pager: ViewPager2?
        get() = (0 until childCount).asSequence()
            .map { getChildAt(it) }
            .filterIsInstance<ViewPager2>()
            .firstOrNull()

    override fun onInterceptTouchEvent(e: MotionEvent): Boolean {
        handleInterceptTouchEvent(e)
        // For a vertical gesture take the events away from the pager so it cannot
        // start a horizontal drag of its own; the feed then intercepts on the next move.
        return verticalGesture || super.onInterceptTouchEvent(e)
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        if (e.actionMasked == MotionEvent.ACTION_UP || e.actionMasked == MotionEvent.ACTION_CANCEL) {
            resetGesture()
        }
        return verticalGesture || super.onTouchEvent(e)
    }

    private fun resetGesture() {
        axisDecided = false
        verticalGesture = false
        parent?.requestDisallowInterceptTouchEvent(false)
    }

    private fun handleInterceptTouchEvent(e: MotionEvent) {
        val vp = pager ?: return
        // Only act while the carousel is showing; video and single-image posts reuse this row.
        if (vp.visibility != VISIBLE) return
        if (vp.orientation != ViewPager2.ORIENTATION_HORIZONTAL || !vp.isUserInputEnabled) return
        val adapter = vp.adapter ?: return
        if (adapter.itemCount <= 1) return

        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                initialX = e.x
                initialY = e.y
                axisDecided = false
                verticalGesture = false
                // Hold the feed back until we know which way the finger is going.
                parent?.requestDisallowInterceptTouchEvent(true)
            }

            MotionEvent.ACTION_MOVE -> {
                if (axisDecided) return
                val dx = (e.x - initialX).absoluteValue
                val dy = (e.y - initialY).absoluteValue
                if (dx <= touchSlop && dy <= touchSlop) return

                axisDecided = true
                // Slight bias to horizontal so natural thumb arcs still page the carousel.
                val isHorizontal = dx * HORIZONTAL_BIAS > dy
                verticalGesture = !isHorizontal
                parent?.requestDisallowInterceptTouchEvent(isHorizontal)
            }

            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> resetGesture()
        }
    }

    private companion object {
        const val HORIZONTAL_BIAS = 1.25f
    }
}
