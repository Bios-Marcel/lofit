package lofit

import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle

internal fun LofitViews.exerciseHistoryScreen(
    data: AppData,
    exercise: Exercise,
    dates: ClosedRange<LocalDate>,
    onChange: (ClosedRange<LocalDate>) -> Unit,
): View =
    page(exercise.name, scrollable = false) { body ->
        val today = LocalDate.now()
        val spans = ExerciseHistorySpan.entries
        body.addView(
            trendSpanSelector(spans, spans.find { it.dates(today) == dates }) {
                onChange(it.dates(today))
            }
        )
        val format = DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM)
        fun dateButton(label: String, date: LocalDate, select: (LocalDate) -> Unit) =
            smallButton("$label\n${date.format(format)}") { chooseDate(date, select) }
                .apply {
                    contentDescription = "$label date"
                    stateDescription = date.format(format)
                }
        body.addView(
            horizontalActions(
                dateButton("From", dates.start) { onChange(it..maxOf(it, dates.endInclusive)) },
                dateButton("To", dates.endInclusive) { onChange(minOf(dates.start, it)..it) },
            )
        )
        val entries = data.exerciseHistory(exercise.id, dates)
        if (entries.isEmpty()) {
            body.addView(emptyText("No sets in this date range."))
        } else {
            body.addView(
                RecyclerView(body.context).apply {
                    layoutManager = LinearLayoutManager(context)
                    adapter =
                        ExerciseHistoryAdapter(
                            this@exerciseHistoryScreen,
                            exercise,
                            entries,
                            format,
                        )
                },
                LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f).apply {
                    topMargin = dp(8)
                },
            )
        }
    }

private class ExerciseHistoryAdapter(
    private val ui: LofitViews,
    private val exercise: Exercise,
    private val entries: List<ExerciseHistoryEntry>,
    private val format: DateTimeFormatter,
) : RecyclerView.Adapter<ExerciseHistoryAdapter.Row>() {
    class Row(view: View, val bind: (ExerciseHistoryEntry) -> Unit) : RecyclerView.ViewHolder(view)

    override fun getItemCount() = entries.size

    override fun onBindViewHolder(holder: Row, position: Int) = holder.bind(entries[position])

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Row {
        val date = ui.titleText("")
        val workout = ui.metaText("")
        val sets =
            ui.metaText("").apply {
                setTextColor(ui.color(R.color.cream))
                textSize = 16f
                setLineSpacing(ui.dp(8).toFloat(), 1f)
            }
        val card = ui.card {
            addView(date)
            addView(workout)
            addView(sets)
        }
        return Row(card) { entry ->
            date.text = entry.date.format(format)
            workout.text = listOfNotNull(entry.workout, entry.tag).joinToString(" · ")
            sets.text =
                entry.sets
                    .mapIndexed { index, set ->
                        "${index + 1}.  ${exercise.describeHistorySet(set)}"
                    }
                    .joinToString("\n")
        }
    }
}
