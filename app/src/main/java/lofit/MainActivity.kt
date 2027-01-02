package lofit

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Rect
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.InsetDrawable
import android.health.connect.HealthPermissions
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.SoundPool
import android.net.Uri
import android.net.wifi.WifiManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.provider.Settings
import android.text.InputType
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.AbsoluteSizeSpan
import android.text.style.ForegroundColorSpan
import android.text.style.StyleSpan
import android.util.TypedValue
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.CheckBox
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.GridLayout
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.widget.PopupMenu
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import androidx.core.graphics.ColorUtils
import androidx.core.view.GravityCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.doOnAttach
import androidx.core.view.doOnPreDraw
import androidx.core.view.updatePadding
import androidx.core.widget.TextViewCompat
import androidx.core.widget.doAfterTextChanged
import androidx.drawerlayout.widget.DrawerLayout
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.button.MaterialButton
import com.google.android.material.snackbar.Snackbar
import java.text.DateFormat
import java.time.LocalDate
import java.util.Date
import java.util.concurrent.Executors
import java.util.concurrent.FutureTask
import java.util.concurrent.TimeUnit
import kotlin.math.max
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal class RoutineImportState : ViewModel() {
    var draft: RoutineImport? = null
}

class MainActivity : AppCompatActivity() {
    private companion object {
        const val WORKOUT_NOTIFICATION_CHANNEL = "active-workout"
        const val WORKOUT_NOTIFICATION_ID = 1
        const val ACTION_SUBTRACT_REST = "lofit.action.SUBTRACT_REST"
        const val ACTION_ADD_REST = "lofit.action.ADD_REST"
        const val ACTION_SKIP_REST = "lofit.action.SKIP_REST"
        const val ACTION_COMPLETE_SET = "lofit.action.COMPLETE_SET"
        const val EXTRA_BACKUP_RESTORED = "lofit.backup.restored"
        const val HISTORY_PAGE_SIZE = 10
    }

    private enum class Screen {
        HOME,
        WORKOUT,
        ROUTINES,
        EXERCISES,
        RECORDS,
        BODY_MEASUREMENTS,
        FOOD,
        HISTORY,
        INSIGHTS,
        LIVE_MEASUREMENT,
        SETTINGS,
    }

    private enum class PickerTarget {
        WORKOUT,
        HISTORY,
        ROUTINE,
    }

    private enum class ConfirmAction {
        FINISH_WORKOUT,
        DELETE_EXERCISE,
    }

    private sealed class Route {
        data object Root : Route()

        data class ExercisePicker(
            val target: PickerTarget,
            val returnScrollY: Int? = null,
            val selectedIds: MutableSet<Long> = linkedSetOf(),
            val historyWorkoutId: Long? = null,
            val historyReturnScrollY: Int = 0,
            val anchorId: Long? = null,
            val anchorName: String? = null,
            val anchorExerciseId: Long? = null,
            val placement: ExercisePlacement? = null,
            val routineEditor: Route? = null,
        ) : Route()

        data class RoutineEditor(
            val originalId: Long?,
            val returnScrollY: Int? = null,
            val returnSearch: RoutineSearch = RoutineSearch(),
        ) : Route()

        data class ImportRoutine(
            val draft: RoutineImport,
            val file: ByteArray,
            val returnRoute: Route,
            val returnScrollY: Int,
        ) : Route()

        data class ExerciseEditor(val exerciseId: Long?) : Route()

        data class ExerciseDetail(
            val exerciseId: Long,
            val returnScrollY: Int,
            val screen: ExerciseDetailScreen,
        ) : Route()

        data class ExerciseHistory(
            val exerciseId: Long,
            val returnScrollY: Int,
            val dates: ClosedRange<LocalDate> = ExerciseHistorySpan.FOUR_WEEKS.dates(),
        ) : Route()

        data class WorkoutHistory(
            val workoutId: Long,
            val returnScrollY: Int,
            val editing: Boolean = false,
        ) : Route()

        data class ExerciseTrend(
            val exerciseId: Long,
            val returnRoute: Route,
            val returnScrollY: Int,
            val span: TrendSpan = TrendSpan.THREE_MONTHS,
        ) : Route()

        data class BodyMeasurementDetail(val bodyPart: BodyPart) : Route()

        data class HealthDetail(val tracker: HealthTracker) : Route()

        data class WorkoutSuggestion(
            val suggestion: SuggestedWorkout,
            val homeScrollY: Int,
            val selectedMuscles: MutableSet<String> = suggestion.suggestedMuscles.toMutableSet(),
            val preview: Boolean = false,
            var mapSide: MuscleMapSide = MuscleMapSide.FRONT,
        ) : Route()

        data class Confirm(
            val action: ConfirmAction,
            val targetId: Long? = null,
            val returnScrollY: Int? = null,
        ) : Route()
    }

    private lateinit var repository: LofitRepository
    private val ui by lazy {
        LofitViews(this, exercisePictures) { repository.data.biologicalGender }
    }
    private val setViews by lazy { PlannedSetViews(this, ui) { updatingHoldTimer } }
    private val trainingStats by lazy {
        TrainingStatsView(
            activityContext = this,
            ui = ui,
            data = { repository.data },
            onMonthChanged = { render() },
            onOpenWorkout = { openWorkoutHistory(it) },
        )
    }
    private val exerciseScreens by lazy {
        ExerciseScreens(
            activityContext = this,
            ui = ui,
            data = { repository.data },
            save = repository::save,
            onDetails = ::openExerciseDetail,
            onHistory = { id ->
                route =
                    Route.ExerciseHistory(id, (content.getChildAt(0) as? ScrollView)?.scrollY ?: 0)
                render()
            },
            onEdit = { id ->
                route = Route.ExerciseEditor(id)
                render()
            },
            onDelete = { id ->
                route = Route.Confirm(ConfirmAction.DELETE_EXERCISE, id)
                render()
            },
            onChoosePicture = { openExercisePicture.launch(arrayOf("image/*")) },
            onDeletePicture = ::deleteUnsavedPicture,
            onSaved = {
                route = Route.Root
                currentScreen = Screen.EXERCISES
                render()
            },
            onCancel = ::navigateBack,
        )
    }
    private val foodStore = lazy { FoodStore(this) }
    private val insights by lazy {
        InsightsScreen(this, ui, repository, foodStore.value, ::renderKeepingScroll)
    }
    private var foodEditorOpen = false
    private val editFood =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) {
            foodEditorOpen = false
            if (it.resultCode == RESULT_OK && currentScreen == Screen.FOOD) render()
        }
    private val foodScreens by lazy {
        FoodScreens(
            this,
            ui,
            foodStore.value,
            { repository.latestBodyWeight()?.kilograms },
            { intent ->
                foodEditorOpen = true
                editFood.launch(intent)
            },
            { render() },
        )
    }
    private val records by lazy {
        RecordScreens(this, ui, { repository.data }, ::openExerciseTrend)
    }
    private val progressPhotos by lazy {
        ProgressPhotosTab(this, ui) { repository.data.soundCuesEnabled }
    }
    private val healthMeasurements by lazy {
        HealthMeasurementsTab(
            this,
            ui,
            repository,
            heartRateSettings,
            bodyScaleScreens,
            ::renderKeepingScroll,
        ) { tracker ->
            route = Route.HealthDetail(tracker)
            render()
        }
    }
    private val bodyMeasurements by lazy {
        BodyMeasurementScreens(
            this,
            ui,
            repository,
            progressPhotos,
            healthMeasurements,
            { render() },
        ) { part ->
            route = Route.BodyMeasurementDetail(part)
            render()
        }
    }
    private val routines by lazy {
        RoutineScreens(
            activityContext = this,
            ui = ui,
            sets = setViews,
            redraw = ::renderKeepingScroll,
            focusExercise = { render(focusExerciseId = it) },
            data = { repository.data },
            muscleMaps = ::exerciseMuscleMaps,
            onEdit = ::openRoutineEditor,
            onStart = ::startRoutine,
            onShare = { routine ->
                sharePlanFile("routine") {
                    WorkoutPlanFile.shareIntent(this, routine, repository.data.exercises)
                }
            },
            onOpenFile = { openPlanFile.launch(arrayOf("*/*")) },
            onDelete = { id ->
                repository.data.routines.removeAll { it.id == id }
                repository.save()
            },
            onAddExercise = {
                openExercisePicker(PickerTarget.ROUTINE)
            },
            onSelectExercise = { id, placement ->
                openExercisePicker(PickerTarget.ROUTINE, id, placement)
            },
            onProgression = { exercise, item ->
                settings.editExerciseProgression(exercise, item.tag, item)
            },
            onTagChange = { item, tag ->
                item.tag = tag
                item.note = ""
                repository.data
                    .lastKnownSets(item.exerciseId, tag, includePreviousHold = false)
                    ?.let { latest ->
                        item.plannedSets.clear()
                        item.plannedSets.addAll(latest)
                    }
                render(restoreScrollY = (content.getChildAt(0) as? ScrollView)?.scrollY)
            },
            onSave = ::saveRoutineDraft,
            onCancel = ::cancelRoutineEditor,
        )
    }
    private val settings by lazy {
        SettingsScreen(
            activityContext = this,
            mediaButtons = workoutVoice.mediaButtons,
            ui = ui,
            data = { repository.data },
            save = repository::save,
            hevySettings = hevySettings,
            onSuggestedWorkoutsChanged = { enabled ->
                repository.data.suggestedWorkoutsEnabled = enabled
                if (!enabled) {
                    locationRequest = null
                    locationSignal?.cancel()
                }
                repository.save()
            },
            onHealthChanged = ::setBodyMetricsEnabled,
            voiceTraining = voiceTraining,
            onMcpChanged = ::restartMcpServer,
            mcpSecurity = mcpSecurity,
            onMcpPortChange = ::changeMcpPort,
            heartRateSettings = { heartRateSettings.card(repository.data.heartRateSensor) },
            craneScaleSettings = { craneScaleScreens.settingsCard() },
            bodyScaleSettings = { bodyScaleScreens.settingsCard() },
            onCreateBackup = backupActions::create,
            onRestoreBackup = backupActions::select,
            onRefresh = ::renderKeepingScroll,
        )
    }

    private val hevySettings by lazy { HevySettings(this) }
    private val hevyWorker = Executors.newSingleThreadExecutor()
    private val mcpSecurity =
        McpSecurityActions(this, ::restartMcpServer, { repository.data.mcpPermissions }) {
            if (currentScreen == Screen.SETTINGS) renderKeepingScroll()
        }
    private val mcpServer by lazy { McpServerLifecycle(mainExecutor, ::createMcpServer) }
    private var restoringBackup = false
    private val backupActions =
        BackupActions(
            this,
            flush = {
                workoutVoice.heartRate.flush()
                repository.flushPendingSave()
            },
            beforeRestore = ::pauseForBackupRestore,
            restoreFailed = ::resumeAfterFailedRestore,
            restored = ::restartAfterBackupRestore,
        )

    private data class PreviousScreen(
        val screen: Screen,
        val route: Route,
        val scrollY: Int,
        val routineDraft: Routine?,
        val historyPage: Int,
    )

    private val previousScreens = mutableListOf<PreviousScreen>()
    private val healthWeightReader by lazy { HealthConnectWeightReader(this) }
    private val healthHeartRateReader by lazy { HealthConnectHeartRateReader(this) }
    private var historyHealthReadPending = false
    private var healthPermissionPending = false
    private var onboardingHeight = ""
    private var onboardingBirthDate: LocalDate? = null
    private var onboardingGender = BiologicalGender.MALE
    private var onboardingHealthEnabled = false
    private var onboardingSoundEnabled = true
    private var onboardingSuggestedWorkoutsEnabled = false
    private var onboardingProgressionEnabled = false
    private var bodyMetricsReadGeneration = 0
    private lateinit var content: FrameLayout
    private lateinit var root: LinearLayout
    private lateinit var drawerLayout: DrawerLayout
    private val drawerMenuItems = mutableMapOf<Screen, MaterialButton>()
    private lateinit var restBar: RestBar
    private lateinit var historyPager: LinearLayout
    private var currentScreen = Screen.HOME
    private var historyPage = 0
    private var route: Route = Route.Root
    private var routineDraft: Routine? = null
    private val routineImport: Route.ImportRoutine?
        get() =
            (route as? Route.ImportRoutine)
                ?: (route as? Route.ExercisePicker)?.routineEditor as? Route.ImportRoutine

    private val editingRoutine: Routine?
        get() = routineImport?.draft?.editor ?: routineDraft

    private var historyEditDraft: WorkoutSession? = null
    private var workoutBehindPicker: ScrollView? = null
    private var appendWorkoutCards: ((List<WorkoutExercise>) -> Unit)? = null
    private var exerciseEditUndo: Snackbar? = null
    private val recordNotifications = WorkoutRecordNotifications()
    private var refreshWorkoutSetStates: (() -> Unit)? = null
    private var exerciseDraft: Bundle? = null
    private val exercisePictures by lazy { ExercisePictures(this) }
    private val pictureWorker = Executors.newSingleThreadExecutor()
    private var pictureGeneration = 0
    private val openExercisePicture =
        registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            if (uri != null && route is Route.ExerciseEditor) {
                runCatching {
                    contentResolver.takePersistableUriPermission(
                        uri,
                        Intent.FLAG_GRANT_READ_URI_PERMISSION,
                    )
                }
                importExercisePicture(uri)
            }
        }
    private var timerText: TextView? = null
    private var holdTimerText: TextView? = null
    private var holdTimerButton: ImageButton? = null
    private var holdDoneCheckBox: CheckBox? = null
    private val progressionViews = mutableMapOf<Long, ProgressionView>()
    private val supersetCards = mutableMapOf<Long, SupersetCard<WorkoutExercise>>()
    private val voiceTimerCards = mutableMapOf<Long, View>()
    private val voiceDoneButtons = mutableMapOf<Long, CheckBox>()
    private val workoutSetRows = mutableMapOf<Long, View>()
    private val voiceTimerButtons = mutableMapOf<Long, ImageButton>()
    private var activityResumed = false
    private val voiceTraining = VoiceTrainingDialog(this)
    private var voicePermissionAsked = false
    private lateinit var workoutVoice: WorkoutVoiceRuntime
    private var voiceRevision = 0
    private val microphonePermission =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            if (!granted) {
                Toast.makeText(
                        this,
                        "Allow microphone access in app settings to use voice commands.",
                        Toast.LENGTH_LONG,
                    )
                    .show()
            }
            updateTimerVoice()
        }
    private val activeHoldWorkoutExerciseId: Long?
        get() = workoutVoice.session.activeHoldWorkoutExerciseId

    private val activeHoldPlannedSetId: Long?
        get() = workoutVoice.session.activeHoldPlannedSetId

    private var holdCuePlayed: Boolean
        get() = workoutVoice.session.holdCuePlayed
        set(value) {
            workoutVoice.session.holdCuePlayed = value
        }

    private lateinit var cueSounds: SoundPool
    private lateinit var cueAudioManager: AudioManager
    private lateinit var cueAudioFocusRequest: AudioFocusRequest
    private val releaseCueAudioFocus = Runnable {
        cueAudioManager.abandonAudioFocusRequest(cueAudioFocusRequest)
    }
    private var checkmarkCueId = 0
    private var completionCueId = 0
    private var recordCueId = 0
    private var recordCueStreamId = 0
    private var updatingHoldTimer = false
    private var completingHoldAutomatically = false
    private var restEndsAt: Long
        get() = workoutVoice.session.restEndsAt
        set(value) {
            workoutVoice.session.restEndsAt = value
        }

    private var lastWorkoutNotification = ""
    private var lastWorkoutNotificationAt = 0L
    private val refreshWorkoutNotification = Runnable { updateWorkoutNotification(force = true) }
    private val handler = Handler(Looper.getMainLooper())
    private val planFileWorker = Executors.newSingleThreadExecutor()
    private var planFileGeneration = 0
    private var pendingImportedPlan: WorkoutPlanFile.Preview? = null
    private val openPlanFile =
        registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            uri?.let(::importPlanFile)
        }
    private val heartRateSettings by lazy {
        HeartRateSettings(
            this,
            ui,
            ::withBluetooth,
            {
                if (
                    repository.data.activeWorkout != null &&
                        WorkoutVoiceService.currentRuntime === workoutVoice
                )
                    workoutVoice.heartRate
                else null
            },
        ) { sensor ->
            repository.data.heartRateSensor = sensor
            WorkoutVoiceService.current?.refresh()
            repository.save()
            renderKeepingScroll()
        }
    }
    private val bodyScaleScreens by lazy {
        BodyScaleScreens(this, ui, repository, ::withBluetooth, ::renderKeepingScroll)
    }
    private val craneScaleScreens by lazy {
        CraneScaleScreens(
            context = this,
            ui = ui,
            data = { repository.data },
            save = repository::save,
            withBluetooth = ::withBluetooth,
            onRefresh = ::renderKeepingScroll,
        )
    }
    private val liveWorkoutMeasurement
        get() = workoutVoice.session.liveMeasurement

    // Readings, completion, timer updates and graph rendering share one monotonic clock.
    internal var liveMeasurementNow: () -> Long = SystemClock::elapsedRealtime
    private val liveGraphs = mutableListOf<LiveMeasurementGraphView>()
    private val liveStatusViews = mutableListOf<TextView>()
    private val liveTimeViews = mutableMapOf<Long, EditText>()
    private var workoutForeground = false
    private var workoutScaleStatus: String? = "Waiting for scale…"
    private val workoutScaleReader by lazy {
        WorkoutScaleReader(
            scanner = bluetoothCraneScaleScanner(this),
            withBluetooth = ::withBluetooth,
            onReading = { onWorkoutScaleReading(liveMeasurementNow(), it) },
            onInterrupted = {
                liveWorkoutMeasurement.interrupt()?.let {
                    refreshLiveSetTime(it.pull.set)
                    repository.save()
                    updateWorkoutNotification(force = true)
                }
            },
            onStatus = { message ->
                workoutScaleStatus = message
                liveStatusViews.forEach { view ->
                    view.text = message.orEmpty()
                    view.visibility = if (message == null) View.GONE else View.VISIBLE
                }
            },
        )
    }
    private var planPreviewDialog: AlertDialog? = null
    private var pendingBluetoothAction: (() -> Unit)? = null
    private val bluetoothPermissions =
        registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { result ->
            val action = pendingBluetoothAction
            pendingBluetoothAction = null
            if (result.isNotEmpty() && result.values.all { it }) action?.let(::withBluetooth)
            else
                Toast.makeText(this, "Allow Nearby devices to use Bluetooth", Toast.LENGTH_SHORT)
                    .show()
        }
    private val enableBluetooth =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) {
            val action = pendingBluetoothAction
            pendingBluetoothAction = null
            if (it.resultCode == RESULT_OK) action?.invoke()
            else Toast.makeText(this, "Bluetooth is off", Toast.LENGTH_SHORT).show()
        }
    private val notificationPermission =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            if (granted) updateWorkoutNotification(force = true)
        }
    private val healthPermission =
        registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
            healthPermissionPending = false
            if (
                repository.data.bodyMetricsEnabled == true &&
                    !healthWeightReader.canReadWeight &&
                    !healthHeartRateReader.canReadHeartRate
            ) {
                repository.data.bodyMetricsEnabled = false
                repository.save()
            }
            repository.data.activeWorkout
                ?.takeIf { it.bodyWeightKg == null }
                ?.let(::queryWorkoutWeight)
            if (currentScreen == Screen.SETTINGS) renderKeepingScroll()
            ensureWorkoutNotification()
        }
    private val historyHealthPermission =
        registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
            if (healthWeightReader.canReadWeight || healthHeartRateReader.canReadHeartRate)
                updateHistoryHealthData()
            else
                Toast.makeText(
                        this,
                        "Allow weight or heart rate access in Health Connect",
                        Toast.LENGTH_SHORT,
                    )
                    .show()
        }
    private val notificationActionReceiver =
        object : BroadcastReceiver() {
            override fun onReceive(context: Context?, intent: Intent?) {
                if (restoringBackup) return
                when (intent?.action) {
                    ACTION_SUBTRACT_REST -> subtractRest()
                    ACTION_ADD_REST -> addRest()
                    ACTION_SKIP_REST -> skipRest()
                    ACTION_COMPLETE_SET -> completeNotificationSet(intent)
                }
            }
        }

    private val tick =
        object : Runnable {
            override fun run() {
                if (isDestroyed) return
                if (
                    !restoringBackup &&
                        (activityResumed || WorkoutVoiceService.currentRuntime !== workoutVoice)
                ) {
                    updateWorkoutTimer()
                    if (
                        repository.data.activeWorkout != null &&
                            WorkoutVoiceService.currentRuntime !== workoutVoice
                    ) {
                        updateWorkoutNotification()
                    }
                    updateHoldTimer()
                    updateTimerVoice()
                }
                if (!isDestroyed) handler.postDelayed(this, 250)
            }
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        foodEditorOpen = savedInstanceState?.getBoolean("foodEditorOpen") ?: false
        voicePermissionAsked = savedInstanceState?.getBoolean("voicePermissionAsked") ?: false
        hevySettings
        workoutVoice =
            WorkoutVoiceService.currentRuntime?.takeUnless {
                intent.getBooleanExtra(EXTRA_BACKUP_RESTORED, false)
            } ?: WorkoutVoiceRuntime(LofitRepository(applicationContext))
        repository = workoutVoice.repository
        // Register camera and export results before the activity starts.
        progressPhotos
        voiceRevision = workoutVoice.revision
        val cueAudioAttributes =
            AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                .build()
        cueAudioManager = getSystemService(AudioManager::class.java)
        cueAudioFocusRequest =
            AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
                .setAudioAttributes(cueAudioAttributes)
                .build()
        cueSounds =
            SoundPool.Builder().setMaxStreams(2).setAudioAttributes(cueAudioAttributes).build()
        completionCueId = cueSounds.load(this, R.raw.completion_chime, 1)
        checkmarkCueId = cueSounds.load(this, R.raw.checkmark_chime, 1)
        recordCueId = cueSounds.load(this, R.raw.record_fanfare, 1)
        if (
            repository.data.activeWorkout != null &&
                (savedInstanceState == null ||
                    savedInstanceState.getBoolean("showActiveWorkout") ||
                    intent.action == ACTION_OPEN_WORKOUT)
        ) {
            currentScreen = Screen.WORKOUT
        }
        healthPermissionPending = savedInstanceState?.getBoolean("healthPermissionPending") ?: false
        onboardingHeight =
            savedInstanceState?.getString("onboardingHeight")
                ?: repository.data.heightCm?.let { formatWeight(it) }.orEmpty()
        onboardingBirthDate =
            if (savedInstanceState?.containsKey("onboardingBirthDate") == true)
                savedInstanceState.getString("onboardingBirthDate")?.let(LocalDate::parse)
            else repository.data.birthDate
        onboardingGender =
            savedInstanceState?.getString("onboardingGender")?.let(BiologicalGender::valueOf)
                ?: repository.data.biologicalGender
        onboardingHealthEnabled =
            savedInstanceState?.getBoolean("onboardingHealthEnabled")
                ?: (repository.data.bodyMetricsEnabled == true)
        onboardingSoundEnabled =
            savedInstanceState?.getBoolean(
                "onboardingSoundEnabled",
                repository.data.soundCuesEnabled,
            ) ?: repository.data.soundCuesEnabled
        onboardingSuggestedWorkoutsEnabled =
            savedInstanceState?.getBoolean("onboardingSuggestedWorkoutsEnabled")
                ?: repository.data.suggestedWorkoutsEnabled
        onboardingProgressionEnabled =
            savedInstanceState?.getBoolean("onboardingProgressionEnabled")
                ?: repository.data.progression.enabled
        savedInstanceState?.getBundle("exerciseDetail")?.let {
            if (!savedInstanceState.getBoolean("showActiveWorkout")) {
                currentScreen = Screen.EXERCISES
                exerciseScreens.restoreSearch(it)
            }
            val id = it.getLong("exerciseId")
            if (exercise(id) != null && currentScreen != Screen.HOME) {
                route =
                    Route.ExerciseDetail(
                        id,
                        it.getInt("returnScrollY"),
                        ExerciseDetailScreen(this, ui, it),
                    )
            }
        }
        exerciseDraft = savedInstanceState?.getBundle("exerciseDraft")
        savedInstanceState?.getBundle("exerciseHistory")?.let {
            currentScreen = Screen.EXERCISES
            exerciseScreens.restoreSearch(it)
            route =
                Route.ExerciseHistory(
                    it.getLong("exerciseId"),
                    it.getInt("returnScrollY"),
                    LocalDate.ofEpochDay(it.getLong("from"))..LocalDate.ofEpochDay(
                            it.getLong("to")
                        ),
                )
        }
        exerciseDraft?.let {
            currentScreen = Screen.EXERCISES
            route = Route.ExerciseEditor(it.getLong("exerciseId").takeUnless { id -> id == 0L })
        }
        if (savedInstanceState?.getBoolean("showLiveMeasurement") == true) {
            currentScreen = Screen.LIVE_MEASUREMENT
            route = Route.Root
        }
        if (savedInstanceState?.getBoolean("showBodyMeasurements") == true) {
            currentScreen = Screen.BODY_MEASUREMENTS
            bodyMeasurements.restoreDraft(savedInstanceState.getBundle("bodyMeasurementDraft"))
            route =
                savedInstanceState
                    .getString("measurementBodyPart")
                    ?.let(BodyPart::valueOf)
                    ?.takeIf { it.selectable }
                    ?.let { Route.BodyMeasurementDetail(it) }
                    ?: savedInstanceState.getString("healthTracker")?.let {
                        Route.HealthDetail(HealthTracker.valueOf(it))
                    }
                    ?: Route.Root
        }
        savedInstanceState?.getString("foodScreen")?.let { screen ->
            currentScreen = Screen.FOOD
            route = Route.Root
            savedInstanceState.getBundle("foodState")?.let { foodScreens.restoreState(it, screen) }
        }
        if (savedInstanceState?.containsKey("insightsRange") == true) {
            currentScreen = Screen.INSIGHTS
            route = Route.Root
            insights.restoreState(savedInstanceState)
        }
        savedInstanceState?.getBundle("workoutSuggestion")?.let(::restoreWorkoutSuggestion)
        savedInstanceState?.getBundle("routineImport")?.let { state ->
            val file = requireNotNull(state.getByteArray("file"))
            val retained = ViewModelProvider(this)[RoutineImportState::class.java]
            val draft =
                retained.draft
                    ?: SharedWorkoutPlan.decodeTransfer(file).prepareRoutine(repository.data)
            retained.draft = null
            if (state.getBoolean("fromRoutines")) currentScreen = Screen.ROUTINES
            val target = repository.data.routines.firstOrNull { it.id == state.getLong("target") }
            if (target != null) {
                draft.select(target)
                draft.merging = state.getBoolean("merging")
                state.getLongArray("selection")?.let { draft.restoreSelection(it.toSet()) }
            } else if (draft.target == null) draft.merging = state.getBoolean("merging")
            route = Route.ImportRoutine(draft, file, route, state.getInt("returnScrollY"))
        }
        WindowCompat.setDecorFitsSystemWindows(window, false)
        onBackPressedDispatcher.addCallback(
            this,
            object : OnBackPressedCallback(true) {
                override fun handleOnBackPressed() {
                    if (route != Route.Root || currentScreen != Screen.HOME) {
                        navigateBack()
                    } else {
                        isEnabled = false
                        try {
                            onBackPressedDispatcher.onBackPressed()
                        } finally {
                            isEnabled = true
                        }
                    }
                }
            },
        )
        createWorkoutNotificationChannel()
        ContextCompat.registerReceiver(
            this,
            notificationActionReceiver,
            IntentFilter().apply {
                addAction(ACTION_SUBTRACT_REST)
                addAction(ACTION_ADD_REST)
                addAction(ACTION_SKIP_REST)
            },
            ContextCompat.RECEIVER_NOT_EXPORTED,
        )
        ContextCompat.registerReceiver(
            this,
            notificationActionReceiver,
            IntentFilter(ACTION_COMPLETE_SET).apply { addDataScheme("lofit") },
            ContextCompat.RECEIVER_NOT_EXPORTED,
        )
        buildShell()
        val restoredWorkoutScroll =
            savedInstanceState
                ?.getBundle("workoutScroll")
                ?.takeIf {
                    currentScreen == Screen.WORKOUT &&
                        it.getLong("id").takeUnless { it == 0L } ==
                            repository.data.activeWorkout?.id
                }
                ?.getInt("y")
        render(restoreScrollY = restoredWorkoutScroll)
        if (repository.data.mcpEnabled) updateMcpServer()
        exerciseDraft?.getString("pendingPicture")?.let { importExercisePicture(Uri.parse(it)) }
        if (repository.data.onboardingComplete && !healthPermissionPending) {
            repository.data.activeWorkout?.let { workout ->
                if (workout.bodyWeightKg == null) queryWorkoutWeight(workout)
                ensureWorkoutNotification()
            }
        }
        handler.post(tick)
        if (route !is Route.ImportRoutine) handlePlanFileIntent(intent)
    }

    override fun onStart() {
        super.onStart()
        craneScaleScreens.onStart()
        workoutForeground = true
        updateWorkoutScaleScan()
        if (repository.data.onboardingComplete && !healthPermissionPending && !restoringBackup) {
            updateHistoryHealthData(automatic = true)
        }
    }

    override fun onPostResume() {
        super.onPostResume()
        activityResumed = true
        ViewModelProvider(this)[RoutineImportState::class.java].draft = null
        workoutVoice.foreground = true
        workoutVoice.failed = false
        workoutVoice.serviceFailed = false
        workoutVoice.onCommand = ::onWorkoutVoiceCommand
        workoutVoice.onChanged = {
            voiceRevision = workoutVoice.revision
            render(restoreScrollY = (content.getChildAt(0) as? ScrollView)?.scrollY)
        }
        if (voiceRevision != workoutVoice.revision) {
            voiceRevision = workoutVoice.revision
            render(restoreScrollY = (content.getChildAt(0) as? ScrollView)?.scrollY)
        }
        updateTimerVoice()
        voiceTraining.resume()
        showPendingImportedPlan()
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean =
        (::workoutVoice.isInitialized && workoutVoice.mediaButtons.dispatch(event)) ||
            super.dispatchKeyEvent(event)

    override fun onPause() {
        settings.cancelMediaCapture()
        voiceTraining.cancel()
        repository.flushPendingSave()
        activityResumed = false
        workoutVoice.foreground = false
        workoutVoice.foregroundTarget = null
        workoutVoice.onCommand = null
        workoutVoice.onChanged = null
        WorkoutVoiceService.current?.refresh()
        val workout = repository.data.activeWorkout
        // LEGACY: Without permission for background launches, we can only start controls
        // here while the open workout is still visible to Android.
        if (
            repository.data.lockScreenControlsEnabled &&
                !isFinishing &&
                !restoringBackup &&
                currentScreen == Screen.WORKOUT &&
                route == Route.Root &&
                workout != null &&
                workout.completedAt == null &&
                WorkoutVoiceService.currentRuntime === workoutVoice &&
                !getSystemService(PowerManager::class.java).isInteractive &&
                !Settings.canDrawOverlays(this)
        ) {
            startActivity(WorkoutLockActivity.intent(this, workout.id))
        }
        super.onPause()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        updateTimerVoice()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (
            intent.action == ACTION_OPEN_WORKOUT &&
                (currentScreen != Screen.WORKOUT || route != Route.Root)
        ) {
            openActiveWorkout()
        }
        handlePlanFileIntent(intent)
    }

    override fun onSaveInstanceState(outState: Bundle) {
        (route as? Route.ExerciseHistory)?.let { history ->
            outState.putBundle(
                "exerciseHistory",
                Bundle().apply {
                    exerciseScreens.saveSearch(this)
                    putLong("exerciseId", history.exerciseId)
                    putInt("returnScrollY", history.returnScrollY)
                    putLong("from", history.dates.start.toEpochDay())
                    putLong("to", history.dates.endInclusive.toEpochDay())
                },
            )
        }
        (route as? Route.ExerciseDetail)?.let { detail ->
            outState.putBundle(
                "exerciseDetail",
                detail.screen.save().apply {
                    if (currentScreen == Screen.EXERCISES) exerciseScreens.saveSearch(this)
                    putLong("exerciseId", detail.exerciseId)
                    putInt("returnScrollY", detail.returnScrollY)
                },
            )
        }
        if (currentScreen == Screen.INSIGHTS) {
            insights.saveState(outState)
        }
        if (currentScreen == Screen.FOOD) {
            outState.putString("foodScreen", currentScreen.name)
            outState.putBundle("foodState", foodScreens.saveState())
        }
        outState.putBoolean("foodEditorOpen", foodEditorOpen)
        outState.putBoolean("voicePermissionAsked", voicePermissionAsked)
        outState.putBoolean("showActiveWorkout", currentScreen == Screen.WORKOUT)
        if (currentScreen == Screen.WORKOUT && route == Route.Root) {
            val workout = repository.data.activeWorkout
            val scroll = content.getChildAt(0) as? ScrollView
            if (workout != null && scroll != null) {
                outState.putBundle(
                    "workoutScroll",
                    Bundle().apply {
                        putLong("id", workout.id)
                        putInt("y", scroll.scrollY)
                    },
                )
            }
        }
        outState.putBoolean("showLiveMeasurement", currentScreen == Screen.LIVE_MEASUREMENT)
        outState.putBoolean("showBodyMeasurements", currentScreen == Screen.BODY_MEASUREMENTS)
        if (currentScreen == Screen.BODY_MEASUREMENTS) {
            outState.putBundle("bodyMeasurementDraft", bodyMeasurements.saveDraft())
        }
        (route as? Route.HealthDetail)?.let { outState.putString("healthTracker", it.tracker.name) }
        (route as? Route.BodyMeasurementDetail)?.let {
            outState.putString("measurementBodyPart", it.bodyPart.name)
        }
        routineImport?.let { page ->
            val draft = page.draft
            // Keep unsaved field edits and both variants across configuration changes.
            ViewModelProvider(this)[RoutineImportState::class.java].draft = draft
            outState.putBundle(
                "routineImport",
                Bundle().apply {
                    putByteArray("file", page.file)
                    putBoolean("fromRoutines", currentScreen == Screen.ROUTINES)
                    putBoolean("merging", draft.merging)
                    draft.target?.let { putLong("target", it.id) }
                    putLongArray("selection", draft.selection())
                    putInt("returnScrollY", page.returnScrollY)
                },
            )
        }
        (route as? Route.WorkoutSuggestion)?.let { draft ->
            outState.putBundle(
                "workoutSuggestion",
                Bundle().apply {
                    putString("wifiName", draft.suggestion.wifiName)
                    draft.suggestion.location?.let {
                        putDouble("latitude", it.latitude)
                        putDouble("longitude", it.longitude)
                    }
                    putLong("suggestedAt", draft.suggestion.suggestedAt)
                    putInt("homeScrollY", draft.homeScrollY)
                    putStringArrayList("selectedMuscles", ArrayList(draft.selectedMuscles))
                    putBoolean("preview", draft.preview)
                    putString("mapSide", draft.mapSide.name)
                },
            )
        }
        outState.putBoolean("healthPermissionPending", healthPermissionPending)
        outState.putString("onboardingHeight", onboardingHeight)
        outState.putString("onboardingBirthDate", onboardingBirthDate?.toString())
        outState.putString("onboardingGender", onboardingGender.name)
        outState.putBoolean("onboardingHealthEnabled", onboardingHealthEnabled)
        outState.putBoolean("onboardingSoundEnabled", onboardingSoundEnabled)
        outState.putBoolean(
            "onboardingSuggestedWorkoutsEnabled",
            onboardingSuggestedWorkoutsEnabled,
        )
        outState.putBoolean("onboardingProgressionEnabled", onboardingProgressionEnabled)
        outState.putBundle("exerciseDraft", exerciseDraft)
        super.onSaveInstanceState(outState)
    }

    override fun onStop() {
        heartRateSettings.close()
        craneScaleScreens.onStop()
        workoutForeground = false
        updateWorkoutScaleScan()
        planPreviewDialog?.dismiss()
        super.onStop()
    }

    override fun onDestroy() {
        backupActions.close()
        mcpSecurity.watchNetworks(false)
        locationSignal?.cancel()
        workoutVoice.onCommand = null
        workoutVoice.onChanged = null
        craneScaleScreens.clear()
        mcpServer.stop()
        planFileGeneration++
        planFileWorker.shutdownNow()
        hevyWorker.shutdown()
        pictureGeneration++
        pictureWorker.shutdown()
        if (foodStore.isInitialized()) foodStore.value.close()
        if (isFinishing) {
            exerciseDraft?.getString("imageFile")?.let(::deleteUnsavedPicture)
            exerciseDraft?.getString("pendingPicture")?.let {
                releasePicturePermission(Uri.parse(it))
            }
        }
        planPreviewDialog?.dismiss()
        handler.removeCallbacks(tick)
        handler.removeCallbacks(refreshWorkoutNotification)
        handler.removeCallbacks(releaseCueAudioFocus)
        cueAudioManager.abandonAudioFocusRequest(cueAudioFocusRequest)
        cueSounds.release()
        unregisterReceiver(notificationActionReceiver)
        super.onDestroy()
    }

    private fun buildShell() {
        drawerLayout =
            DrawerLayout(this).apply {
                setBackgroundColor(ui.color(R.color.charcoal))
                setScrimColor(Color.argb(170, 0, 0, 0))
            }
        root =
            LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setBackgroundColor(ui.color(R.color.charcoal))
            }
        ViewCompat.setOnApplyWindowInsetsListener(root) { view, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            val keyboard = insets.getInsets(WindowInsetsCompat.Type.ime()).bottom
            view.setPadding(0, bars.top, 0, max(bars.bottom, keyboard))
            insets
        }
        content = FrameLayout(this)
        root.addView(content, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        historyPager =
            LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(ui.dp(14), ui.dp(8), ui.dp(14), ui.dp(8))
                background = ui.roundedBackground(R.color.charcoal_light, R.dimen.lofit_corner_card)
                contentDescription = "History pages"
                visibility = View.GONE
            }
        root.addView(
            historyPager,
            LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                )
                .apply {
                    marginStart = ui.dp(14)
                    marginEnd = ui.dp(14)
                    bottomMargin = ui.dp(8)
                },
        )
        restBar =
            RestBar(this, ui, ::subtractRest, ::addRest, ::skipRest).apply {
                setOnClickListener { openActiveWorkout() }
                visibility = View.GONE
            }
        root.addView(restBar)
        drawerLayout.addView(
            root,
            DrawerLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT,
            ),
        )
        drawerLayout.addView(
            drawerMenu(),
            DrawerLayout.LayoutParams(ui.dp(300), ViewGroup.LayoutParams.MATCH_PARENT).apply {
                gravity = GravityCompat.START
            },
        )
        setContentView(drawerLayout)
        root.viewTreeObserver.addOnScrollChangedListener { updateTimerVoice() }
        root.viewTreeObserver.addOnGlobalLayoutListener { updateTimerVoice() }
        drawerLayout.addDrawerListener(
            object : DrawerLayout.SimpleDrawerListener() {
                override fun onDrawerSlide(drawerView: View, slideOffset: Float) =
                    updateTimerVoice()

                override fun onDrawerClosed(drawerView: View) = updateTimerVoice()
            }
        )
    }

    private fun drawerMenu(): View =
        ScrollView(this).apply {
            setBackgroundColor(ui.color(R.color.charcoal_light))
            ViewCompat.setOnApplyWindowInsetsListener(this) { view, insets ->
                val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
                view.setPadding(0, bars.top, 0, bars.bottom)
                insets
            }
            val menu =
                LinearLayout(context).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding(ui.dp(18), ui.dp(18), ui.dp(18), ui.dp(18))
                }
            addView(menu)
            menu.addView(
                ui.titleText(getString(R.string.lofit_brand)).apply {
                    textSize = 30f
                    setPadding(ui.dp(12), 0, 0, ui.dp(20))
                }
            )
            val states = arrayOf(intArrayOf(android.R.attr.state_selected), intArrayOf())
            fun item(screen: Screen, label: String) {
                val item =
                    ui.actionButton(label, secondary = true) {
                            drawerLayout.closeDrawer(GravityCompat.START, false)
                            openScreen(screen)
                        }
                        .apply {
                            gravity = Gravity.START or Gravity.CENTER_VERTICAL
                            textAlignment = View.TEXT_ALIGNMENT_GRAVITY
                            setPadding(ui.dp(12), 0, ui.dp(12), 0)
                            backgroundTintList =
                                ColorStateList(
                                    states,
                                    intArrayOf(
                                        ColorUtils.blendARGB(
                                            ui.color(R.color.charcoal_light),
                                            ui.color(R.color.coral),
                                            0.18f,
                                        ),
                                        Color.TRANSPARENT,
                                    ),
                                )
                            setTextColor(
                                ColorStateList(
                                    states,
                                    intArrayOf(ui.color(R.color.coral), ui.color(R.color.cream)),
                                )
                            )
                            layoutParams =
                                LinearLayout.LayoutParams(
                                        ViewGroup.LayoutParams.MATCH_PARENT,
                                        ui.dp(52),
                                    )
                                    .apply { bottomMargin = ui.dp(6) }
                        }
                drawerMenuItems[screen] = item
                menu.addView(item)
            }
            item(Screen.HOME, getString(R.string.nav_workout))
            item(Screen.ROUTINES, getString(R.string.nav_routines))
            item(Screen.EXERCISES, getString(R.string.nav_exercises))
            item(Screen.RECORDS, getString(R.string.nav_records))
            item(Screen.HISTORY, getString(R.string.nav_history))
            item(Screen.INSIGHTS, getString(R.string.nav_insights))
            item(Screen.BODY_MEASUREMENTS, getString(R.string.nav_body_measurements))
            item(Screen.FOOD, getString(R.string.nav_meal_tracking))
            item(Screen.LIVE_MEASUREMENT, getString(R.string.nav_live_measurement))
            item(Screen.SETTINGS, getString(R.string.nav_settings))
        }

    private fun renderKeepingScroll() {
        render(restoreScrollY = (content.getChildAt(0) as? ScrollView)?.scrollY)
    }

    private fun prepareContentChange() {
        exerciseEditUndo?.dismiss()
        exerciseEditUndo = null
        content.setPadding(0, 0, 0, 0)
        WindowCompat.getInsetsController(window, root).hide(WindowInsetsCompat.Type.ime())
        currentFocus?.clearFocus()
    }

    private fun swapWorkoutPicker(picker: Route.ExercisePicker?) {
        prepareContentChange()
        if (picker != null) {
            // Keep the laid-out set editors attached. Child zero is always the current screen.
            workoutBehindPicker =
                (content.getChildAt(0) as ScrollView).apply { visibility = View.GONE }
            content.addView(exercisePickerScreen(picker), 0)
        } else {
            content.removeViewAt(0)
            checkNotNull(workoutBehindPicker).visibility = View.VISIBLE
            workoutBehindPicker = null
        }
        updateWorkoutTimer()
        updateWorkoutScaleScan()
    }

    private fun discardHiddenWorkout() {
        val workout = workoutBehindPicker ?: return
        content.removeView(workout)
        clearWorkoutViews()
    }

    private fun clearWorkoutViews() {
        workoutBehindPicker = null
        appendWorkoutCards = null
        refreshWorkoutSetStates = null
        timerText = null
        holdTimerText = null
        holdTimerButton = null
        holdDoneCheckBox = null
        progressionViews.clear()
        supersetCards.clear()
        voiceTimerCards.clear()
        voiceTimerButtons.clear()
        voiceDoneButtons.clear()
        workoutSetRows.clear()
        liveGraphs.clear()
        liveStatusViews.clear()
        liveTimeViews.clear()
    }

    private fun render(
        restoreScrollY: Int? = null,
        scrollToBottom: Boolean = false,
        focusExerciseId: Long? = null,
        routineSearch: RoutineSearch = RoutineSearch(),
    ) {
        repository.flushPendingSave()
        // Service and scale completion update the model before rebuilding the set checkboxes.
        val newlyCompletedSetId =
            repository.data.activeWorkout
                ?.exercises
                ?.flatMap { item ->
                    item.plannedSets.filter {
                        voiceDoneButtons[it.id]?.isChecked == false &&
                            loggedSetFor(item, it) != null
                    }
                }
                ?.lastOrNull()
                ?.id
        workoutVoice.foregroundTarget = null
        WorkoutVoiceService.current?.refresh()
        clearWorkoutViews()
        craneScaleScreens.clear()
        liveWorkoutMeasurement.reconcile()
        val selectedScreen = if (currentScreen == Screen.WORKOUT) Screen.HOME else currentScreen
        drawerMenuItems.forEach { (screen, item) ->
            item.isSelected = screen == selectedScreen
            item.setTypeface(null, if (item.isSelected) Typeface.BOLD else Typeface.NORMAL)
        }
        drawerMenuItems[Screen.LIVE_MEASUREMENT]?.visibility =
            if (repository.data.craneScale != null) View.VISIBLE else View.GONE
        exerciseScreens.clearPicturePreview()
        if (
            route !is Route.ExerciseEditor &&
                (route as? Route.ImportRoutine)?.returnRoute !is Route.ExerciseEditor
        ) {
            pictureGeneration++
            exerciseDraft?.getString("imageFile")?.let(::deleteUnsavedPicture)
            exerciseDraft?.getString("pendingPicture")?.let {
                releasePicturePermission(Uri.parse(it))
            }
            exerciseDraft = null
        }
        if (
            repository.data.activeWorkout != null ||
                (currentScreen == Screen.LIVE_MEASUREMENT && route == Route.Root)
        ) {
            window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        } else {
            window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
        if (repository.data.activeWorkout == null) {
            restEndsAt = 0L
            clearActiveHold()
        }
        prepareContentChange()
        content.removeAllViews()
        historyPager.visibility = View.GONE
        drawerLayout.setDrawerLockMode(
            if (repository.data.onboardingComplete) {
                DrawerLayout.LOCK_MODE_UNLOCKED
            } else {
                DrawerLayout.LOCK_MODE_LOCKED_CLOSED
            }
        )
        if (!repository.data.onboardingComplete) {
            restBar.visibility = View.GONE
            content.addView(onboardingScreen())
            return
        }
        val view =
            when (val activeRoute = route) {
                Route.Root -> rootScreen(routineSearch)
                is Route.ExercisePicker -> exercisePickerScreen(activeRoute)
                is Route.ImportRoutine ->
                    routines.routineEditorScreen(activeRoute.draft.editor, null, activeRoute.draft)
                is Route.RoutineEditor ->
                    routines.routineEditorScreen(routineDraft, activeRoute.originalId)
                is Route.ExerciseEditor ->
                    exerciseScreens.exerciseEditorScreen(
                        activeRoute.exerciseId,
                        exerciseDraft
                            ?: exerciseScreens.createDraft(activeRoute.exerciseId).also {
                                exerciseDraft = it
                            },
                    )
                is Route.WorkoutHistory -> {
                    val workout =
                        if (activeRoute.editing)
                            historyEditDraft?.takeIf { it.id == activeRoute.workoutId }
                        else repository.data.history.firstOrNull { it.id == activeRoute.workoutId }
                    workout?.let { pastWorkoutScreen(it, activeRoute.editing) } ?: historyScreen()
                }
                is Route.ExerciseDetail ->
                    exercise(activeRoute.exerciseId)?.let {
                        activeRoute.screen.page(it, repository.data)
                    } ?: rootScreen(routineSearch)
                is Route.ExerciseHistory ->
                    exercise(activeRoute.exerciseId)?.let { movement ->
                        ui.exerciseHistoryScreen(repository.data, movement, activeRoute.dates) {
                            dates ->
                            route = activeRoute.copy(dates = dates)
                            render()
                        }
                    } ?: exerciseScreens.exercisesScreen()
                is Route.ExerciseTrend ->
                    records.exerciseTrendScreen(activeRoute.exerciseId, activeRoute.span) { span ->
                        route = activeRoute.copy(span = span)
                        render()
                    }
                is Route.BodyMeasurementDetail -> bodyMeasurements.detail(activeRoute.bodyPart)
                is Route.HealthDetail -> healthMeasurements.detail(activeRoute.tracker)
                is Route.WorkoutSuggestion -> workoutSuggestionScreen(activeRoute)
                is Route.Confirm -> confirmationScreen(activeRoute)
            }
        content.addView(view)
        updateWorkoutTimer()
        craneScaleScreens.startLive()
        updateWorkoutScaleScan()
        if (focusExerciseId != null && view is ScrollView) {
            view.doOnPreDraw {
                val card = view.findViewWithTag<View>(focusExerciseId) ?: return@doOnPreDraw
                val bounds = Rect()
                card.getDrawingRect(bounds)
                view.offsetDescendantRectToMyCoords(card, bounds)
                view.scrollTo(0, (bounds.top - ui.dp(12)).coerceAtLeast(0))
                card.alpha = 0.65f
                card.animate().alpha(1f).setDuration(450).start()
            }
        } else if (scrollToBottom) {
            (view as? ScrollView)?.doOnPreDraw { view.scrollTo(0, view.getChildAt(0).height) }
        } else
            restoreScrollY?.let { scrollY ->
                (view as? ScrollView)?.doOnPreDraw { view.scrollTo(0, scrollY) }
            }
        newlyCompletedSetId?.let(::revealNextWorkoutSet)
        updateWorkoutNotification()
    }

    private fun rootScreen(routineSearch: RoutineSearch): View =
        when (currentScreen) {
            Screen.HOME -> workoutHome()
            Screen.WORKOUT ->
                repository.data.activeWorkout?.let(::activeWorkoutScreen) ?: workoutHome()
            Screen.ROUTINES -> routines.routinesScreen(routineSearch)
            Screen.EXERCISES -> exerciseScreens.exercisesScreen()
            Screen.RECORDS -> records.recordsScreen()
            Screen.BODY_MEASUREMENTS -> bodyMeasurements.overview()
            Screen.FOOD -> foodScreens.page()
            Screen.HISTORY -> historyScreen()
            Screen.INSIGHTS -> insightsPage()
            Screen.LIVE_MEASUREMENT -> craneScaleScreens.liveScreen()
            Screen.SETTINGS -> settings.settingsScreen()
        }

    private fun onboardingScreen(): View =
        ui.page("Welcome to Lofit") { body ->
            body.addView(settings.genderChoice(onboardingGender) { onboardingGender = it })
            body.addView(settings.birthDateChoice(onboardingBirthDate) { onboardingBirthDate = it })
            val height = settings.heightChoice(onboardingHeight) { onboardingHeight = it }
            body.addView(height)
            body.addView(
                settings.healthIntegrationChoice(onboardingHealthEnabled) {
                    onboardingHealthEnabled = it
                }
            )
            body.addView(
                settings.soundChoice(onboardingSoundEnabled) { onboardingSoundEnabled = it }
            )
            body.addView(
                settings.suggestedWorkoutsChoice(onboardingSuggestedWorkoutsEnabled) {
                    onboardingSuggestedWorkoutsEnabled = it
                }
            )
            body.addView(
                settings.progressionChoice(onboardingProgressionEnabled) {
                    onboardingProgressionEnabled = it
                }
            )
            body.addView(
                ui.actionButton("Get started") {
                    val cm = parseHeightCm(onboardingHeight)
                    if (onboardingHeight.isNotBlank() && cm == null) {
                        height.requestRectangleOnScreen(
                            android.graphics.Rect(0, 0, height.width, height.height)
                        )
                        Toast.makeText(this, "Enter 30–300 cm or clear height", Toast.LENGTH_SHORT)
                            .show()
                        return@actionButton
                    }
                    repository.data.heightCm = cm
                    repository.data.biologicalGender = onboardingGender
                    repository.data.birthDate = onboardingBirthDate
                    repository.data.soundCuesEnabled = onboardingSoundEnabled
                    repository.data.suggestedWorkoutsEnabled = onboardingSuggestedWorkoutsEnabled
                    repository.data.progression =
                        repository.data.progression.copy(enabled = onboardingProgressionEnabled)
                    repository.data.onboardingComplete = true
                    repository.save()
                    render()
                    setBodyMetricsEnabled(onboardingHealthEnabled)
                    showPendingImportedPlan()
                }
            )
        }

    private fun changeMcpPort(port: Int, unavailable: () -> Unit) {
        if (restoringBackup) return
        fun savePort() {
            mcpSecurity.startFailed = false
            repository.data.mcpPort = port
            repository.save()
            if (currentScreen == Screen.SETTINGS) renderKeepingScroll()
        }
        if (
            !repository.data.mcpEnabled ||
                repository.data.mcpNetworks.values.all { it == McpTransport.OFF }
        )
            return savePort()
        mcpServer.start(port) { started ->
            if (started) savePort()
            else {
                unavailable()
                // Applying a port can supersede an initial bind still in progress.
                if (!mcpServer.running) updateMcpServer(fromSettings = true)
            }
        }
    }

    private fun pauseForBackupRestore() {
        workoutVoice.heartRate.flush()
        repository.flushPendingSave()
        restoringBackup = true
        bodyMetricsReadGeneration++
        planFileGeneration++
        locationSignal?.cancel()
        locationWorkoutId = null
        craneScaleScreens.clear()
        mcpServer.stop()
        WorkoutVoiceService.stop()
        if (foodStore.isInitialized()) foodStore.value.close()
    }

    private fun resumeAfterFailedRestore() {
        if (!restoringBackup) return
        restoringBackup = false
        updateMcpServer()
        ensureWorkoutNotification()
    }

    private fun restartAfterBackupRestore() {
        startActivity(
            Intent(this, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
                .putExtra(EXTRA_BACKUP_RESTORED, true)
        )
    }

    private fun restartMcpServer() {
        mcpServer.stop()
        updateMcpServer(fromSettings = true)
    }

    private fun updateMcpServer(fromSettings: Boolean = false) {
        if (restoringBackup) return
        mcpSecurity.startFailed = false
        val modes = repository.data.mcpNetworks
        val enabled = repository.data.mcpEnabled && modes.values.any { it != McpTransport.OFF }
        mcpSecurity.watchNetworks(
            enabled &&
                modes.any { (network, mode) ->
                    network != McpNetwork.LOCAL && mode != McpTransport.OFF
                }
        )
        if (!enabled) {
            mcpServer.stop()
            return
        }
        if (mcpServer.running) return
        mcpServer.start(repository.data.mcpPort) { started ->
            if (started) return@start
            // Keep the port and certificate controls available after a manual start fails.
            if (fromSettings) {
                mcpSecurity.startFailed = true
                if (currentScreen == Screen.SETTINGS) renderKeepingScroll()
                return@start
            }
            mcpSecurity.watchNetworks(false)
            repository.data.mcpEnabled = false
            repository.save()
            if (currentScreen == Screen.SETTINGS) renderKeepingScroll()
            Toast.makeText(this, "MCP server could not start", Toast.LENGTH_LONG).show()
        }
    }

    private fun createMcpServer(port: Int, isCurrent: () -> Boolean): McpHttpServer {
        val protocol =
            McpProtocol(
                repository,
                exercisePictures,
                beforeWrite = { tool, args ->
                    when (tool) {
                        McpTool.ADD_WORKOUT_EXERCISE,
                        McpTool.REPLACE_WORKOUT_EXERCISE,
                        McpTool.DELETE_WORKOUT_EXERCISE,
                        McpTool.EDIT_WORKOUT_EXERCISE -> {
                            require(
                                (route as? Route.Confirm)?.action != ConfirmAction.FINISH_WORKOUT
                            ) {
                                "Finish or cancel the workout confirmation first"
                            }
                            require(
                                activeHoldPlannedSetId == null &&
                                    liveWorkoutMeasurement.active == null
                            ) {
                                "Stop the running set before editing exercises"
                            }
                        }
                        McpTool.DELETE_ACTIVE_WORKOUT -> workoutVoice.heartRate.flush()
                        McpTool.EDIT_ITEM,
                        McpTool.DELETE_ITEM,
                        McpTool.EDIT_RECIPE,
                        McpTool.DELETE_RECIPE -> {
                            // The food editor holds a snapshot of items, including unsaved recipe
                            // references.
                            require(!foodEditorOpen) {
                                "Close the food editor before changing existing items or recipes"
                            }
                        }
                        McpTool.EDIT_ROUTINE,
                        McpTool.DELETE_ROUTINE -> {
                            val id = args.id("routineId")
                            require(
                                routineDraft?.id != id &&
                                    routineImport?.draft?.target?.id != id &&
                                    previousScreens.none { it.routineDraft?.id == id }
                            ) {
                                "Routine is open in the editor"
                            }
                        }
                        McpTool.DELETE_HISTORY -> {
                            require(historyEditDraft?.id != args.id("workoutId")) {
                                "Workout is open in the editor"
                            }
                        }
                        McpTool.DELETE_EXERCISE -> {
                            val id = args.id("exerciseId")
                            require(
                                (route as? Route.ExerciseEditor)?.exerciseId != id &&
                                    editingRoutine?.exercises.orEmpty().none {
                                        it.exerciseId == id
                                    } &&
                                    routineDraft?.exercises.orEmpty().none {
                                        it.exerciseId == id
                                    } &&
                                    previousScreens.none { previous ->
                                        previous.routineDraft?.exercises.orEmpty().any {
                                            it.exerciseId == id
                                        }
                                    } &&
                                    historyEditDraft?.exercises.orEmpty().none {
                                        it.exerciseId == id
                                    }
                            ) {
                                "Exercise is open in the editor"
                            }
                        }
                        else -> Unit
                    }
                },
                onDataChanged = ::refreshAfterMcpWrite,
            )
        return McpHttpServer(
            port,
            networks = repository.data.mcpNetworks,
            interfaces = mcpSecurity.interfaces,
            authorize = { header ->
                if (header == null && !repository.data.mcpAuth) repository.data.mcpPermissions
                else mcpSecurity.keys.permissionsFor(header)
            },
        ) { request ->
            val task = FutureTask {
                check(isCurrent() && repository.data.mcpEnabled && !isDestroyed)
                protocol.handle(request.body, request.permissions)
            }
            handler.post(task)
            try {
                task.get(10, TimeUnit.SECONDS)
            } finally {
                task.cancel(false)
            }
        }
    }

    private fun refreshAfterMcpWrite(tool: McpTool) {
        discardHiddenWorkout()
        when (tool) {
            McpTool.DELETE_ACTIVE_WORKOUT -> {
                stopWorkoutControls()
                previousScreens.removeAll { it.screen == Screen.WORKOUT }
                if (currentScreen == Screen.WORKOUT) showHome() else renderKeepingScroll()
                return
            }
            McpTool.ADD_WORKOUT_EXERCISE,
            McpTool.REPLACE_WORKOUT_EXERCISE,
            McpTool.DELETE_WORKOUT_EXERCISE,
            McpTool.EDIT_WORKOUT_EXERCISE -> {
                workoutVoice.session.selectedRounds.clear()
                if (currentScreen == Screen.WORKOUT || currentScreen == Screen.HOME)
                    renderKeepingScroll()
                else updateWorkoutNotification(force = true)
                return
            }
            McpTool.DELETE_HISTORY -> {
                val detail = route as? Route.WorkoutHistory
                if (detail != null && repository.data.history.none { it.id == detail.workoutId })
                    route = Route.Root
            }
            McpTool.ADD_ITEM,
            McpTool.EDIT_ITEM,
            McpTool.DELETE_ITEM,
            McpTool.ADD_RECIPE,
            McpTool.EDIT_RECIPE,
            McpTool.DELETE_RECIPE -> {
                if (currentScreen == Screen.FOOD && route == Route.Root) renderKeepingScroll()
                return
            }
            else -> Unit
        }
        if (
            route == Route.Root &&
                currentScreen in
                    listOf(
                        Screen.HOME,
                        Screen.INSIGHTS,
                        Screen.ROUTINES,
                        Screen.EXERCISES,
                        Screen.RECORDS,
                        Screen.HISTORY,
                        Screen.WORKOUT,
                    )
        )
            renderKeepingScroll()
    }

    private fun insightsPage(): View =
        ui.page(getString(R.string.nav_insights)) { body ->
            insights.addOverview(body, trainingStats)
        }

    private fun workoutHome(): View {
        val calendar = trainingStats.workoutCalendar()
        val rows = repository.data.homeTiles.chunked(2).map(::homeTileRow)
        val header =
            ui.page(
                getString(R.string.lofit_brand),
                headerEnd = homeMenuButton(),
                scrollable = false,
            ) { body ->
                body.updatePadding(bottom = 0)
                body.addView(
                    calendar.apply {
                        (layoutParams as LinearLayout.LayoutParams).topMargin = ui.dp(10)
                    }
                )
                val workoutButton =
                    if (repository.data.activeWorkout == null) {
                        startWorkoutButton()
                    } else {
                        homeButton(
                            getString(R.string.resume_active_workout),
                            emphasized = true,
                            icon = R.drawable.ic_workout_notification,
                            action = ::openActiveWorkout,
                        )
                    }
                body.addView(
                    workoutButton,
                    LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT,
                            ViewGroup.LayoutParams.WRAP_CONTENT,
                        )
                        .apply {
                            bottomMargin = ui.dp(10)
                        },
                )
            }
        val page = ScrollView(this).apply { addView(header) }
        if (rows.isEmpty()) return page
        return object : LinearLayout(this) {
            init {
                orientation = VERTICAL
                addView(page, LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT)
                rows.forEachIndexed { index, row ->
                    addView(
                        row,
                        LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f).apply {
                            marginStart = ui.dp(14)
                            marginEnd = ui.dp(14)
                            topMargin = ui.dp(if (index == 0) 4 else 8)
                        },
                    )
                }
            }

            override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
                // Let the calendar take its natural height before distributing space to tiles.
                calendar.layoutParams.height = LayoutParams.WRAP_CONTENT
                page.layoutParams.height = LayoutParams.WRAP_CONTENT
                super.onMeasure(widthMeasureSpec, heightMeasureSpec)
                val reserved = rows.sumOf {
                    ui.dp(48) + (it.layoutParams as LayoutParams).topMargin
                }
                val pageHeight = (measuredHeight - reserved).coerceAtLeast(0)
                if (header.measuredHeight > pageHeight) {
                    // In very short windows only the content above the tiles can scroll.
                    val overflow = header.measuredHeight - pageHeight
                    calendar.layoutParams.height =
                        calendar.measuredHeight - minOf(overflow, trainingStats.maxCalendarShrink)
                    page.layoutParams.height = pageHeight
                    super.onMeasure(widthMeasureSpec, heightMeasureSpec)
                }
            }
        }
    }

    private fun homeTileRow(tiles: List<HomeTile>): LinearLayout =
        object : LinearLayout(this) {
            private val buttons = tiles.map(::homeShortcut)

            init {
                orientation = HORIZONTAL
                isBaselineAligned = false
                buttons.forEachIndexed { column, button ->
                    addView(
                        button,
                        LayoutParams(0, LayoutParams.MATCH_PARENT, 1f).apply {
                            if (column > 0) marginStart = ui.dp(8)
                        },
                    )
                }
            }

            override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
                val rowHeight = minOf(MeasureSpec.getSize(heightMeasureSpec), ui.dp(92))
                val compact = rowHeight < ui.dp(72)
                buttons.forEach {
                    it.iconSize = ui.dp(if (compact) 16 else 24)
                    it.iconPadding = ui.dp(if (compact) 2 else 8)
                }
                super.onMeasure(
                    widthMeasureSpec,
                    MeasureSpec.makeMeasureSpec(rowHeight, MeasureSpec.EXACTLY),
                )
            }
        }

    private fun homeMenuButton(): MaterialButton =
        ui.smallButton("") { drawerLayout.openDrawer(GravityCompat.START) }
            .apply {
                contentDescription = getString(R.string.home_open_navigation)
                minWidth = ui.dp(48)
                minHeight = ui.dp(48)
                cornerRadius = ui.dp(12)
                setIconResource(R.drawable.ic_navigation_menu)
                iconTint = ColorStateList.valueOf(ui.color(R.color.white))
                iconSize = ui.dp(21)
                iconPadding = 0
                iconGravity = MaterialButton.ICON_GRAVITY_TEXT_START
            }

    private fun homeButton(
        label: String,
        emphasized: Boolean = false,
        icon: Int? = null,
        action: () -> Unit,
    ): MaterialButton =
        ui.actionButton(label, secondary = !emphasized, action = action).apply {
            val foreground = ui.color(if (emphasized) R.color.charcoal else R.color.cream)
            setTextColor(foreground)
            setTypeface(typeface, Typeface.BOLD)
            minHeight = ui.dp(if (emphasized) 56 else 52)
            cornerRadius = ui.dp(14)
            if (icon != null) {
                setIconResource(icon)
                iconTint = ColorStateList.valueOf(foreground)
                iconSize = ui.dp(20)
                iconPadding = ui.dp(8)
                iconGravity = MaterialButton.ICON_GRAVITY_TEXT_START
            }
        }

    private fun homeShortcut(tile: HomeTile): MaterialButton {
        val screen =
            when (tile) {
                HomeTile.ROUTINES -> Screen.ROUTINES
                HomeTile.MEAL_TRACKING -> Screen.FOOD
                HomeTile.RECORDS -> Screen.RECORDS
                HomeTile.INSIGHTS -> Screen.INSIGHTS
                HomeTile.HISTORY -> Screen.HISTORY
                HomeTile.BODY_MEASUREMENTS -> Screen.BODY_MEASUREMENTS
            }
        return homeButton(getString(tile.label)) { openScreen(screen) }
            .apply {
                val color = ui.color(tile.accent)
                val surface = ui.color(R.color.charcoal_light)
                backgroundTintList =
                    ColorStateList.valueOf(ColorUtils.blendARGB(surface, color, 0.13f))
                strokeColor = ColorStateList.valueOf(ColorUtils.blendARGB(surface, color, 0.28f))
                strokeWidth = ui.dp(1)
                gravity = Gravity.CENTER
                textAlignment = View.TEXT_ALIGNMENT_CENTER
                includeFontPadding = false
                setPadding(ui.dp(6), 0, ui.dp(6), 0)
                minHeight = ui.dp(48)
                maxLines = 2
                TextViewCompat.setAutoSizeTextTypeUniformWithConfiguration(
                    this,
                    11,
                    14,
                    1,
                    TypedValue.COMPLEX_UNIT_SP,
                )
                iconGravity = MaterialButton.ICON_GRAVITY_TEXT_TOP
                iconTint = ColorStateList.valueOf(color)
                setIconResource(tile.icon)
            }
    }

    private fun activeWorkoutScreen(workout: WorkoutSession): View {
        val workoutTotals =
            ui.metaText("").apply {
                contentDescription = "Workout totals"
                gravity = Gravity.END or Gravity.CENTER_VERTICAL
                maxLines = 1
                setAutoSizeTextTypeUniformWithConfiguration(11, 14, 1, TypedValue.COMPLEX_UNIT_SP)
            }
        val finishButton =
            ui.actionButton("Finish workout") {
                if (workout.setCount() > 0) {
                    route =
                        Route.Confirm(
                            ConfirmAction.FINISH_WORKOUT,
                            returnScrollY = (content.getChildAt(0) as? ScrollView)?.scrollY,
                        )
                    render()
                }
            }
        fun updateWorkoutTotals(records: List<WorkoutRecord>) {
            val completedSets = workout.setCount()
            val totalSets = workout.exercises.sumOf { it.plannedSets.size }
            workoutTotals.text =
                "$completedSets/$totalSets sets · ${formatWeight(workout.totalVolume(repository.data.exercises))} kg volume · ${formatRecordCount(records.size)}"
            finishButton.isEnabled = completedSets > 0
        }
        val workoutTimer =
            TextView(this).apply {
                textSize = 18f
                setTextColor(ui.color(R.color.cream))
                setTypeface(typeface, Typeface.BOLD)
                gravity = Gravity.START or Gravity.CENTER_VERTICAL
                includeFontPadding = false
                contentDescription = "Workout timer"
            }
        timerText = workoutTimer
        val view =
            ui.page(
                workout.name,
                headerEnd = workoutMenuButton(workout),
                titleEditor =
                    TitleEditor("Workout title") { name ->
                        workout.name = name
                        repository.saveDeferred()
                        updateWorkoutNotification(force = true)
                    },
            ) { body ->
                body.addView(
                    LinearLayout(this).apply {
                        orientation = LinearLayout.HORIZONTAL
                        gravity = Gravity.CENTER_VERTICAL
                        addView(
                            workoutTimer,
                            LinearLayout.LayoutParams(
                                ViewGroup.LayoutParams.WRAP_CONTENT,
                                ViewGroup.LayoutParams.WRAP_CONTENT,
                            ),
                        )
                        addView(
                            workoutTotals,
                            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                                .apply { marginStart = ui.dp(16) },
                        )
                    },
                    LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT,
                            ViewGroup.LayoutParams.WRAP_CONTENT,
                        )
                        .apply {
                            topMargin = ui.dp(4)
                            bottomMargin = ui.dp(8)
                        },
                )
                body.addView(
                    ui.restInput(workout.defaultRestSeconds) { seconds ->
                        workout.defaultRestSeconds = seconds
                        repository.saveDeferred()
                    }
                )

                val exerciseCards = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
                val emptyWorkout by lazy {
                    ui.emptyText("This workout is empty. Add any exercise when you’re ready.")
                }
                val cardViews = mutableMapOf<Long, View>()
                val reorder =
                    ReorderController(exerciseCards, ui) { from, to ->
                        workout.exercises.moveBlock(from, to)
                        repository.save()
                        updateWorkoutNotification(force = true)
                    }
                val doneStateUpdaters = mutableMapOf<Long, (Set<Long>) -> Unit>()
                fun updateDoneStates() {
                    val records = repository.data.workoutRecords(workout)
                    val recordSetIds = records.mapTo(mutableSetOf()) { it.setId }
                    doneStateUpdaters.values.forEach { it(recordSetIds) }
                    updateWorkoutTotals(records)
                    val newRecords = recordNotifications.update(workout.id, records)
                    if (newRecords.isNotEmpty()) {
                        showRecordPopup(newRecords)
                    }
                }
                refreshWorkoutSetStates = ::updateDoneStates
                fun removeWorkoutExercise(item: WorkoutExercise) {
                    if (activeHoldWorkoutExerciseId == item.id) clearActiveHold()
                    workout.exercises.remove(item)
                    cardViews.remove(item.id)?.let(reorder::remove)
                    progressionViews.remove(item.id)
                    voiceTimerCards.remove(item.id)
                    item.plannedSets.forEach {
                        voiceTimerButtons.remove(it.id)
                        voiceDoneButtons.remove(it.id)
                        workoutSetRows.remove(it.id)
                        doneStateUpdaters.remove(it.id)
                    }
                    if (workout.exercises.isEmpty()) exerciseCards.addView(emptyWorkout)
                    repository.save()
                    updateDoneStates()
                    updateWorkoutNotification(force = true)
                }
                fun addBlock(block: List<WorkoutExercise>) {
                    lateinit var handle: View
                    fun editor(
                        item: WorkoutExercise,
                        group: SupersetCard<WorkoutExercise>?,
                    ): ViewGroup =
                        workoutExerciseCard(
                            workout = workout,
                            item = item,
                            exercise = requireNotNull(exercise(item.exerciseId)),
                            onRemove = { removeWorkoutExercise(item) },
                            onReorderHandleReady = { handle = it },
                            onDoneStateUpdaterReady = { setId, update ->
                                doneStateUpdaters[setId] = update
                            },
                            onSetsChanged = ::updateDoneStates,
                            group = group,
                        )
                    if (block.any { exercise(it.exerciseId) == null }) return
                    if (block.size == 2) {
                        val group =
                            SupersetCard(
                                this,
                                ui,
                                workout.exercises,
                                block,
                                exercise = { requireNotNull(exercise(it)) },
                                save = { repository.save() },
                                redraw = ::renderKeepingScroll,
                                selections = workoutVoice.session.selectedRounds,
                                isRunning = workoutVoice.session::isRunning,
                                onSelection = ::updateTimerVoice,
                                onDetails = ::openExerciseDetail,
                            )
                        val card = group.attach(exerciseCards, reorder) { editor(it, group) }
                        block.forEach {
                            voiceTimerCards[it.id] = card
                            supersetCards[it.id] = group
                        }
                    } else {
                        val item = block.first()
                        val card = editor(item, null)
                        cardViews[item.id] = card
                        card.tag = item.id
                        exerciseCards.addView(card)
                        reorder.bind(handle, card) {
                            ui.compactExercises(listOf(requireNotNull(exercise(item.exerciseId))))
                        }
                    }
                }
                if (workout.exercises.isEmpty()) exerciseCards.addView(emptyWorkout)
                workout.exercises.exerciseBlocks().forEach(::addBlock)
                appendWorkoutCards = { added ->
                    if (workout.exercises.size == added.size) exerciseCards.removeView(emptyWorkout)
                    added.forEach { addBlock(listOf(it)) }
                    // New plans have no logged sets, so existing record badges stay unchanged.
                    updateWorkoutTotals(repository.data.workoutRecords(workout))
                }
                updateDoneStates()
                body.addView(exerciseCards)
                body.addView(
                    ui.actionButton("Add exercise") { openExercisePicker(PickerTarget.WORKOUT) }
                )
                body.addView(ui.divider())
                body.addView(
                    finishButton,
                    LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT,
                            ViewGroup.LayoutParams.WRAP_CONTENT,
                        )
                        .apply { bottomMargin = ui.dp(8) },
                )
                body.addView(
                    ui.actionButton("Discard workout", secondary = true) {
                        confirmDiscardWorkout()
                    }
                )
            }
        return view
    }

    private fun confirmDiscardWorkout() {
        val workout = repository.data.activeWorkout ?: return
        fun discard() {
            discardActiveWorkout()
            repository.saveDiscardedWorkout(workout.id)
            route = Route.Root
            render()
        }
        if (workout.exercises.size > 1 || workout.setCount() > 0) {
            AlertDialog.Builder(this)
                .setTitle("Discard workout?")
                .setMessage("All exercises and sets in this workout will be removed.")
                .setNegativeButton("Cancel", null)
                .setPositiveButton("Discard workout") { _, _ -> discard() }
                .show()
        } else {
            discard()
        }
    }

    private fun discardActiveWorkout() {
        repository.data.activeWorkout = null
        stopWorkoutControls()
        currentScreen = Screen.HOME
        previousScreens.clear()
    }

    private fun stopWorkoutControls() {
        WorkoutVoiceService.stop()
        restEndsAt = 0L
        clearActiveHold()
    }

    private fun openExerciseDetail(id: Long) {
        val scrollY = (content.getChildAt(0) as? ScrollView)?.scrollY ?: 0
        route = Route.ExerciseDetail(id, scrollY, ExerciseDetailScreen(this, ui))
        render()
    }

    private fun createWorkoutSuperset(workout: WorkoutSession, anchor: WorkoutExercise) {
        SupersetPicker(
                this,
                ui,
                repository.data,
                workout.exercises,
                anchor,
                libraryPlan = { movement ->
                    repository.data.lastKnownExercise(
                        movement.id,
                        copyRest = workout.sourceRoutine != null,
                    ) ?: WorkoutExercise(exerciseId = movement.id)
                },
                onCreated = { id ->
                    repository.save()
                    render(focusExerciseId = id)
                    updateWorkoutNotification(force = true)
                },
            )
            .show()
    }

    private fun workoutExerciseCard(
        workout: WorkoutSession,
        item: WorkoutExercise,
        exercise: Exercise,
        onRemove: () -> Unit,
        onReorderHandleReady: (View) -> Unit,
        onDoneStateUpdaterReady: (Long, (Set<Long>) -> Unit) -> Unit,
        onSetsChanged: () -> Unit,
        editingHistory: Boolean = false,
        group: SupersetCard<WorkoutExercise>? = null,
    ): ViewGroup =
        ui.card(horizontalPadding = 0) {
            if (!editingHistory) voiceTimerCards[item.id] = this
            val saveChanges: () -> Unit = {
                exerciseEditUndo?.dismiss()
                if (!editingHistory) repository.save()
            }
            if (group == null)
                addView(
                    ui.exerciseHeading(
                        exercise,
                        large = true,
                        showMuscle = false,
                        tag = item.tag,
                        onDetails = if (editingHistory) null else ::openExerciseDetail,
                        actions =
                            ui.exerciseActions(
                                exercise = exercise,
                                tag = item.tag,
                                onTagChange = { tag ->
                                    repository.data.changeWorkoutTag(
                                        item,
                                        tag,
                                        editingHistory,
                                        activeHoldPlannedSetId,
                                        liveWorkoutMeasurement.active?.set?.id,
                                    )
                                    saveChanges()
                                    render(
                                        restoreScrollY =
                                            (content.getChildAt(0) as? ScrollView)?.scrollY
                                    )
                                },
                                onRemove = onRemove,
                                onSuperset =
                                    if (editingHistory) null
                                    else ({ createWorkoutSuperset(workout, item) }),
                                onProgression =
                                    if (!editingHistory && repository.data.progression.enabled)
                                        ({
                                            settings.editExerciseProgression(
                                                exercise,
                                                item.tag,
                                                repository.data.routineExerciseFor(item),
                                                ::renderKeepingScroll,
                                            )
                                        })
                                    else null,
                                onInfo =
                                    if (editingHistory) null
                                    else ({ openExerciseDetail(exercise.id) }),
                                onReorderHandleReady = onReorderHandleReady,
                                onSelectExercise = { placement ->
                                    openExercisePicker(
                                        if (editingHistory) PickerTarget.HISTORY
                                        else PickerTarget.WORKOUT,
                                        item.id,
                                        placement,
                                    )
                                },
                                pauseEverySecondSet = { item.pauseEverySecondSet },
                                onPauseEverySecondSetChange = {
                                    item.pauseEverySecondSet = it
                                    saveChanges()
                                },
                                useScale =
                                    if (
                                        !editingHistory &&
                                            repository.data.craneScale != null &&
                                            exercise.supportsLiveMeasurement
                                    )
                                        ({ !item.manualMeasurement })
                                    else null,
                                onUseScaleChange = { useScale ->
                                    if (activeHoldWorkoutExerciseId == item.id) stopActiveHold()
                                    if (liveWorkoutMeasurement.active?.item?.id == item.id) {
                                        liveWorkoutMeasurement.interrupt()?.let {
                                            refreshLiveSetTime(it.pull.set)
                                        }
                                    }
                                    item.manualMeasurement = !useScale
                                    repository.save()
                                    render(
                                        restoreScrollY =
                                            (content.getChildAt(0) as? ScrollView)?.scrollY
                                    )
                                },
                            ),
                    ),
                    ui.insetCardLayoutParams(),
                )
            if (group == null || item.effectiveNote.isNotEmpty())
                addView(
                    ui.exerciseNote(
                        item.note,
                        exercise,
                        previousNote = item.previousNote,
                        onChange = {
                            if (item.note != it) {
                                item.note = it
                                item.noteCarriedForward = false
                            }
                        },
                        onCommit = saveChanges,
                    ),
                    ui.insetCardLayoutParams().apply {
                        topMargin = ui.dp(8)
                        bottomMargin = ui.dp(8)
                    },
                )
            val updateRowValues = mutableMapOf<Long, () -> Unit>()
            val progression =
                if (!editingHistory && repository.data.progression.enabled) {
                    ProgressionView(this@MainActivity, ui, repository.data, item, exercise) {
                            changed ->
                            changed.forEach { updateRowValues[it.id]?.invoke() }
                            saveChanges()
                            updateWorkoutNotification(force = true)
                            updateTimerVoice()
                        }
                        .also {
                            progressionViews[item.id] = it
                            addView(
                                it,
                                ui.insetCardLayoutParams().apply { bottomMargin = ui.dp(8) },
                            )
                            it.refresh()
                        }
                } else null
            fun refreshSets() {
                progression?.refresh()
                onSetsChanged()
            }
            val liveMeasurement = !editingHistory && liveWorkoutMeasurement.isLive(item)
            if (liveMeasurement) {
                addView(
                    LiveMeasurementGraphView(
                            this@MainActivity,
                            now = { liveMeasurementNow() },
                            series = liveWorkoutMeasurement.seriesFor(item.id),
                            targetWeightKg = {
                                item.plannedSets
                                    .firstOrNull { loggedSetFor(item, it) == null }
                                    ?.weightKg
                            },
                        )
                        .also {
                            it.contentDescription = "${exercise.name} live weight graph"
                            liveGraphs.add(it)
                            StickyExerciseGraph(it, this)
                        },
                    ui.insetCardLayoutParams(),
                )
                addView(
                    ui.metaText(workoutScaleStatus.orEmpty()).apply {
                        contentDescription = "${exercise.name} scale status"
                        visibility = if (workoutScaleStatus == null) View.GONE else View.VISIBLE
                        liveStatusViews.add(this)
                    },
                    ui.insetCardLayoutParams(),
                )
                addView(
                    ui.actionButton("Retry scale", secondary = true) { workoutScaleReader.retry() },
                    ui.insetCardLayoutParams().apply {
                        topMargin = ui.dp(8)
                        bottomMargin = ui.dp(8)
                    },
                )
            }
            if (group == null || exercise.type.tracksDuration)
                addView(
                    setViews.plannedSetHeader(
                        exercise,
                        showDone = true,
                        showActiveHold = exercise.type.tracksDuration,
                        showActiveHoldAction = !editingHistory && !liveMeasurement,
                    )
                )
            val setRows =
                LinearLayout(this@MainActivity).apply {
                    orientation = LinearLayout.VERTICAL
                }
            val rowViews = mutableMapOf<Long, View>()
            val updateRowIndices = mutableMapOf<Long, (Int) -> Unit>()
            fun removeWorkoutSets(fromIndex: Int, allBelow: Boolean) {
                val endIndex = if (allBelow) item.plannedSets.size else fromIndex + 1
                val indices = fromIndex until endIndex
                val removedSets = item.plannedSets.subList(fromIndex, endIndex).toList()
                val loggedIds =
                    indices
                        .mapNotNull { setIndex ->
                            item.plannedSets.getOrNull(setIndex)?.let { set ->
                                loggedSetFor(item, set)?.id
                            }
                        }
                        .toSet()
                if (
                    activeHoldWorkoutExerciseId == item.id &&
                        removedSets.any { it.id == activeHoldPlannedSetId }
                ) {
                    clearActiveHold()
                }
                item.sets.removeAll { it.id in loggedIds }
                item.plannedSets.subList(fromIndex, endIndex).clear()
                removedSets.forEach { removedSet ->
                    voiceTimerButtons.remove(removedSet.id)
                    voiceDoneButtons.remove(removedSet.id)
                    workoutSetRows.remove(removedSet.id)
                    rowViews.remove(removedSet.id)?.let(setRows::removeView)
                    updateRowIndices.remove(removedSet.id)
                    updateRowValues.remove(removedSet.id)
                }
                item.plannedSets.forEachIndexed { setIndex, set ->
                    updateRowIndices[set.id]?.invoke(setIndex)
                }
                saveChanges()
                refreshSets()
                if (!editingHistory) updateWorkoutNotification(force = true)
            }
            fun addWorkoutSetRow(plannedSet: PlannedSet, setIndex: Int) {
                val loggedSet = loggedSetFor(item, plannedSet)
                val done =
                    ui.largeCheckBox().apply {
                        isChecked = loggedSet != null
                        contentDescription = "Set ${setIndex + 1} done"
                        stateDescription = if (isChecked) "Done" else "Not done"
                    }
                if (!editingHistory) voiceDoneButtons[plannedSet.id] = done
                val doneDrawable = done.buttonDrawable
                val recordDrawable =
                    ui.sizedButtonDrawable(
                        InsetDrawable(
                            ContextCompat.getDrawable(this@MainActivity, R.drawable.ic_crown),
                            ui.dp(8),
                        ),
                        PlannedSetViews.CHECKBOX_WIDTH_DP,
                    )
                onDoneStateUpdaterReady(plannedSet.id) { recordSetIds ->
                    val isRecord = loggedSetFor(item, plannedSet)?.id in recordSetIds
                    done.buttonTintList = if (isRecord) null else ui.toggleTint()
                    done.buttonDrawable = if (isRecord) recordDrawable else doneDrawable
                    done.stateDescription =
                        when {
                            isRecord -> "Done, record"
                            done.isChecked -> "Done"
                            else -> "Not done"
                        }
                }
                lateinit var activeHoldAmount: EditText
                val holdButton =
                    if (exercise.type.tracksDuration && !editingHistory && !liveMeasurement)
                        ImageButton(this@MainActivity).apply {
                            setImageResource(
                                if (isActiveHold(item, plannedSet)) R.drawable.ic_timer_stop
                                else R.drawable.ic_timer_start
                            )
                            scaleType = ImageView.ScaleType.CENTER
                            background = null
                            setPadding(0, 0, 0, 0)
                            imageTintList = ColorStateList.valueOf(ui.color(R.color.cream))
                            contentDescription =
                                if (isActiveHold(item, plannedSet)) "Stop set ${setIndex + 1} hold"
                                else "Start set ${setIndex + 1} hold"
                            setOnClickListener {
                                if (isActiveHold(item, plannedSet)) {
                                    stopActiveHold()
                                } else {
                                    startInlineHold(
                                        item,
                                        plannedSet,
                                        activeHoldAmount,
                                        this,
                                        done,
                                    )
                                    progression?.refresh()
                                }
                            }
                        }
                    else null
                holdButton?.let { voiceTimerButtons[plannedSet.id] = it }
                val rowActions =
                    LinearLayout(this@MainActivity).apply {
                        orientation = LinearLayout.HORIZONTAL
                        gravity = Gravity.CENTER_VERTICAL
                        addView(
                            done,
                            LinearLayout.LayoutParams(
                                ui.dp(PlannedSetViews.CHECKBOX_WIDTH_DP),
                                ui.dp(56),
                            ),
                        )
                    }
                if (group != null)
                    done.contentDescription = "${exercise.name} set ${setIndex+1} done"
                val setRow =
                    setViews.plannedSetEditor(
                        exercise = exercise,
                        plannedSet = plannedSet,
                        setIndex = setIndex,
                        endAction = rowActions,
                        endActionHeight = 56,
                        completed = loggedSet != null,
                        onRemove =
                            if (group != null) null
                            else
                                ({
                                    item.plannedSets
                                        .indexOf(plannedSet)
                                        .takeIf { it >= 0 }
                                        ?.let { removeWorkoutSets(it, false) }
                                }),
                        onRemoveAndBelow =
                            if (group != null) null
                            else
                                ({
                                    item.plannedSets
                                        .indexOf(plannedSet)
                                        .takeIf { it >= 0 }
                                        ?.let { removeWorkoutSets(it, true) }
                                }),
                        onOverrideBelow = {
                            overrideSetsBelow(item.plannedSets, plannedSet).forEach { set ->
                                loggedSetFor(item, set)?.let {
                                    it.weightKg = set.weightKg.takeIf { exercise.weighted } ?: 0.0
                                    it.reps = if (exercise.type.tracksDuration) 0 else set.reps
                                }
                                updateRowValues[set.id]?.invoke()
                            }
                            saveChanges()
                            refreshSets()
                            if (!editingHistory) updateWorkoutNotification(force = true)
                        },
                        onValuesUpdaterReady = { updateRowValues[plannedSet.id] = it },
                        showActiveHold = exercise.type.tracksDuration,
                        activeHoldAction = holdButton,
                        activeHoldRunning =
                            isActiveHold(item, plannedSet) ||
                                (liveMeasurement &&
                                    liveWorkoutMeasurement.active?.set?.id == plannedSet.id),
                        onActiveAmountReady = { amount ->
                            activeHoldAmount = amount
                            if (liveMeasurement) liveTimeViews[plannedSet.id] = amount
                            if (isActiveHold(item, plannedSet)) {
                                holdTimerText = amount
                                holdTimerButton = holdButton
                                holdDoneCheckBox = done
                            }
                        },
                        onIndexUpdaterReady = { updateEditorIndex ->
                            updateRowIndices[plannedSet.id] = { newIndex ->
                                updateEditorIndex(newIndex)
                                done.contentDescription = "Set ${newIndex + 1} done"
                                holdButton?.contentDescription =
                                    if (isActiveHold(item, plannedSet)) {
                                        "Stop set ${newIndex + 1} hold"
                                    } else {
                                        "Start set ${newIndex + 1} hold"
                                    }
                            }
                        },
                        onChanged = {
                            loggedSetFor(item, plannedSet)?.let {
                                syncLoggedSet(it, plannedSet, exercise)
                            }
                            exerciseEditUndo?.dismiss()
                            if (!editingHistory) repository.saveDeferred()
                            refreshSets()
                            if (!editingHistory) updateWorkoutNotification(force = true)
                        },
                    )
                done.setOnCheckedChangeListener { _, checked ->
                    val currentIndex = item.plannedSets.indexOf(plannedSet)
                    if (currentIndex < 0) return@setOnCheckedChangeListener
                    if (checked) {
                        WindowCompat.getInsetsController(window, done)
                            .hide(WindowInsetsCompat.Type.ime())
                        currentFocus?.clearFocus()
                        completeWorkoutSet(item, plannedSet, exercise, workout, editingHistory)
                    } else {
                        loggedSetFor(item, plannedSet)?.let { removedSet ->
                            item.sets.remove(removedSet)
                        }
                    }
                    setViews.updateSetBackground(setRow, checked)
                    saveChanges()
                    refreshSets()
                    if (!editingHistory) {
                        group?.logged(currentIndex)
                        updateWorkoutNotification(force = true)
                        updateTimerVoice()
                        if (checked) revealNextWorkoutSet(plannedSet.id)
                    }
                }
                if (!editingHistory) workoutSetRows[plannedSet.id] = setRow
                rowViews[plannedSet.id] = setRow
                group?.register(setIndex, setRow)
                setRows.addView(setRow)
            }
            item.plannedSets.forEachIndexed { setIndex, plannedSet ->
                addWorkoutSetRow(plannedSet, setIndex)
            }
            addView(setRows)
            if (group != null) return@card
            addView(
                setViews.addSetButton {
                    val nextSets = nextPlannedSets(item.plannedSets, exercise)
                    val firstIndex = item.plannedSets.size
                    item.plannedSets.addAll(nextSets)
                    saveChanges()
                    nextSets.forEachIndexed { index, next ->
                        addWorkoutSetRow(next, firstIndex + index)
                    }
                    refreshSets()
                    if (!editingHistory) updateWorkoutNotification(force = true)
                }
            )
            if (editingHistory) {
                addHistoryExerciseRest(workout, item)
            } else {
                addView(
                    ui.restOverrideInput(item.restSecondsOverride) { seconds ->
                        item.restSecondsOverride = seconds
                        exerciseEditUndo?.dismiss()
                        repository.saveDeferred()
                    },
                    ui.insetCardLayoutParams(),
                )
            }
        }

    private fun LinearLayout.addHistoryExerciseRest(
        workout: WorkoutSession,
        item: WorkoutExercise,
    ) {
        val block = workout.blockFor(item)
        val restLabel =
            if (block.size == 2) {
                val position = if (item === block.first()) "A" else "B"
                val partner = block.first { it !== item }
                val seconds = requireNotNull(item.superset).restSeconds
                "Superset $position · ${exercise(partner.exerciseId)?.name} · ${formatMinutesSeconds(seconds)} rest"
            } else {
                item.restSecondsOverride?.let { seconds ->
                    "Set Rest: ${formatMinutesSeconds(seconds)}"
                }
            }
        if (restLabel != null) {
            addView(ui.metaText(restLabel), ui.insetCardLayoutParams())
        }
    }

    private fun openExercisePicker(
        target: PickerTarget,
        anchorId: Long? = null,
        placement: ExercisePlacement? = null,
    ) {
        val history = route as? Route.WorkoutHistory
        val exerciseId =
            when (target) {
                PickerTarget.ROUTINE ->
                    editingRoutine?.exercises?.firstOrNull { it.id == anchorId }?.exerciseId
                PickerTarget.WORKOUT ->
                    repository.data.activeWorkout
                        ?.exercises
                        ?.firstOrNull { it.id == anchorId }
                        ?.exerciseId
                PickerTarget.HISTORY ->
                    historyEditDraft?.exercises?.firstOrNull { it.id == anchorId }?.exerciseId
            }
        val picker =
            Route.ExercisePicker(
                target = target,
                returnScrollY = (content.getChildAt(0) as? ScrollView)?.scrollY,
                historyWorkoutId = history?.workoutId,
                historyReturnScrollY = history?.returnScrollY ?: 0,
                anchorId = anchorId,
                anchorName = exerciseId?.let(::exercise)?.name,
                anchorExerciseId = exerciseId,
                placement = placement,
                routineEditor = route.takeIf { target == PickerTarget.ROUTINE },
            )
        route = picker
        // Leaving the workout interrupts a live scale reading and changes the set editor.
        if (target != PickerTarget.WORKOUT || liveWorkoutMeasurement.active != null) {
            render()
            return
        }
        repository.flushPendingSave()
        workoutVoice.foregroundTarget = null
        WorkoutVoiceService.current?.refresh()
        swapWorkoutPicker(picker)
        updateWorkoutNotification()
    }

    private fun exercisePickerScreen(picker: Route.ExercisePicker): View {
        val target = picker.target
        val replacing = picker.placement == ExercisePlacement.REPLACE
        val anchorMovement = picker.anchorExerciseId?.let(::exercise)
        val anchorItem =
            when (target) {
                    PickerTarget.WORKOUT -> repository.data.activeWorkout
                    PickerTarget.HISTORY -> historyEditDraft
                    PickerTarget.ROUTINE -> null
                }
                ?.exercises
                ?.firstOrNull { it.id == picker.anchorId }
        val hasLoggedSets = replacing && anchorItem?.sets?.isNotEmpty() == true
        val hasPendingSets =
            anchorItem?.plannedSets?.any { loggedSetFor(anchorItem, it) == null } == true
        fun keepsLoggedSets(movement: Exercise) =
            hasLoggedSets && anchorMovement?.let(movement::canKeepLoggedSetsFrom) == true
        val lastUsedAt = repository.data.exerciseLastUsedAt()
        val exercises =
            repository.data
                .exercisesByRecency(lastUsedAt = lastUsedAt)
                .filter { !replacing || it.id != anchorMovement?.id }
                .filter { !hasLoggedSets || hasPendingSets || keepsLoggedSets(it) }
                .let { movements ->
                    if (replacing && anchorMovement != null) {
                        val primary = MuscleGroups.names(anchorMovement.primaryMuscle)
                        val (matching, others) =
                            movements.partition {
                                val groups = MuscleGroups.names(it.primaryMuscle)
                                groups == primary || groups.any(primary::contains)
                            }
                        matching + others
                    } else movements
                }
        val search =
            ui.textField("Search name or muscle").apply {
                inputType = InputType.TYPE_CLASS_TEXT
                contentDescription = "Search exercises"
            }
        fun addExercises(movements: List<Exercise>) {
            if (movements.isEmpty()) return
            if (replacing && movements.size != 1) return
            WindowCompat.getInsetsController(window, search).hide(WindowInsetsCompat.Type.ime())
            search.clearFocus()
            val undo: () -> Unit
            val focusId: Long?
            var appended: List<WorkoutExercise>? = null
            when (target) {
                PickerTarget.WORKOUT,
                PickerTarget.HISTORY -> {
                    val workout =
                        if (target == PickerTarget.HISTORY)
                            historyEditDraft?.takeIf { it.id == picker.historyWorkoutId }
                        else repository.data.activeWorkout
                    if (workout == null) return
                    val anchorIndex = workout.exercises.indexOfFirst { it.id == picker.anchorId }
                    if (picker.placement != null && anchorIndex < 0) return
                    val anchor = workout.exercises.getOrNull(anchorIndex)
                    val added =
                        if (replacing) {
                            if (anchor == null) return
                            repository.data
                                .replacementRows(
                                    anchor,
                                    exercise(anchor.exerciseId) ?: return,
                                    movements.single(),
                                )
                                .ifEmpty {
                                    return
                                }
                        } else movements.map { repository.data.newWorkoutExercise(workout, it) }
                    val insertionIndex =
                        when (picker.placement) {
                            ExercisePlacement.ABOVE -> anchorIndex
                            ExercisePlacement.BELOW -> anchorIndex + 1
                            ExercisePlacement.REPLACE -> {
                                if (activeHoldWorkoutExerciseId == anchor?.id) clearActiveHold()
                                workout.exercises.removeAt(anchorIndex)
                                anchorIndex
                            }
                            null -> workout.exercises.size
                        }
                    workout.exercises.addAll(insertionIndex, added)
                    if (target == PickerTarget.WORKOUT && picker.placement == null) appended = added
                    focusId = if (replacing) added.last().id else added.first().id
                    undo = {
                        workout.exercises.removeAll { item -> added.any { it.id == item.id } }
                        if (replacing && anchor != null) {
                            workout.exercises.add(
                                anchorIndex.coerceAtMost(workout.exercises.size),
                                anchor,
                            )
                        }
                    }
                }
                PickerTarget.ROUTINE -> {
                    val draft = editingRoutine ?: return
                    val anchorIndex = draft.exercises.indexOfFirst { it.id == picker.anchorId }
                    if (picker.placement != null && anchorIndex < 0) return
                    val anchor = draft.exercises.getOrNull(anchorIndex)
                    val added = movements.map { movement ->
                        val sets =
                            repository.data.routinePickerSets(movement, anchor.takeIf { replacing })
                        if (replacing && anchor != null)
                            anchor.copy(
                                exerciseId = movement.id,
                                progressionOverride = null,
                                note = "",
                                manualMeasurement = false,
                                pauseEverySecondSet =
                                    movement.asymmetric && anchor.pauseEverySecondSet,
                                plannedSets = sets,
                            )
                        else RoutineExercise(exerciseId = movement.id, plannedSets = sets)
                    }
                    val insertionIndex =
                        when (picker.placement) {
                            ExercisePlacement.ABOVE -> anchorIndex
                            ExercisePlacement.BELOW -> anchorIndex + 1
                            ExercisePlacement.REPLACE -> {
                                draft.exercises.removeAt(anchorIndex)
                                anchorIndex
                            }
                            null -> draft.exercises.size
                        }
                    draft.exercises.addAll(insertionIndex, added)
                    focusId = added.first().id
                    undo = {
                        draft.exercises.removeAll { item -> added.any { it.id == item.id } }
                        if (replacing && anchor != null) {
                            draft.exercises.add(
                                anchorIndex.coerceAtMost(draft.exercises.size),
                                anchor,
                            )
                        }
                    }
                }
            }
            route =
                when (target) {
                    PickerTarget.WORKOUT -> Route.Root
                    PickerTarget.HISTORY ->
                        Route.WorkoutHistory(
                            picker.historyWorkoutId ?: return,
                            picker.historyReturnScrollY,
                            editing = true,
                        )
                    PickerTarget.ROUTINE -> picker.routineEditor ?: return
                }
            if (target != PickerTarget.HISTORY) repository.save()
            val retained = workoutBehindPicker
            val append = appendWorkoutCards
            if (retained != null && appended != null && append != null) {
                append(appended)
                swapWorkoutPicker(null)
                retained.doOnPreDraw { it.scrollTo(0, retained.getChildAt(0).height) }
                updateWorkoutNotification()
                return
            }
            render(
                scrollToBottom = picker.placement == null,
                focusExerciseId = focusId.takeIf { picker.placement != null },
            )
            if (picker.placement != null) {
                exerciseEditUndo =
                    Snackbar.make(
                            content,
                            if (replacing) "Exercise replaced" else "Exercises added",
                            Snackbar.LENGTH_LONG,
                        )
                        .setAction("Undo") {
                            undo()
                            if (target != PickerTarget.HISTORY) repository.save()
                            render(picker.returnScrollY)
                        }
                        .addCallback(
                            object : Snackbar.Callback() {
                                override fun onShown(snackbar: Snackbar) {
                                    if (exerciseEditUndo === snackbar) {
                                        content.setPadding(
                                            0,
                                            0,
                                            0,
                                            snackbar.view.height + ui.dp(12),
                                        )
                                    }
                                }

                                override fun onDismissed(snackbar: Snackbar, event: Int) {
                                    if (exerciseEditUndo === snackbar) {
                                        content.setPadding(0, 0, 0, 0)
                                        exerciseEditUndo = null
                                    }
                                }
                            }
                        )
                        .also { it.show() }
            }
        }
        val addSelected =
            ui.actionButton("Add selected") {
                    addExercises(picker.selectedIds.mapNotNull(::exercise))
                }
                .apply { contentDescription = "Add selected exercises" }
        fun updateSelection() {
            addSelected.isEnabled = picker.selectedIds.isNotEmpty()
            addSelected.text =
                if (picker.selectedIds.isEmpty()) "Add selected"
                else "Add selected (${picker.selectedIds.size})"
        }
        updateSelection()
        val resultLabel =
            ui.metaText("").apply {
                contentDescription = "Exercise results"
                setPadding(0, 0, 0, ui.dp(8))
            }
        val title =
            when (picker.placement) {
                ExercisePlacement.REPLACE -> "Replace ${picker.anchorName}"
                ExercisePlacement.ABOVE -> "Add above ${picker.anchorName}"
                ExercisePlacement.BELOW -> "Add below ${picker.anchorName}"
                null -> null
            }
        val results =
            ExercisePickerAdapter(
                ui,
                picker.selectedIds.takeUnless { replacing },
                ::updateSelection,
                actionLabel = { movement ->
                    if (hasLoggedSets && !keepsLoggedSets(movement)) "Replace remaining"
                    else if (replacing) "Replace" else "Add"
                },
                onPick = { addExercises(listOf(it)) },
            )
        // Keep the first ranked match next to the search field, even for short lists.
        val resultLayout = LinearLayoutManager(this, RecyclerView.VERTICAL, true)
        val resultsScroll =
            RecyclerView(this).apply {
                layoutManager = resultLayout
                adapter = results
                itemAnimator = null
            }
        val empty = ui.emptyText("No matching exercises.")
        val searchTerms by lazy { exercises.associate { it.id to exerciseSearchTerms(it) } }
        fun updateResults(query: String) {
            val matches =
                if (query.isBlank()) exercises
                else exercises.searchExercises(query, searchTerms, lastUsedAt)
            empty.visibility = if (matches.isEmpty()) View.VISIBLE else View.GONE
            resultLabel.text = "Showing 40 of ${matches.size}. Search to narrow the list."
            resultLabel.visibility = if (matches.size > 40) View.VISIBLE else View.GONE
            results.submit(matches.take(40))
            resultLayout.scrollToPositionWithOffset(0, 0)
        }
        search.doAfterTextChanged { updateResults(it.toString()) }
        val footer = ui.card {
            addView(resultLabel)
            addView(search)
            if (!replacing)
                addView(
                    addSelected,
                    LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT,
                            ViewGroup.LayoutParams.WRAP_CONTENT,
                        )
                        .apply { topMargin = ui.dp(8) },
                )
        }
        updateResults("")
        return LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            val inset = ui.dp(14)
            setPadding(inset, ui.dp(10), inset, inset)
            if (title != null)
                addView(
                    ui.titleText(title).apply {
                        textSize = 26f
                        setPadding(0, ui.dp(5), 0, ui.dp(8))
                    }
                )
            addView(
                FrameLayout(this@MainActivity).apply {
                    addView(resultsScroll)
                    addView(
                        empty,
                        FrameLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT,
                            ViewGroup.LayoutParams.WRAP_CONTENT,
                            Gravity.BOTTOM,
                        ),
                    )
                },
                LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f),
            )
            addView(
                footer,
                LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                    )
                    .apply { topMargin = ui.dp(8) },
            )
        }
    }

    private fun deleteUnsavedPicture(name: String) {
        if (repository.data.exercises.none { it.imageFile == name }) exercisePictures.delete(name)
    }

    private fun releasePicturePermission(uri: Uri) {
        runCatching {
            contentResolver.releasePersistableUriPermission(
                uri,
                Intent.FLAG_GRANT_READ_URI_PERMISSION,
            )
        }
    }

    private fun importExercisePicture(uri: Uri) {
        val draft = exerciseDraft ?: return
        draft.putString("pendingPicture", uri.toString())
        val generation = ++pictureGeneration
        exerciseScreens.refreshPicturePreview()
        pictureWorker.execute {
            val result = runCatching { exercisePictures.importPicture(uri) }
            runOnUiThread {
                if (generation != pictureGeneration || exerciseDraft !== draft || isDestroyed) {
                    result.getOrNull()?.let(exercisePictures::delete)
                    return@runOnUiThread
                }
                draft.remove("pendingPicture")
                result
                    .onSuccess { name ->
                        draft.getString("imageFile")?.let(::deleteUnsavedPicture)
                        draft.putString("imageFile", name)
                    }
                    .onFailure {
                        Toast.makeText(this, "Could not open picture", Toast.LENGTH_SHORT).show()
                    }
                releasePicturePermission(uri)
                exerciseScreens.refreshPicturePreview()
            }
        }
    }

    private fun historyScreen(): View {
        val history = repository.data.history.sortedByDescending { it.completedAt }
        val pageCount =
            ((history.size + HISTORY_PAGE_SIZE - 1) / HISTORY_PAGE_SIZE).coerceAtLeast(1)
        historyPage = historyPage.coerceIn(0, pageCount - 1)
        val pageStart = historyPage * HISTORY_PAGE_SIZE
        val workouts =
            history.subList(pageStart, minOf(pageStart + HISTORY_PAGE_SIZE, history.size))
        updateHistoryPager(pageCount, history.isNotEmpty())
        val muscleMaps = LazyMuscleMaps(this, repository.data.biologicalGender)
        val exercisesById = repository.data.exercises.associateBy { it.id }
        return ui.page(
                "History",
                headerEnd =
                    if (history.isNotEmpty() && repository.data.bodyMetricsEnabled == true)
                        historyMenuButton()
                    else null,
            ) { body ->
                if (history.isEmpty())
                    body.addView(ui.emptyText("Complete a workout and it will appear here."))
                val dateFormat = DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT)
                workouts.forEachIndexed { index, workout ->
                    body.addView(
                        ui.card {
                            addView(
                                LinearLayout(this@MainActivity).apply {
                                    orientation = LinearLayout.HORIZONTAL
                                    gravity = Gravity.CENTER_VERTICAL
                                    addView(
                                        ui.titleText(workout.name),
                                        LinearLayout.LayoutParams(
                                            0,
                                            ViewGroup.LayoutParams.WRAP_CONTENT,
                                            1f,
                                        ),
                                    )
                                    addHistoryActions(
                                        workout,
                                        repository.data.workoutRecords(workout).size,
                                    )
                                }
                            )
                            addView(historyDateAndDuration(workout, dateFormat))
                            addView(historyTotals(workout))
                            addHistoryCharts(workout, exercisesById, muscleMaps)
                            if (historyPage == 0 && index == 0 && workout.wasCompletedToday()) {
                                addView(
                                    ui.actionButton("Continue workout") {
                                            continueHistoryWorkout(workout)
                                        }
                                        .apply {
                                            contentDescription = "Continue ${workout.name}"
                                        },
                                    LinearLayout.LayoutParams(
                                            ViewGroup.LayoutParams.MATCH_PARENT,
                                            ViewGroup.LayoutParams.WRAP_CONTENT,
                                        )
                                        .apply {
                                            topMargin = ui.dp(12)
                                        },
                                )
                            }
                            addView(
                                LinearLayout(this@MainActivity).apply {
                                    orientation = LinearLayout.HORIZONTAL
                                    gravity = Gravity.CENTER_VERTICAL
                                    addView(
                                        ui.actionButton("View") {
                                                openWorkoutHistory(workout)
                                            }
                                            .apply {
                                                contentDescription = "View ${workout.name}"
                                            },
                                        LinearLayout.LayoutParams(
                                                0,
                                                ViewGroup.LayoutParams.WRAP_CONTENT,
                                                1f,
                                            )
                                            .apply {
                                                marginEnd = ui.dp(8)
                                            },
                                    )
                                    addView(
                                        ui.actionButton("Edit", secondary = true) {
                                                openWorkoutHistory(workout, editing = true)
                                            }
                                            .apply {
                                                contentDescription = "Edit ${workout.name}"
                                            },
                                        LinearLayout.LayoutParams(
                                            0,
                                            ViewGroup.LayoutParams.WRAP_CONTENT,
                                            1f,
                                        ),
                                    )
                                },
                                LinearLayout.LayoutParams(
                                        ViewGroup.LayoutParams.MATCH_PARENT,
                                        ViewGroup.LayoutParams.WRAP_CONTENT,
                                    )
                                    .apply {
                                        topMargin = ui.dp(12)
                                    },
                            )
                        }
                    )
                }
            }
            .also { muscleMaps.attach(it as ScrollView) }
    }

    private fun LinearLayout.addHistoryActions(
        workout: WorkoutSession,
        recordCount: Int,
        showEdit: Boolean = false,
    ) {
        addView(ui.recordCount(recordCount))
        addView(
            historyWorkoutMenuButton(workout, showEdit = showEdit),
            LinearLayout.LayoutParams(ui.dp(48), ui.dp(48)).apply { marginStart = ui.dp(12) },
        )
    }

    private fun historyDateAndDuration(workout: WorkoutSession, dateFormat: DateFormat) =
        workoutMetaRow(
            ui.metaText(dateFormat.format(Date(workout.startedAt))),
            ui.metaText("Duration: ${formatDuration(workout.durationMillis())}"),
        )

    private fun workoutMetaRow(start: TextView, end: TextView) =
        LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            addView(
                start,
                LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                    marginEnd = ui.dp(8)
                },
            )
            addView(end)
        }

    private fun historyTotals(workout: WorkoutSession) =
        ui.metaText(
            "${workout.setCount()} sets · ${formatWeight(workout.totalVolume(repository.data.exercises))} kg volume"
        )

    private fun historyMenuButton(): MaterialButton =
        ui.smallButton("⋮") {}
            .apply {
                textSize = 20f
                minimumWidth = ui.dp(48)
                contentDescription = "History options"
                isEnabled = !historyHealthReadPending
                stateDescription = if (historyHealthReadPending) "Reading health data…" else null
                setOnClickListener {
                    PopupMenu(this@MainActivity, this, Gravity.END).apply {
                        menu.add("Update health data").setOnMenuItemClickListener {
                            updateHistoryHealthData()
                            true
                        }
                        show()
                    }
                }
            }

    private fun historyWorkoutMenuButton(
        workout: WorkoutSession,
        showEdit: Boolean = false,
    ): MaterialButton =
        ui.smallButton("⋮") {}
            .apply {
                textSize = 20f
                contentDescription = "Options for ${workout.name}"
                setOnClickListener {
                    PopupMenu(this@MainActivity, this, Gravity.END).apply {
                        if (showEdit) {
                            menu.add("Edit").setOnMenuItemClickListener {
                                openWorkoutHistory(workout, editing = true)
                                true
                            }
                        }
                        menu.add("Derive Routine").setOnMenuItemClickListener {
                            routineDraft = workout.toRoutine(repository.data::latestHistorySets)
                            route = Route.RoutineEditor(null)
                            render()
                            true
                        }
                        menu.add("Start new workout").setOnMenuItemClickListener {
                            startWorkout(workout.freshWorkout(repository.data::latestHistorySets))
                            true
                        }
                        if (repository.data.debugMode) {
                            menu.add("Heart rate data").setOnMenuItemClickListener {
                                showHeartRateData(
                                    workout,
                                    repository.data,
                                    healthHeartRateReader,
                                    if (workout.hasSensorHeartRate)
                                        repository.savedSensorSamples(workout).workoutReadings()
                                    else null,
                                )
                                true
                            }
                            val hasPlace =
                                workout.startWifiName != null || workout.startLocation != null
                            val place =
                                if (
                                    repository.data.suggestedWorkoutsEnabled ||
                                        workout.startLocation != null
                                )
                                    "Wi-Fi and location"
                                else "Wi-Fi"
                            val label = if (hasPlace) "Clear $place" else "Set current $place"
                            menu.add(label).setOnMenuItemClickListener {
                                if (hasPlace) clearWorkoutPlace(workout)
                                else recordWorkoutPlace(workout.id, debugHistory = true)
                                true
                            }
                        }
                        if (workout.setCount() > 0 && hevySettings.canExport(workout)) {
                            menu.add("Export to Hevy").setOnMenuItemClickListener {
                                exportWorkoutToHevy(workout, repository.data.exercises.toList())
                                true
                            }
                        }
                        show()
                    }
                }
            }

    private fun updateHistoryPager(pageCount: Int, hasWorkouts: Boolean) {
        historyPager.removeAllViews()
        historyPager.visibility = if (hasWorkouts) View.VISIBLE else View.GONE
        if (!hasWorkouts) return
        historyPager.addView(
            ui.actionButton("Newer", secondary = true) {
                    historyPage--
                    render()
                }
                .apply {
                    contentDescription = "Newer workouts"
                    isEnabled = historyPage > 0
                },
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginEnd = ui.dp(12)
            },
        )
        historyPager.addView(
            ui.metaText("${historyPage + 1} / $pageCount").apply {
                gravity = Gravity.CENTER
                contentDescription = "History page ${historyPage + 1} of $pageCount"
            }
        )
        historyPager.addView(
            ui.actionButton("Older", secondary = true) {
                    historyPage++
                    render()
                }
                .apply {
                    contentDescription = "Older workouts"
                    isEnabled = historyPage < pageCount - 1
                },
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginStart = ui.dp(12)
            },
        )
    }

    private fun openWorkoutHistory(workout: WorkoutSession, editing: Boolean = false) {
        val returnScrollY =
            (route as? Route.WorkoutHistory)?.takeIf { it.workoutId == workout.id }?.returnScrollY
                ?: (content.getChildAt(0) as? ScrollView)?.scrollY
                ?: 0
        historyEditDraft = if (editing) workout.editableCopy() else null
        route = Route.WorkoutHistory(workout.id, returnScrollY, editing)
        render()
    }

    private fun WorkoutSession.editableCopy(): WorkoutSession =
        copy(
            intervals = intervals.toMutableList(),
            exercises =
                exercises
                    .map { item ->
                        item.copy(
                            sets = item.sets.map { it.copy() }.toMutableList(),
                            plannedSets = item.plannedSets.map { it.copy() }.toMutableList(),
                        )
                    }
                    .toMutableList(),
        )

    private fun finishHistoryEdit(save: Boolean, activeRoute: Route.WorkoutHistory) {
        val draft = historyEditDraft?.takeIf { it.id == activeRoute.workoutId }
        if (save && draft != null) {
            val index = repository.data.history.indexOfFirst { it.id == draft.id }
            if (index >= 0) {
                val original = repository.data.history[index]
                repository.data.history[index] =
                    draft.copy(
                        intervals = original.intervals.toMutableList(),
                        bodyWeightKg = original.bodyWeightKg,
                        averageHeartRateBpm = original.averageHeartRateBpm,
                        heartRateMillisByBpm = original.heartRateMillisByBpm,
                        heartRateProgress = original.heartRateProgress,
                    )
                repository.saveHistory()
            }
        }
        historyEditDraft = null
        route = Route.Root
        render(activeRoute.returnScrollY)
    }

    private fun pastWorkoutScreen(workout: WorkoutSession, editing: Boolean): View {
        val records = repository.data.workoutRecords(workout)
        val dateFormat = DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT)
        return ui.page(
            workout.name,
            headerEnd =
                if (editing) null
                else
                    LinearLayout(this).apply {
                        orientation = LinearLayout.HORIZONTAL
                        gravity = Gravity.CENTER_VERTICAL
                        addHistoryActions(workout, records.size, showEdit = true)
                    },
        ) { body ->
            body.addView(historyDateAndDuration(workout, dateFormat))
            val rest = formatMinutesSeconds(workout.defaultRestSeconds)
            body.addView(workoutMetaRow(historyTotals(workout), ui.metaText("Set Rest: $rest")))
            workout.bodyWeightKg?.let { body.addView(bodyWeightText(it)) }
            if (editing) {
                body.addView(ui.workoutNote(workout.note) { workout.note = it })
            } else if (workout.note.isNotBlank()) {
                body.addView(ui.workoutNote(workout.note, readOnly = true))
            }
            body.addHistoryCharts(workout, repository.data.exercises.associateBy { it.id })
            val exerciseCards = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            val reorder =
                ReorderController(exerciseCards, ui) { from, to ->
                    workout.moveExercise(from, to)
                }
            val initialRecordSetIds = records.mapTo(mutableSetOf()) { it.setId }
            val doneStateUpdaters = mutableMapOf<Long, (Set<Long>) -> Unit>()
            fun updateDoneStates(recordSetIds: Set<Long>) {
                doneStateUpdaters.values.forEach { it(recordSetIds) }
            }
            workout.exercises.forEach { item ->
                exercise(item.exerciseId)?.let { movement ->
                    if (editing) {
                        lateinit var handle: View
                        val card =
                            workoutExerciseCard(
                                workout = workout,
                                item = item,
                                exercise = movement,
                                onRemove = {
                                    workout.exercises.remove(item)
                                    render((content.getChildAt(0) as? ScrollView)?.scrollY)
                                },
                                onReorderHandleReady = { handle = it },
                                onDoneStateUpdaterReady = { setId, update ->
                                    doneStateUpdaters[setId] = update
                                },
                                onSetsChanged = {
                                    updateDoneStates(repository.data.recordSetIds(workout))
                                },
                                editingHistory = true,
                            )
                        exerciseCards.addView(card)
                        card.tag = item.id
                        reorder.bind(handle, card) { ui.compactExercises(listOf(movement)) }
                    } else {
                        exerciseCards.addView(
                            ui.card(horizontalPadding = 0) {
                                addView(
                                    ui.exerciseHeading(
                                            movement,
                                            large = true,
                                            showMuscle = false,
                                            tag = item.tag,
                                        )
                                        .apply {
                                            if (!movement.cardio) {
                                                contentDescription = "View ${movement.name} trend"
                                                setOnClickListener {
                                                    openExerciseTrend(movement.id)
                                                }
                                            }
                                        },
                                    ui.insetCardLayoutParams(),
                                )
                                if (item.note.isNotBlank()) {
                                    addView(
                                        ui.exerciseNote(item.note, movement, readOnly = true),
                                        ui.insetCardLayoutParams().apply {
                                            topMargin = ui.dp(8)
                                            bottomMargin = ui.dp(8)
                                        },
                                    )
                                }
                                val showRecords = item.sets.any { it.id in initialRecordSetIds }
                                addView(
                                    setViews.plannedSetHeader(
                                        movement,
                                        showDone = showRecords,
                                        showActiveHold = movement.type.tracksDuration,
                                    )
                                )
                                fun addSet(
                                    plannedSet: PlannedSet,
                                    loggedSet: LoggedSet?,
                                    index: Int,
                                ) {
                                    val displaySet =
                                        plannedSet.copy(
                                            type = loggedSet?.type ?: plannedSet.type,
                                            weightKg = loggedSet?.weightKg ?: plannedSet.weightKg,
                                            reps = loggedSet?.reps ?: plannedSet.reps,
                                            actualHoldSeconds =
                                                loggedSet?.holdSeconds
                                                    ?: plannedSet.actualHoldSeconds,
                                            side = loggedSet?.side ?: plannedSet.side,
                                        )
                                    addView(
                                        setViews.plannedSetEditor(
                                            exercise = movement,
                                            plannedSet = displaySet,
                                            setIndex = index,
                                            endAction =
                                                if (showRecords)
                                                    setViews.recordMarker(
                                                        index,
                                                        loggedSet?.id in initialRecordSetIds,
                                                    )
                                                else null,
                                            completed = loggedSet != null,
                                            showActiveHold = movement.type.tracksDuration,
                                            readOnly = true,
                                        )
                                    )
                                }
                                item.plannedSets.forEachIndexed { index, set ->
                                    addSet(set, loggedSetFor(item, set), index)
                                }
                                addHistoryExerciseRest(workout, item)
                            }
                        )
                    }
                }
            }
            if (editing) {
                updateDoneStates(initialRecordSetIds)
                body.addView(exerciseCards)
                body.addView(
                    ui.actionButton("Add exercise") {
                        route =
                            Route.ExercisePicker(
                                target = PickerTarget.HISTORY,
                                returnScrollY = (content.getChildAt(0) as? ScrollView)?.scrollY,
                                historyWorkoutId = workout.id,
                                historyReturnScrollY =
                                    (route as? Route.WorkoutHistory)?.returnScrollY ?: 0,
                            )
                        render()
                    }
                )
                body.addView(ui.divider())
            } else body.addView(exerciseCards)
            if (editing) {
                val activeRoute = route as? Route.WorkoutHistory ?: return@page
                body.addView(
                    ui.actionButton("Save changes") { finishHistoryEdit(true, activeRoute) }
                )
                body.addView(
                    ui.actionButton("Discard changes", secondary = true) {
                        finishHistoryEdit(false, activeRoute)
                    },
                    LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT,
                            ViewGroup.LayoutParams.WRAP_CONTENT,
                        )
                        .apply { topMargin = ui.dp(8) },
                )
            }
        }
    }

    private fun exerciseMuscleWorkload(exerciseSets: List<Pair<Long, Double>>): MuscleWorkload =
        MuscleWorkload(
            exerciseSets.mapNotNull { (exerciseId, sets) ->
                exercise(exerciseId)?.let { it to sets }
            }
        )

    // LEGACY: Routine cards still construct their pager eagerly.
    private fun exerciseMuscleMaps(routine: Routine): View =
        MuscleTargetPager(
            this,
            exerciseMuscleWorkload(
                routine.exercises.map { item ->
                    item.exerciseId to item.plannedSets.sumOf { it.type.statisticsWeight }
                }
            ),
            repository.data.biologicalGender,
        )

    private fun openExerciseTrend(exerciseId: Long) {
        route =
            Route.ExerciseTrend(
                exerciseId,
                route,
                (content.getChildAt(0) as? ScrollView)?.scrollY ?: 0,
            )
        render()
    }

    private fun finishWorkoutSummary(workout: WorkoutSession) = ui.card {
        // Preview the same trimmed intervals that will be saved to history.
        val preview = workout.editableCopy().apply { finish() }
        val duration = formatDuration(preview.durationMillis())
        val exercises = workout.exercises.count { it.sets.isNotEmpty() }
        val sets = workout.setCount()
        val volume = formatWeight(workout.totalVolume(repository.data.exercises))
        val exerciseLabel = if (exercises == 1) "1 exercise" else "$exercises exercises"
        val setLabel = if (sets == 1) "1 set" else "$sets sets"
        addView(workoutMetaRow(ui.titleText(workout.name), ui.metaText("Duration: $duration")))
        addView(
            workoutMetaRow(
                ui.metaText("$exerciseLabel · $setLabel · $volume kg volume"),
                ui.recordCount(repository.data.workoutRecords(workout).size),
            )
        )
    }

    private fun confirmationScreen(confirm: Route.Confirm): View {
        val (title, message, buttonLabel) =
            when (confirm.action) {
                ConfirmAction.FINISH_WORKOUT -> Triple("Finish workout?", null, "Finish and save")
                ConfirmAction.DELETE_EXERCISE ->
                    Triple(
                        "Delete exercise?",
                        "The custom exercise will be removed from routines and the library.",
                        "Delete exercise",
                    )
            }
        return ui.page(title, message) { body ->
            val finishingWorkout =
                if (confirm.action == ConfirmAction.FINISH_WORKOUT) repository.data.activeWorkout
                else null
            finishingWorkout?.let { workout ->
                body.addView(finishWorkoutSummary(workout))
                body.addView(
                    ui.workoutNote(workout.note) {
                        workout.note = it
                        repository.saveDeferred()
                    }
                )
            }
            val routineChanges = finishingWorkout?.routineChanges(repository.data.routines)
            fun updateChoice(label: String): CheckBox =
                CheckBox(this).apply {
                    text = label
                    textSize = 14f
                    setTextColor(ui.color(R.color.cream))
                    minHeight = ui.dp(48)
                    body.addView(
                        this,
                        LinearLayout.LayoutParams(
                                ViewGroup.LayoutParams.MATCH_PARENT,
                                ViewGroup.LayoutParams.WRAP_CONTENT,
                            )
                            .apply { bottomMargin = ui.dp(12) },
                    )
                }
            val updateSets =
                routineChanges
                    ?.takeIf { it.changed.isNotEmpty() }
                    ?.let {
                        updateChoice("Update sets, notes and tags in ${it.routine.name}")
                    }
            val includeAdded =
                routineChanges
                    ?.takeIf { it.added.isNotEmpty() }
                    ?.let {
                        updateChoice("Add new exercises to ${it.routine.name}")
                    }
            val exportToHevy =
                finishingWorkout?.takeIf(hevySettings::canExport)?.let {
                    updateChoice("Export to Hevy")
                }
            body.addView(
                ui.actionButton(buttonLabel) {
                    var finishedWorkout: WorkoutSession? = null
                    var discardedId: Long? = null
                    when (confirm.action) {
                        ConfirmAction.FINISH_WORKOUT ->
                            repository.data.activeWorkout?.let { workout ->
                                routineChanges?.apply(
                                    updateSets?.isChecked == true,
                                    includeAdded?.isChecked == true,
                                )
                                if (workout.setCount() == 0) {
                                    discardedId = workout.id
                                    discardActiveWorkout()
                                } else {
                                    workoutVoice.heartRate.flush()
                                    workout.finish()
                                    repository.finishSensorHeartRate(workout)
                                    repository.data.recordExerciseRecency(workout)
                                    repository.data.recordWorkout(workout)
                                    repository.data.history.add(workout)
                                    finishedWorkout = workout
                                    discardActiveWorkout()
                                }
                            }
                        ConfirmAction.DELETE_EXERCISE ->
                            confirm.targetId?.let { id ->
                                val picture =
                                    repository.data.exercises
                                        .firstOrNull { it.id == id && it.custom }
                                        ?.imageFile
                                repository.data.exercises.removeAll { it.id == id && it.custom }
                                repository.data.exerciseRecords.remove(id)
                                repository.data.exerciseLastSelectedAt.remove(id)
                                val progression = repository.data.progression
                                repository.data.progression =
                                    progression.copy(
                                        overrides =
                                            progression.overrides.filterKeys { it.exerciseId != id }
                                    )
                                picture?.let(::deleteUnsavedPicture)
                                repository.data.routines.forEach { routine ->
                                    routine.exercises.removeAll { it.exerciseId == id }
                                }
                            }
                    }
                    val finished = finishedWorkout
                    if (finished == null) {
                        discardedId?.let(repository::saveDiscardedWorkout) ?: repository.save()
                    } else {
                        repository.saveWorkoutChange()
                        val batch = HistoryHealthUpdate(repository.data.history)
                        val lastTime = batch.lastHeartRateTime
                        // Collect delayed samples before this workout advances the timestamp.
                        // A continued workout may need to reread intervals before that time.
                        if (lastTime != null && finished.startedAt > lastTime)
                            queryWorkoutHeartRates(batch.heartRates, lastTime)
                        else queryWorkoutHeartRates(listOf(finished))
                        if (exportToHevy?.isChecked == true) {
                            exportWorkoutToHevy(finished, repository.data.exercises.toList())
                        }
                    }
                    route = Route.Root
                    render()
                },
                LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                    )
                    .apply {
                        bottomMargin = ui.dp(8)
                    },
            )
            body.addView(ui.actionButton("Cancel", secondary = true) { navigateBack() })
        }
    }

    private fun exportWorkoutToHevy(workout: WorkoutSession, catalog: List<Exercise>) {
        hevyWorker.execute {
            val result = runCatching { HevyExport(this, hevySettings).export(workout, catalog) }
            runOnUiThread {
                if (!isDestroyed) {
                    result.fold(
                        onSuccess = { message -> showFadingPopup(message) },
                        onFailure = { error ->
                            AlertDialog.Builder(this)
                                .setMessage(error.message ?: "Hevy export failed")
                                .setPositiveButton("OK", null)
                                .show()
                        },
                    )
                }
            }
        }
    }

    private fun showRecordPopup(records: List<WorkoutRecord>) {
        val message = SpannableStringBuilder()
        fun appendStyled(text: String, size: Int, color: Int, bold: Boolean = false) {
            val start = message.length
            message.append(text)
            message.setSpan(
                AbsoluteSizeSpan(size, true),
                start,
                message.length,
                Spanned.SPAN_EXCLUSIVE_EXCLUSIVE,
            )
            message.setSpan(
                ForegroundColorSpan(color),
                start,
                message.length,
                Spanned.SPAN_EXCLUSIVE_EXCLUSIVE,
            )
            if (bold) {
                message.setSpan(
                    StyleSpan(Typeface.BOLD),
                    start,
                    message.length,
                    Spanned.SPAN_EXCLUSIVE_EXCLUSIVE,
                )
            }
        }
        records
            .groupBy { it.exerciseId }
            .values
            .forEachIndexed { index, exerciseRecords ->
                if (index > 0) message.append("\n\n")
                appendStyled(
                    exerciseRecords.first().exerciseName,
                    16,
                    ui.color(R.color.cream),
                    bold = true,
                )
                exerciseRecords.forEach { record ->
                    message.append("\n")
                    val amount = formatWeight(record.value)
                    appendStyled(amount, 22, ui.color(R.color.record_yellow), bold = true)
                    appendStyled(
                        record.message().removePrefix("${record.exerciseName} $amount"),
                        14,
                        ui.color(R.color.cream),
                    )
                }
            }
        showFadingPopup(message, crown = true)
        cueSounds.stop(recordCueStreamId)
        recordCueStreamId = playCue(recordCueId, priority = 2)
    }

    private fun showFadingPopup(message: CharSequence, crown: Boolean = false) {
        Snackbar.make(findViewById(android.R.id.content), message, if (crown) 6_000 else 2_000)
            .apply {
                animationMode = Snackbar.ANIMATION_MODE_FADE
                view.layoutParams =
                    (view.layoutParams as FrameLayout.LayoutParams).apply {
                        gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
                        width = ViewGroup.LayoutParams.WRAP_CONTENT
                        topMargin = root.paddingTop + ui.dp(12)
                    }
                if (crown) {
                    setAction("×") { dismiss() }
                    view
                        .findViewById<TextView>(com.google.android.material.R.id.snackbar_action)
                        .apply {
                            text = ""
                            contentDescription = "Dismiss record popup"
                            setCompoundDrawablesWithIntrinsicBounds(R.drawable.ic_close, 0, 0, 0)
                            setPadding(ui.dp(12), ui.dp(12), ui.dp(12), ui.dp(12))
                            minimumWidth = ui.dp(48)
                            minimumHeight = ui.dp(48)
                            layoutParams =
                                (layoutParams as LinearLayout.LayoutParams).apply {
                                    gravity = Gravity.TOP
                                    topMargin = ui.dp(8)
                                    marginStart = ui.dp(8)
                                }
                        }
                    view.layoutParams =
                        (view.layoutParams as FrameLayout.LayoutParams).apply {
                            width =
                                minOf(resources.displayMetrics.widthPixels - ui.dp(32), ui.dp(440))
                        }
                    view.backgroundTintList = null
                    view.background =
                        GradientDrawable().apply {
                            cornerRadius = ui.dp(20).toFloat()
                            setColor(ui.color(R.color.charcoal_light))
                            setStroke(ui.dp(1), ui.color(R.color.record_yellow))
                        }
                    view.elevation = ui.dp(12).toFloat()
                    view.setPadding(ui.dp(4), ui.dp(4), ui.dp(4), ui.dp(4))
                    view
                        .findViewById<TextView>(com.google.android.material.R.id.snackbar_text)
                        .apply {
                            maxLines = Int.MAX_VALUE
                            setLineSpacing(ui.dp(4).toFloat(), 1f)
                            val icon =
                                ContextCompat.getDrawable(this@MainActivity, R.drawable.ic_crown)
                            icon?.setBounds(0, 0, ui.dp(36), ui.dp(36))
                            setCompoundDrawables(icon, null, null, null)
                            compoundDrawablePadding = ui.dp(16)
                        }
                }
            }
            .show()
    }

    private fun openRoutineEditor(existing: Routine?, search: RoutineSearch) {
        routineDraft = existing?.editableCopy() ?: Routine(name = "")
        route =
            Route.RoutineEditor(
                existing?.id,
                (content.getChildAt(0) as? ScrollView)?.scrollY,
                search,
            )
        render()
    }

    private fun saveRoutineDraft(originalId: Long?) {
        routineImport?.let { page ->
            if (
                page.draft.merging &&
                    repository.data.routines.none { it.id == page.draft.target?.id }
            ) {
                page.draft.merging = false
                Toast.makeText(
                        this,
                        "That routine was deleted. Choose another routine.",
                        Toast.LENGTH_LONG,
                    )
                    .show()
                render()
                return
            }
            page.draft.saveIn(repository.data)
            repository.save()
            route = page.returnRoute
            openScreen(Screen.ROUTINES, RoutineSearch(recentOnly = false))
            return
        }
        val draft = routineDraft ?: return
        if (originalId == null) {
            repository.data.routines.add(draft)
        } else {
            val index = repository.data.routines.indexOfFirst { it.id == originalId }
            if (index >= 0) repository.data.routines[index] = draft
        }
        repository.save()
        routineDraft = null
        val previousSearch = (route as? Route.RoutineEditor)?.returnSearch
        val showRecent =
            previousSearch?.recentOnly == true &&
                originalId != null &&
                originalId in repository.data.routineLastUsedAt()
        currentScreen = Screen.ROUTINES
        route = Route.Root
        render(routineSearch = RoutineSearch(recentOnly = showRecent))
    }

    private fun cancelRoutineEditor(originalId: Long?) {
        if (route is Route.ImportRoutine) return navigateBack()
        val editing = originalId != null
        val original = repository.data.routines.firstOrNull { it.id == originalId }
        val needsConfirmation =
            if (editing) routineDraft != original?.editableCopy()
            else (routineDraft?.exercises?.size ?: 0) > 1
        if (needsConfirmation) {
            AlertDialog.Builder(this)
                .setTitle(if (editing) "Discard changes?" else "Discard routine?")
                .setMessage("Unsaved changes to this routine will be removed.")
                .setNegativeButton("Cancel", null)
                .setPositiveButton(if (editing) "Discard changes" else "Discard routine") { _, _ ->
                    navigateBack()
                }
                .show()
        } else {
            navigateBack()
        }
    }

    private fun setVoiceCommands(workout: WorkoutSession, enabled: Boolean) {
        if (repository.data.activeWorkout !== workout || workout.completedAt != null) return
        workout.voiceCommandsEnabled = enabled
        repository.save()
        updateTimerVoice()
    }

    private fun workoutMenuButton(workout: WorkoutSession): MaterialButton =
        ui.smallButton("⋮") {}
            .apply {
                textSize = 20f
                minimumWidth = ui.dp(48)
                contentDescription = "Workout options"
                setOnClickListener {
                    PopupMenu(this@MainActivity, this, Gravity.END).apply {
                        menu.add("Voice commands").apply {
                            isCheckable = true
                            isChecked = workout.voiceCommandsEnabled
                            setOnMenuItemClickListener {
                                if (isChecked) setVoiceCommands(workout, false)
                                else
                                    voiceTraining.show(forWorkout = true) {
                                        setVoiceCommands(workout, true)
                                    }
                                true
                            }
                        }
                        menu.add("Auto-start cardio").apply {
                            isCheckable = true
                            isChecked = workout.autoStartCardio
                            setOnMenuItemClickListener {
                                workout.autoStartCardio = !isChecked
                                repository.save()
                                true
                            }
                        }
                        if (repository.data.debugMode) {
                            menu.add("Enable fake HRM").apply {
                                isCheckable = true
                                isChecked = workoutVoice.fakeHeartRate != null
                                setOnMenuItemClickListener {
                                    workoutVoice.fakeHeartRate =
                                        if (isChecked) null
                                        else
                                            FakeHeartRate(
                                                workout.id,
                                                workout.heartRateMaximum(repository.data)
                                                    ?: DEMO_HEART_RATE_MAXIMUM,
                                                SystemClock.elapsedRealtime(),
                                            )
                                    updateRestBar()
                                    true
                                }
                            }
                        }
                        if (
                            workout.exercises.isNotEmpty() &&
                                workout.exercises.all { exercise(it.exerciseId)?.cardio == true }
                        ) {
                            menu.add("Set duration").setOnMenuItemClickListener {
                                showCardioDurationDialog(workout)
                                true
                            }
                        }
                        menu
                            .add("Share ${WorkoutPlanFile.EXTENSION} file")
                            .setOnMenuItemClickListener {
                                sharePlanFile("workout") {
                                    WorkoutPlanFile.shareIntent(
                                        this@MainActivity,
                                        workout,
                                        repository.data.exercises,
                                    )
                                }
                                true
                            }
                        show()
                    }
                }
            }

    private fun showCardioDurationDialog(workout: WorkoutSession) {
        val minutes = ui.numberField("Minutes")
        val catalog = repository.data.exercises.associateBy { it.id }
        val prompt = "How many minutes of cardio would you like to do?"
        val usesReps =
            workout.exercises.any { catalog[it.exerciseId]?.type == ExerciseType.REPETITIONS }
        val dialog =
            AlertDialog.Builder(this)
                .setTitle("Set duration")
                .setMessage(
                    if (usesReps)
                        "$prompt Rep-based sets count as $ESTIMATED_SECONDS_PER_REP seconds per rep."
                    else prompt
                )
                .setView(dialogBody().apply { addView(minutes) })
                .setNegativeButton("Cancel", null)
                .setPositiveButton("Set duration", null)
                .show()
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
            val error =
                workout.setCardioDuration(minutes.text.toString().toIntOrNull() ?: 0, catalog)
            if (error != null) {
                minutes.error = error
                minutes.requestFocus()
            } else {
                repository.save()
                dialog.dismiss()
                render()
                updateWorkoutNotification(force = true)
            }
        }
    }

    private fun startWorkoutButton(): View =
        LinearLayout(this).apply {
            val label = getString(R.string.start_workout)
            val start = { startWorkout(WorkoutSession(name = "Open workout")) }
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background =
                GradientDrawable().apply {
                    setColor(ui.color(R.color.coral))
                    cornerRadius = ui.dp(14).toFloat()
                }
            clipToOutline = true
            addView(
                homeButton(
                        label,
                        emphasized = true,
                        icon = R.drawable.ic_workout_notification,
                        action = start,
                    )
                    .apply {
                        cornerRadius = 0
                    },
                LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f),
            )
            addView(
                View(this@MainActivity).apply {
                    setBackgroundColor(ui.color(R.color.charcoal))
                    alpha = 0.35f
                },
                LinearLayout.LayoutParams(ui.dp(1), ui.dp(30)),
            )
            addView(
                homeButton("", emphasized = true) {}
                    .apply {
                        contentDescription = "$label options"
                        cornerRadius = 0
                        minWidth = 0
                        minimumWidth = 0
                        setPadding(ui.dp(12), 0, ui.dp(12), 0)
                        setIconResource(R.drawable.ic_arrow_drop_down)
                        iconSize = ui.dp(24)
                        iconPadding = 0
                        iconGravity = MaterialButton.ICON_GRAVITY_TEXT_END
                        iconTint = textColors
                        setOnClickListener {
                            PopupMenu(this@MainActivity, this, Gravity.END).apply {
                                menu.add(label).setOnMenuItemClickListener {
                                    start()
                                    true
                                }
                                if (repository.data.suggestedWorkoutsEnabled) {
                                    menu.add("Suggest workout").setOnMenuItemClickListener {
                                        openWorkoutSuggestion()
                                        true
                                    }
                                }
                                menu
                                    .add("Open ${WorkoutPlanFile.EXTENSION} file")
                                    .setOnMenuItemClickListener {
                                        openPlanFile.launch(arrayOf("*/*"))
                                        true
                                    }
                                show()
                            }
                        }
                    },
                LinearLayout.LayoutParams(ui.dp(52), ViewGroup.LayoutParams.WRAP_CONTENT),
            )
        }

    private fun sharePlanFile(kind: String, share: () -> Intent) {
        try {
            startActivity(Intent.createChooser(share(), "Share $kind"))
        } catch (_: Exception) {
            Toast.makeText(this, "Could not share $kind file", Toast.LENGTH_LONG).show()
        }
    }

    private fun handlePlanFileIntent(incoming: Intent) {
        if (incoming.action == Intent.ACTION_VIEW) incoming.data?.let(::importPlanFile)
    }

    private fun importPlanFile(uri: Uri) {
        if (uri.scheme !in listOf("content", "file")) {
            Toast.makeText(this, "Could not open plan file", Toast.LENGTH_LONG).show()
            return
        }
        val generation = ++planFileGeneration
        planFileWorker.execute {
            val plan = runCatching {
                requireNotNull(contentResolver.openInputStream(uri))
                    .use(WorkoutPlanFile::readPreview)
            }
                .getOrNull()
            handler.post {
                if (isFinishing || isDestroyed || generation != planFileGeneration) return@post
                if (intent.action == Intent.ACTION_VIEW && intent.data == uri) {
                    setIntent(Intent(this, MainActivity::class.java).setAction(Intent.ACTION_MAIN))
                }
                if (plan == null) {
                    Toast.makeText(
                            this,
                            "Invalid or damaged workout or routine file",
                            Toast.LENGTH_LONG,
                        )
                        .show()
                } else {
                    pendingImportedPlan = plan
                    showPendingImportedPlan()
                }
            }
        }
    }

    private fun showPendingImportedPlan() {
        // A fast file read can finish before onPostResume, where Lifecycle may still be STARTED.
        if (!repository.data.onboardingComplete || !activityResumed) return
        pendingImportedPlan?.let { file ->
            pendingImportedPlan = null
            if (file.plan.isRoutine) openImportedRoutine(file) else previewWorkout(file.plan)
        }
    }

    private fun withBluetooth(action: () -> Unit) {
        if (!packageManager.hasSystemFeature(PackageManager.FEATURE_BLUETOOTH_LE)) {
            Toast.makeText(this, "Bluetooth LE is not supported on this device", Toast.LENGTH_LONG)
                .show()
            return
        }
        val permissions =
            arrayOf(
                Manifest.permission.BLUETOOTH_SCAN,
                Manifest.permission.BLUETOOTH_CONNECT,
            )
        if (
            permissions.any {
                ContextCompat.checkSelfPermission(this, it) != PackageManager.PERMISSION_GRANTED
            }
        ) {
            pendingBluetoothAction = action
            bluetoothPermissions.launch(permissions)
            return
        }
        try {
            if (getSystemService(BluetoothManager::class.java)?.adapter?.isEnabled != true) {
                pendingBluetoothAction = action
                enableBluetooth.launch(Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE))
            } else action()
        } catch (_: RuntimeException) {
            pendingBluetoothAction = null
            Toast.makeText(this, "Bluetooth is unavailable", Toast.LENGTH_LONG).show()
        }
    }

    private fun showPlanPreviewDialog(title: String, body: View): AlertDialog {
        planPreviewDialog?.dismiss()
        return AlertDialog.Builder(this)
            .setTitle(title)
            .setView(body)
            .setNegativeButton("Cancel", null)
            .create()
            .also { dialog ->
                planPreviewDialog = dialog
                dialog.setOnDismissListener {
                    if (planPreviewDialog === dialog) planPreviewDialog = null
                }
                dialog.show()
            }
    }

    private fun dialogBody(): LinearLayout =
        LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(ui.dp(24), ui.dp(8), ui.dp(24), ui.dp(8))
        }

    private fun planPreviewBody(plan: SharedWorkoutPlan) =
        dialogBody().apply {
            addView(ui.titleText(plan.routine.name))
            val rest = formatRestTime(plan.routine.defaultRestSeconds, showSecondsUnit = true)
            addView(ui.metaText("${plan.routine.exercises.size} exercises · $rest default rest"))
            addView(
                ScrollView(this@MainActivity).apply {
                    addView(
                        ui.metaText(
                            plan.routine.exercises.joinToString("\n") { item ->
                                "${plan.exercises.first { it.id == item.exerciseId }.name} · ${item.plannedSets.size} sets"
                            }
                        )
                    )
                },
                LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ui.dp(180)),
            )
        }

    private fun openImportedRoutine(file: WorkoutPlanFile.Preview) {
        planPreviewDialog?.dismiss()
        val previous = route as? Route.ImportRoutine
        route =
            Route.ImportRoutine(
                file.plan.prepareRoutine(repository.data),
                file.bytes,
                previous?.returnRoute ?: route,
                previous?.returnScrollY ?: (content.getChildAt(0) as? ScrollView)?.scrollY ?: 0,
            )
        render()
    }

    private fun previewWorkout(plan: SharedWorkoutPlan) {
        val body = planPreviewBody(plan)
        val dialog = showPlanPreviewDialog("Import workout", body)
        fun addStartButton(label: String, useLastKnownSets: Boolean) {
            body.addView(
                ui.actionButton(label, secondary = useLastKnownSets) {
                    if (repository.data.activeWorkout == null) {
                        dialog.dismiss()
                        startWorkout(plan.startIn(repository.data, useLastKnownSets))
                    } else
                        Toast.makeText(
                                this,
                                "Finish or discard the active workout first",
                                Toast.LENGTH_SHORT,
                            )
                            .show()
                },
                LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                    )
                    .apply {
                        topMargin = ui.dp(12)
                    },
            )
        }
        addStartButton("Start with shared sets", useLastKnownSets = false)
        addStartButton("Start with my last sets", useLastKnownSets = true)
    }

    private fun startRoutine(routine: Routine) {
        if (repository.data.activeWorkout != null) {
            Toast.makeText(this, "Finish or discard the active workout first", Toast.LENGTH_SHORT)
                .show()
            openActiveWorkout()
            return
        }
        startWorkout(repository.data.workoutFromRoutine(routine))
    }

    private var locationRequest: ((String?) -> Unit)? = null
    private var locationSignal: android.os.CancellationSignal? = null
    private var locationWorkoutId: Long? = null
    private val locationPermission =
        registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
            readWorkoutWifi()
            ensureWorkoutNotification()
        }

    private fun openWorkoutSuggestion() {
        fun canShowSuggestion() =
            currentScreen == Screen.HOME &&
                route == Route.Root &&
                repository.data.activeWorkout == null &&
                repository.data.suggestedWorkoutsEnabled

        fun showSuggestion(suggestion: SuggestedWorkout) {
            val homeScrollY = (content.getChildAt(0) as? ScrollView)?.scrollY ?: 0
            route = Route.WorkoutSuggestion(suggestion, homeScrollY)
            render()
        }

        withWorkoutWifi { wifiName ->
            if (!canShowSuggestion()) return@withWorkoutWifi
            val suggestion = repository.data.suggestWorkout(wifiName)
            if (suggestion != null) {
                showSuggestion(suggestion)
                return@withWorkoutWifi
            }
            requestGps { point ->
                if (!canShowSuggestion()) return@requestGps
                val nearby = point?.let { repository.data.suggestWorkout(wifiName, it) }
                if (nearby != null) {
                    showSuggestion(nearby)
                } else {
                    val message =
                        when {
                            point != null -> "No eligible exercises within 100 m"
                            wifiName != null ->
                                "No eligible exercises on this Wi-Fi. GPS unavailable."
                            else -> "Wi-Fi and precise GPS location unavailable"
                        }
                    Toast.makeText(this, message, Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    private fun restoreWorkoutSuggestion(state: Bundle) {
        if (repository.data.activeWorkout != null || !repository.data.suggestedWorkoutsEnabled)
            return
        val location =
            if (state.containsKey("latitude"))
                WorkoutLocation(state.getDouble("latitude"), state.getDouble("longitude"))
            else null
        val suggestion =
            repository.data.suggestWorkout(
                state.getString("wifiName"),
                location,
                state.getLong("suggestedAt"),
            ) ?: return
        val selected =
            state
                .getStringArrayList("selectedMuscles")
                .orEmpty()
                .filter { it in suggestion.availableMuscles }
                .take(suggestion.maxSelectedMuscles)
                .toMutableSet()
        currentScreen = Screen.HOME
        route =
            Route.WorkoutSuggestion(
                suggestion,
                state.getInt("homeScrollY"),
                selected,
                preview = state.getBoolean("preview") && selected.isNotEmpty(),
                mapSide =
                    state.getString("mapSide")?.let(MuscleMapSide::valueOf) ?: MuscleMapSide.FRONT,
            )
    }

    private fun workoutSuggestionScreen(draft: Route.WorkoutSuggestion): View {
        val suggestion = draft.suggestion
        val selected = draft.selectedMuscles
        val planned = if (draft.preview) suggestion.exercisesFor(selected) else null
        val action =
            ui.actionButton(if (draft.preview) "Start workout" else "Show exercises") {
                if (planned == null) {
                    route = draft.copy(preview = true)
                    render()
                } else {
                    route = Route.Root
                    startWorkout(
                        WorkoutSession(name = "Suggested workout", exercises = planned).apply {
                            startWifiName = suggestion.wifiName
                            startLocation = suggestion.location
                        }
                    )
                }
            }
        return ui.page(
            if (draft.preview) "Suggested workout" else "Choose muscles",
            scrollable = false,
        ) { body ->
            val list = ScrollView(this).apply { isFillViewport = false }
            if (planned == null) {
                val limitMessage = ui.metaText("Remove a muscle to add another.")
                list.addView(workoutMusclePicker(draft, action, limitMessage))
                body.addView(limitMessage)
            } else {
                list.addView(workoutSuggestionExercises(planned))
            }
            body.addView(
                list,
                LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f).apply {
                    topMargin = ui.dp(12)
                },
            )
            body.addView(
                action,
                LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                    )
                    .apply {
                        topMargin = ui.dp(12)
                    },
            )
        }
    }

    private fun workoutSuggestionExercises(planned: List<WorkoutExercise>): View =
        workoutSuggestionGrid(
            planned.map { item ->
                val movement = exercise(item.exerciseId)
                val sets = item.plannedSets.size
                val count = if (sets == 1) "1 set" else "$sets sets"
                val muscle = movement?.primaryMuscle?.let(MuscleGroups::canonicalList)
                ui.card {
                    addView(ui.titleText(movement?.name ?: item.exerciseId.toString()))
                    addView(ui.metaText(listOfNotNull(muscle, count).joinToString(" · ")))
                }
            },
            minColumnWidthDp = 160,
            rowGapDp = 8,
        )

    private fun workoutSuggestionGrid(
        items: Collection<View>,
        minColumnWidthDp: Int,
        rowGapDp: Int = 0,
    ): View =
        object : GridLayout(this) {
                private val gap = ui.dp(8)
                private val minColumnWidth =
                    ui.dp(minColumnWidthDp) * max(1f, resources.configuration.fontScale)
                private var columns = 0

                override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
                    val width = MeasureSpec.getSize(widthMeasureSpec)
                    val nextColumns =
                        if (childCount > 1 && width >= 2 * minColumnWidth + gap) 2 else 1
                    if (columns != nextColumns) {
                        columns = nextColumns
                        for (index in 0 until childCount) {
                            val column = index % columns
                            getChildAt(index).layoutParams =
                                LayoutParams(spec(index / columns, FILL), spec(column, FILL, 1f))
                                    .apply {
                                        this.width = 0
                                        height = ViewGroup.LayoutParams.WRAP_CONTENT
                                        bottomMargin = ui.dp(rowGapDp)
                                        if (column > 0) marginStart = gap
                                    }
                        }
                    }
                    super.onMeasure(widthMeasureSpec, heightMeasureSpec)
                }
            }
            .apply { items.forEach { addView(it) } }

    private fun workoutMusclePicker(
        draft: Route.WorkoutSuggestion,
        action: MaterialButton,
        limitMessage: TextView,
    ): View {
        val suggestion = draft.suggestion
        val selected = draft.selectedMuscles
        fun checkbox(muscle: String) =
            CheckBox(this).apply {
                text = muscle
                textSize = 15f
                setTextColor(ui.color(R.color.cream))
                buttonTintList = ui.toggleTint()
                minHeight = ui.dp(48)
            }

        val choices = suggestion.availableMuscles.associateWith(::checkbox)
        lateinit var maps: Map<MuscleMapSide, MuscleMapView>
        fun atLimit() = selected.size >= suggestion.maxSelectedMuscles
        fun updateChecks(checks: Map<String, CheckBox>) {
            checks.forEach { (muscle, check) ->
                check.isChecked = muscle in selected
                check.isEnabled = check.isChecked || !atLimit()
            }
        }

        fun updatePicker() {
            updateChecks(choices)
            maps.values.forEach { it.bindSelection(selected) }
            action.isEnabled = selected.isNotEmpty()
            action.alpha = if (action.isEnabled) 1f else 0.5f
            limitMessage.visibility =
                if (atLimit() && selected.size < choices.size) View.VISIBLE else View.GONE
        }

        fun toggle(muscle: String) {
            if (!selected.remove(muscle) && !atLimit()) selected.add(muscle)
            updatePicker()
        }

        fun chooseRegion(groups: List<String>) {
            if (groups.size == 1) {
                toggle(groups.single())
                return
            }
            val regionChecks = groups.associateWith(::checkbox)
            updateChecks(regionChecks)
            regionChecks.forEach { (muscle, check) ->
                check.setOnClickListener {
                    toggle(muscle)
                    updateChecks(regionChecks)
                }
            }
            AlertDialog.Builder(this)
                .setTitle("Choose muscles")
                .setView(dialogBody().apply { regionChecks.values.forEach { addView(it) } })
                .setPositiveButton("Done", null)
                .show()
        }

        val available = choices.keys
        maps =
            MuscleMapSide.entries.associateWith { side ->
                MuscleMapView(
                    this,
                    side,
                    repository.data.biologicalGender,
                    available,
                    ::chooseRegion,
                )
            }
        choices.forEach { (muscle, check) -> check.setOnClickListener { toggle(muscle) } }
        updatePicker()
        return LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(workoutMuscleMapCard(draft, maps))
            addView(
                ui.card { addView(workoutSuggestionGrid(choices.values, minColumnWidthDp = 144)) }
            )
        }
    }

    private fun workoutMuscleMapCard(
        draft: Route.WorkoutSuggestion,
        maps: Map<MuscleMapSide, MuscleMapView>,
    ): View = ui.card {
        val viewport = FrameLayout(this@MainActivity)
        fun showSide(side: MuscleMapSide) {
            draft.mapSide = side
            viewport.removeAllViews()
            viewport.addView(
                maps.getValue(side),
                FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT,
                ),
            )
        }

        addView(
            ui.choiceGroup(listOf("Front", "Back"), draft.mapSide.ordinal).apply {
                setOnCheckedChangeListener { group, _ ->
                    showSide(MuscleMapSide.entries[ui.selectedChoice(group)])
                }
            }
        )
        addView(
            viewport,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ui.dp(480)).apply {
                topMargin = ui.dp(8)
            },
        )
        showSide(draft.mapSide)
    }

    private fun clearWorkoutPlace(workout: WorkoutSession) {
        if (locationWorkoutId == workout.id) {
            locationSignal?.cancel()
            locationRequest = null
            locationWorkoutId = null
        }
        workout.startWifiName = null
        workout.startLocation = null
        repository.saveHistory()
    }

    private fun recordWorkoutPlace(workoutId: Long, debugHistory: Boolean = false) {
        fun target(): WorkoutSession? {
            if (restoringBackup) return null
            if (debugHistory && !repository.data.debugMode) return null
            val active = repository.data.activeWorkout
            if (!debugHistory && active?.id == workoutId) return active
            return repository.data.history.find { it.id == workoutId }
        }
        fun save(workout: WorkoutSession) {
            if (workout === repository.data.activeWorkout) repository.save()
            else repository.saveHistory()
        }

        withWorkoutWifi(workoutId) { wifiName ->
            val workout = target() ?: return@withWorkoutWifi
            if (wifiName != null && workout.startWifiName != wifiName) {
                workout.startWifiName = wifiName
                save(workout)
            }
            if (debugHistory && wifiName != null)
                Toast.makeText(this, "Workout Wi-Fi set to $wifiName", Toast.LENGTH_SHORT).show()

            if (!repository.data.suggestedWorkoutsEnabled) {
                if (debugHistory && wifiName == null)
                    Toast.makeText(this, "Wi-Fi unavailable", Toast.LENGTH_SHORT).show()
                return@withWorkoutWifi
            }
            requestGps { point ->
                val saved = target() ?: return@requestGps
                if (point != null) {
                    saved.startLocation = point
                    save(saved)
                }
                if (debugHistory && wifiName == null) {
                    val message =
                        if (point == null) "Wi-Fi and precise GPS location unavailable"
                        else "Workout location updated"
                    Toast.makeText(this, message, Toast.LENGTH_SHORT).show()
                }
            }
        }
    }

    private fun withWorkoutWifi(workoutId: Long? = null, callback: (String?) -> Unit) {
        locationSignal?.cancel()
        locationWorkoutId = workoutId
        locationRequest = callback
        if (
            checkSelfPermission(android.Manifest.permission.ACCESS_FINE_LOCATION) ==
                PackageManager.PERMISSION_GRANTED
        )
            readWorkoutWifi()
        else
            locationPermission.launch(
                arrayOf(
                    android.Manifest.permission.ACCESS_COARSE_LOCATION,
                    android.Manifest.permission.ACCESS_FINE_LOCATION,
                )
            )
    }

    @Suppress("DEPRECATION")
    private fun readWorkoutWifi() {
        val callback = locationRequest ?: return
        locationRequest = null
        // This one-shot read returns the connected network even when a VPN is active.
        val ssid =
            if (
                checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) ==
                    PackageManager.PERMISSION_GRANTED
            )
                applicationContext.getSystemService(WifiManager::class.java)?.connectionInfo?.ssid
            else null
        callback(
            ssid
                ?.takeUnless { it == WifiManager.UNKNOWN_SSID }
                ?.removeSurrounding("\"")
                ?.takeIf { it.isNotEmpty() }
        )
    }

    @android.annotation.SuppressLint("MissingPermission")
    private fun requestGps(callback: (WorkoutLocation?) -> Unit) {
        val manager = getSystemService(android.location.LocationManager::class.java)
        val gps = android.location.LocationManager.GPS_PROVIDER
        if (
            checkSelfPermission(android.Manifest.permission.ACCESS_FINE_LOCATION) !=
                PackageManager.PERMISSION_GRANTED || !manager.isProviderEnabled(gps)
        ) {
            callback(null)
            return
        }
        val signal = android.os.CancellationSignal()
        locationSignal = signal
        manager.getCurrentLocation(
            gps,
            android.location.LocationRequest.Builder(0L).setDurationMillis(15000L).build(),
            signal,
            mainExecutor,
        ) { fix ->
            if (!signal.isCanceled && !isDestroyed)
                callback(
                    fix?.takeIf { it.hasAccuracy() && it.accuracy <= 100f }
                        ?.let { WorkoutLocation(it.latitude, it.longitude) }
                )
        }
    }

    private fun startWorkout(workout: WorkoutSession) {
        if (repository.data.activeWorkout != null) {
            openActiveWorkout()
            return
        }
        repository.data.activeWorkout = workout
        repository.save()
        openActiveWorkout()
        queryWorkoutWeight(workout)
        if (repository.data.suggestedWorkoutsEnabled && workout.startLocation == null)
            recordWorkoutPlace(workout.id)
        if (locationRequest == null) ensureWorkoutNotification()
    }

    private fun setBodyMetricsEnabled(enabled: Boolean) {
        bodyMetricsReadGeneration++
        repository.data.bodyMetricsEnabled = enabled
        repository.save()
        val needsHeartRatePermission =
            ContextCompat.checkSelfPermission(this, HealthPermissions.READ_HEART_RATE) !=
                PackageManager.PERMISSION_GRANTED
        if (enabled && (!healthWeightReader.canReadWeight || needsHeartRatePermission)) {
            if (healthWeightReader.available) {
                healthPermissionPending = true
                healthPermission.launch(healthReadPermissions())
                return
            }
            repository.data.bodyMetricsEnabled = false
            repository.save()
            Toast.makeText(this, "Health Connect unavailable", Toast.LENGTH_SHORT).show()
        }
        repository.data.activeWorkout?.takeIf { it.bodyWeightKg == null }?.let(::queryWorkoutWeight)
        if (currentScreen == Screen.SETTINGS) renderKeepingScroll()
        ensureWorkoutNotification()
    }

    private fun queryWorkoutWeight(
        workout: WorkoutSession,
        refreshHistory: Boolean = false,
        onFinished: (Result<Boolean>) -> Unit = { result ->
            result.onFailure {
                Toast.makeText(this, "Body weight unavailable", Toast.LENGTH_SHORT).show()
            }
        },
    ) {
        if (repository.data.bodyMetricsEnabled != true || !healthWeightReader.canReadWeight) {
            onFinished(Result.success(false))
            return
        }
        val generation = bodyMetricsReadGeneration
        val startedAt = workout.startedAt
        healthWeightReader.readAt(startedAt) { result ->
            val activeWorkout = repository.data.activeWorkout
            val savedWorkout =
                activeWorkout?.takeIf { !refreshHistory && it.id == workout.id }
                    ?: repository.data.history.firstOrNull { it.id == workout.id }
            if (
                isDestroyed ||
                    repository.data.bodyMetricsEnabled != true ||
                    generation != bodyMetricsReadGeneration ||
                    savedWorkout == null ||
                    savedWorkout.startedAt != startedAt
            ) {
                onFinished(Result.success(false))
                return@readAt
            }
            onFinished(
                result.mapCatching { weight ->
                    if (
                        weight == null ||
                            savedWorkout.bodyWeightKg == weight ||
                            (!refreshHistory && savedWorkout.bodyWeightKg != null)
                    )
                        false
                    else {
                        repository.saveBodyWeight(savedWorkout, weight)
                        if (currentScreen == Screen.FOOD && foodScreens.isLogging) render()
                        else refreshHealthHistory()
                        true
                    }
                }
            )
        }
    }

    private fun bodyWeightText(weight: Double): TextView =
        ui.metaText(getString(R.string.body_weight, formatBodyWeight(weight))).apply {
            contentDescription = "Workout body weight"
        }

    private fun LinearLayout.addHistoryCharts(
        workout: WorkoutSession,
        exercisesById: Map<Long, Exercise>,
        muscleMaps: LazyMuscleMaps? = null,
    ) {
        val average = workout.averageHeartRateBpm?.roundToInt()
        val heartRatePage =
            if (average != null && workout.hasHeartRateGraph())
                historyHeartRatePage(workout, average)
            else null
        if (average != null && heartRatePage == null) addView(heartRateHeader(average))
        if (workout.hasLoggedTraining(exercisesById, cardio = false)) {
            fun workload() =
                MuscleWorkload(
                    workout.exercises.mapNotNull { item ->
                        val exercise = exercisesById[item.exerciseId] ?: return@mapNotNull null
                        exercise to item.sets.sumOf { it.type.statisticsWeight }
                    }
                )
            addView(
                muscleMaps?.slot(heartRatePage, ::workload)
                    ?: MuscleTargetPager(
                        context,
                        workload(),
                        repository.data.biologicalGender,
                        heartRatePage,
                    )
            )
        } else if (heartRatePage != null) {
            addView(heartRatePage)
        }
    }

    private fun WorkoutSession.hasLocalHeartRateGraph() =
        hasSensorHeartRate || (BuildConfig.DEBUG && demoLabel?.startsWith("demo-zones-") == true)

    private fun WorkoutSession.hasHeartRateGraph() =
        hasLocalHeartRateGraph() ||
            (heartRateProgress != null &&
                repository.data.bodyMetricsEnabled == true &&
                healthHeartRateReader.canReadHeartRate &&
                startedAt >= healthReadStart().toEpochMilli())

    private fun heartRateHeader(average: Int) =
        ui.metaText(getString(R.string.average_heart_rate, average)).apply {
            contentDescription = "Average heart rate: $average beats per minute"
        }

    private fun historyHeartRatePage(workout: WorkoutSession, average: Int) =
        LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, ui.dp(8), 0, 0)
            addView(
                heartRateHeader(average).apply {
                    textSize = 18f
                    setTextColor(ui.color(R.color.coral))
                }
            )
            val panel = FrameLayout(context)
            addView(panel, ViewGroup.LayoutParams.MATCH_PARENT, ui.dp(184))
            panel.doOnAttach { loadHeartRateGraph(panel, workout) }
        }

    private fun loadHeartRateGraph(panel: FrameLayout, workout: WorkoutSession) {
        val status = ui.metaText("Loading heart rate…")
        panel.addView(status)
        fun show(points: List<HeartRatePoint>) {
            if (points.isEmpty()) {
                status.text = "No saved heart rate readings"
            } else {
                panel.removeView(status)
                panel.addView(
                    HeartRateGraphView(this, points, workout.durationMillis()),
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ui.dp(184),
                )
            }
        }
        if (workout.hasLocalHeartRateGraph()) {
            lifecycleScope.launch {
                val points =
                    withContext(Dispatchers.IO) {
                        val samples =
                            if (workout.hasSensorHeartRate) repository.savedSensorSamples(workout)
                            else demoHeartRateSamples(workout)
                        samples?.graphPoints().orEmpty()
                    }
                show(points)
            }
        } else if (repository.data.bodyMetricsEnabled == true) {
            healthHeartRateReader.readWorkoutGraph(workout) { result ->
                if (!isDestroyed && repository.data.bodyMetricsEnabled == true) {
                    result.onSuccess(::show).onFailure {
                        status.text = "Health Connect unavailable"
                    }
                }
            }
        }
    }

    private fun refreshHealthHistory() {
        if (isDestroyed || (route as? Route.WorkoutHistory)?.editing == true) return
        if (
            currentScreen == Screen.HISTORY ||
                route is Route.WorkoutHistory ||
                (currentScreen == Screen.INSIGHTS && route == Route.Root)
        ) {
            render((content.getChildAt(0) as? ScrollView)?.scrollY)
        }
    }

    private fun queryWorkoutHeartRates(
        workouts: List<WorkoutSession>,
        afterTime: Long? = null,
        onFinished: (Result<Boolean>) -> Unit = {},
    ) {
        if (repository.data.bodyMetricsEnabled != true || !healthHeartRateReader.canReadHeartRate) {
            onFinished(Result.success(false))
            return
        }
        val generation = bodyMetricsReadGeneration
        val intervals =
            workouts
                .filterNot { it.hasSensorHeartRate }
                .associate { it.id to it.intervals.toList() }
        if (intervals.isEmpty()) {
            onFinished(Result.success(false))
            return
        }
        healthHeartRateReader.readWorkouts(intervals, afterTime) { result ->
            if (
                isDestroyed ||
                    repository.data.bodyMetricsEnabled != true ||
                    generation != bodyMetricsReadGeneration
            ) {
                onFinished(Result.success(false))
                return@readWorkouts
            }
            onFinished(
                result.map { summaries ->
                    var changed = false
                    for (workout in repository.data.history) {
                        val summary = summaries[workout.id] ?: continue
                        if (
                            workout.hasSensorHeartRate || intervals[workout.id] != workout.intervals
                        )
                            continue
                        if (workout.appendHeartRates(summary)) changed = true
                    }
                    if (changed) {
                        repository.saveHistory()
                        if (currentScreen == Screen.HOME && route == Route.Root)
                            renderKeepingScroll()
                        else refreshHealthHistory()
                    }
                    changed
                }
            )
        }
    }

    private fun updateHistoryHealthData(automatic: Boolean = false) {
        if (historyHealthReadPending) return
        if (repository.data.bodyMetricsEnabled != true) {
            if (automatic) return
            Toast.makeText(
                    this,
                    "Enable Health Connect integration in Settings",
                    Toast.LENGTH_SHORT,
                )
                .show()
            return
        }
        val today = LocalDate.now().toString()
        val preferences = getSharedPreferences("health-sync", MODE_PRIVATE)
        if (
            automatic &&
                (repository.data.history.isEmpty() ||
                    preferences.getString("lastUpdate", null) == today)
        )
            return
        if (!healthWeightReader.available) {
            if (!automatic)
                Toast.makeText(this, "Health Connect unavailable", Toast.LENGTH_SHORT).show()
            return
        }
        val canReadWeight = healthWeightReader.canReadWeight
        val canReadHeartRate = healthHeartRateReader.canReadHeartRate
        if (!canReadWeight && !canReadHeartRate) {
            if (!automatic) historyHealthPermission.launch(healthReadPermissions())
            return
        }
        val batch = HistoryHealthUpdate(repository.data.history)
        val weights = batch.weights.iterator()
        var readHeartRates = canReadHeartRate && batch.heartRates.isNotEmpty()
        if (automatic && !readHeartRates && (!canReadWeight || !weights.hasNext())) return
        val generation = bodyMetricsReadGeneration
        var weightFailed = false
        var heartRateFailed = false
        var updated = false
        historyHealthReadPending = true
        refreshHealthHistory()
        fun readNext() {
            if (
                isDestroyed ||
                    generation != bodyMetricsReadGeneration ||
                    repository.data.bodyMetricsEnabled != true
            ) {
                historyHealthReadPending = false
                refreshHealthHistory()
                return
            }
            val readWeight = canReadWeight && !weightFailed && weights.hasNext()
            if (!readWeight && !readHeartRates) {
                historyHealthReadPending = false
                refreshHealthHistory()
                if (automatic) {
                    preferences.edit().putString("lastUpdate", today).apply()
                    return
                }
                val message =
                    when {
                        weightFailed || heartRateFailed ->
                            "Some health data unavailable. Try again later."
                        updated -> "Health data updated"
                        else -> "No new health data"
                    }
                Toast.makeText(this, message, Toast.LENGTH_SHORT).show()
                return
            }
            fun onFinished(result: Result<Boolean>) {
                if (result.isFailure) {
                    if (readWeight) weightFailed = true else heartRateFailed = true
                } else if (result.getOrNull() == true) updated = true
                handler.post { readNext() }
            }
            if (readWeight)
                queryWorkoutWeight(weights.next(), refreshHistory = true, onFinished = ::onFinished)
            else {
                readHeartRates = false
                queryWorkoutHeartRates(batch.heartRates, batch.lastHeartRateTime, ::onFinished)
            }
        }
        readNext()
    }

    private fun continueHistoryWorkout(workout: WorkoutSession) {
        if (repository.data.activeWorkout != null) {
            Toast.makeText(this, "Finish or discard the active workout first", Toast.LENGTH_SHORT)
                .show()
        } else {
            if (repository.data.resumeWorkout(workout.id) == null) {
                render()
                return
            }
            repository.saveWorkoutChange()
            ensureWorkoutNotification()
        }
        openActiveWorkout()
    }

    private fun openActiveWorkout() {
        if (repository.data.activeWorkout == null) return
        openScreen(Screen.WORKOUT)
    }

    private fun openScreen(screen: Screen, routineSearch: RoutineSearch = RoutineSearch()) {
        if (screen == Screen.HOME) {
            showHome()
            return
        }
        if (screen != currentScreen || route != Route.Root) {
            previousScreens.add(
                PreviousScreen(
                    currentScreen,
                    route,
                    (content.getChildAt(0) as? ScrollView)?.scrollY ?: 0,
                    routineDraft,
                    historyPage,
                )
            )
        }
        currentScreen = screen
        if (screen == Screen.FOOD) foodScreens.enterLogging()
        if (screen == Screen.EXERCISES) exerciseScreens.restoreSearch()
        if (screen == Screen.RECORDS) records.resetSearch()
        if (screen == Screen.HISTORY) historyPage = 0
        route = Route.Root
        routineDraft = null
        render(routineSearch = routineSearch)
    }

    private fun showHome() {
        previousScreens.clear()
        currentScreen = Screen.HOME
        route = Route.Root
        routineDraft = null
        render()
    }

    private fun navigateBack() {
        if (route == Route.Root) {
            if (
                currentScreen == Screen.WORKOUT &&
                    repository.data.activeWorkout?.exercises?.isEmpty() == true
            ) {
                confirmDiscardWorkout()
                return
            }
            val previous = previousScreens.removeLastOrNull()
            if (previous == null) {
                showHome()
            } else {
                currentScreen = previous.screen
                if (currentScreen == Screen.FOOD && foodScreens.isLogging)
                    foodScreens.enterLogging()
                route = previous.route
                routineDraft = previous.routineDraft
                historyPage = previous.historyPage
                render(previous.scrollY)
            }
            return
        }
        val previousRoute = route
        route =
            when (previousRoute) {
                is Route.ImportRoutine -> previousRoute.returnRoute
                is Route.ExerciseTrend -> previousRoute.returnRoute
                is Route.WorkoutSuggestion ->
                    if (previousRoute.preview) previousRoute.copy(preview = false) else Route.Root
                is Route.ExercisePicker ->
                    when (previousRoute.target) {
                        PickerTarget.ROUTINE -> previousRoute.routineEditor ?: return
                        PickerTarget.HISTORY ->
                            Route.WorkoutHistory(
                                previousRoute.historyWorkoutId ?: return,
                                previousRoute.historyReturnScrollY,
                                editing = true,
                            )
                        PickerTarget.WORKOUT -> Route.Root
                    }
                is Route.Confirm -> Route.Root
                is Route.RoutineEditor -> {
                    routineDraft = null
                    Route.Root
                }
                is Route.WorkoutHistory -> {
                    if (previousRoute.editing) historyEditDraft = null
                    Route.Root
                }
                else -> Route.Root
            }
        if (workoutBehindPicker != null) {
            swapWorkoutPicker(null)
            return
        }
        render(
            restoreScrollY =
                when (previousRoute) {
                    is Route.ImportRoutine -> previousRoute.returnScrollY
                    is Route.Confirm -> previousRoute.returnScrollY
                    is Route.ExercisePicker -> previousRoute.returnScrollY
                    is Route.RoutineEditor -> previousRoute.returnScrollY
                    is Route.WorkoutHistory -> previousRoute.returnScrollY
                    is Route.ExerciseDetail -> previousRoute.returnScrollY
                    is Route.ExerciseHistory -> previousRoute.returnScrollY
                    is Route.ExerciseTrend -> previousRoute.returnScrollY
                    is Route.WorkoutSuggestion ->
                        previousRoute.homeScrollY.takeUnless { previousRoute.preview }
                    else -> null
                },
            routineSearch =
                (previousRoute as? Route.RoutineEditor)?.returnSearch ?: RoutineSearch(),
        )
    }

    private fun startRest(item: WorkoutExercise, set: PlannedSet) {
        val movement = exercise(item.exerciseId) ?: return
        workoutVoice.session.startRest(item, set, movement)
        updateRestBar()
        updateWorkoutNotification(force = true)
        updateTimerVoice()
    }

    private fun updateWorkoutTimer() {
        updateRestBar()
        val workout = repository.data.activeWorkout ?: return
        val elapsed = (workout.durationMillis() / 1_000).toInt()
        val label = formatWorkoutTime(elapsed)
        timerText?.let { if (it.text.toString() != label) it.text = label }
    }

    private fun subtractRest() {
        if (restEndsAt <= 0L) return
        restEndsAt = max(SystemClock.elapsedRealtime(), restEndsAt - 15_000L)
        updateRestBar()
        updateWorkoutNotification(force = true)
        updateTimerVoice()
    }

    private fun addRest() {
        if (repository.data.activeWorkout == null) return
        workoutVoice.session.addRest()
        updateRestBar()
        updateWorkoutNotification(force = true)
        updateTimerVoice()
    }

    private fun skipRest() {
        if (restEndsAt <= 0L) return
        finishRest()
        updateRestBar()
        updateWorkoutNotification(force = true)
        updateTimerVoice()
    }

    private fun finishRest() {
        if (workoutVoice.session.finishRest()) {
            discardHiddenWorkout()
            // Rest can expire while a screen is being built; bind the new timer after rendering.
            handler.post {
                if (!isDestroyed && currentScreen == Screen.WORKOUT && route == Route.Root) {
                    render(restoreScrollY = (content.getChildAt(0) as? ScrollView)?.scrollY)
                }
            }
        }
    }

    private fun updateRestBar() {
        if (!::restBar.isInitialized) return
        val workoutId = repository.data.activeWorkout?.id
        if (workoutId == null) restEndsAt = 0L
        val now = SystemClock.elapsedRealtime()
        if (restEndsAt > 0L && restEndsAt <= now) {
            finishRest()
            playCue()
            updateWorkoutNotification(force = true)
        }
        val resting = restEndsAt > now
        val onWorkout = workoutId != null && currentScreen == Screen.WORKOUT && route == Route.Root
        if (!resting && !onWorkout) {
            restBar.visibility = View.GONE
            return
        }
        restBar.isClickable = !onWorkout
        restBar.bind(
            if (resting) formatRestTime(((restEndsAt - now + 999L) / 1_000L).toInt()) else null,
            onWorkout &&
                (workoutVoice.fakeHeartRate != null ||
                    workoutVoice.heartRate.detectedWorkoutId == workoutId),
            workoutVoice.displayBpm(now),
        )
        restBar.visibility = View.VISIBLE
    }

    private fun updateWorkoutScaleScan() {
        val workout = repository.data.activeWorkout
        workoutScaleReader.update(
            repository.data.craneScale,
            workoutForeground &&
                currentScreen == Screen.WORKOUT &&
                route == Route.Root &&
                workout?.exercises?.any(liveWorkoutMeasurement::isLive) == true,
        )
    }

    private fun hasMicrophonePermission(): Boolean =
        ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED

    internal fun onTimerVoiceCommand(target: Long) {
        // LEGACY: Manual taps may replace a running timer; voice targets that timer until stopped.
        val current = visibleVoiceTimerTarget()
        if (current != null && current.setId == target && hasMicrophonePermission()) {
            // Use the same start/stop action as a tap, including rest and set bookkeeping.
            voiceTimerButtons[current.setId]?.performClick()
        }
    }

    // LEGACY: Visible workouts retain their UI actions, including live-scale and field handling.
    // The service applies commands to shared workout state when this screen is not resumed.
    internal fun onWorkoutVoiceCommand(command: VoiceCommand, target: WorkoutVoiceTarget) {
        val current = visibleWorkoutVoiceTarget() ?: return
        if (!hasMicrophonePermission()) return
        when (command) {
            VoiceCommand.TIME -> {
                if (target.timer != null && target.timer == current.timer) {
                    onTimerVoiceCommand(target.timer.setId)
                }
            }
            VoiceCommand.SKIP -> {
                if (target.restEndsAt != null && target.restEndsAt == current.restEndsAt) {
                    skipRest()
                    playCue()
                }
            }
            VoiceCommand.DONE -> {
                if (target.done == null || target.done != current.done) return
                val done = voiceDoneButtons[target.done.setId] ?: return
                if (done.isChecked) {
                    if (activeHoldPlannedSetId != target.done.setId) return
                    stopActiveHold()
                } else {
                    done.performClick()
                }
                if (done.isChecked) playCue(checkmarkCueId)
            }
        }
        updateTimerVoice()
    }

    private fun visibleVoiceTimerTarget(): VoiceTimerTarget? = visibleWorkoutVoiceTarget()?.timer

    internal fun visibleWorkoutVoiceTarget(includeManual: Boolean = false): WorkoutVoiceTarget? {
        if (
            !activityResumed ||
                (!includeManual && !workoutVoice.session.enabled) ||
                !::content.isInitialized ||
                !window.decorView.hasWindowFocus() ||
                currentScreen != Screen.WORKOUT ||
                route != Route.Root ||
                drawerLayout.isDrawerVisible(GravityCompat.START)
        )
            return null
        val viewport = Rect()
        if (!content.getGlobalVisibleRect(viewport)) return null
        val visible =
            voiceTimerCards
                .filterValues { card ->
                    val bounds = Rect()
                    card.isShown && card.getGlobalVisibleRect(bounds) && bounds.intersect(viewport)
                }
                .keys
        val active = activeHoldWorkoutExerciseId?.let { exerciseId ->
            activeHoldPlannedSetId?.let { VoiceTimerTarget(exerciseId, it) }
        }
        val workout = repository.data.activeWorkout ?: return null
        val timer =
            voiceTimerTarget(
                    workout,
                    repository.data.exercises,
                    visible,
                    repository.data.craneScale != null,
                    active,
                    selectedRounds = workoutVoice.session.selectedRounds,
                )
                ?.takeIf { liveWorkoutMeasurement.active == null }
                ?.takeIf { voiceTimerButtons[it.setId]?.isShown == true }
        val doneActive =
            liveWorkoutMeasurement.active?.let { VoiceTimerTarget(it.item.id, it.set.id) } ?: active
        val done =
            voiceTimerTarget(
                    workout,
                    repository.data.exercises,
                    visible,
                    repository.data.craneScale != null,
                    doneActive,
                    timersOnly = false,
                    selectedRounds = workoutVoice.session.selectedRounds,
                )
                ?.takeIf { voiceDoneButtons[it.setId]?.isShown == true }
        val rest = restEndsAt.takeIf { it > SystemClock.elapsedRealtime() }
        return WorkoutVoiceTarget(timer, done, rest).takeIf {
            timer != null || done != null || rest != null
        }
    }

    private fun updateTimerVoice() {
        if (isDestroyed || !activityResumed || !::workoutVoice.isInitialized) return
        if (!repository.data.debugMode) workoutVoice.fakeHeartRate = null
        if (
            repository.data.activeWorkout?.completedAt != null ||
                repository.data.activeWorkout == null
        ) {
            workoutVoice.fakeHeartRate = null
            WorkoutVoiceService.stop()
            return
        }
        val headset =
            repository.data.mediaControlsEnabled &&
                WorkoutControl.COMPLETE in repository.data.mediaButtons
        val visible = visibleWorkoutVoiceTarget(includeManual = headset)
        visible?.done?.let { workoutVoice.session.preferredExerciseId = it.exerciseId }
        val target = visible?.takeIf { workoutVoice.session.enabled }
        workoutVoice.foregroundTarget = target
        // Timers need a foreground service even when voice is off or microphone access is denied.
        WorkoutVoiceService.start(this, workoutVoice)
        WorkoutVoiceService.current?.refresh()
        if (target != null && !hasMicrophonePermission()) {
            if (
                !voicePermissionAsked &&
                    packageManager.hasSystemFeature(PackageManager.FEATURE_MICROPHONE)
            ) {
                voicePermissionAsked = true
                microphonePermission.launch(Manifest.permission.RECORD_AUDIO)
            }
            return
        }
    }

    private fun onWorkoutScaleReading(atMillis: Long, kilograms: Double) {
        val change =
            liveWorkoutMeasurement.read(
                atMillis,
                kilograms,
                allowStart = activeHoldWorkoutExerciseId == null,
            )
        liveGraphs.forEach { it.showReading(kilograms) }
        if (change == null) return
        applyLiveMeasurementChange(change)
    }

    private fun applyLiveMeasurementChange(change: LiveWorkoutMeasurement.Change) {
        refreshLiveSetTime(change.pull.set)
        if (change.started) {
            progressionViews[change.pull.item.id]?.refresh()
            restEndsAt = 0L
            updateRestBar()
        } else {
            if (change.completed) {
                startRest(change.pull.item, change.pull.set)
            }
            render(restoreScrollY = (content.getChildAt(0) as? ScrollView)?.scrollY)
        }
        repository.save()
        updateWorkoutNotification(force = true)
    }

    private fun refreshLiveSetTime(set: PlannedSet) {
        updatingHoldTimer = true
        liveTimeViews[set.id]?.let { view ->
            view.isEnabled = liveWorkoutMeasurement.active?.set?.id != set.id
            val value = formatExerciseTime(set.actualHoldSeconds ?: 0)
            if (view.text.toString() != value) view.setText(value)
        }
        updatingHoldTimer = false
    }

    private fun isActiveHold(item: WorkoutExercise, set: PlannedSet): Boolean =
        activeHoldWorkoutExerciseId == item.id && activeHoldPlannedSetId == set.id

    private fun startInlineHold(
        item: WorkoutExercise,
        set: PlannedSet,
        amount: EditText,
        button: ImageButton,
        done: CheckBox,
    ) {
        liveWorkoutMeasurement.interrupt()?.let { refreshLiveSetTime(it.pull.set) }
        stopActiveHold()
        if (done.isChecked) done.isChecked = false
        workoutVoice.session.startHold(item, set)
        updateRestBar()
        holdTimerText = amount
        holdTimerButton = button
        holdDoneCheckBox = done
        updatingHoldTimer = true
        amount.setText(formatExerciseTime(set.activeHoldSeconds))
        updatingHoldTimer = false
        amount.isEnabled = false
        button.setImageResource(R.drawable.ic_timer_stop)
        button.contentDescription = button.contentDescription.toString().replace("Start", "Stop")
        updateTimerVoice()
        repository.save()
        updateWorkoutNotification(force = true)
    }

    private fun stopActiveHold() {
        val itemId = activeHoldWorkoutExerciseId ?: return
        val setId = activeHoldPlannedSetId ?: return
        val elapsed = workoutVoice.session.elapsedHoldSeconds().coerceAtLeast(1)
        val workout =
            repository.data.activeWorkout
                ?: run {
                    clearActiveHold()
                    return
                }
        val item =
            workout.exercises.firstOrNull { it.id == itemId }
                ?: run {
                    clearActiveHold()
                    return
                }
        val plannedSet =
            item.plannedSets.firstOrNull { it.id == setId }
                ?: run {
                    clearActiveHold()
                    return
                }
        plannedSet.actualHoldSeconds = elapsed
        val loggedSet = item.sets.firstOrNull { it.plannedSetId == plannedSet.id }
        val movement = exercise(item.exerciseId)
        if (loggedSet != null && movement != null) {
            syncLoggedSet(loggedSet, plannedSet, movement)
        }
        updatingHoldTimer = true
        holdTimerText?.setText(formatExerciseTime(elapsed))
        updatingHoldTimer = false
        holdTimerText?.isEnabled = true
        holdTimerButton?.apply {
            setImageResource(R.drawable.ic_timer_start)
            contentDescription = contentDescription.toString().replace("Stop", "Start")
        }
        repository.save()
        clearActiveHold()
        if (loggedSet != null && movement != null) {
            supersetCards[item.id]?.logged(item.plannedSets.indexOf(plannedSet))
            startRest(item, plannedSet)
            progressionViews[item.id]?.refresh()
            refreshWorkoutSetStates?.invoke()
        }
        updateWorkoutNotification(force = true)
        updateTimerVoice()
    }

    private fun clearActiveHold() {
        workoutVoice.session.clearHold()
        holdTimerText = null
        holdTimerButton = null
        holdDoneCheckBox = null
    }

    private fun updateHoldTimer() {
        liveWorkoutMeasurement.reconcile()
        liveWorkoutMeasurement.tick(liveMeasurementNow())?.let { change ->
            playCue()
            if (change.completed) applyLiveMeasurementChange(change)
        }
        liveWorkoutMeasurement.active?.let { pull ->
            refreshLiveSetTime(pull.set)
            updateWorkoutNotification()
        }
        val itemId = activeHoldWorkoutExerciseId ?: return
        val setId = activeHoldPlannedSetId ?: return
        val elapsed = workoutVoice.session.elapsedHoldSeconds()
        val elapsedText = formatExerciseTime(elapsed)
        if (holdTimerText?.text?.toString() != elapsedText) {
            updatingHoldTimer = true
            holdTimerText?.setText(elapsedText)
            updatingHoldTimer = false
            updateWorkoutNotification()
        }
        val workout = repository.data.activeWorkout
        val item = workout?.exercises?.firstOrNull { it.id == itemId }
        val plannedSet = item?.plannedSets?.firstOrNull { it.id == setId }
        if (workout == null || item == null || plannedSet == null) {
            clearActiveHold()
            return
        }
        val movement = exercise(item.exerciseId)
        if (!holdCuePlayed && movement != null && elapsed >= plannedSet.holdSeconds) {
            // Don't fire a hidden checkbox listener. Back will bind the completed set.
            discardHiddenWorkout()
            holdCuePlayed = true
            plannedSet.actualHoldSeconds = elapsed
            loggedSetFor(item, plannedSet)?.let { syncLoggedSet(it, plannedSet, movement) }
                // LEGACY: Failure sets still mark done at the goal while continuing to run.
                ?: workout.addLoggedSet(item, loggedSetFrom(plannedSet, movement))
            repository.save()
            completingHoldAutomatically = true
            holdDoneCheckBox?.isChecked = true
            completingHoldAutomatically = false
            playCue()
        }
        if (elapsed >= plannedSet.holdSeconds && plannedSet.type != SetType.FAILURE) {
            stopActiveHold()
            if (workoutVoice.session.startFollowingCardio(item, plannedSet)) {
                if (currentScreen == Screen.WORKOUT && route == Route.Root) {
                    render(restoreScrollY = (content.getChildAt(0) as? ScrollView)?.scrollY)
                    activeHoldPlannedSetId?.let(workoutSetRows::get)?.doOnPreDraw { row ->
                        val bounds = Rect()
                        row.getDrawingRect(bounds)
                        row.requestRectangleOnScreen(bounds, true)
                    }
                }
                updateWorkoutNotification(force = true)
                updateTimerVoice()
            }
        }
    }

    private fun playCue(soundId: Int = completionCueId, priority: Int = 1): Int {
        val settings = repository.data
        if (settings.vibrationCuesEnabled) vibrateWorkoutCue()
        if (!settings.soundCuesEnabled) return 0
        handler.removeCallbacks(releaseCueAudioFocus)
        cueAudioManager.requestAudioFocus(cueAudioFocusRequest)
        // LEGACY: Timer and checkmark sounds keep normal priority beside record fanfares.
        val streamId = cueSounds.play(soundId, 1f, 1f, priority, 0, 1f)
        handler.postDelayed(releaseCueAudioFocus, 1_200L)
        return streamId
    }

    private fun completeWorkoutSet(
        item: WorkoutExercise,
        plannedSet: PlannedSet,
        movement: Exercise,
        workout: WorkoutSession,
        editingHistory: Boolean = false,
    ) {
        if (!editingHistory && liveWorkoutMeasurement.isLive(item)) {
            liveWorkoutMeasurement.stopForManualCompletion(plannedSet, liveMeasurementNow())?.let {
                refreshLiveSetTime(it.pull.set)
            }
        }
        if (isActiveHold(item, plannedSet) && !completingHoldAutomatically) stopActiveHold()
        val loggedSet = loggedSetFor(item, plannedSet)
        if (loggedSet == null) {
            workout.addLoggedSet(item, loggedSetFrom(plannedSet, movement, workout.completedAt))
        } else {
            syncLoggedSet(loggedSet, plannedSet, movement)
        }
        // LEGACY: Manual completion still starts rest without scheduling a cardio continuation.
        if (!editingHistory && !completingHoldAutomatically) startRest(item, plannedSet)
    }

    // LEGACY: Set completion only scrolls down when all following rows are clipped or hidden.
    private fun revealNextWorkoutSet(completedSetId: Long) {
        if (currentScreen != Screen.WORKOUT || route != Route.Root) return
        val scroll = content.getChildAt(0) as? ScrollView ?: return
        // Wait for the rest bar and any restored scroll position to settle before measuring rows.
        scroll.doOnPreDraw {
            if (content.getChildAt(0) !== scroll) return@doOnPreDraw
            val sets =
                repository.data.activeWorkout?.exercises?.exerciseBlocks()?.flatMap { block ->
                    block.setsInOrder().map { it.second }
                } ?: return@doOnPreDraw
            val completedIndex = sets.indexOfFirst { it.id == completedSetId }
            if (completedIndex < 0) return@doOnPreDraw
            val followingRows =
                sets.drop(completedIndex + 1).mapNotNull {
                    workoutSetRows[it.id]?.takeIf { row -> row.isShown }
                }
            val viewport = Rect()
            if (!scroll.getLocalVisibleRect(viewport)) return@doOnPreDraw
            fun bounds(row: View) =
                Rect().also {
                    row.getDrawingRect(it)
                    scroll.offsetDescendantRectToMyCoords(row, it)
                }
            if (
                followingRows.any { row ->
                    val rect = bounds(row)
                    rect.top >= viewport.top && rect.bottom <= viewport.bottom
                }
            )
                return@doOnPreDraw
            val next = followingRows.firstOrNull() ?: return@doOnPreDraw
            val distance = bounds(next).bottom - viewport.bottom
            if (distance > 0) scroll.scrollBy(0, distance)
        }
        scroll.invalidate()
    }

    private fun completeNotificationSet(intent: Intent) {
        val ids = intent.data?.pathSegments ?: return
        if (ids.size != 3) return
        val workoutId = ids[0].toLongOrNull() ?: return
        val itemId = ids[1].toLongOrNull() ?: return
        val setId = ids[2].toLongOrNull() ?: return
        val workout = repository.data.activeWorkout?.takeIf { it.id == workoutId } ?: return
        val item = workout.exercises.firstOrNull { it.id == itemId } ?: return
        val plannedSet = item.plannedSets.firstOrNull { it.id == setId } ?: return
        if (loggedSetFor(item, plannedSet) != null) return
        val movement = exercise(item.exerciseId) ?: return
        completeWorkoutSet(item, plannedSet, movement, workout)
        repository.save()
        render(restoreScrollY = (content.getChildAt(0) as? ScrollView)?.scrollY)
        updateWorkoutNotification(force = true)
    }

    private fun createWorkoutNotificationChannel() {
        val manager = getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(
            NotificationChannel(
                    WORKOUT_NOTIFICATION_CHANNEL,
                    "Active workout",
                    NotificationManager.IMPORTANCE_LOW,
                )
                .apply {
                    description = "Current exercise, set, and rest timer"
                    setShowBadge(false)
                    lockscreenVisibility = Notification.VISIBILITY_PUBLIC
                }
        )
    }

    private fun ensureWorkoutNotification() {
        if (restoringBackup) return
        if (repository.data.activeWorkout == null) return
        if (
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) ==
                PackageManager.PERMISSION_GRANTED
        ) {
            updateWorkoutNotification(force = true)
        } else {
            notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    private fun updateWorkoutNotification(force: Boolean = false) {
        if (isDestroyed) return
        if (WorkoutVoiceService.currentRuntime === workoutVoice) {
            WorkoutVoiceService.current?.refresh()
            return
        }
        // LEGACY: Keep activity-owned notifications for paused workouts or service start failures.
        val manager = getSystemService(NotificationManager::class.java)
        val workout = repository.data.activeWorkout
        if (workout == null) {
            lastWorkoutNotification = ""
            handler.removeCallbacks(refreshWorkoutNotification)
            manager.cancel(WORKOUT_NOTIFICATION_ID)
            return
        }
        if (
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) !=
                PackageManager.PERMISSION_GRANTED
        )
            return

        val livePull = liveWorkoutMeasurement.active
        val active =
            workout.exercises.firstNotNullOfOrNull { item ->
                val index =
                    item.plannedSets.indexOfFirst {
                        isActiveHold(item, it) || livePull?.set?.id == it.id
                    }
                if (index >= 0) Triple(item, item.plannedSets[index], index) else null
            }
        val current =
            workout.exercises.exerciseBlocks().firstNotNullOfOrNull { block ->
                if (block.roundCount == 0) Triple(block.first(), null, 0)
                else
                    block.nextPending(workoutVoice.session.selectedRounds)?.let { (item, set) ->
                        Triple(item, set, item.plannedSets.indexOf(set))
                    }
            }
        val fallback = workout.exercises.lastOrNull()?.let { Triple(it, null, it.plannedSets.size) }
        val (item, plannedSet, setIndex) = active ?: current ?: fallback ?: Triple(null, null, 0)
        val movement = item?.let { exercise(it.exerciseId) }
        val title = movement?.name ?: workout.name
        val target =
            if (plannedSet != null && movement != null) {
                plannedSet.notificationValues(movement).joinToString(" × ")
            } else null
        val setText =
            when {
                item == null -> "Add an exercise to continue"
                item.plannedSets.isEmpty() -> "Add a set to continue"
                plannedSet != null -> "Set ${setIndex + 1} of ${item.plannedSets.size} · $target"
                else -> "All ${workout.setCount()} sets done"
            }
        val restSeconds =
            ((restEndsAt - SystemClock.elapsedRealtime() + 999L) / 1_000L).toInt().coerceAtLeast(0)
        val holdSeconds =
            if (livePull != null) {
                livePull.set.actualHoldSeconds ?: 0
            } else if (activeHoldWorkoutExerciseId != null) {
                workoutVoice.session.elapsedHoldSeconds()
            } else 0
        val detail =
            when {
                restSeconds > 0 ->
                    "$setText · Rest ${formatRestTime(restSeconds, showSecondsUnit = true)}"
                activeHoldWorkoutExerciseId != null || livePull != null ->
                    "$setText · Hold ${formatExerciseTime(holdSeconds, showSecondsUnit = true)}"
                else -> setText
            }
        val canComplete =
            item != null &&
                plannedSet != null &&
                movement != null &&
                loggedSetFor(item, plannedSet) == null
        val state = "${workout.id}|${item?.id}|${plannedSet?.id}|$canComplete|$title|$detail"
        if (!force && state == lastWorkoutNotification) return
        // Android drops rapid notification updates; coalesce edits and completion refreshes.
        val now = SystemClock.elapsedRealtime()
        val delay = 300L - (now - lastWorkoutNotificationAt)
        handler.removeCallbacks(refreshWorkoutNotification)
        if (delay > 0) {
            handler.postDelayed(refreshWorkoutNotification, delay)
            return
        }
        lastWorkoutNotification = state
        lastWorkoutNotificationAt = now

        val openApp =
            PendingIntent.getActivity(
                this,
                0,
                Intent(this, MainActivity::class.java)
                    .setAction(ACTION_OPEN_WORKOUT)
                    .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
        val notification =
            NotificationCompat.Builder(this, WORKOUT_NOTIFICATION_CHANNEL)
                .setSmallIcon(R.drawable.ic_workout_notification)
                .setContentTitle(title)
                .setContentText(detail)
                .setStyle(NotificationCompat.BigTextStyle().bigText(detail))
                .setContentIntent(openApp)
                .setCategory(NotificationCompat.CATEGORY_PROGRESS)
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
                .setWhen(System.currentTimeMillis() - workout.durationMillis())
                .setUsesChronometer(restSeconds == 0)
        if (restSeconds > 0) {
            notification
                .addAction(0, "−15s", restAction(ACTION_SUBTRACT_REST, 1))
                .addAction(0, "+15s", restAction(ACTION_ADD_REST, 2))
                .addAction(0, "Skip", restAction(ACTION_SKIP_REST, 3))
        } else if (canComplete) {
            val completeSet =
                PendingIntent.getBroadcast(
                    this,
                    4,
                    Intent(ACTION_COMPLETE_SET)
                        .setPackage(packageName)
                        .setData(
                            Uri.parse(
                                "lofit://complete-set/${workout.id}/${item?.id}/${plannedSet?.id}"
                            )
                        ),
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
                )
            notification.addAction(0, "Complete Set", completeSet)
        }
        manager.notify(WORKOUT_NOTIFICATION_ID, notification.build())
    }

    private fun restAction(action: String, requestCode: Int): PendingIntent =
        PendingIntent.getBroadcast(
            this,
            requestCode,
            Intent(action).setPackage(packageName),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

    private fun exercise(id: Long): Exercise? =
        repository.data.exercises.firstOrNull { it.id == id }
            ?: routineImport?.draft?.catalog?.get(id)

    private fun loggedSetFor(item: WorkoutExercise, plannedSet: PlannedSet): LoggedSet? =
        item.sets.firstOrNull { it.plannedSetId == plannedSet.id }

    private fun formatDuration(milliseconds: Long): String =
        formatWorkoutTime((milliseconds / 1_000).toInt())
}
