package lofit

import android.content.Context
import android.view.View
import android.widget.LinearLayout

/** Retain matching cards while filtering; keep at most the currently displayed rows. */
internal class SearchResultRows<T>(context: Context, private val idOf: (T) -> Long) :
    LinearLayout(context) {
    private var rows = emptyMap<Long, View>()

    init {
        orientation = VERTICAL
    }

    fun update(items: List<T>, createRow: (T) -> View) {
        val next = items.associate { item ->
            val id = idOf(item)
            id to (rows[id] ?: createRow(item))
        }
        rows.forEach { (id, view) -> if (id !in next) removeView(view) }
        next.values.forEachIndexed { index, view ->
            if (getChildAt(index) !== view) {
                if (view.parent === this) removeView(view)
                addView(view, index)
            }
        }
        rows = next
    }
}
