package lofit

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import android.view.View
import android.view.ViewGroup
import android.view.ViewTreeObserver
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import androidx.core.content.ContextCompat

/** Fixed-height slots share a neutral image and borrow a live pager only while visible. */
internal class LazyMuscleMaps(
    private val context: Context,
    private val gender: BiologicalGender,
) : View.OnAttachStateChangeListener, ViewTreeObserver.OnPreDrawListener {
    private val placeholder = MuscleMapPlaceholder(context, gender)
    private val slots = mutableListOf<Slot>()
    private val musclePagers = ArrayDeque<MuscleTargetPager>()
    private val heartRatePagers = ArrayDeque<MuscleTargetPager>()
    private val visibleRect = Rect()
    private lateinit var scroll: ScrollView
    private var observer: ViewTreeObserver? = null
    private var updatePending = false
    private val update = Runnable {
        updatePending = false
        if (scroll.isAttachedToWindow) updateVisibleSlots()
    }

    fun slot(heartRatePage: View? = null, workload: () -> MuscleWorkload): View =
        Slot(heartRatePage, workload).also { slots.add(it) }

    fun attach(scroll: ScrollView) {
        this.scroll = scroll
        scroll.addOnAttachStateChangeListener(this)
        if (scroll.isAttachedToWindow) onViewAttachedToWindow(scroll)
    }

    override fun onViewAttachedToWindow(view: View) {
        observer = view.viewTreeObserver.also { it.addOnPreDrawListener(this) }
    }

    override fun onViewDetachedFromWindow(view: View) {
        observer?.takeIf { it.isAlive }?.removeOnPreDrawListener(this)
        observer = null
        view.removeCallbacks(update)
        updatePending = false
        slots.forEach(::release)
        musclePagers.clear()
        heartRatePagers.clear()
        placeholder.clear()
    }

    override fun onPreDraw(): Boolean {
        // Defer construction until after this frame, so the shared placeholder can draw first.
        if (!updatePending) {
            updatePending = true
            scroll.post(update)
        }
        return true
    }

    private fun updateVisibleSlots() {
        val visible = slots.filter { it.isShown && it.getLocalVisibleRect(visibleRect) }
        slots.filter { it.pager != null && it !in visible }.forEach(::release)
        visible.forEach { slot ->
            if (slot.pager == null) {
                val pager =
                    slot.pool.removeFirstOrNull()?.apply { bind(slot.workload, slot.heartRatePage) }
                        ?: MuscleTargetPager(context, slot.workload, gender, slot.heartRatePage)
                pager.currentPage = slot.page
                slot.pager = pager
                slot.addView(
                    pager,
                    FrameLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.MATCH_PARENT,
                    ),
                )
            }
        }
    }

    private fun release(slot: Slot) {
        val pager = slot.pager ?: return
        slot.page = pager.currentPage
        slot.removeView(pager)
        slot.pager = null
        pager.releaseHeartRatePage()
        slot.pool.addLast(pager)
        slot.invalidate()
    }

    private inner class Slot(val heartRatePage: View?, workload: () -> MuscleWorkload) :
        FrameLayout(context) {
        val pool = if (heartRatePage == null) musclePagers else heartRatePagers
        val workload by lazy(workload)
        var pager: MuscleTargetPager? = null
        var page = 0

        init {
            setWillNotDraw(false)
            layoutParams =
                LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    MuscleTargetPager.height(context),
                )
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            if (pager == null && width > 0) {
                placeholder.draw(canvas, width, if (heartRatePage == null) 2 else 3, page)
            }
        }
    }
}

/** One bitmap per width, shared by every unloaded slot in this history screen. */
internal class MuscleMapPlaceholder(
    private val context: Context,
    private val gender: BiologicalGender,
) {
    private val bitmaps = mutableMapOf<Int, Bitmap>()
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)

    fun draw(canvas: Canvas, width: Int, pageCount: Int, selectedPage: Int) {
        canvas.drawBitmap(bitmap(width), 0f, 0f, null)
        val density = context.resources.displayMetrics.density
        val centerY = MuscleTargetPager.pageHeight(context) + 34 * density
        repeat(pageCount) { index ->
            val selected = index == selectedPage
            paint.color =
                ContextCompat.getColor(context, if (selected) R.color.coral else R.color.sage)
            paint.alpha = if (selected) 255 else (255 * 0.4f).toInt()
            val centerX = width / 2f + (index - (pageCount - 1) / 2f) * 48 * density
            canvas.drawCircle(centerX, centerY, 4 * density, paint)
        }
    }

    fun bitmap(width: Int): Bitmap =
        bitmaps.getOrPut(width) {
            val height = MuscleTargetPager.height(context)
            val pageHeight = MuscleTargetPager.pageHeight(context)
            val density = context.resources.displayMetrics.density
            val maps = MuscleMapPair(context, MuscleWorkload(emptyList()), gender)
            maps.measure(
                View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(pageHeight, View.MeasureSpec.EXACTLY),
            )
            maps.layout(0, 0, width, pageHeight)
            Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888).also { bitmap ->
                bitmap.density = context.resources.displayMetrics.densityDpi
                val canvas = Canvas(bitmap)
                canvas.translate(0f, (10 * density).toInt().toFloat())
                maps.draw(canvas)
            }
        }

    fun clear() = bitmaps.clear()
}
