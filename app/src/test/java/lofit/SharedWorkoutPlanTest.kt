package lofit

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream
import java.util.zip.ZipException
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class SharedWorkoutPlanTest {
    private val movement =
        Exercise(
            catalogId("remote-id"),
            "Partner hold",
            ExerciseType.TIMED,
            true,
            "Core",
            "Shoulders",
            minimumHoldSeconds = 25,
            custom = true,
            weighted = true,
        )

    private fun workout(): WorkoutSession {
        val sets =
            mutableListOf(
                PlannedSet(
                    type = SetType.WARMUP,
                    weightKg = 2.5,
                    holdSeconds = 25,
                    side = Side.LEFT,
                    actualHoldSeconds = 17,
                ),
                PlannedSet(
                    type = SetType.FAILURE,
                    weightKg = 5.0,
                    holdSeconds = 40,
                    side = Side.RIGHT,
                ),
            )
        return WorkoutSession(
            name = "Together 🏋",
            defaultRestSeconds = 75,
            bodyWeightKg = 81.0,
            exercises =
                mutableListOf(
                    WorkoutExercise(
                        exerciseId = movement.id,
                        restSecondsOverride = 45,
                        pauseEverySecondSet = true,
                        note = "Brace core\nKeep breathing",
                        plannedSets = sets,
                        sets =
                            mutableListOf(
                                LoggedSet(
                                    type = SetType.WARMUP,
                                    weightKg = 2.5,
                                    holdSeconds = 17,
                                    plannedSetId = sets.first().id,
                                )
                            ),
                    )
                ),
        )
    }

    @Test
    fun roundTrip_keepsFullPlanAndCustomExerciseWithoutPersonalData() {
        val source = workout()
        source.exercises.single().apply {
            previousNote = note
            note = ""
        }
        val payload = SharedWorkoutPlan.encode(source, listOf(movement))
        val json = JSONObject(payload.toString(Charsets.UTF_8))
        assertFalse(json.has("bodyWeightKg"))
        assertFalse(json.has("intervals"))
        val plan = SharedWorkoutPlan.decode(payload)
        assertEquals(source.name, plan.routine.name)
        assertEquals(75, plan.routine.defaultRestSeconds)
        val exercise = plan.routine.exercises.single()
        assertEquals("Brace core\nKeep breathing", exercise.note)
        assertEquals(45, exercise.restSecondsOverride)
        assertTrue(exercise.pauseEverySecondSet)
        assertTrue(plan.startIn(AppData()).exercises.single().pauseEverySecondSet)
        assertEquals(2, exercise.plannedSets.size)
        assertNull(exercise.plannedSets.first().actualHoldSeconds)
        assertEquals(Side.LEFT, exercise.plannedSets.first().side)
        assertEquals(SetType.FAILURE, exercise.plannedSets.last().type)
        assertEquals(40, exercise.plannedSets.last().holdSeconds)
        assertEquals(movement, plan.exercises.single())
    }

    @Test
    fun cardioTargetsSurviveSharingHistoryAndRoutineUpdates() {
        val cardio = movement.copy(cardio = true)
        val source = workout()
        val sets = source.exercises.single().plannedSets
        sets.first().targetZone = 2
        sets.last().targetZone = 4
        val plan = SharedWorkoutPlan.decode(SharedWorkoutPlan.encode(source, listOf(cardio)))
        val routine = plan.routine
        val data = AppData(exercises = mutableListOf(cardio), routines = mutableListOf(routine))
        val session = data.workoutFromRoutine(routine)
        val targets = session.exercises.single().plannedSets
        assertEquals(listOf(2, 4), targets.map { it.targetZone })
        assertEquals(2, source.toRoutine().exercises.single().plannedSets.single().targetZone)
        targets.first().targetZone = null
        assertEquals(2, routine.exercises.single().plannedSets.first().targetZone)
        session.routineChanges(data.routines)!!.apply(updateSets = true, includeAdded = false)
        assertEquals(listOf(null, 4), routine.exercises.single().plannedSets.map { it.targetZone })
    }

    @Test
    fun cardioAutoStartSurvivesSharingAndOlderPlansDefaultOn() {
        for (enabled in listOf(false, true)) {
            val source = workout().apply { autoStartCardio = enabled }
            val bytes = SharedWorkoutPlan.encode(source, listOf(movement))
            val plan = SharedWorkoutPlan.decode(bytes)
            assertEquals(enabled, plan.routine.autoStartCardio)
            assertEquals(enabled, plan.startIn(AppData()).autoStartCardio)
            val legacy =
                JSONObject(bytes.toString(Charsets.UTF_8)).apply {
                    remove("autoStartCardio")
                }
            assertTrue(
                SharedWorkoutPlan.decode(legacy.toString().toByteArray()).routine.autoStartCardio
            )
        }
    }

    @Test
    fun transfer_compressesFullPlan() {
        val json = SharedWorkoutPlan.encode(workout(), listOf(movement))
        val compressed = SharedWorkoutPlan.compressForTransfer(json)
        assertTrue(compressed.size < json.size)
        assertArrayEquals(
            json,
            GZIPInputStream(ByteArrayInputStream(compressed)).use { it.readBytes() },
        )
        val expected = SharedWorkoutPlan.decode(json)
        val plan = SharedWorkoutPlan.decodeTransfer(compressed)
        assertEquals(expected.exercises, plan.exercises)
        assertEquals(expected.routine.name, plan.routine.name)
        assertEquals(expected.routine.defaultRestSeconds, plan.routine.defaultRestSeconds)
        val data = AppData(exercises = plan.exercises.toMutableList())
        assertArrayEquals(json, SharedWorkoutPlan.encode(plan.startIn(data), plan.exercises))
    }

    @Test
    fun transfer_rejectsDamagedGzipAndOversizedPayloads() {
        val compressed =
            SharedWorkoutPlan.compressForTransfer(
                SharedWorkoutPlan.encode(workout(), listOf(movement))
            )
        assertThrows(Exception::class.java) {
            SharedWorkoutPlan.decodeTransfer(compressed.copyOf(compressed.size - 8))
        }
        assertThrows(ZipException::class.java) {
            SharedWorkoutPlan.decodeTransfer(SharedWorkoutPlan.encode(workout(), listOf(movement)))
        }
        assertThrows(IllegalArgumentException::class.java) {
            SharedWorkoutPlan.decodeTransfer(ByteArray(SharedWorkoutPlan.MAX_TRANSFER_BYTES + 1))
        }
        val oversized = ByteArray(SharedWorkoutPlan.MAX_BYTES + 1) { 32 }
        val output = ByteArrayOutputStream()
        GZIPOutputStream(output).use { it.write(oversized) }
        assertThrows(IllegalArgumentException::class.java) {
            SharedWorkoutPlan.decodeTransfer(output.toByteArray())
        }
        assertThrows(IllegalArgumentException::class.java) {
            SharedWorkoutPlan.compressForTransfer(oversized)
        }
    }

    @Test
    fun start_usesSharedPrescriptionDespiteReceiverHistoryAndIdCollision() {
        val plan = SharedWorkoutPlan.decode(SharedWorkoutPlan.encode(workout(), listOf(movement)))
        val data = AppData(exercises = mutableListOf(movement.copy(name = "Other movement")))
        data.history.add(
            WorkoutSession(
                name = "Old",
                completedAt = 1,
                exercises =
                    mutableListOf(
                        WorkoutExercise(
                            exerciseId = movement.id,
                            sets =
                                mutableListOf(
                                    LoggedSet(type = SetType.NORMAL, weightKg = 90.0, reps = 1)
                                ),
                        )
                    ),
            )
        )
        val received = plan.startIn(data)
        assertEquals("Brace core\nKeep breathing", received.exercises.single().note)
        assertEquals("Other movement", data.exercises.first().name)
        assertEquals(2, data.exercises.size)
        assertNotEquals(movement.id, received.exercises.single().exerciseId)
        assertEquals(2, received.exercises.single().plannedSets.size)
        assertEquals(2.5, received.exercises.single().plannedSets.first().weightKg, 0.0)
        assertTrue(received.exercises.single().sets.isEmpty())
        assertNull(received.bodyWeightKg)
        assertNull(received.exercises.single().plannedSets.first().actualHoldSeconds)
    }

    @Test
    fun start_reusesEquivalentLocalMovementAndMakesFreshSets() {
        val plan = SharedWorkoutPlan.decode(SharedWorkoutPlan.encode(workout(), listOf(movement)))
        val data = AppData(exercises = mutableListOf(movement.copy(id = catalogId("local-id"))))
        val received = plan.startIn(data)
        assertEquals(1, data.exercises.size)
        assertEquals(catalogId("local-id"), received.exercises.single().exerciseId)
        assertNotEquals(
            plan.routine.exercises.single().plannedSets.first().id,
            received.exercises.single().plannedSets.first().id,
        )
    }

    @Test
    fun startWithLastKnownSets_usesMatchingLocalExerciseAndTagWithSharedFallback() {
        val source = workout()
        val tagged = source.exercises.single().apply { tag = "Wide" }
        source.exercises.add(tagged.copy(tag = "Narrow"))
        val plan = SharedWorkoutPlan.decode(SharedWorkoutPlan.encode(source, listOf(movement)))
        val local = movement.copy(id = catalogId("local-id"))
        val data = AppData(exercises = mutableListOf(local))
        data.history.add(
            WorkoutSession(
                name = "Previous workout",
                completedAt = 1,
                exercises =
                    mutableListOf(
                        WorkoutExercise(
                            exerciseId = local.id,
                            tag = "Wide",
                            sets =
                                mutableListOf(
                                    LoggedSet(
                                        type = SetType.NORMAL,
                                        weightKg = 12.5,
                                        holdSeconds = 32,
                                        side = Side.RIGHT,
                                    )
                                ),
                        )
                    ),
            )
        )

        val shared = plan.startIn(data).exercises.first()
        assertEquals(2, shared.plannedSets.size)
        assertEquals(2.5, shared.plannedSets.first().weightKg, 0.0)

        val (fromHistory, fallback) = plan.startIn(data, useLastKnownSets = true).exercises
        assertEquals(local.id, fromHistory.exerciseId)
        assertEquals(tagged.note, fromHistory.note)
        val set = fromHistory.plannedSets.single()
        assertEquals(SetType.NORMAL, set.type)
        assertEquals(12.5, set.weightKg, 0.0)
        assertEquals(32, set.holdSeconds)
        assertEquals(Side.RIGHT, set.side)
        assertTrue(fromHistory.sets.isEmpty())
        assertEquals(2, fallback.plannedSets.size)
        assertEquals(2.5, fallback.plannedSets.first().weightKg, 0.0)
    }

    @Test
    fun assistedPlanReusesCatalogExerciseAndKeepsNegativeLoad() {
        val data = AppData()
        val pullUp = data.exercises.single { it.id == catalogId("pull-up") }
        val source =
            WorkoutSession(
                name = "Pull day",
                exercises =
                    mutableListOf(
                        WorkoutExercise(
                            exerciseId = pullUp.id,
                            plannedSets = mutableListOf(PlannedSet(weightKg = -15.5)),
                        )
                    ),
            )
        val payload = SharedWorkoutPlan.encode(source, listOf(pullUp))
        val item = SharedWorkoutPlan.decode(payload).startIn(data).exercises.single()
        assertEquals(pullUp.id, item.exerciseId)
        assertEquals(-15.5, item.plannedSets.single().weightKg, 0.0)
        assertEquals(DefaultData.exercises().size, data.exercises.size)
    }

    @Test
    fun cardioSurvivesTransferAndImportWithoutLosingMetadataToLocalMatch() {
        val cardio = movement.copy(cardio = true)
        val payload = SharedWorkoutPlan.encode(workout(), listOf(cardio))
        val plan = SharedWorkoutPlan.decodeTransfer(SharedWorkoutPlan.compressForTransfer(payload))
        assertEquals(cardio, plan.exercises.single())
        val data = AppData(exercises = mutableListOf(movement))
        val received = plan.startIn(data)
        assertEquals(2, data.exercises.size)
        val imported = data.exercises.single { it.id == received.exercises.single().exerciseId }
        assertTrue(imported.cardio)
        assertFalse(data.exercises.single { it.id == movement.id }.cardio)
        assertEquals(cardio.copy(id = imported.id), imported)

        val matching =
            AppData(exercises = mutableListOf(cardio.copy(id = catalogId("local-cardio"))))
        assertEquals(
            catalogId("local-cardio"),
            plan.startIn(matching).exercises.single().exerciseId,
        )
        assertEquals(1, matching.exercises.size)

        val old = JSONObject(payload.toString(Charsets.UTF_8))
        old.getJSONArray("movements").getJSONObject(0).remove("cardio")
        assertEquals(
            movement,
            SharedWorkoutPlan.decode(old.toString().toByteArray()).exercises.single(),
        )
    }

    @Test
    fun multiplePrimariesSurviveSharingAndMatchInAnyOrder() {
        val remote = movement.copy(primaryMuscle = "Core, Chest")
        val local = remote.copy(id = catalogId("local-id"), primaryMuscle = "Chest, Core")
        val plan = SharedWorkoutPlan.decode(SharedWorkoutPlan.encode(workout(), listOf(remote)))
        assertEquals(remote, plan.exercises.single())
        val data = AppData(exercises = mutableListOf(local))
        assertEquals(local.id, plan.startIn(data).exercises.single().exerciseId)
        assertEquals(listOf(local), data.exercises)
    }

    @Test
    fun cardioWithoutPrimaryMuscleSurvivesSharingWhileStrengthStillRequiresOne() {
        val cardio = movement.copy(cardio = true, primaryMuscle = "")
        val payload = SharedWorkoutPlan.encode(workout(), listOf(cardio))
        val plan = SharedWorkoutPlan.decodeTransfer(SharedWorkoutPlan.compressForTransfer(payload))
        assertEquals(cardio, plan.exercises.single())
        val data = AppData(exercises = mutableListOf())
        val received = plan.startIn(data)
        assertEquals(
            cardio.copy(id = received.exercises.single().exerciseId),
            data.exercises.single(),
        )
        val json = JSONObject(payload.toString(Charsets.UTF_8))
        json.getJSONArray("movements").getJSONObject(0).put("cardio", false)
        assertThrows(IllegalArgumentException::class.java) {
            SharedWorkoutPlan.decode(json.toString().toByteArray())
        }
    }

    @Test
    fun start_doesNotReplaceActiveWorkoutOrImportExercises() {
        val plan = SharedWorkoutPlan.decode(SharedWorkoutPlan.encode(workout(), listOf(movement)))
        val data =
            AppData(exercises = mutableListOf(), activeWorkout = WorkoutSession(name = "Mine"))
        assertThrows(IllegalStateException::class.java) { plan.startIn(data) }
        assertEquals("Mine", data.activeWorkout?.name)
        assertTrue(data.exercises.isEmpty())
    }

    @Test
    fun decode_rejectsInvalidVersionReferencesAndNumbers() {
        val bytes = SharedWorkoutPlan.encode(workout(), listOf(movement))
        fun json() = JSONObject(bytes.toString(Charsets.UTF_8))
        assertThrows(IllegalArgumentException::class.java) {
            SharedWorkoutPlan.decode(json().put("version", 2).toString().toByteArray())
        }
        val badReference =
            json().apply { getJSONArray("exercises").getJSONObject(0).put("movement", "missing") }
        assertThrows(IllegalArgumentException::class.java) {
            SharedWorkoutPlan.decode(badReference.toString().toByteArray())
        }
        val badWeight =
            json().apply {
                getJSONArray("exercises")
                    .getJSONObject(0)
                    .getJSONArray("sets")
                    .getJSONObject(0)
                    .put("weight", -100_001)
            }
        assertThrows(IllegalArgumentException::class.java) {
            SharedWorkoutPlan.decode(badWeight.toString().toByteArray())
        }
        assertThrows(IllegalArgumentException::class.java) {
            SharedWorkoutPlan.decode(ByteArray(SharedWorkoutPlan.MAX_BYTES + 1))
        }
    }

    @Test
    fun exerciseWithoutPlan_doesNotShareLoggedSets() {
        val source = workout()
        source.exercises.single().plannedSets.clear()
        val plan = SharedWorkoutPlan.decode(SharedWorkoutPlan.encode(source, listOf(movement)))
        assertTrue(plan.routine.exercises.single().plannedSets.isEmpty())
    }

    @Test
    fun sharedPlanPreservesModifierAndManualChoiceWithoutReusingAnOrdinaryExercise() {
        val exercise =
            Exercise(
                catalogId("live"),
                "Scale pull",
                ExerciseType.TIMED,
                false,
                "Forearms",
                "—",
                weighted = true,
                liveMeasurement = true,
                custom = true,
            )
        val workout =
            WorkoutSession(
                name = "Shared",
                exercises =
                    mutableListOf(
                        WorkoutExercise(exerciseId = exercise.id, manualMeasurement = true)
                    ),
            )
        val shared = SharedWorkoutPlan.decode(SharedWorkoutPlan.encode(workout, listOf(exercise)))
        assertTrue(shared.exercises.single().supportsLiveMeasurement)
        assertTrue(shared.routine.exercises.single().manualMeasurement)
        val data = AppData(exercises = mutableListOf(exercise.copy(liveMeasurement = false)))
        val imported = shared.startIn(data)
        val importedExercise =
            data.exercises.first { it.id == imported.exercises.single().exerciseId }
        assertTrue(importedExercise.supportsLiveMeasurement)
        assertTrue(imported.exercises.single().manualMeasurement)
    }
}
