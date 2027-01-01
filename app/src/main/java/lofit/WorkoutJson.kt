package lofit

import org.json.JSONStringer

internal fun encodeExercise(exercise: Exercise) = jsonObject { exerciseFields(exercise) }

internal fun JSONStringer.exerciseFields(exercise: Exercise) {
    key("id").value(exercise.id)
    key("name").value(exercise.name)
    key("type").value(exercise.type.name)
    key("asymmetric").value(exercise.asymmetric)
    key("primaryMuscle").value(exercise.primaryMuscle)
    key("secondaryMuscles").value(exercise.secondaryMuscles)
    key("minimumHoldSeconds").value(exercise.minimumHoldSeconds)
    key("weighted").value(exercise.weighted)
    key("cardio").value(exercise.cardio)
    key("liveMeasurement").value(exercise.supportsLiveMeasurement)
    key("custom").value(exercise.custom)
    key("imageResource").value(exercise.imageResource)
    key("imageName").value(exercise.imageName)
    key("imageFile").value(exercise.imageFile)
}

internal fun JSONStringer.routineFields(routine: Routine, includeExerciseOptions: Boolean = true) {
    key("id").value(routine.id)
    key("name").value(routine.name)
    key("defaultRestSeconds").value(routine.defaultRestSeconds)
    key("autoStartCardio").value(routine.autoStartCardio)
    key("exercises").arrayValue {
        routine.exercises.forEach { item ->
            objectValue {
                key("id").value(item.id)
                key("exerciseId").value(item.exerciseId)
                key("restSecondsOverride").value(item.restSecondsOverride)
                key("note").value(item.note)
                item.tag?.let { key("tag").value(it) }
                item.progressionOverride?.let {
                    key("progressionOverride").objectValue { progressionFields(it) }
                }
                if (includeExerciseOptions) {
                    key("manualMeasurement").value(item.manualMeasurement)
                    key("pauseEverySecondSet").value(item.pauseEverySecondSet)
                    putSuperset(item.superset)
                }
                plannedSets(item.plannedSets)
            }
        }
    }
}

internal fun encodeWorkout(workout: WorkoutSession, includeExerciseOptions: Boolean = true) =
    jsonObject {
        workoutFields(workout, includeExerciseOptions)
    }

internal fun JSONStringer.workoutFields(
    workout: WorkoutSession,
    includeExerciseOptions: Boolean = true,
) {
    key("id").value(workout.id)
    workout.demoLabel?.let { key("demoLabel").value(it) }
    key("name").value(workout.name)
    key("note").value(workout.note)
    key("firstSetLoggedTime").value(workout.firstSetLoggedTime)
    if (workout.firstSetLoggedTime != null)
        key("firstSetHoldSeconds").value(workout.firstSetHoldSeconds)
    key("lastSetLoggedTime").value(workout.lastSetLoggedTime)
    workout.startWifiName?.let { key("startWifiName").value(it) }
    workout.startLocation?.let {
        key("latitude").value(it.latitude)
        key("longitude").value(it.longitude)
    }
    key("bodyWeightKg").value(workout.bodyWeightKg?.let(::roundBodyWeight))
    key("averageHeartRateBpm").value(workout.averageHeartRateBpm)
    if (workout.hasSensorHeartRate) key("hasSensorHeartRate").value(true)
    workout.heartRateProgress?.let {
        key("heartRateProgress").objectValue {
            key("lastTime").value(it.lastTime)
            key("lastBpm").value(it.lastBpm)
            key("count").value(it.count)
            key("totalBpm").value(it.totalBpm)
        }
    }
    if (workout.heartRateMillisByBpm.isNotEmpty()) {
        key("heartRateMillisByBpm").objectValue {
            workout.heartRateMillisByBpm.forEach { (bpm, millis) ->
                key(bpm.toString()).value(millis)
            }
        }
    }
    key("sourceRoutine")
    val source = workout.sourceRoutine
    if (source == null) value(null)
    else objectValue { routineFields(source, includeExerciseOptions) }
    key("intervals").arrayValue {
        workout.intervals.forEach { interval ->
            objectValue {
                key("startedAt").value(interval.startedAt)
                key("endedAt").value(interval.endedAt)
            }
        }
    }
    key("defaultRestSeconds").value(workout.defaultRestSeconds)
    key("autoStartCardio").value(workout.autoStartCardio)
    key("voiceCommandsEnabled").value(workout.voiceCommandsEnabled)
    workoutExercises(workout, includeExerciseOptions)
}

internal fun JSONStringer.workoutExercises(
    workout: WorkoutSession,
    includeExerciseOptions: Boolean = true,
) {
    key("exercises").arrayValue {
        workout.exercises.forEach { item ->
            objectValue {
                key("id").value(item.id)
                key("exerciseId").value(item.exerciseId)
                key("restSecondsOverride").value(item.restSecondsOverride)
                key("sourceRoutineExerciseId").value(item.sourceRoutineExerciseId)
                key("note").value(item.note)
                if (item.noteCarriedForward) key("noteCarriedForward").value(true)
                item.tag?.let { key("tag").value(it) }
                if (includeExerciseOptions) {
                    key("manualMeasurement").value(item.manualMeasurement)
                    key("pauseEverySecondSet").value(item.pauseEverySecondSet)
                    putSuperset(item.superset)
                }
                key("previousNote").value(item.previousNote)
                plannedSets(item.plannedSets)
                key("sets").arrayValue { item.sets.forEach { loggedSet(it) } }
            }
        }
    }
}

private fun JSONStringer.plannedSets(sets: List<PlannedSet>) {
    key("plannedSets").arrayValue {
        sets.forEach { set ->
            objectValue {
                key("id").value(set.id)
                key("type").value(set.type.name)
                key("weightKg").value(set.weightKg)
                key("reps").value(set.reps)
                key("holdSeconds").value(set.holdSeconds)
                key("actualHoldSeconds").value(set.actualHoldSeconds)
                set.targetZone?.let { key("targetZone").value(it) }
                set.previousHoldSeconds?.let { key("previousHoldSeconds").value(it) }
                key("side").value(set.side.name)
            }
        }
    }
}

private fun JSONStringer.loggedSet(set: LoggedSet) = objectValue {
    if (set.id != 0L) key("id").value(set.id)
    key("type").value(set.type.name)
    if (set.weightKg != 0.0) key("weightKg").value(set.weightKg)
    if (set.reps != 0) key("reps").value(set.reps)
    if (set.holdSeconds != 0) key("holdSeconds").value(set.holdSeconds)
    key("side").value(set.side.name)
    if (set.completedAt != 0L) key("completedAt").value(set.completedAt)
    set.plannedSetId?.takeIf { it != 0L }?.let { key("plannedSetId").value(it) }
}

internal fun encodeRecords(records: List<ExerciseRecord>) = jsonArray {
    records.forEach { record ->
        objectValue {
            key("set").loggedSet(record.set)
            record.volumeSet?.let { key("volumeSet").loggedSet(it) }
            record.bodyweightRepsSet?.let { key("bodyweightRepsSet").loggedSet(it) }
        }
    }
}

private fun JSONStringer.ruleFields(kind: ProgressionKind, rule: ProgressionRule) {
    key("step").value(rule.step)
    if (kind.weighted) {
        key("minimum").value(rule.minimum)
        key("maximum").value(rule.maximum)
        key("weightStep").value(rule.weightStep)
        key("gradual").value(rule.gradual)
    }
}

internal fun JSONStringer.progressionFields(custom: ProgressionOverride) {
    ruleFields(custom.kind, custom.rule)
    key("kind").value(custom.kind.name)
    key("sessions").value(custom.sessions)
}

private fun JSONStringer.progression(settings: ProgressionSettings) = objectValue {
    key("enabled").value(settings.enabled)
    key("sessions").value(settings.sessions)
    settings.rules.forEach { (kind, rule) -> key(kind.name).objectValue { ruleFields(kind, rule) } }
    key("overrides").arrayValue {
        settings.overrides.forEach { (plan, custom) ->
            objectValue {
                progressionFields(custom)
                key("exerciseId").value(plan.exerciseId)
                plan.tag?.let { key("tag").value(it) }
            }
        }
    }
}

// SQLite stores each setting in a one-element array, including null and scalar values.
internal fun encodeSettings(data: AppData, schema: Int): Map<String, String> = buildMap {
    fun setting(name: String, item: Any?) {
        put(name, jsonArray { value(item) })
    }
    setting("schemaVersion", schema)
    put("homeTiles", jsonArray { arrayValue { data.homeTiles.forEach { value(it.name) } } })
    put(
        "hiddenInsightCards",
        jsonArray { arrayValue { data.hiddenInsightCards.forEach { value(it.name) } } },
    )
    setting("vibrationCuesEnabled", data.vibrationCuesEnabled)
    setting("soundCuesEnabled", data.soundCuesEnabled)
    setting("mediaControlsEnabled", data.mediaControlsEnabled)
    put(
        "mediaButtons",
        jsonArray {
            objectValue {
                data.mediaButtons.forEach { (control, button) ->
                    key(control.name).value(button.name)
                }
            }
        },
    )
    setting("lockScreenControlsEnabled", data.lockScreenControlsEnabled)
    setting("lockScreenSwipeEnabled", data.lockScreenSwipeEnabled)
    setting("lockScreenSleep", data.lockScreenSleep.name)
    setting("lockScreenDimming", data.lockScreenDimming.name)
    put("progression", jsonArray { progression(data.progression) })
    setting("suggestedWorkoutsEnabled", data.suggestedWorkoutsEnabled)
    setting("suggestedWorkoutLookback", data.suggestedWorkoutLookback)
    setting("suggestedWorkoutSets", data.suggestedWorkoutSets)
    setting("debugMode", data.debugMode)
    setting("mcpEnabled", data.mcpEnabled)
    data.mcpNetworks.forEach { (network, mode) -> setting("mcpNetwork_${network.name}", mode.name) }
    setting("mcpAuth", data.mcpAuth)
    setting("mcpPort", data.mcpPort)
    put("mcpPermissions", jsonArray { arrayValue { data.mcpPermissions.forEach { value(it) } } })
    fun scaleSetting(name: String, scale: ScaleDevice?, model: BodyScaleModel? = null) {
        if (scale == null) setting(name, null)
        else
            put(
                name,
                jsonArray {
                    objectValue {
                        key("address").value(scale.address)
                        key("name").value(scale.name)
                        if (model != null) key("model").value(model.name)
                    }
                },
            )
    }
    scaleSetting("craneScale", data.craneScale)
    scaleSetting("bodyScale", data.bodyScale?.device, data.bodyScale?.model)
    data.heartRateSensor?.let {
        put(
            "heartRateSensor",
            jsonArray {
                objectValue {
                    key("address").value(it.address)
                    key("name").value(it.name)
                    key("bonded").value(it.bonded)
                }
            },
        )
    }
    setting("bodyMetricsEnabled", data.bodyMetricsEnabled)
    data.heightCm?.let { setting("heightCm", it) }
    data.birthDate?.let { setting("birthDate", it.toString()) }
    data.maximumHeartRateBpm?.let { setting("maximumHeartRateBpm", it) }
    setting("biologicalGender", data.biologicalGender.name)
    if (data.weeklyCardioGoals.isEmpty()) setting("weeklyCardioGoals", null)
    else
        put(
            "weeklyCardioGoals",
            jsonArray {
                objectValue {
                    data.weeklyCardioGoals.forEach { (zone, minutes) ->
                        key(zone.toString()).value(minutes)
                    }
                }
            },
        )
    setting("onboardingComplete", data.onboardingComplete)
}
