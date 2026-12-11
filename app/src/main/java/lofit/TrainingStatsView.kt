package lofit

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.ArrayAdapter
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.core.graphics.ColorUtils
import java.text.DateFormat
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.util.Date
import java.util.Locale

internal class TrainingStatsView(
    private val activityContext: Context,
    private val ui: LofitViews,
    private val data: () -> AppData,
    private val onMonthChanged: () -> Unit,
    private val onOpenWorkout: (WorkoutSession) -> Unit,
) {
    private var calendarMonth = YearMonth.now()
    private var trainingPage = 0
    private var muscleSpanDays = 28L

    fun workoutCalendar(): View =
        ui.card(horizontalPadding = 14, cornerRadius = 18) {
            val surface = ui.color(R.color.charcoal_light)
            background =
                GradientDrawable(
                        GradientDrawable.Orientation.TOP_BOTTOM,
                        intArrayOf(
                            ColorUtils.blendARGB(surface, ui.color(R.color.coral), 0.13f),
                            surface,
                        ),
                    )
                    .apply { cornerRadius = ui.dp(18).toFloat() }
            addView(calendarGrid())
        }

    fun workoutTrends(): View =
        ui.pagedCard(
            "Training trends",
            listOf(
                rhythmPage("Cardio", cardio = true),
                rhythmPage("Strength", cardio = false),
                "Muscle balance" to ::muscleBalancePage,
            ),
            trainingPage,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ui.dp(304 + (16 * activityContext.resources.configuration.fontScale).toInt()),
            ),
        ) {
            trainingPage = it
        }

    private fun rhythmPage(trainingType: String, cardio: Boolean): Pair<String, () -> View> =
        "$trainingType rhythm" to { weeklyRhythmPage(trainingType, data().weeklyRhythm(cardio)) }

    private fun weeklyRhythmPage(trainingType: String, rhythm: WeeklyRhythm): View {
        val weekLabel = DateTimeFormatter.ofPattern("d MMM", Locale.getDefault())
        val dayType = trainingType.lowercase(Locale.ROOT)
        return LinearLayout(activityContext).apply {
            orientation = LinearLayout.VERTICAL
            addView(
                ui.titleText("$trainingType rhythm").apply { gravity = Gravity.CENTER_VERTICAL },
                LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ui.dp(42)),
            )
            addView(
                LinearLayout(activityContext).apply {
                    gravity = Gravity.CENTER_VERTICAL
                    addView(
                        LinearLayout(activityContext).apply {
                            orientation = LinearLayout.VERTICAL
                            addView(
                                ui.accentText("${rhythm.thisWeekDays}").apply { textSize = 27f }
                            )
                            addView(ui.metaText("This week"))
                        },
                        LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f),
                    )
                    addView(
                        LinearLayout(activityContext).apply {
                            orientation = LinearLayout.VERTICAL
                            addView(
                                ui.accentText(
                                        String.format(
                                            Locale.getDefault(),
                                            "%.1f",
                                            rhythm.previousFourWeekAverage,
                                        )
                                    )
                                    .apply { textSize = 27f }
                            )
                            addView(ui.metaText("Past 4 weeks avg"))
                        },
                        LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f),
                    )
                },
                LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                    )
                    .apply { topMargin = ui.dp(10) },
            )
            addView(
                LinearLayout(activityContext).apply {
                    gravity = Gravity.BOTTOM
                    rhythm.weeks.forEachIndexed { index, week ->
                        addView(
                            LinearLayout(activityContext).apply {
                                orientation = LinearLayout.VERTICAL
                                gravity = Gravity.CENTER_HORIZONTAL
                                contentDescription =
                                    "Week of ${week.startsOn.format(weekLabel)}, ${week.days} $dayType day${if (week.days == 1) "" else "s"}"
                                addView(
                                    ui.accentText(week.days.toString()).apply {
                                        gravity = Gravity.CENTER
                                        setTextColor(ui.color(R.color.cream))
                                    }
                                )
                                addView(
                                    FrameLayout(activityContext).apply {
                                        addView(
                                            View(activityContext).apply {
                                                setBackgroundColor(
                                                    ui.color(
                                                        if (index == rhythm.weeks.lastIndex)
                                                            R.color.coral
                                                        else R.color.sage
                                                    )
                                                )
                                            },
                                            FrameLayout.LayoutParams(
                                                    ViewGroup.LayoutParams.MATCH_PARENT,
                                                    ui.dp(4 + 15 * week.days),
                                                    Gravity.BOTTOM,
                                                )
                                                .apply {
                                                    marginStart = ui.dp(8)
                                                    marginEnd = ui.dp(8)
                                                },
                                        )
                                    },
                                    LinearLayout.LayoutParams(
                                        ViewGroup.LayoutParams.MATCH_PARENT,
                                        ui.dp(116),
                                    ),
                                )
                                addView(
                                    ui.metaText(week.startsOn.format(weekLabel)).apply {
                                        gravity = Gravity.CENTER
                                        textSize = 11f
                                    }
                                )
                            },
                            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f),
                        )
                    }
                },
                LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                    )
                    .apply { topMargin = ui.dp(14) },
            )
        }
    }

    private fun muscleBalancePage(): View {
        val graph = LinearLayout(activityContext).apply { orientation = LinearLayout.VERTICAL }
        lateinit var refresh: () -> Unit
        val buttons =
            listOf(7L, 28L).associateWith { span ->
                ui.smallButton("${span}d") {
                    muscleSpanDays = span
                    refresh()
                }
            }
        refresh = {
            buttons.forEach { (span, button) ->
                button.isSelected = muscleSpanDays == span
                button.backgroundTintList =
                    ColorStateList.valueOf(
                        ui.color(
                            if (button.isSelected) R.color.coral else R.color.charcoal_surface_high
                        )
                    )
                button.setTextColor(
                    ui.color(if (button.isSelected) R.color.charcoal else R.color.cream)
                )
            }
            graph.removeAllViews()
            val percentages = data().recentMuscleWorkload(muscleSpanDays).regionPercentages()
            if (percentages.values.all { it == 0 }) {
                graph.addView(ui.emptyText("No sets in this period."))
            }
            if (percentages.values.any { it > 0 })
                percentages.forEach { (name, percentage) ->
                    graph.addView(
                        LinearLayout(activityContext).apply {
                            orientation = LinearLayout.VERTICAL
                            contentDescription = "$name, $percentage% of credited sets"
                            addView(
                                LinearLayout(activityContext).apply {
                                    addView(
                                        ui.metaText(name).apply {
                                            setTextColor(ui.color(R.color.cream))
                                        },
                                        LinearLayout.LayoutParams(
                                            0,
                                            ViewGroup.LayoutParams.WRAP_CONTENT,
                                            1f,
                                        ),
                                    )
                                    addView(ui.metaText("$percentage%"))
                                }
                            )
                            addView(
                                android.widget
                                    .ProgressBar(
                                        activityContext,
                                        null,
                                        android.R.attr.progressBarStyleHorizontal,
                                    )
                                    .apply {
                                        max = 100
                                        progress = percentage
                                        progressTintList =
                                            ColorStateList.valueOf(ui.color(R.color.coral))
                                        progressBackgroundTintList =
                                            ColorStateList.valueOf(
                                                ui.color(R.color.charcoal_surface_high)
                                            )
                                        importantForAccessibility =
                                            View.IMPORTANT_FOR_ACCESSIBILITY_NO
                                    },
                                LinearLayout.LayoutParams(
                                        ViewGroup.LayoutParams.MATCH_PARENT,
                                        ui.dp(7),
                                    )
                                    .apply { topMargin = ui.dp(2) },
                            )
                        },
                        LinearLayout.LayoutParams(
                                ViewGroup.LayoutParams.MATCH_PARENT,
                                ViewGroup.LayoutParams.WRAP_CONTENT,
                            )
                            .apply { bottomMargin = ui.dp(7) },
                    )
                }
        }
        return LinearLayout(activityContext).apply {
            orientation = LinearLayout.VERTICAL
            addView(
                LinearLayout(activityContext).apply {
                    gravity = Gravity.CENTER_VERTICAL
                    addView(
                        ui.titleText("Muscle balance"),
                        LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f),
                    )
                    buttons.values.forEach { button ->
                        addView(
                            button,
                            LinearLayout.LayoutParams(ui.dp(48), ui.dp(42)).apply {
                                marginStart = ui.dp(6)
                            },
                        )
                    }
                }
            )
            addView(
                graph,
                LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                    )
                    .apply { topMargin = ui.dp(8) },
            )
            refresh()
        }
    }

    private fun calendarGrid(): View {
        val zone = ZoneId.systemDefault()
        val today = LocalDate.now(zone)
        val month = calendarMonth
        val exercisesById = data().exercises.associateBy { it.id }
        val trainingDays =
            data()
                .history
                .filter { it.completedAt != null }
                .sortedByDescending { it.startedAt }
                .groupBy { Instant.ofEpochMilli(it.startedAt).atZone(zone).toLocalDate() }
        val workoutsThisMonth =
            trainingDays.entries.sumOf { (day, workouts) ->
                if (YearMonth.from(day) == month) workouts.size else 0
            }

        return LinearLayout(activityContext).apply {
            orientation = LinearLayout.VERTICAL
            contentDescription = "Workout calendar"
            addView(calendarHeader(month, workoutsThisMonth))
            addView(
                LinearLayout(activityContext).apply {
                    DayOfWeek.entries.forEach { weekday ->
                        val label = weekday.getDisplayName(TextStyle.SHORT, Locale.getDefault())
                        addView(
                            ui.metaText(label).apply {
                                textSize = 11f
                                setTypeface(typeface, Typeface.BOLD)
                                gravity = Gravity.CENTER
                                maxLines = 1
                            },
                            LinearLayout.LayoutParams(0, ui.dp(32), 1f),
                        )
                    }
                }
            )

            val first = month.atDay(1)
            var day = first.minusDays((first.dayOfWeek.value - DayOfWeek.MONDAY.value).toLong())
            repeat(6) {
                addView(
                    LinearLayout(activityContext).apply {
                        repeat(7) {
                            val workouts = trainingDays[day].orEmpty()
                            val cardioWorkoutIds =
                                workouts
                                    .filter { it.hasCardio(exercisesById) }
                                    .mapTo(mutableSetOf()) { it.id }
                            addView(
                                calendarDay(
                                    day,
                                    YearMonth.from(day) == month,
                                    today,
                                    workouts,
                                    cardioWorkoutIds,
                                ),
                                LinearLayout.LayoutParams(0, ui.dp(40), 1f).apply {
                                    val gap = ui.dp(2)
                                    setMargins(gap, gap, gap, gap)
                                },
                            )
                            day = day.plusDays(1)
                        }
                    }
                )
            }
        }
    }

    private fun calendarHeader(month: YearMonth, workouts: Int): View =
        LinearLayout(activityContext).apply {
            gravity = Gravity.CENTER_VERTICAL
            val monthTitle =
                month.format(DateTimeFormatter.ofPattern("MMMM yyyy", Locale.getDefault()))
            addView(
                LinearLayout(activityContext).apply {
                    orientation = LinearLayout.VERTICAL
                    addView(
                        ui.titleText(monthTitle).apply {
                            textSize = 25f
                            isAccessibilityHeading = true
                        }
                    )
                    addView(
                        ui.metaText(
                            activityContext.resources.getQuantityString(
                                R.plurals.calendar_workouts_logged,
                                workouts,
                                workouts,
                            )
                        )
                    )
                },
                LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f),
            )
            addView(
                monthButton("‹", "Previous month", -1),
                LinearLayout.LayoutParams(ui.dp(44), ui.dp(44)).apply { marginStart = ui.dp(6) },
            )
            addView(
                monthButton("›", "Next month", 1),
                LinearLayout.LayoutParams(ui.dp(44), ui.dp(44)).apply { marginStart = ui.dp(6) },
            )
        }

    private fun monthButton(label: String, description: String, offset: Long): View =
        ui.smallButton(label) {
                calendarMonth = calendarMonth.plusMonths(offset)
                onMonthChanged()
            }
            .apply {
                contentDescription = description
                cornerRadius = ui.dp(12)
                textSize = 24f
                setPadding(0, 0, 0, 0)
            }

    private fun calendarDay(
        day: LocalDate,
        isInMonth: Boolean,
        today: LocalDate,
        workouts: List<WorkoutSession>,
        cardioWorkoutIds: Set<String>,
    ): View =
        FrameLayout(activityContext).apply {
            val trained = workouts.isNotEmpty()
            val isToday = day == today
            val accent = ui.color(R.color.coral)
            val cream = ui.color(R.color.cream)
            val surface = ui.color(R.color.charcoal_light)
            val workoutCount =
                when (workouts.size) {
                    0 -> "no workout"
                    1 -> "workout completed"
                    else -> "${workouts.size} workouts completed"
                }
            val cardioCount = cardioWorkoutIds.size
            val cardio =
                when (cardioCount) {
                    0 -> ""
                    1 -> ", 1 workout with cardio"
                    else -> ", $cardioCount workouts with cardio"
                }
            contentDescription = "$day, $workoutCount$cardio"
            if (isToday) stateDescription = activityContext.getString(R.string.today)

            background =
                GradientDrawable().apply {
                    cornerRadius = ui.dp(9).toFloat()
                    setColor(
                        when {
                            trained -> accent
                            isToday -> ColorUtils.blendARGB(surface, accent, 0.19f)
                            isInMonth -> ColorUtils.setAlphaComponent(cream, 16)
                            else -> Color.TRANSPARENT
                        }
                    )
                    if (isToday) setStroke(ui.dp(1), if (trained) cream else accent)
                }
            addView(
                TextView(activityContext).apply {
                    text = day.dayOfMonth.toString()
                    textSize = 15f
                    gravity = Gravity.CENTER
                    importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                    setTextColor(
                        when {
                            trained -> ui.color(R.color.charcoal)
                            isToday -> accent
                            isInMonth && day <= today -> cream
                            isInMonth -> ui.color(R.color.sage)
                            else -> ColorUtils.blendARGB(surface, ui.color(R.color.sage), 0.73f)
                        }
                    )
                    if (trained || isToday) setTypeface(typeface, Typeface.BOLD)
                },
                FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT,
                ),
            )
            if (cardioCount > 0) {
                addView(
                    ImageView(activityContext).apply {
                        setImageResource(R.drawable.ic_cardio)
                        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                    },
                    FrameLayout.LayoutParams(ui.dp(11), ui.dp(11), Gravity.BOTTOM or Gravity.START)
                        .apply {
                            marginStart = ui.dp(3)
                            bottomMargin = ui.dp(3)
                        },
                )
            }
            if (trained) {
                isFocusable = true
                setOnClickListener {
                    if (workouts.size == 1) {
                        onOpenWorkout(workouts.single())
                    } else {
                        AlertDialog.Builder(activityContext)
                            .setTitle(
                                DateFormat.getDateInstance(DateFormat.MEDIUM)
                                    .format(Date(workouts.first().startedAt))
                            )
                            .setAdapter(calendarWorkoutAdapter(workouts, cardioWorkoutIds)) {
                                _,
                                index ->
                                onOpenWorkout(workouts[index])
                            }
                            .show()
                    }
                }
            }
        }

    private fun calendarWorkoutAdapter(
        workouts: List<WorkoutSession>,
        cardioWorkoutIds: Set<String>,
    ): ArrayAdapter<String> {
        val timeFormat = DateFormat.getTimeInstance(DateFormat.SHORT)
        val labels = workouts.map { "${it.name} · ${timeFormat.format(Date(it.startedAt))}" }
        return object :
            ArrayAdapter<String>(activityContext, android.R.layout.select_dialog_item, labels) {
            override fun getView(position: Int, convertView: View?, parent: ViewGroup): View =
                (super.getView(position, convertView, parent) as TextView).apply {
                    val cardio = workouts[position].id in cardioWorkoutIds
                    val icon =
                        if (cardio)
                            activityContext.getDrawable(R.drawable.ic_cardio)?.apply {
                                setBounds(0, 0, ui.dp(20), ui.dp(20))
                            }
                        else null
                    compoundDrawablePadding = ui.dp(12)
                    setCompoundDrawablesRelative(null, null, icon, null)
                    contentDescription = labels[position] + if (cardio) ", includes cardio" else ""
                }
        }
    }
}
