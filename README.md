# Lofit

Lofit is a native fitness tracker for **Android 14+ (API 34)**. Plan workouts,
log sets and meals, and track your progress over time. Your data stays on your
device unless you choose to share or export it. All features work offline and
without an account.

Download `lofit-<version>.apk` from [GitHub Releases](https://github.com/Bios-Marcel/lofit/releases/latest)
for most phones (ARM64). Choose `lofit-<version>-arm32.apk` if your phone runs
32-bit Android.

<p align="center">
  <a href="docs/screenshots/home.png"><img src="docs/screenshots/home.png" width="32%" alt="Home calendar with heart rate zones above the four default tiles"></a>
  <a href="docs/screenshots/workout.png"><img src="docs/screenshots/workout.png" width="32%" alt="Upper body workout with a new bench press record and a running rest timer"></a>
  <a href="docs/screenshots/insights.png"><img src="docs/screenshots/insights.png" width="32%" alt="Four weeks of training frequency, muscle balance and weekly cardio goals"></a>
</p>

## Features

Home starts with Routines, Meal Tracking, Insights and History. In
**Settings → Home screen**, choose up to four tiles. Press and hold a
tile’s handle, then drag it to change the order.

### Exercises and routines

* **Exercise library** — Search over 400 built-in exercises by name or muscle.
  Filter by recent or custom exercises, see personal bests, and choose male or
  female illustrations.
* **Custom exercises** — Add a picture, choose primary and secondary muscles
  and track reps or time. Mark movements as weighted, one-sided or cardio.
* **Routines** — Plan exercise order, sets, weights, reps, holds and rest
  periods. Preview the estimated duration and see which muscles you'll train.
  One primary muscle earns full set credit. Multiple primary muscles earn 75%
  each. Secondary muscles earn 25% each.
  Swipe the muscle maps to see each muscle's share of the work.
* **Find a routine** — **Recent** lists routines by their last completed
  workout, newest first. If nothing matches, search includes all saved
  routines. Choose **All** to browse them anytime.
* **Previous results** — Start with the latest weights, reps, hold times and
  notes while keeping the routine's set count. Use tags to keep variants of
  the same exercise separate.
* **Suggested workouts** — Opt in to get suggestions based on exercises
  you've done nearby or on the same Wi-Fi. Pick muscles on the map, adjust
  how far back to look and set a limit on the number of sets.

<p align="center">
  <a href="docs/screenshots/exercises.png"><img src="docs/screenshots/exercises.png" width="32%" alt="Recent exercises with illustrations, target muscles and best sets"></a>
  <a href="docs/screenshots/routines.png"><img src="docs/screenshots/routines.png" width="32%" alt="Recent routines with a time estimate and muscle maps for Legs and core"></a>
  <a href="docs/screenshots/history.png"><img src="docs/screenshots/history.png" width="32%" alt="Workout history showing two personal records and a heart rate graph for a 46-minute session"></a>
</p>

### During a workout

* **Flexible sessions** — Start empty, follow a routine or repeat a past
  workout. Add several exercises at once, drag to reorder them or replace
  the remaining sets of an exercise. Resume an unfinished workout after
  reopening Lofit.
* **Supersets** — Open an exercise’s **⋮ → Superset with…** in a routine or
  workout. Choose a partner from the session or library, set the order and
  choose the rest between rounds. Lofit adds sets to the shorter exercise
  to match. Log both exercises to start rest. Swap or unlink them from the
  superset menu without losing logged sets.
* **Set logging** — Track warm-up, normal and failure sets. Log reps, time
  and weight in kilograms, including added weight or assistance on supported
  bodyweight exercises. Record each side separately. Swipe a set to copy its
  targets to the rows below or delete sets in bulk.
* **Progression** — New installs start with editable targets for reps and
  timed holds, with or without weights. By default, repeat a result twice
  with no more than 14 days between sessions. Each exercise and tag counts
  separately. Open **⋮ → Progression** to override steps, ranges and session
  count. **Exercise** applies across workouts for the current tag.
  In a routine or a workout started from one, **Routine** takes priority
  for that entry alone. In the routine editor, choose **Save routine** to
  keep routine changes. Exercise overrides save immediately.
  For weighted sets, increase all sets together or one at a time per side.
  Apply or undo suggestions in the workout. Warm-ups stay unchanged. After
  two declines or a plateau, Lofit suggests resting the muscle group or
  cutting its sets.
* **Live totals** — See elapsed time, completed sets, volume and new records.
  Add exercise notes and check when you last trained a movement or its
  primary muscles. Add a note for the whole workout when you finish.
* **Rest and hold timers** — Set a default rest, override it per exercise or
  rest after both sides. Adjust or skip rest. Choose vibration and sound
  independently in **Settings → Workouts → Workout cues**. Compare actual hold
  time with the goal. Failure sets keep timing past the goal.
* **Cardio** — Tap the button under **Zone** to choose a target heart rate zone
  from 1 to 5 or clear it. Set a total duration for a cardio-only workout.
  Let consecutive timed intervals start automatically after rest.
* **Lock screen and notifications** — Complete sets and adjust rest without
  opening the app. Edit the current set on the lock screen. To see the controls
  when you lock your phone from another app during a workout, go to **Settings →
  Lock screen controls → Show from other apps** and allow Lofit
  to appear on top in Android settings. **Unlock** returns to the previous
  app. **Open workout** takes you to Lofit. Swipe up to hide the controls
  without unlocking, or turn off **Swipe up to dismiss** in the same settings.
* **[Offline voice commands](docs/VOICE_TIMER.md)** — Turn on voice control
  for the current workout. Say “time” to start or stop a manual timer,
  “done” to finish a set or “skip” to end rest. Commands also work with
  the screen locked. LoFit offers voice training when you turn on commands
  without a saved profile. Manage your profile in **Settings → Workouts →
  Voice controls**. Remove your profile before retraining.
* **Routine updates** — When you finish, choose whether to save changed sets,
  notes and tags to the routine and whether to include new exercises.

### History, records and insights

* **Calendar and history** — Tap a training day to see its workouts. Review
  or edit logged sets and notes, turn a session into a routine or continue
  a workout finished today. Breaks between sessions don't count toward
  training time.
* **Personal records** — Track heaviest weight, highest set volume, most
  reps or longest hold for non-cardio exercises. See a crown and a popup
  for new records. Chart your best sets from one month to all time.
* **Insights** — Compare workouts, active days, muscle balance, nutrition
  averages and body weight over 7 days, 4 weeks or 12 weeks. Choose **Custom**
  to pick a start and end date. Both dates count. See average
  weekly minutes in each heart rate zone across the full range. For workouts
  with logged cardio, Lofit uses measured zone times for the whole workout.
  If those times are unavailable, it uses each logged cardio set’s target
  zone and active time, estimating five seconds per rep for rep-based sets.
  Tap **Goals** on the Cardio chart to set weekly minutes for each zone.
  Leave a field blank to clear its goal.
  Strength rhythm shows how many days you trained strength each week.
  **Strength progress** compares each exercise's top working set in its first
  and latest workouts in the range. Heavier loads rank first, with reps or
  hold time breaking ties. Tags count separately. Matching first and latest
  sets count as unchanged until the fourth session in the range, then as
  stalled. Tap **Details** to see both sets and, for stalled exercises,
  the session count and days between the first and latest workouts.

<p align="center">
  <a href="docs/screenshots/trend.png"><img src="docs/screenshots/trend.png" width="32%" alt="Three months of bench press records for weight and set volume"></a>
  <a href="docs/screenshots/body.png"><img src="docs/screenshots/body.png" width="32%" alt="Body measurement map and latest circumferences in centimeters"></a>
  <a href="docs/screenshots/meals.png"><img src="docs/screenshots/meals.png" width="32%" alt="Daily meal totals with calorie and protein goals and salt and sugar limits"></a>
</p>

### Body measurements and progress photos

* **Circumference** — Select a body part on the map, log dated measurements
  in centimeters and graph changes over time. Compare left and right upper arms,
  forearms, thighs and calves.
* **Photos** — Capture front, side and back views with a self-timer,
  angle guide and first-photo overlay. Turn on **Pose chime** to hear
  a sample at your media volume. The chime repeats when your shoulders
  line up with the first photo for half a second. Hips help when visible.
  Legs can stay out of frame. For the first shot, center your torso.
  Sideways movement has a tolerance of 1.5% of the photo width.
  **Voice hints** tell you which way to move. Left and right are your
  own. In a side pose, move forward or backward along the direction you
  face. Distance hints compare your size in the frame with the first photo.
  Tap **Auto capture** to take one photo on the next match, even with sound
  off. **Take photo** uses the manual timer. Matching runs on your phone.
  Play each sequence at different speeds or export it as an MP4 timelapse.
* **Health** — Open **Blood pressure** to track systolic and diastolic
  readings in mmHg. Enter both numbers and compare their lines on one
  graph. **Resting heart rate** has its own graph in bpm. Enter your pulse
  or tap **Measure** with a paired Bluetooth monitor, then **Use reading**.
  Choose the date and tap **Save measurement**. You can edit or
  delete each blood pressure pair as one reading.

### Meal tracking

* **Food library** — Photograph items, scan nutrition labels or enter values
  by hand. Save package weights, prices and default portions.
* **Recipes and meals** — Combine ingredients into recipes and scale nutrition
  and cost by portion. Log a recipe, a single item or a free meal using
  calories or macros. Edit past meals without changing the saved recipe.
* **Daily goals** — Set calorie and protein goals and salt and sugar limits.
  Check daily totals for carbs, fat, fiber, food weight and cost.
* **Nutrition trends** — See how each nutrient contributes to calories,
  graph several metrics together and compare prices per 100 g of protein
  or 100 kcal.

### Sharing, backups and integrations

* **Workout sharing** — In an active workout, choose **⋮ → Share .workout file**.
  Open the file directly or tap the arrow next to **Start empty workout**
  on Home and choose **Open .workout file**. Preview the plan and start
  with the shared sets or your own last sets.
* **Routine sharing** — In **Routines**, choose **⋮ → Share** on a saved routine
  to send a `.routine` file.
  Open the file directly or from **Routines** to edit it and save a new copy.
  **Merge** suggests an exact name match and lets you pick any saved routine.
  Exercises follow the file order. Saved extras stay after their previous
  match or before the first match. With no matches, extras go at the end.
  Supersets stay together.
  For matching exercises with the same tag, editing a set automatically
  selects that version. Set edits made in **Create new** carry over to
  **Merge**. Check or uncheck individual additions and removals,
  then tap **Save routine**.
* **Backup and restore** — Save your databases, app files, preferences and progress
  photos in a ZIP. This includes Hevy credentials and your saved voice profile.
  LoFit skips caches, speech models and voice runtimes, including those
  from older versions.
  Enter a password to encrypt file contents with AES-256.
  ZIP filenames remain visible. A blank password saves an unencrypted ZIP.
  Restore only backups you trust. Older LoFit backups still import.
* **Health Connect** — Save body weight at the start of a workout and average
  heart rate across training intervals. To show zones beside the calendar heart,
  enter a birth date during onboarding or in **Settings → Profile**, or set
  **Maximum heart rate (bpm)** in your profile. This value overrides the estimate
  for all workouts, including past ones. Clear it to restore automatic estimates.
  Each zone number marks at least ten minutes in that zone in one workout,
  including separate stretches. Zones 1–5 start at 50%, 60%, 70%, 80% and 90%
  of maximum heart rate. Lofit uses the [Tanaka formula](https://pubmed.ncbi.nlm.nih.gov/11153730/)
  for all profiles, calculating 208 − (0.7 × age) with age on the workout date
  and rounding to the nearest whole BPM.
  Lofit refreshes weight and heart rate silently the first
  time you open the app each day. You can also
  use **Update health data** in History. Both add readings newer than the last
  saved workout sample and update averages and zone times for partial workouts.
  Access is optional and read-only.
* **Bluetooth heart rate** — Wear your monitor and select **Settings → Integrations
  → Heart rate monitor → Pair monitor**. Lofit reconnects during workouts and
  shows live BPM above the rest timer and on the lock screen controls. With a
  birth date or maximum heart rate set, the lock screen shows the current zone
  and the set’s target zone with their BPM ranges.
  BPM turns yellow below the set’s target zone and red above it. A dash
  above the rest timer means no recent reading. Workouts with monitor readings
  use them for averages and zones instead of importing heart rate from Health Connect.
* **Bluetooth crane scale** — Connect a WH-C06 to see live weight readings
  and graphs, time weighted holds automatically and view average pull weight.
* **Hevy** — Export each completed workout once using a bearer token.
  Add a refresh token from the same session for automatic renewal.
  This requires internet access.
* **[MCP server](docs/MCP.md)** — Choose which tools can manage routines,
  custom exercises, active workouts, workout history, food items and recipes.
  The server starts off. Choose HTTP, HTTPS or Off separately for localhost,
  private LAN and VPN. HTTPS and API keys are enabled by default.
  Set and edit tool permissions independently for each key.

## Development

The debug APK supports ARM64 phones and x86_64 emulators. Local release builds
default to ARM64. To build both GitHub release APKs, run
`./gradlew :app:assembleRelease -PsplitApksByAbi=true`.
Both APKs share the same R8 `mapping.txt`. Download it from the matching GitHub
release to retrace a crash.

Kotlin uses ktfmt 0.64 (Kotlin style). Zed formats on save with the same version.
To format or check all Kotlin source and Gradle scripts:

```sh
./gradlew spotlessApply
./gradlew spotlessCheck
```

Run the JVM and Android suites with

```sh
./gradlew test
./scripts/test-sharded.py --shards 1
```

Android tests use the `optimized` build (`lofit.app.r8`) with release-mode R8,
the shared keep rules, debug fixtures and JaCoCo coverage. Tests call some
app methods directly, so the build generates extra keep rules for those calls
only in the test target. JVM tests run on the host before R8.

The runner saves test results and `coverage.ec` under `build/reports/sharded-tests/`.
To generate Gradle coverage reports with one emulator connected, run

```sh
./gradlew :app:createOptimizedUnitTestCoverageReport :app:createOptimizedAndroidTestCoverageReport
```

Reports are in `app/build/reports/coverage/test/optimized/` and
`app/build/reports/coverage/androidTest/optimized/connected/`.

This is my first open source project that is PURELY vibecoded. I do NOT read the
code and I do NOT care. It is somewhat of an experiment. UX/UI come first and
there are GUI tests to ensure basic functionality stays stable to a certain
degree.

100% of the code written so far is AI based!

You are free to create issues or contribute though.

