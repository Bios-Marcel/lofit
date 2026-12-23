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
