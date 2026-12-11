package lofit

import android.content.Context
import android.view.View

internal class RecordScreens(
    private val activityContext: Context,
    private val ui: LofitViews,
    private val data: () -> AppData,
    private val onOpenTrend: (String) -> Unit,
) {
    fun recordsScreen(): View =
        ui.page("Records", "Your best logged set for each exercise.") { body ->
            val records = data().oneRepMaxes()
            if (records.isEmpty()) {
                body.addView(
                    ui.emptyText("Complete a set and finish the workout to earn your first record.")
                )
            }
            records.forEach { record ->
                body.addView(
                    ui.card {
                            addView(ui.exerciseHeading(record.exercise, large = true))
                            val value =
                                when {
                                    record.exercise.type.tracksDuration ->
                                        formatExerciseTime(
                                            record.set.holdSeconds,
                                            showSecondsUnit = true,
                                        )
                                    record.exercise.weighted ->
                                        "${formatWeight(record.set.weightKg)} kg"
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
                                    ui.accentText(
                                            "${formatWeight(set.volume(record.exercise.asymmetric))} kg"
                                        )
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
                )
            }
        }

    fun exerciseTrendScreen(
        exerciseId: String,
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
