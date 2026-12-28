package lofit

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream
import org.junit.Assert.*
import org.junit.Test

class WorkoutPlanFileCodecTest {
    private val movement =
        Exercise(
            catalogId("hold"),
            "Partner hold",
            ExerciseType.TIMED,
            true,
            "Core",
            "Shoulders",
            weighted = true,
            custom = true,
        )

    private fun workout() =
        WorkoutSession(
            name = "Partner / workout",
            defaultRestSeconds = 45,
            bodyWeightKg = 80.0,
            exercises =
                mutableListOf(
                    WorkoutExercise(
                        exerciseId = movement.id,
                        restSecondsOverride = 30,
                        plannedSets =
                            MutableList(8) {
                                PlannedSet(
                                    weightKg = 2.5,
                                    holdSeconds = 45,
                                    actualHoldSeconds = 12,
                                    side = Side.LEFT,
                                )
                            },
                    )
                ),
        )

    @Test
    fun fileIsGzipJsonAndPreservesFullPlan() {
        val source = workout()
        val file = WorkoutPlanFile.encode(source, listOf(movement))
        assertArrayEquals(
            SharedWorkoutPlan.encode(source, listOf(movement)),
            GZIPInputStream(ByteArrayInputStream(file)).use { it.readBytes() },
        )
        assertTrue(file.size < SharedWorkoutPlan.encode(source, listOf(movement)).size)
        val received = WorkoutPlanFile.decode(ByteArrayInputStream(file))
        assertFalse(received.isRoutine)
        assertEquals(source.name, received.routine.name)
        assertEquals(45, received.routine.defaultRestSeconds)
        assertEquals(8, received.routine.exercises.single().plannedSets.size)
        assertEquals(Side.LEFT, received.routine.exercises.single().plannedSets.first().side)
        assertNull(received.routine.exercises.single().plannedSets.first().actualHoldSeconds)
    }

    @Test
    fun routineFilePreservesPrescriptionAndImportsIndependentCopiesDuringWorkout() {
        val group = Superset(restSeconds = 20)
        val kind = ProgressionKind.WEIGHTED_TIMED
        val row =
            RoutineExercise(
                exerciseId = movement.id,
                tag = "Left",
                note = "Stay still",
                pauseEverySecondSet = true,
                manualMeasurement = true,
                restSecondsOverride = 40,
                superset = group,
                progressionOverride = ProgressionOverride(kind, kind.defaults, 3),
                plannedSets =
                    mutableListOf(
                        PlannedSet(
                            type = SetType.WARMUP,
                            weightKg = 2.5,
                            holdSeconds = 25,
                            side = Side.LEFT,
                            actualHoldSeconds = 12,
                            previousHoldSeconds = 15,
                        )
                    ),
            )
        val local = movement.copy(id = catalogId("local"))
        val other = movement.copy(id = catalogId("other"), name = "New hold")
        val source =
            Routine(
                name = "Partner routine",
                defaultRestSeconds = 45,
                autoStartCardio = false,
                exercises =
                    mutableListOf(row, RoutineExercise(exerciseId = other.id, superset = group)),
            )
        val file = WorkoutPlanFile.encode(source, listOf(movement, other))
        val plan = WorkoutPlanFile.decode(ByteArrayInputStream(file))
        assertTrue(plan.isRoutine)
        val active = workout()
        val data = AppData(exercises = mutableListOf(local), activeWorkout = active)
        repeat(2) { plan.saveRoutineIn(data) }
        assertSame(active, data.activeWorkout)
        assertTrue(data.history.isEmpty())
        assertEquals(2, data.exercises.size)
        val saved = data.routines.first()
        val copy = data.routines.last()
        assertNotEquals(saved.id, copy.id)
        assertNotEquals(saved.exercises.first().id, copy.exercises.first().id)
        assertEquals(source.name, saved.name)
        assertEquals(45, saved.defaultRestSeconds)
        assertFalse(saved.autoStartCardio)
        val first = saved.exercises.first()
        assertEquals(
            row.copy(
                id = first.id,
                exerciseId = local.id,
                plannedSets = first.plannedSets,
                superset = first.superset,
            ),
            first,
        )
        val set = first.plannedSets.single()
        assertEquals(
            row.plannedSets
                .single()
                .copy(id = set.id, actualHoldSeconds = null, previousHoldSeconds = null),
            set,
        )
        set.holdSeconds = 99
        assertEquals(25, copy.exercises.first().plannedSets.single().holdSeconds)
        val second = saved.exercises.last()
        assertEquals(first.superset, second.superset)
        assertEquals(group.restSeconds, second.superset!!.restSeconds)
        assertNotEquals(group.id, second.superset!!.id)
        assertNotEquals(first.superset, copy.exercises.first().superset)
        assertNotEquals(other.id, second.exerciseId)
        assertEquals(other.copy(id = second.exerciseId), data.exercises.last())
    }

    @Test
    fun mergeFollowsFileOrderAndKeepsUnrelatedRowsAndRoutineSettings() {
        val local = movement.copy(id = catalogId("local"))
        val other = movement.copy(name = "Other hold", id = catalogId("other"))
        val savedPair = Superset(restSeconds = 10)
        val first = RoutineExercise(exerciseId = local.id, note = "Old", superset = savedPair)
        val tagged = RoutineExercise(exerciseId = local.id, tag = "Heavy", superset = savedPair)
        val second = RoutineExercise(exerciseId = local.id)
        val target =
            Routine(
                name = "Mine",
                defaultRestSeconds = 90,
                autoStartCardio = false,
                exercises = mutableListOf(first, tagged, second),
            )
        val data = AppData(exercises = mutableListOf(local), routines = mutableListOf(target))
        val pair = Superset(restSeconds = 40)
        val imported =
            RoutineExercise(
                exerciseId = movement.id,
                note = "New",
                restSecondsOverride = 15,
                plannedSets = mutableListOf(PlannedSet(holdSeconds = 32)),
                superset = pair,
            )
        val source =
            Routine(
                name = "Theirs",
                exercises =
                    mutableListOf(
                        imported,
                        RoutineExercise(exerciseId = other.id, superset = pair),
                        RoutineExercise(exerciseId = movement.id, note = "Second"),
                    ),
            )
        val plan = SharedWorkoutPlan(source, listOf(movement, other), isRoutine = true)
        val draft =
            plan.prepareRoutine(data).apply {
                merging = true
                select(target)
            }
        assertEquals(listOf(local), data.exercises)
        draft.saveIn(data)

        assertSame(target, data.routines.single())
        assertEquals("Mine", target.name)
        assertEquals(90, target.defaultRestSeconds)
        assertFalse(target.autoStartCardio)
        assertEquals(4, target.exercises.size)
        val (updated, added, untouched, repeated) = target.exercises
        assertEquals(first.id, updated.id)
        assertEquals(local.id, updated.exerciseId)
        assertEquals("New", updated.note)
        assertEquals(15, updated.restSecondsOverride)
        assertEquals(32, updated.plannedSets.single().holdSeconds)
        assertNotEquals(imported.plannedSets.single().id, updated.plannedSets.single().id)
        assertEquals(data.exercises.last().id, added.exerciseId)
        assertEquals(updated.superset, added.superset)
        assertEquals(40, added.superset!!.restSeconds)
        assertNotEquals(pair.id, added.superset!!.id)
        assertEquals(tagged.copy(superset = null), untouched)
        assertEquals(second.id, repeated.id)
        assertEquals("Second", repeated.note)
    }

    @Test
    fun createSetEditsFollowRepeatedRowsIntoExistingAndNewMergeTargets() {
        fun routine() =
            Routine(
                name = "Pair",
                exercises = MutableList(2) { RoutineExercise(exerciseId = movement.id) },
            )
        val saved = routine()
        val other = routine()
        val data =
            AppData(exercises = mutableListOf(movement), routines = mutableListOf(saved, other))
        val draft =
            SharedWorkoutPlan(routine(), listOf(movement), isRoutine = true).prepareRoutine(data)
        draft.editor.exercises.reverse()
        val sets = draft.editor.exercises.first().plannedSets
        sets.clear()
        sets.add(PlannedSet(holdSeconds = 47, side = Side.LEFT))
        draft.merging = true
        assertEquals(listOf(null, RoutineImport.Change.EDIT), draft.rows.map { it.change })
        assertEquals(saved.exercises.first(), draft.result().exercises.first())
        assertEquals(sets, draft.result().exercises.last().plannedSets)
        draft.choose(draft.rows.last(), false)
        draft.merging = false
        draft.merging = true
        assertEquals(saved, draft.result())
        draft.merging = false
        sets.single().holdSeconds = 55
        draft.merging = true
        assertTrue(draft.rows.last().accepted)
        assertEquals(sets, draft.result().exercises.last().plannedSets)
        draft.select(other)
        draft.saveIn(data)
        assertEquals(sets, other.exercises.last().plannedSets)
        assertEquals(3, saved.exercises.last().plannedSets.size)
    }

    @Test
    fun mergeMovesExtrasWithTheirPreviousMatchAndKeepsImportedOrder() {
        fun row(tag: String) = RoutineExercise(exerciseId = movement.id, tag = tag)
        val saved =
            Routine(
                name = "Mine",
                exercises = mutableListOf(row("A"), row("B"), row("C"), row("D")),
            )
        val (a, b, c, d) = saved.exercises
        val incoming =
            Routine(name = saved.name, exercises = mutableListOf(row("C"), row("New"), row("A")))
        val data = AppData(exercises = mutableListOf(movement), routines = mutableListOf(saved))
        val draft =
            SharedWorkoutPlan(incoming, listOf(movement), isRoutine = true)
                .prepareRoutine(data)
                .apply { merging = true }

        assertEquals(listOf("C", "D", "New", "A", "B"), draft.editor.exercises.map { it.tag })
        assertEquals(listOf(a, b, c, d), saved.exercises)
        draft.choose(draft.rows.single { it.change == RoutineImport.Change.ADD }, false)
        draft.saveIn(data)
        assertEquals(listOf(c, d, a, b), saved.exercises)
    }

    @Test
    fun mergeKeepsConsecutiveExtrasBeforeFirstMatchOrAtBottomWithoutMatches() {
        fun row(tag: String) = RoutineExercise(exerciseId = movement.id, tag = tag)
        val saved = Routine(name = "Mine", exercises = mutableListOf(row("A"), row("B"), row("C")))
        val data = AppData(exercises = mutableListOf(movement), routines = mutableListOf(saved))
        fun mergedTags(vararg tags: String): List<String?> {
            val incoming =
                Routine(name = saved.name, exercises = tags.mapTo(mutableListOf(), ::row))
            val draft =
                SharedWorkoutPlan(incoming, listOf(movement), isRoutine = true)
                    .prepareRoutine(data)
                    .apply { merging = true }
            return draft.result().exercises.map { it.tag }
        }

        assertEquals(listOf("New", "A", "B", "C", "Last"), mergedTags("New", "C", "Last"))
        assertEquals(listOf("New", "Last", "A", "B", "C"), mergedTags("New", "Last"))
    }

    @Test
    fun keepingASavedSupersetMovesBothPartnersToTheImportedPosition() {
        val group = Superset(restSeconds = 15)
        val first = RoutineExercise(exerciseId = movement.id, tag = "First", superset = group)
        val second = RoutineExercise(exerciseId = movement.id, tag = "Second", superset = group)
        val solo = RoutineExercise(exerciseId = movement.id)
        val saved = Routine(name = "Mine", exercises = mutableListOf(first, second, solo))
        val incoming =
            Routine(
                name = saved.name,
                exercises = mutableListOf(solo, second.copy(superset = null)),
            )
        val data = AppData(exercises = mutableListOf(movement), routines = mutableListOf(saved))
        val draft =
            SharedWorkoutPlan(incoming, listOf(movement), isRoutine = true)
                .prepareRoutine(data)
                .apply { merging = true }
        val edit = draft.rows.single { it.saved?.id == second.id }
        draft.choose(edit, false)
        assertEquals(listOf(solo, first, second), draft.result().exercises)
        draft.choose(edit, true)
        val unpaired = draft.result().exercises
        assertEquals(listOf(solo.id, first.id, second.id), unpaired.map { it.id })
        assertTrue(unpaired.all { it.superset == null })
    }

    @Test
    fun mergeCanKeepSavedPrescriptionsAndAddOnlyUnmatchedOccurrences() {
        val local = movement.copy(id = catalogId("local"))
        val saved =
            RoutineExercise(
                exerciseId = local.id,
                tag = "Heavy",
                note = "Slow",
                manualMeasurement = true,
                restSecondsOverride = 75,
                plannedSets = mutableListOf(PlannedSet(holdSeconds = 50)),
            )
        val target = Routine(name = "Mine", exercises = mutableListOf(saved))
        val data = AppData(exercises = mutableListOf(local), routines = mutableListOf(target))
        val pair = Superset(restSeconds = 15)
        val other = RoutineExercise(exerciseId = movement.id, tag = "Light", superset = pair)
        val source = Routine(name = "Mine", exercises = mutableListOf(other))
        val plan = SharedWorkoutPlan(source, listOf(movement), isRoutine = true)
        source.exercises.add(
            RoutineExercise(exerciseId = movement.id, tag = "Heavy", superset = pair)
        )
        source.exercises.add(
            RoutineExercise(exerciseId = movement.id, tag = "Heavy", note = "Extra")
        )
        val draft = plan.prepareRoutine(data).apply { merging = true }
        draft.choose(draft.rows.single { it.saved?.id == saved.id }, false)
        draft.saveIn(data)

        assertEquals(3, target.exercises.size)
        assertEquals(saved, target.exercises[1])
        assertEquals(50, saved.plannedSets.single().holdSeconds)
        assertEquals("Slow", saved.note)
        assertEquals(75, saved.restSecondsOverride)
        assertTrue(saved.manualMeasurement)
        assertEquals("Light", target.exercises.first().tag)
        assertNull(target.exercises.first().superset)
        assertEquals("Extra", target.exercises.last().note)
    }

    @Test
    fun mergeOnlyAppliesAcceptedChangesAndSkipsRejectedCustomMovements() {
        val saved =
            Routine(
                name = "Mine",
                exercises =
                    MutableList(4) { index ->
                        RoutineExercise(exerciseId = movement.id, note = "Local $index")
                    },
            )
        val other = movement.copy(id = catalogId("other"), name = "Other")
        val data = AppData(exercises = mutableListOf(movement), routines = mutableListOf(saved))
        val incoming =
            Routine(
                name = saved.name,
                exercises =
                    mutableListOf(
                        RoutineExercise(exerciseId = movement.id, note = "A"),
                        RoutineExercise(exerciseId = movement.id, note = "B"),
                        RoutineExercise(exerciseId = other.id),
                    ),
            )
        val plan = SharedWorkoutPlan(incoming, listOf(movement, other), isRoutine = true)
        val draft = plan.prepareRoutine(data).apply { merging = true }
        assertEquals(
            listOf("Edit", "Edit", "Add", "Remove", "Remove"),
            draft.rows.map { it.change?.label },
        )
        draft.rows.forEach { draft.choose(it, false) }
        assertEquals(saved, draft.result())
        draft.choose(draft.rows[1], true)
        draft.choose(draft.rows[3], true)
        val preview = draft.result()
        assertEquals(listOf("Local 0", "B", "Local 3"), preview.exercises.map { it.note })
        assertEquals(4, saved.exercises.size)
        assertEquals("Local 1", saved.exercises[1].note)
        draft.merging = false
        assertEquals(incoming.exercises.map { it.note }, draft.result().exercises.map { it.note })
        draft.merging = true
        draft.saveIn(data)
        assertEquals(preview, data.routines.single())
        assertEquals(listOf(movement), data.exercises)
    }

    @Test
    fun matchingSupersetAndSetsIgnoreFileIdsAndStayPairedWhenOnlyOneMemberChanges() {
        val group = Superset(restSeconds = 15)
        val saved =
            Routine(
                name = "Pair",
                exercises =
                    mutableListOf(
                        RoutineExercise(exerciseId = movement.id, tag = "Left", superset = group),
                        RoutineExercise(exerciseId = movement.id, tag = "Right", superset = group),
                    ),
            )
        val data = AppData(exercises = mutableListOf(movement), routines = mutableListOf(saved))
        val plan =
            WorkoutPlanFile.decode(
                ByteArrayInputStream(WorkoutPlanFile.encode(saved, data.exercises))
            )
        val unchanged = plan.prepareRoutine(data).apply { merging = true }
        assertEquals(saved, unchanged.result())
        assertTrue(unchanged.rows.all { it.change == null })
        plan.routine.exercises.last().plannedSets.first().holdSeconds = 90
        val draft = plan.prepareRoutine(data).apply { merging = true }
        assertEquals(listOf(null, "Edit"), draft.rows.map { it.change?.label })
        draft.saveIn(data)
        assertEquals(listOf(group, group), saved.exercises.map { it.superset })
        assertEquals(90, saved.exercises.last().plannedSets.first().holdSeconds)
    }

    @Test
    fun rejectsDamagedFilesAndLimitsCompressedAndExpandedSize() {
        val valid = WorkoutPlanFile.encode(workout(), listOf(movement))
        assertThrows(Exception::class.java) {
            WorkoutPlanFile.decode(ByteArrayInputStream(valid.copyOf(valid.size - 8)))
        }
        assertThrows(Exception::class.java) {
            WorkoutPlanFile.decode(ByteArrayInputStream("{}".toByteArray()))
        }
        assertThrows(IllegalArgumentException::class.java) {
            WorkoutPlanFile.decode(
                ByteArrayInputStream(ByteArray(SharedWorkoutPlan.MAX_BYTES + 1025))
            )
        }
        val output = ByteArrayOutputStream()
        GZIPOutputStream(output).use { it.write(ByteArray(SharedWorkoutPlan.MAX_BYTES + 1) { 32 }) }
        assertThrows(IllegalArgumentException::class.java) {
            WorkoutPlanFile.decode(ByteArrayInputStream(output.toByteArray()))
        }
    }
}
