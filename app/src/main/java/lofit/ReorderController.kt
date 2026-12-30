package lofit

import android.annotation.SuppressLint
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.view.WindowInsets
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import androidx.activity.addCallback
import androidx.activity.findViewTreeOnBackPressedDispatcherOwner
import androidx.core.view.ViewCompat
import androidx.core.view.accessibility.AccessibilityNodeInfoCompat.AccessibilityActionCompat
import androidx.core.view.children
import androidx.core.view.doOnDetach
import androidx.core.view.doOnLayout
import androidx.core.view.doOnPreDraw
import androidx.core.view.updateLayoutParams
import kotlin.math.abs
import kotlin.math.roundToInt

private const val DRAG_HOLD_MILLIS = 250L

/** Moves rows in a vertical list without rebuilding their controls. */
internal class ReorderController(
    private val cards: LinearLayout,
    private val ui: LofitViews,
    private val onMove: (Int, Int) -> Unit,
) {
    private val handles = mutableMapOf<View, View>()
    private val previews = mutableMapOf<ViewGroup, () -> View>()
    private var compact: CompactMode? = null
    private val density = cards.resources.displayMetrics.density

    init {
        cards.clipChildren = false
        cards.clipToPadding = false
    }

    @SuppressLint("ClickableViewAccessibility")
    fun bind(handle: View, card: ViewGroup, preview: (() -> View)? = null) {
        handles[card] = handle
        if (preview != null) {
            previews[card] = preview
            handle.setOnClickListener {
                val viewport = viewport() ?: return@setOnClickListener
                if (compact == null) openCompact(viewport).showDone(card)
            }
        }
        handle.setOnTouchListener(DragGesture(handle, card))
        updateActions()
    }

    fun remove(card: View) {
        handles.remove(card)
        previews.remove(card)
        cards.removeView(card)
        updateActions()
    }

    private fun move(card: View, to: Int) {
        val from = cards.indexOfChild(card)
        if (from < 0 || to !in 0 until cards.childCount || from == to) return
        compact?.lastMoved = card
        onMove(from, to)
        cards.removeView(card)
        cards.addView(card, to)
        updateActions()
    }

    private fun updateActions() {
        handles.forEach { (card, original) ->
            val handle = compact?.rows?.get(card) ?: original
            val index = cards.indexOfChild(card)
            handle.isEnabled = cards.childCount > 1
            handle.alpha = if (handle.isEnabled) 1f else 0.4f
            ViewCompat.removeAccessibilityAction(
                handle,
                AccessibilityActionCompat.ACTION_SCROLL_BACKWARD.id,
            )
            ViewCompat.removeAccessibilityAction(
                handle,
                AccessibilityActionCompat.ACTION_SCROLL_FORWARD.id,
            )
            if (index > 0) {
                ViewCompat.replaceAccessibilityAction(
                    handle,
                    AccessibilityActionCompat.ACTION_SCROLL_BACKWARD,
                    "Move up",
                ) { _, _ ->
                    move(card, cards.indexOfChild(card) - 1)
                    true
                }
            }
            if (index < cards.childCount - 1) {
                ViewCompat.replaceAccessibilityAction(
                    handle,
                    AccessibilityActionCompat.ACTION_SCROLL_FORWARD,
                    "Move down",
                ) { _, _ ->
                    move(card, cards.indexOfChild(card) + 1)
                    true
                }
            }
        }
    }

    private fun viewport() =
        generateSequence(cards.parent) { it.parent }.filterIsInstance<ScrollView>().firstOrNull()

    private fun centerY(view: View): Float {
        val location = IntArray(2)
        view.getLocationOnScreen(location)
        return location[1] + view.height / 2f
    }

    private fun openCompact(viewport: ScrollView) =
        CompactMode(viewport).also {
            compact = it
            it.open()
        }

    private inner class CompactMode(private val viewport: ScrollView) {
        private val host = viewport.parent as FrameLayout
        private val originalY = viewport.scrollY
        private val siblings =
            (cards.parent as ViewGroup)
                .children
                .filter { it !== cards && it.visibility == View.VISIBLE }
                .toList()
        private val done = ui.actionButton("Done") { close() }
        val rows = previews.mapValues { it.value() }
        var lastMoved: View? = null

        @SuppressLint("ClickableViewAccessibility")
        fun open() {
            viewport.findFocus()?.clearFocus()
            viewport.windowInsetsController?.hide(WindowInsets.Type.ime())
            siblings.forEach { it.visibility = View.GONE }
            // Keep each editor attached so the original handle can finish its gesture.
            rows.forEach { (card, row) ->
                card.getChildAt(0).visibility = View.GONE
                row.contentDescription = handles.getValue(card).contentDescription
                row.isFocusable = true
                row.setOnTouchListener(DragGesture(row, card))
                card.addView(row)
            }
            updateActions()
        }

        fun showDone(card: View) {
            // After the first drop, let the compact list scroll normally.
            cards.setPadding(0, 0, 0, 0)
            host.addView(
                done,
                FrameLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                        Gravity.BOTTOM,
                    )
                    .apply { setMargins(ui.dp(14), 0, ui.dp(14), ui.dp(10)) },
            )
            done.doOnLayout {
                viewport.updateLayoutParams<FrameLayout.LayoutParams> {
                    bottomMargin = done.height + ui.dp(20)
                }
            }
            cards.doOnPreDraw {
                val middle = centerY(viewport)
                viewport.scrollBy(0, (centerY(card) - middle).roundToInt())
            }
            val back =
                cards
                    .findViewTreeOnBackPressedDispatcherOwner()
                    ?.onBackPressedDispatcher
                    ?.addCallback { close() }
            done.doOnDetach { back?.remove() }
        }

        private fun close() {
            compact = null
            host.removeView(done)
            viewport.updateLayoutParams<FrameLayout.LayoutParams> { bottomMargin = 0 }
            siblings.forEach { it.visibility = View.VISIBLE }
            rows.forEach { (card, row) ->
                card.removeView(row)
                card.getChildAt(0).visibility = View.VISIBLE
            }
            updateActions()
            val handle = lastMoved?.let(handles::get)
            cards.doOnPreDraw {
                if (handle == null) viewport.scrollTo(0, originalY)
                else {
                    val top = centerY(viewport) - viewport.height / 2f
                    viewport.scrollBy(0, (centerY(handle) - top - ui.dp(52)).roundToInt())
                }
            }
        }
    }

    private inner class DragGesture(private val handle: View, private val card: View) :
        View.OnTouchListener {
        private val touchSlop = ViewConfiguration.get(cards.context).scaledTouchSlop
        private var startY = 0f
        private var pointerY = 0f
        private var startScrollY = 0
        private var firstDrag = false
        private var compacting = false
        private var scroll: ScrollView? = null
        private var dragging = false
        private var autoScrollStarted = false
        private var tracking = false
        private var target = -1
        private var elevation = 0f

        private val startDrag = Runnable {
            if (!tracking || !handle.isAttachedToWindow) return@Runnable
            dragging = true
            card.elevation = elevation + 8 * density
            card.alpha = 0.9f
            cards.parent.requestDisallowInterceptTouchEvent(true)
            val viewport = scroll
            if (viewport != null && previews.isNotEmpty() && compact == null) {
                firstDrag = true
                compacting = true
                // Leave room to keep the first or last card under the finger.
                cards.setPadding(0, viewport.height, 0, viewport.height)
                openCompact(viewport)
                cards.doOnPreDraw {
                    if (!dragging) return@doOnPreDraw
                    viewport.scrollBy(0, (centerY(card) - startY).roundToInt())
                    startScrollY = viewport.scrollY
                    compacting = false
                    updatePreview()
                }
            } else updatePreview()
        }

        private val autoScroll =
            object : Runnable {
                override fun run() {
                    if (!dragging || !handle.isAttachedToWindow) return
                    scroll?.let { viewport ->
                        val location = IntArray(2)
                        viewport.getLocationOnScreen(location)
                        val edge = 64 * density
                        val top = location[1] + viewport.paddingTop
                        val bottom = location[1] + viewport.height - viewport.paddingBottom
                        val speed =
                            when {
                                pointerY < top + edge ->
                                    -((top + edge - pointerY) / edge).coerceIn(0f, 1f)
                                pointerY > bottom - edge ->
                                    ((pointerY - bottom + edge) / edge).coerceIn(0f, 1f)
                                else -> 0f
                            }
                        val delta = (speed * (16f + 12f * abs(speed)) * density).roundToInt()
                        if (!firstDrag) viewport.scrollBy(0, delta)
                        else if (!compacting && delta != 0) {
                            cards.getLocationOnScreen(location)
                            val first = location[1] + cards.paddingTop
                            val last = location[1] + cards.height - cards.paddingBottom
                            viewport.scrollBy(
                                0,
                                delta.coerceIn(minOf(first - top, 0), maxOf(last - bottom, 0)),
                            )
                        }
                    }
                    updatePreview()
                    handle.postOnAnimation(this)
                }
            }

        override fun onTouch(view: View, event: MotionEvent): Boolean {
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    if (!handle.isEnabled) return false
                    tracking = true
                    startY = event.rawY
                    pointerY = startY
                    scroll = viewport()
                    startScrollY = scroll?.scrollY ?: 0
                    target = cards.indexOfChild(card)
                    elevation = card.elevation
                    handle.isPressed = true
                    handle.postDelayed(startDrag, DRAG_HOLD_MILLIS)
                }
                MotionEvent.ACTION_MOVE -> {
                    if (!tracking) return true
                    pointerY = event.rawY
                    if (!dragging && abs(pointerY - startY) > touchSlop) {
                        finish(commit = false)
                    }
                    if (dragging) {
                        updatePreview()
                        if (!autoScrollStarted) {
                            autoScrollStarted = true
                            handle.postOnAnimation(autoScroll)
                        }
                    }
                }
                MotionEvent.ACTION_UP -> finish(commit = true)
                MotionEvent.ACTION_CANCEL,
                MotionEvent.ACTION_POINTER_DOWN -> finish(commit = false)
            }
            return true
        }

        private fun updatePreview() {
            if (compacting) return
            val from = cards.indexOfChild(card)
            if (from < 0) return
            val offset = pointerY - startY + (scroll?.scrollY ?: 0) - startScrollY
            card.translationY = offset
            val center = card.top + card.height / 2f + card.translationY
            target = from
            for (index in 0 until cards.childCount) {
                val other = cards.getChildAt(index)
                val otherCenter = other.top + other.height / 2f
                if (index < from && center < otherCenter) {
                    target = index
                    break
                }
                if (index > from && center > otherCenter) target = index
            }
            val margins = card.layoutParams as ViewGroup.MarginLayoutParams
            val stride = (card.height + margins.topMargin + margins.bottomMargin).toFloat()
            for (index in 0 until cards.childCount) {
                if (index == from) continue
                cards.getChildAt(index).translationY =
                    when {
                        index in target until from -> stride
                        index in (from + 1)..target -> -stride
                        else -> 0f
                    }
            }
        }

        private fun finish(commit: Boolean) {
            if (!tracking) return
            tracking = false
            val shouldMove = dragging && commit
            val clicked = !dragging && commit && handle.isClickable
            dragging = false
            autoScrollStarted = false
            handle.removeCallbacks(startDrag)
            handle.removeCallbacks(autoScroll)
            handle.isPressed = false
            card.elevation = elevation
            card.alpha = 1f
            for (index in 0 until cards.childCount) cards.getChildAt(index).translationY = 0f
            cards.parent.requestDisallowInterceptTouchEvent(false)
            // Reparent only after release, so Android does not cancel the handle's gesture.
            if (shouldMove) move(card, target)
            if (firstDrag) {
                firstDrag = false
                compacting = false
                compact?.showDone(card)
            }
            if (clicked) handle.performClick()
        }
    }
}
