package lofit

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Rect
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.InsetDrawable
import android.graphics.drawable.LayerDrawable
import android.text.InputType
import android.text.TextUtils
import android.text.method.DigitsKeyListener
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.ArrayAdapter
import android.widget.CheckBox
import android.widget.DatePicker
import android.widget.EditText
import android.widget.Filter
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.MultiAutoCompleteTextView
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.ScrollView
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.widget.PopupMenu
import androidx.core.content.ContextCompat
import androidx.core.graphics.ColorUtils
import androidx.core.view.doOnPreDraw
import androidx.core.widget.doAfterTextChanged
import androidx.viewpager.widget.PagerAdapter
import androidx.viewpager.widget.ViewPager
import com.google.android.material.button.MaterialButton
import com.google.android.material.card.MaterialCardView
import com.google.android.material.tabs.TabLayout
import java.time.LocalDate
import java.util.Locale

private const val MAX_REST_SECONDS = 3_600

internal class TitleEditor(
    val label: String,
    val placeholder: String = label,
    val onChange: (String) -> Unit,
)

/** Shared view styling and reusable controls. Does not own navigation or app data. */
internal class LofitViews(
    private val activityContext: Context,
    private val exercisePictures: ExercisePictures,
    private val biologicalGender: () -> BiologicalGender,
) {
    fun page(
        title: String? = null,
        subtitle: String? = null,
        headerEnd: View? = null,
        titleEditor: TitleEditor? = null,
        scrollable: Boolean = true,
        build: (LinearLayout) -> Unit,
    ): View {
        val body =
            LinearLayout(activityContext).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(14), dp(10), dp(14), dp(20))
            }
        if (title != null || subtitle != null || headerEnd != null) {
            val centered = subtitle == null && headerEnd != null && headerEnd !is TextView
            body.addView(
                LinearLayout(activityContext).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = if (headerEnd is TextView) Gravity.TOP else Gravity.CENTER_VERTICAL
                    addView(
                        LinearLayout(activityContext).apply {
                            orientation = LinearLayout.VERTICAL
                            if (title != null) {
                                addView(
                                    if (titleEditor != null) editableTitle(title, titleEditor)
                                    else
                                        titleText(title).apply {
                                            textSize = 26f
                                            if (!centered) setPadding(0, dp(5), 0, 0)
                                        }
                                )
                                baselineAlignedChildIndex = 0
                            }
                            subtitle?.let {
                                addView(metaText(it).apply { setPadding(0, 0, 0, dp(10)) })
                            }
                        },
                        LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f),
                    )
                    headerEnd?.let {
                        addView(
                            it,
                            LinearLayout.LayoutParams(
                                    ViewGroup.LayoutParams.WRAP_CONTENT,
                                    ViewGroup.LayoutParams.WRAP_CONTENT,
                                )
                                .apply {
                                    marginStart = dp(12)
                                    if (!centered) bottomMargin = dp(5)
                                },
                        )
                    }
                }
            )
        }
        build(body)
        return if (scrollable) {
            ScrollView(activityContext).apply {
                isFillViewport = true
                addView(body)
            }
        } else body
    }

    private fun editableTitle(value: String, editor: TitleEditor): View =
        object : LinearLayout(activityContext) {
                override fun getBaseline(): Int {
                    val text =
                        (0 until childCount)
                            .map { getChildAt(it) }
                            .filterIsInstance<TextView>()
                            .firstOrNull { it.visibility == View.VISIBLE } ?: return -1
                    // Expose the visible text's baseline, including its vertical centering.
                    return (measuredHeight - text.measuredHeight) / 2 + text.baseline
                }
            }
            .apply {
                layoutParams =
                    LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                    )
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                var savedTitle = value
                fun displayTitle() = savedTitle.ifBlank { editor.placeholder }
                val title = titleText(displayTitle()).apply { textSize = 26f }
                val field =
                    textField(editor.label).apply {
                        visibility = View.GONE
                        textSize = 26f
                        contentDescription = editor.label
                        inputType =
                            InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
                        imeOptions = EditorInfo.IME_ACTION_DONE
                        setText(value)
                        doAfterTextChanged {
                            val name = it.toString().trim()
                            if (name.isNotBlank() && name != savedTitle) {
                                savedTitle = name
                                editor.onChange(name)
                            }
                        }
                    }
                val pen =
                    ImageButton(activityContext).apply {
                        setImageResource(R.drawable.ic_edit)
                        imageTintList = ColorStateList.valueOf(color(R.color.white))
                        background = null
                        contentDescription = "Edit ${editor.label.lowercase()}"
                        setOnClickListener {
                            title.visibility = View.GONE
                            visibility = View.GONE
                            field.setText(savedTitle)
                            field.visibility = View.VISIBLE
                            field.requestFocus()
                            field.selectAll()
                            field.post {
                                activityContext
                                    .getSystemService(InputMethodManager::class.java)
                                    .showSoftInput(field, 0)
                            }
                        }
                    }
                field.setOnFocusChangeListener { _, focused ->
                    field.background = fieldBackground(focused)
                    if (!focused) {
                        title.text = displayTitle()
                        field.visibility = View.GONE
                        title.visibility = View.VISIBLE
                        pen.visibility = View.VISIBLE
                    }
                }
                field.setOnEditorActionListener { _, action, _ ->
                    if (action == EditorInfo.IME_ACTION_DONE) {
                        activityContext
                            .getSystemService(InputMethodManager::class.java)
                            .hideSoftInputFromWindow(field.windowToken, 0)
                        field.clearFocus()
                        true
                    } else false
                }
                addView(
                    title,
                    LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f),
                )
                addView(
                    pen,
                    LinearLayout.LayoutParams(dp(48), dp(48)).apply { marginStart = dp(4) },
                )
                addView(
                    field,
                    LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f),
                )
            }

    fun card(
        horizontalPadding: Int = 10,
        cornerRadius: Int? = null,
        build: LinearLayout.() -> Unit,
    ): MaterialCardView =
        MaterialCardView(activityContext).apply {
            radius =
                cornerRadius?.let { dp(it).toFloat() }
                    ?: resources.getDimension(R.dimen.lofit_corner_card)
            cardElevation = 0f
            strokeWidth = 0
            setCardBackgroundColor(color(R.color.charcoal_light))
            addView(
                LinearLayout(activityContext).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding(dp(horizontalPadding), dp(10), dp(horizontalPadding), dp(10))
                    build()
                }
            )
            layoutParams =
                LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                    )
                    .apply { bottomMargin = dp(8) }
        }

    fun tabs(labels: List<String>, current: Int, onSelect: (Int) -> Unit): TabLayout =
        (LayoutInflater.from(activityContext).inflate(R.layout.tracking_tabs, null, false)
                as TabLayout)
            .apply {
                val accent = color(R.color.coral)
                val surface = color(R.color.charcoal_light)
                val selection = ColorUtils.blendARGB(surface, accent, 0.26f)
                setTabTextColors(color(R.color.sage), color(R.color.cream))
                // Material's default ripple covers the whole tab, including the indicator insets.
                tabRippleColor = null
                val feedback =
                    ColorStateList(
                        arrayOf(
                            intArrayOf(android.R.attr.state_pressed),
                            intArrayOf(android.R.attr.state_focused),
                            intArrayOf(android.R.attr.state_hovered),
                            intArrayOf(),
                        ),
                        intArrayOf(
                            ColorUtils.setAlphaComponent(accent, 48),
                            ColorUtils.setAlphaComponent(accent, 32),
                            ColorUtils.setAlphaComponent(accent, 24),
                            android.graphics.Color.TRANSPARENT,
                        ),
                    )
                fun tabShape(fill: ColorStateList) =
                    InsetDrawable(
                        GradientDrawable().apply {
                            cornerRadius = dp(12).toFloat()
                            setColor(fill)
                        },
                        dp(2),
                        dp(3),
                        dp(2),
                        dp(3),
                    )
                setSelectedTabIndicator(tabShape(ColorStateList.valueOf(selection)))
                setSelectedTabIndicatorColor(selection)
                labels.forEachIndexed { index, label ->
                    val tab = newTab().setText(label)
                    tab.view.foreground = tabShape(feedback)
                    addTab(tab, index == current)
                }
                addOnTabSelectedListener(
                    object : TabLayout.OnTabSelectedListener {
                        override fun onTabSelected(selected: TabLayout.Tab) {
                            onSelect(selected.position)
                        }

                        override fun onTabUnselected(unselected: TabLayout.Tab) = Unit

                        override fun onTabReselected(reselected: TabLayout.Tab) = Unit
                    }
                )
            }

    fun pagedContent(
        description: String,
        items: List<Pair<String, () -> View>>,
        selectedPage: Int,
        onPageChanged: (Int) -> Unit,
    ): View =
        LinearLayout(activityContext).apply {
            orientation = LinearLayout.VERTICAL
            addPages(
                description,
                items,
                selectedPage,
                LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f),
                onPageChanged,
            )
        }

    private fun LinearLayout.addPages(
        description: String,
        items: List<Pair<String, () -> View>>,
        selectedPage: Int,
        pagerLayout: LinearLayout.LayoutParams,
        onPageChanged: (Int) -> Unit,
    ) {
        val pages = items.map { FrameLayout(activityContext) }
        fun loadPage(position: Int) {
            val page = pages[position]
            if (page.childCount == 0)
                page.addView(
                    items[position].second(),
                    FrameLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.MATCH_PARENT,
                    ),
                )
        }
        val pager =
            ViewPager(activityContext).apply {
                contentDescription = description
                offscreenPageLimit = pages.lastIndex
                adapter =
                    object : PagerAdapter() {
                        override fun getCount() = pages.size

                        override fun isViewFromObject(view: View, item: Any) = view === item

                        override fun instantiateItem(container: ViewGroup, position: Int): Any =
                            pages[position].also { container.addView(it) }

                        override fun destroyItem(
                            container: ViewGroup,
                            position: Int,
                            item: Any,
                        ) {
                            container.removeView(item as View)
                        }

                        override fun getPageTitle(position: Int) = items[position].first
                    }
                currentItem = selectedPage
            }
        addView(pager, pagerLayout)
        val dots = items.mapIndexed { index, (name, _) ->
            FrameLayout(activityContext).apply {
                contentDescription = "$name, page ${index + 1} of ${items.size}"
                isFocusable = true
                setOnClickListener { pager.setCurrentItem(index, true) }
                addView(
                    View(activityContext).apply {
                        background = GradientDrawable().apply { shape = GradientDrawable.OVAL }
                    },
                    FrameLayout.LayoutParams(dp(8), dp(8), Gravity.CENTER),
                )
            }
        }
        fun selectPage(position: Int) {
            loadPage(position)
            onPageChanged(position)
            pager.stateDescription = "Page ${position + 1} of ${items.size}"
            dots.forEachIndexed { index, dot ->
                dot.isSelected = index == position
                val indicator = dot.getChildAt(0)
                (indicator.background as GradientDrawable).setColor(
                    color(if (dot.isSelected) R.color.coral else R.color.sage)
                )
                indicator.alpha = if (dot.isSelected) 1f else 0.4f
            }
        }
        addView(
            LinearLayout(activityContext).apply {
                gravity = Gravity.CENTER
                dots.forEach { addView(it, LinearLayout.LayoutParams(dp(48), dp(40))) }
            },
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ),
        )
        pager.addOnPageChangeListener(
            object : ViewPager.SimpleOnPageChangeListener() {
                override fun onPageSelected(position: Int) = selectPage(position)

                override fun onPageScrolled(
                    position: Int,
                    positionOffset: Float,
                    positionOffsetPixels: Int,
                ) {
                    // Load the neighboring page once a swipe reveals it.
                    if (positionOffsetPixels > 0) {
                        loadPage(position)
                        if (position < pages.lastIndex) loadPage(position + 1)
                    }
                }
            }
        )
        selectPage(selectedPage)
    }

    fun insetCardLayoutParams() =
        LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            )
            .apply {
                marginStart = dp(10)
                marginEnd = dp(10)
            }

    fun exerciseHeading(
        exercise: Exercise,
        large: Boolean,
        showMuscle: Boolean = true,
        actions: View? = null,
        tag: String? = null,
        onDetails: ((Long) -> Unit)? = null,
    ): View =
        LinearLayout(activityContext).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            if (onDetails != null) {
                contentDescription = "View ${exercise.name} details"
                setOnClickListener { onDetails(exercise.id) }
            }
            val width = if (large) dp(84) else dp(68)
            val height = if (large) dp(60) else dp(48)
            addView(
                exerciseThumbnail(exercise, width, height),
                LinearLayout.LayoutParams(width, height).apply { marginEnd = dp(12) },
            )
            addView(
                LinearLayout(activityContext).apply {
                    orientation = LinearLayout.VERTICAL
                    addView(titleText(exercise.name))
                    if (showMuscle)
                        addView(metaText(if (exercise.cardio) "Cardio" else exercise.primaryMuscle))
                    tag?.let {
                        addView(
                            metaText(it).apply {
                                maxLines = 1
                                ellipsize = TextUtils.TruncateAt.END
                            }
                        )
                    }
                },
                LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f),
            )
            actions?.let(::addView)
        }

    fun compactExercises(exercises: List<Exercise>): View =
        LinearLayout(activityContext).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(10), dp(6), dp(10), dp(6))
            exercises.forEachIndexed { index, exercise ->
                val heading = exerciseHeading(exercise, large = false, showMuscle = false)
                if (index > 0) heading.setPadding(0, dp(6), 0, 0)
                addView(heading)
            }
        }

    fun reorderHandle(label: String): ImageView =
        ImageView(activityContext).apply {
            setImageResource(R.drawable.ic_drag_handle)
            imageTintList = ColorStateList.valueOf(color(R.color.cream))
            scaleType = ImageView.ScaleType.CENTER
            contentDescription = "Reorder $label"
            isFocusable = true
        }

    fun exerciseActions(
        exercise: Exercise,
        tag: String?,
        onTagChange: (String?) -> Unit,
        onRemove: () -> Unit,
        onReorderHandleReady: (View) -> Unit,
        onSelectExercise: (ExercisePlacement) -> Unit,
        useScale: (() -> Boolean)? = null,
        onUseScaleChange: (Boolean) -> Unit = {},
        pauseEverySecondSet: () -> Boolean = { false },
        onPauseEverySecondSetChange: (Boolean) -> Unit = {},
        onInfo: (() -> Unit)? = null,
        onProgression: (() -> Unit)? = null,
        onSuperset: (() -> Unit)? = null,
    ): View =
        LinearLayout(activityContext).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            val handle = reorderHandle(exercise.name)
            addView(handle, LinearLayout.LayoutParams(dp(42), dp(48)))
            onReorderHandleReady(handle)
            addView(
                smallButton("⋮") {}
                    .apply {
                        contentDescription = "Options for ${exercise.name}"
                        textSize = 20f
                        setPadding(dp(2), 0, dp(2), 0)
                        setOnClickListener {
                            PopupMenu(activityContext, this, Gravity.END).apply {
                                menu.add("Remove exercise").setOnMenuItemClickListener {
                                    onRemove()
                                    true
                                }
                                menu.add("Replace exercise").setOnMenuItemClickListener {
                                    onSelectExercise(ExercisePlacement.REPLACE)
                                    true
                                }
                                menu.add("Add exercise above").setOnMenuItemClickListener {
                                    onSelectExercise(ExercisePlacement.ABOVE)
                                    true
                                }
                                menu.add("Add exercise below").setOnMenuItemClickListener {
                                    onSelectExercise(ExercisePlacement.BELOW)
                                    true
                                }
                                onSuperset?.let { create ->
                                    menu.add("Superset with…").setOnMenuItemClickListener {
                                        create()
                                        true
                                    }
                                }
                                menu.add("Set tag").setOnMenuItemClickListener {
                                    showExerciseTagDialog(tag, onTagChange)
                                    true
                                }
                                onProgression?.let { edit ->
                                    menu.add("Progression").setOnMenuItemClickListener {
                                        edit()
                                        true
                                    }
                                }
                                useScale?.let { checked ->
                                    menu.add("Use crane scale").apply {
                                        isCheckable = true
                                        isChecked = checked()
                                        setOnMenuItemClickListener {
                                            onUseScaleChange(!isChecked)
                                            true
                                        }
                                    }
                                }
                                if (exercise.asymmetric) {
                                    menu.add("Pause every second set").apply {
                                        isCheckable = true
                                        isChecked = pauseEverySecondSet()
                                        setOnMenuItemClickListener {
                                            onPauseEverySecondSetChange(!isChecked)
                                            true
                                        }
                                    }
                                }
                                onInfo?.let { showInfo ->
                                    menu.add("Info").setOnMenuItemClickListener {
                                        showInfo()
                                        true
                                    }
                                }
                                show()
                            }
                        }
                    },
                LinearLayout.LayoutParams(dp(48), dp(48)).apply { marginStart = dp(8) },
            )
        }

    private fun showExerciseTagDialog(tag: String?, onTagChange: (String?) -> Unit) {
        val input =
            textField("Tag").apply {
                setText(tag.orEmpty())
                setSelection(length())
            }
        AlertDialog.Builder(activityContext)
            .setTitle("Exercise tag")
            .setView(
                LinearLayout(activityContext).apply {
                    setPadding(dp(24), dp(8), dp(24), dp(8))
                    addView(
                        input,
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                    )
                }
            )
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Save") { _, _ ->
                val value = input.text.toString().trim().ifEmpty { null }
                if (value != tag) onTagChange(value)
            }
            .show()
    }

    fun exerciseThumbnail(exercise: Exercise, width: Int, height: Int): View {
        val resource = exercisePictures.bundledResource(exercise, biologicalGender())
        return if (exercise.imageFile != null || resource != null) {
            ExerciseThumbnailView(
                activityContext,
                exercisePictures,
                exercise.name,
                exercise.imageFile,
                resource,
                width,
                height,
            )
        } else
            TextView(activityContext).apply {
                text = exercise.name.take(1).uppercase(Locale.getDefault())
                textSize = 30f
                gravity = Gravity.CENTER
                setTextColor(color(R.color.cream))
                background = roundedBackground(R.color.coral_dark)
                contentDescription = "${exercise.name} placeholder image"
            }
    }

    fun stepperRow(label: String, value: Int, unit: String, onChange: (Int) -> Unit): View =
        LinearLayout(activityContext).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(9), 0, dp(9))
            addView(
                TextView(activityContext).apply {
                    text = "$label\n$value $unit"
                    textSize = 15f
                    setTextColor(color(R.color.cream))
                },
                LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f),
            )
            addView(smallButton("−") { onChange(-1) }, LinearLayout.LayoutParams(dp(52), dp(46)))
            addView(
                smallButton("+") { onChange(1) },
                LinearLayout.LayoutParams(dp(52), dp(46)).apply { marginStart = dp(6) },
            )
        }

    fun restInput(value: Int, label: String? = null, onChange: (Int) -> Unit): View =
        LinearLayout(activityContext).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(3), 0, dp(16))
            addView(
                TextView(activityContext).apply {
                    text = label ?: "Set Rest"
                    textSize = 16f
                    setTextColor(color(R.color.cream))
                    setTypeface(typeface, Typeface.BOLD)
                },
                LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f),
            )
            addView(
                restField(
                    value.coerceIn(0, MAX_REST_SECONDS),
                    label ?: "Rest duration",
                    allowEmpty = false,
                ) {
                    it?.let(onChange)
                },
                LinearLayout.LayoutParams(dp(82), dp(42)),
            )
        }

    fun restOverrideInput(value: Int?, onChange: (Int?) -> Unit): View =
        LinearLayout(activityContext).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(3), 0, dp(3))
            addView(
                TextView(activityContext).apply {
                    text = "Rest override"
                    textSize = 16f
                    setTextColor(color(R.color.cream))
                    setTypeface(typeface, Typeface.BOLD)
                },
                LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f),
            )
            addView(
                restField(value, "Rest override", allowEmpty = true, onChange = onChange),
                LinearLayout.LayoutParams(dp(82), dp(42)),
            )
        }

    private fun restField(
        value: Int?,
        description: String,
        allowEmpty: Boolean,
        onChange: (Int?) -> Unit,
    ): EditText {
        var seconds = value
        val hint = if (allowEmpty) "Default" else ""
        return durationField(hint, { seconds?.let { formatRestTime(it) }.orEmpty() }) {
                if (it != null || allowEmpty) {
                    // LEGACY: Rest edits are capped at one hour.
                    seconds = it?.coerceAtMost(MAX_REST_SECONDS)
                    onChange(seconds)
                }
            }
            .apply {
                contentDescription = description
                gravity = Gravity.CENTER
                setPadding(dp(6), 0, dp(6), 0)
            }
    }

    fun choiceGroup(values: List<String>, selected: Int): RadioGroup =
        RadioGroup(activityContext).apply {
            orientation = if (values.size <= 3) RadioGroup.HORIZONTAL else RadioGroup.VERTICAL
            values.forEachIndexed { index, value ->
                addView(
                    RadioButton(activityContext).apply {
                        id = index + 1
                        text = value
                        textSize = 15f
                        setTextColor(color(R.color.cream))
                        buttonTintList = toggleTint()
                        buttonDrawable = sizedButtonDrawable(buttonDrawable, 30)
                        isChecked = index == selected
                        minHeight = dp(48)
                        setPadding(dp(4), dp(4), dp(10), dp(4))
                    },
                    if (orientation == RadioGroup.HORIZONTAL)
                        RadioGroup.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                    else
                        RadioGroup.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT,
                            ViewGroup.LayoutParams.WRAP_CONTENT,
                        ),
                )
            }
        }

    fun selectedChoice(group: RadioGroup): Int = (group.checkedRadioButtonId - 1).coerceAtLeast(0)

    fun <T : GraphSpan> trendSpanSelector(
        choices: List<T>,
        span: T?,
        selectedColor: Int = R.color.coral,
        onSpanChange: (T) -> Unit,
    ): View =
        LinearLayout(activityContext).apply {
            orientation = LinearLayout.HORIZONTAL
            choices.forEachIndexed { index, choice ->
                addView(
                    smallButton(choice.label) {
                            onSpanChange(choice)
                        }
                        .apply {
                            isSelected = choice == span
                            contentDescription = choice.description
                            if (isSelected) {
                                backgroundTintList = ColorStateList.valueOf(color(selectedColor))
                                setTextColor(color(R.color.charcoal))
                                setTypeface(typeface, Typeface.BOLD)
                            }
                        },
                    LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                        if (index > 0) marginStart = dp(8)
                    },
                )
            }
            layoutParams =
                LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                    )
                    .apply {
                        topMargin = dp(12)
                        bottomMargin = dp(16)
                    }
        }

    fun iconButton(label: String, icon: Int, action: () -> Unit) =
        smallButton("", action).apply {
            contentDescription = label
            tooltipText = label
            setIconResource(icon)
            iconTint = ColorStateList.valueOf(color(R.color.cream))
            iconSize = dp(20)
            iconPadding = 0
            iconGravity = MaterialButton.ICON_GRAVITY_TEXT_START
            setPadding(dp(14), 0, dp(14), 0)
            cornerRadius = dp(24)
            layoutParams = LinearLayout.LayoutParams(dp(48), dp(48))
        }

    fun pictureActions(enabled: Boolean, change: () -> Unit, remove: () -> Unit): View {
        fun button(label: String, icon: Int, action: () -> Unit) =
            iconButton(label, icon, action).apply {
                elevation = dp(4).toFloat()
                isEnabled = enabled
            }
        return LinearLayout(activityContext).apply {
            orientation = LinearLayout.HORIZONTAL
            addView(
                button("Change picture", R.drawable.ic_edit, change),
                LinearLayout.LayoutParams(dp(48), dp(48)),
            )
            addView(
                button("Remove picture", R.drawable.ic_delete, remove),
                LinearLayout.LayoutParams(dp(48), dp(48)).apply { marginStart = dp(8) },
            )
            layoutParams =
                FrameLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                        Gravity.TOP or Gravity.END,
                    )
                    .apply {
                        topMargin = dp(8)
                        marginEnd = dp(8)
                    }
        }
    }

    fun horizontalActions(vararg views: View): View =
        LinearLayout(activityContext).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(4), 0, dp(4))
            views.forEach { view ->
                addView(
                    view,
                    LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                        marginEnd = dp(5)
                    },
                )
            }
        }

    fun actionButton(
        label: String,
        secondary: Boolean = false,
        keepVisibleAfterClick: Boolean = false,
        action: () -> Unit,
    ): MaterialButton =
        MaterialButton(activityContext).apply {
            text = label
            isAllCaps = false
            textSize = 14f
            letterSpacing = 0f
            setTypeface(typeface, if (secondary) Typeface.NORMAL else Typeface.BOLD)
            cornerRadius = resources.getDimensionPixelSize(R.dimen.lofit_corner_control)
            elevation = 0f
            stateListAnimator = null
            insetTop = 0
            insetBottom = 0
            strokeWidth = 0
            minHeight = dp(46)
            val enabledText = color(if (secondary) R.color.cream else R.color.charcoal)
            val enabledFill = color(if (secondary) R.color.charcoal_surface_high else R.color.coral)
            val states = arrayOf(intArrayOf(-android.R.attr.state_enabled), intArrayOf())
            backgroundTintList =
                ColorStateList(states, intArrayOf(color(R.color.charcoal_input), enabledFill))
            setTextColor(ColorStateList(states, intArrayOf(color(R.color.sage), enabledText)))
            rippleColor = ColorStateList.valueOf(ColorUtils.setAlphaComponent(enabledText, 32))
            setOnClickListener {
                action()
                if (keepVisibleAfterClick) {
                    doOnPreDraw { requestRectangleOnScreen(Rect(0, 0, width, height), true) }
                }
            }
        }

    fun smallButton(label: String, action: () -> Unit): MaterialButton =
        actionButton(label, secondary = true, action = action).apply {
            minWidth = 0
            minimumWidth = 0
            setPadding(dp(5), 0, dp(5), 0)
        }

    fun chooseDate(current: LocalDate, onSelect: (LocalDate) -> Unit) =
        chooseDate(
            current,
            activityContext.getString(R.string.today),
            { onSelect(LocalDate.now()) },
            onSelect,
        )

    fun chooseDate(
        current: LocalDate,
        shortcut: String,
        onShortcut: () -> Unit,
        onSelect: (LocalDate) -> Unit,
    ) {
        val dialog = AlertDialog.Builder(activityContext).create()
        val picker =
            DatePicker(dialog.context).apply {
                maxDate = System.currentTimeMillis()
                updateDate(current.year, current.monthValue - 1, current.dayOfMonth)
            }
        val actions =
            horizontalActions(
                    smallButton(shortcut) {
                        dialog.dismiss()
                        onShortcut()
                    },
                    smallButton(activityContext.getString(android.R.string.cancel), dialog::cancel),
                    actionButton(activityContext.getString(android.R.string.ok)) {
                        picker.clearFocus()
                        val date = LocalDate.of(picker.year, picker.month + 1, picker.dayOfMonth)
                        dialog.dismiss()
                        onSelect(date)
                    },
                )
                .apply { setPadding(dp(8), dp(8), dp(8), dp(8)) }
        dialog.setView(
            LinearLayout(dialog.context).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER_HORIZONTAL
                addView(
                    picker,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                )
                addView(
                    actions,
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                )
            }
        )
        dialog.show()
    }

    fun titleText(value: String, view: TextView = TextView(activityContext)): TextView =
        view.apply {
            text = value
            textSize = 18f
            setTextColor(color(R.color.cream))
            setTypeface(typeface, Typeface.BOLD)
        }

    fun recordCount(count: Int): TextView =
        titleText(count.toString()).apply {
            contentDescription = formatRecordCount(count)
            setTextColor(color(if (count > 0) R.color.record_yellow else R.color.sage))
            setCompoundDrawablesRelativeWithIntrinsicBounds(R.drawable.ic_crown, 0, 0, 0)
            compoundDrawableTintList = ColorStateList.valueOf(currentTextColor)
            compoundDrawablePadding = dp(4)
            setPaddingRelative(dp(8), 0, 0, 0)
        }

    fun sectionTitle(value: String): TextView =
        titleText(value).apply { setPadding(0, dp(14), 0, dp(6)) }

    fun divider(description: String = "Workout actions separator"): View =
        View(activityContext).apply {
            setBackgroundColor(color(R.color.sage))
            alpha = 0.45f
            contentDescription = description
            layoutParams =
                LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(1)).apply {
                    topMargin = dp(14)
                    bottomMargin = dp(14)
                }
        }

    fun fieldLabel(value: String): TextView = metaText(value).apply { setPadding(0, dp(8), 0, 0) }

    fun estimatedWorkoutTime(seconds: Long): TextView =
        metaText(
            activityContext.getString(R.string.estimated_workout_time, formatWorkoutTime(seconds))
        )

    fun metaText(value: String, view: TextView = TextView(activityContext)): TextView = view.apply {
        text = value
        textSize = 14f
        setTextColor(color(R.color.sage))
        setPadding(0, dp(3), 0, dp(3))
    }

    fun accentText(value: String): TextView =
        TextView(activityContext).apply {
            text = value
            textSize = 15f
            setTextColor(color(R.color.coral))
            setTypeface(typeface, Typeface.BOLD)
            setPadding(0, dp(6), 0, dp(6))
        }

    fun emptyText(value: String): TextView =
        metaText(value).apply {
            textSize = 16f
            gravity = Gravity.CENTER
            setPadding(dp(18), dp(36), dp(18), dp(36))
        }

    fun textField(hint: String): EditText =
        EditText(activityContext).apply {
            this.hint = hint
            isSingleLine = true
            textSize = 16f
            minHeight = dp(48)
            setTextColor(color(R.color.cream))
            setHintTextColor(color(R.color.sage))
            background = fieldBackground(focused = false)
            setPadding(dp(12), 0, dp(12), 0)
            setOnFocusChangeListener { view, focused -> view.background = fieldBackground(focused) }
        }

    fun workoutNote(
        value: String,
        readOnly: Boolean = false,
        onChange: (String) -> Unit = {},
    ): TextView =
        (if (readOnly) metaText(value) else textField("Workout note")).apply {
            contentDescription = "Workout note"
            setTextColor(color(R.color.cream))
            layoutParams =
                LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                    )
                    .apply {
                        topMargin = dp(8)
                        bottomMargin = dp(12)
                    }
            if (this is EditText) {
                inputType =
                    InputType.TYPE_CLASS_TEXT or
                        InputType.TYPE_TEXT_FLAG_MULTI_LINE or
                        InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
                isSingleLine = false
                minLines = 3
                gravity = Gravity.TOP or Gravity.START
                setPadding(dp(12), dp(12), dp(12), dp(12))
                setText(value)
                doAfterTextChanged { onChange(it.toString()) }
            }
        }

    fun exerciseNote(
        value: String,
        exercise: Exercise,
        previousNote: String = "",
        readOnly: Boolean = false,
        onCommit: () -> Unit = {},
        onChange: (String) -> Unit = {},
    ): TextView {
        val field = if (readOnly) TextView(activityContext) else textField("Type note here ...")
        var committedValue = value
        fun commitNote() {
            val currentValue = field.text.toString()
            if (currentValue == committedValue) return
            onCommit()
            committedValue = currentValue
        }
        return field.apply {
            hint = previousNote.ifBlank { "Type note here ..." }
            textSize = 14f
            setTextColor(color(R.color.cream))
            setHintTextColor(color(R.color.sage))
            setPadding(dp(4), dp(4), dp(4), dp(4))
            minHeight = 0
            background = null
            contentDescription = "${exercise.name} note"
            if (this is EditText) {
                inputType =
                    InputType.TYPE_CLASS_TEXT or
                        InputType.TYPE_TEXT_FLAG_MULTI_LINE or
                        InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
                isSingleLine = false
                gravity = Gravity.TOP or Gravity.START
                setText(value)
                doAfterTextChanged { onChange(it.toString()) }
                setOnFocusChangeListener { _, focused -> if (!focused) commitNote() }
                addOnAttachStateChangeListener(
                    object : View.OnAttachStateChangeListener {
                        override fun onViewAttachedToWindow(view: View) = Unit

                        override fun onViewDetachedFromWindow(view: View) = commitNote()
                    }
                )
            } else {
                text = value
            }
        }
    }

    fun muscleGroupField(
        hint: String,
        value: String,
    ): MultiAutoCompleteTextView {
        return MultiAutoCompleteTextView(activityContext).apply {
            this.hint = hint
            isSingleLine = true
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_WORDS
            threshold = 0
            textSize = 16f
            minHeight = dp(48)
            setTextColor(color(R.color.cream))
            setHintTextColor(color(R.color.sage))
            background = fieldBackground(focused = false)
            setPadding(dp(12), 0, dp(12), 0)
            setOnFocusChangeListener { view, focused -> view.background = fieldBackground(focused) }
            setCompoundDrawablesWithIntrinsicBounds(0, 0, android.R.drawable.arrow_down_float, 0)
            setAdapter(searchAdapter(MuscleGroups.all))
            setTokenizer(MultiAutoCompleteTextView.CommaTokenizer())
            setText(value, false)
            contentDescription = hint
            setOnClickListener { showDropDown() }
        }
    }

    private fun searchAdapter(sourceValues: List<String>): ArrayAdapter<String> =
        object :
            ArrayAdapter<String>(
                activityContext,
                android.R.layout.simple_dropdown_item_1line,
                sourceValues.toMutableList(),
            ) {
            private val wordFilter =
                object : Filter() {
                    override fun performFiltering(constraint: CharSequence?): FilterResults {
                        val matches = sourceValues.filter {
                            matchesSearchQuery(constraint?.toString().orEmpty(), it)
                        }
                        return FilterResults().apply {
                            values = matches
                            count = matches.size
                        }
                    }

                    override fun publishResults(
                        constraint: CharSequence?,
                        results: FilterResults?,
                    ) {
                        @Suppress("UNCHECKED_CAST")
                        val matches = results?.values as? List<String> ?: emptyList()
                        setNotifyOnChange(false)
                        clear()
                        addAll(matches)
                        notifyDataSetChanged()
                    }
                }

            override fun getFilter(): Filter = wordFilter
        }

    fun numberField(hint: String): EditText =
        textField(hint).apply {
            inputType = InputType.TYPE_CLASS_NUMBER
            setSelectAllOnFocus(true)
        }

    fun exerciseTimeField(
        hint: String,
        seconds: () -> Int,
        minimumSeconds: Int,
        isUpdating: () -> Boolean,
        onChange: (Int) -> Unit,
    ): EditText =
        durationField(hint, { formatExerciseTime(seconds()) }, isUpdating) {
            it?.takeIf { it >= minimumSeconds }?.let(onChange)
        }

    private fun durationField(
        hint: String,
        displayValue: () -> String,
        isUpdating: () -> Boolean = { false },
        onChange: (Int?) -> Unit,
    ): EditText =
        textField(hint).apply {
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            imeOptions = EditorInfo.IME_ACTION_DONE
            setSelectAllOnFocus(true)
            setText(displayValue())

            var normalizing = false
            fun normalize() {
                val formatted = displayValue()
                if (text.toString() == formatted) return
                normalizing = true
                try {
                    setText(formatted)
                    setSelection(formatted.length)
                } finally {
                    normalizing = false
                }
            }

            doAfterTextChanged { value ->
                if (normalizing || isUpdating()) return@doAfterTextChanged
                val input = value.toString()
                if (input.isBlank()) onChange(null) else parseDurationInput(input)?.let(onChange)
                // Leave room to type more digits before rewriting the input.
                if (!hasFocus()) normalize()
            }
            setOnFocusChangeListener { _, focused ->
                background = fieldBackground(focused)
                if (!focused && !isUpdating()) normalize()
            }
            setOnEditorActionListener { _, action, _ ->
                if (action == EditorInfo.IME_ACTION_DONE) normalize()
                false
            }
        }

    fun measurementField(unit: String): EditText =
        decimalField(unit).apply {
            val numeric = inputType
            keyListener = DigitsKeyListener.getInstance("0123456789.,")
            setRawInputType(numeric)
        }

    fun decimalField(hint: String, signed: Boolean = false): EditText =
        textField(hint).apply {
            inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL
            if (signed) inputType = inputType or InputType.TYPE_NUMBER_FLAG_SIGNED
            setSelectAllOnFocus(true)
        }

    private fun fieldBackground(focused: Boolean) =
        roundedBackground(R.color.charcoal_input).apply {
            if (focused) setStroke(dp(1), color(R.color.coral))
        }

    fun roundedBackground(colorRes: Int, radiusRes: Int = R.dimen.lofit_corner_control) =
        GradientDrawable().apply {
            cornerRadius = activityContext.resources.getDimension(radiusRes)
            setColor(color(colorRes))
        }

    fun toggleTint() = activityContext.getColorStateList(R.color.toggle_tint)

    fun sizedButtonDrawable(drawable: android.graphics.drawable.Drawable?, sizeDp: Int) =
        drawable?.let {
            LayerDrawable(arrayOf(it)).apply {
                setLayerSize(0, dp(sizeDp), dp(sizeDp))
                setLayerGravity(0, Gravity.CENTER)
            }
        }

    fun largeCheckBox(): CheckBox =
        CheckBox(activityContext).apply {
            buttonDrawable = sizedButtonDrawable(buttonDrawable, PlannedSetViews.CHECKBOX_WIDTH_DP)
            buttonTintList = toggleTint()
            gravity = Gravity.CENTER
            minimumWidth = dp(PlannedSetViews.CHECKBOX_WIDTH_DP)
            minimumHeight = dp(56)
            setPadding(0, 0, 0, 0)
        }

    fun formatInteger(value: Int): String = String.format(Locale.getDefault(), "%d", value)

    fun color(resource: Int): Int = ContextCompat.getColor(activityContext, resource)

    fun dp(value: Int): Int = (value * activityContext.resources.displayMetrics.density).toInt()
}
