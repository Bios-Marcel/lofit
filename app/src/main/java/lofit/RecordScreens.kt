package lofit

import android.content.Context
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.LinearLayout
import android.widget.ScrollView
import androidx.core.view.doOnPreDraw
import androidx.core.view.isVisible
import androidx.core.widget.doAfterTextChanged

internal class RecordScreens(
    private val activityContext: Context,
    private val ui: LofitViews,
    private val data: () -> AppData,
    private val onOpenTrend: (Long) -> Unit,
) {
    private var query = ""
    private var listScrollY = 0

    fun resetSearch() {
        query = ""
        listScrollY = 0
    }

    fun recordsScreen(): View =
        ui.page("Records", scrollable = false) { body ->
            val records = data().oneRepMaxes()
            val terms = records.associate { it.exercise.id to exerciseSearchTerms(it.exercise) }
            val empty =
                ui.emptyText(
                    if (records.isEmpty())
                        "Complete a set and finish the workout to earn your first record."
                    else "No matching records."
                )
            val results = SearchResultRows<ExerciseRecord>(activityContext) { it.exercise.id }
            val list =
                ScrollView(activityContext).apply {
                    addView(
                        LinearLayout(activityContext).apply {
                            orientation = LinearLayout.VERTICAL
                            addView(empty)
                            addView(results)
                        }
                    )
                }
            body.addView(
                list,
                LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f).apply {
                    topMargin = ui.dp(12)
                },
            )
            val search = ui.textField("Search records").apply { setText(query) }
            body.addView(
                search,
                LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply {
                    topMargin = ui.dp(8)
                },
            )
            fun updateResults() {
                val searchQuery = SearchQuery(query)
                val matches = records.filter {
                    searchQuery.matches(it.exercise, terms.getValue(it.exercise.id))
                }
                empty.isVisible = matches.isEmpty()
                results.update(matches, ::recordCard)
            }
            search.doAfterTextChanged {
                query = it.toString()
                updateResults()
                list.scrollTo(0, 0)
            }
            updateResults()
            list.doOnPreDraw { list.scrollTo(0, listScrollY) }
            list.setOnScrollChangeListener { _, _, y, _, _ -> listScrollY = y }
        }

    private fun recordCard(record: ExerciseRecord): View =
        ui.card {
                addView(ui.exerciseHeading(record.exercise, large = true))
                val value =
                    when {
                        record.exercise.type.tracksDuration ->
                            formatExerciseTime(
                                record.set.holdSeconds,
                                showSecondsUnit = true,
                            )
                        record.exercise.weighted -> "${formatWeight(record.set.weightKg)} kg"
                        else -> "${record.set.reps} reps"
                    }
                val label =
                    when {
                        record.exercise.type.tracksDuration -> "Longest hold"
                        record.exercise.weighted -> "Highest weight"
                        else -> "Most repetitions"
                    }
                addView(ui.accentText(value).apply { textSize = 22f })
                addView(ui.metaText(label))
                record.volumeSet?.let { set ->
                    addView(
                        ui.accentText("${formatWeight(set.volume(record.exercise.asymmetric))} kg")
                            .apply {
                                textSize = 22f
                            }
                    )
                    addView(ui.metaText("Highest set volume"))
                }
                record.bodyweightRepsSet?.let { set ->
                    addView(ui.accentText("${set.reps} reps").apply { textSize = 22f })
                    addView(ui.metaText("Most bodyweight repetitions"))
                }
            }
            .apply {
                contentDescription = "View ${record.exercise.name} trend"
                setOnClickListener { onOpenTrend(record.exercise.id) }
            }

    fun exerciseTrendScreen(
        exerciseId: Long,
        span: TrendSpan,
        onSpanChange: (TrendSpan) -> Unit,
    ): View {
        val movement =
            data().exercises.firstOrNull { it.id == exerciseId } ?: return recordsScreen()
        val trend = data().exerciseTrend(movement.id, span)
        return ui.page(movement.name) { body ->
            body.addView(ui.trendSpanSelector(TrendSpan.entries, span, onSpanChange = onSpanChange))
            if (trend.series.all { it.points.isEmpty() }) {
                body.addView(ui.emptyText("No records in this span."))
            } else
                trend.series
                    .filter { it.points.isNotEmpty() }
                    .forEach { series ->
                        body.addView(
                            ui.card {
                                addView(ui.titleText(series.metric.label))
                                val value = series.points.last().value
                                addView(
                                    ui.accentText(
                                        if (series.metric == TrendMetric.HOLD)
                                            formatExerciseTime(
                                                value.toInt(),
                                                showSecondsUnit = true,
                                            )
                                        else "${formatWeight(value)} ${series.metric.unit}"
                                    )
                                )
                                addView(
                                    TrendGraphView(
                                        activityContext,
                                        series,
                                        trend.startedAt,
                                        trend.endedAt,
                                    )
                                )
                            }
                        )
                    }
        }
    }
}
