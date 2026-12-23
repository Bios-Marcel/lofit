package lofit

import org.junit.Assert.*
import org.junit.Test

class SearchTest {
    @Test
    fun foodResultsPlaceBestMatchLastAndKeepPriorityForTies() {
        val names =
            listOf("Hot oat milk", "Oat milk B", "Milk with oats", "Oat milk A", "Oat milk", "Rice")
        assertEquals(names.reversed(), names.foodSearchResults(" ") { it })
        assertEquals(
            listOf("Milk with oats", "Hot oat milk", "Oat milk A", "Oat milk B", "Oat milk"),
            names.foodSearchResults("  OAT milk ") { it },
        )
    }

    @Test
    fun searchQueries() {
        val query = SearchQuery("  BENCH\tchest  ")
        assertTrue(query.matches("Bench press", "Upper chest"))
        assertTrue(SearchQuery(" \n ").matches("Anything"))
        assertTrue(SearchQuery("live weighted").matches("Timed", "Weighted Live measurement"))
        assertTrue(matchesSearchQuery("CURL dumb", "Dumbbell Bicep Curl", "Biceps"))
        assertTrue(matchesSearchQuery("dumb fore", "Dumbbell Bicep Curl", "Forearms"))
        assertTrue(matchesSearchQuery("  dumb   FORE  ", "Dumbbell Bicep Curl", "Forearms"))
        assertTrue(matchesSearchQuery("", "Dumbbell Bicep Curl", "Biceps"))

        assertFalse(query.matches("Bench press", "Triceps"))
        assertFalse(matchesSearchQuery("dumb tri", "Dumbbell Bicep Curl", "Biceps"))
    }

    @Test
    fun seatedHipMachinesUseWeightedRepsAndTargetOppositeMuscleGroups() {
        val exercises = ExerciseCatalog.exercises()
        val terms = exercises.associate { it.id to exerciseSearchTerms(it) }
        fun checkMachine(id: String, muscle: String, vararg queries: String) {
            val machine = exercises.single { it.id == catalogId(id) }
            assertEquals(ExerciseType.REPETITIONS, machine.type)
            assertTrue(machine.weighted)
            assertFalse(machine.asymmetric)
            assertEquals(setOf(muscle), MuscleTargets(machine).primary)
            for (query in queries) {
                assertEquals(
                    query,
                    listOf(machine),
                    exercises.searchExercises(query, terms, emptyMap()),
                )
            }
        }
        checkMachine(
            "hip-abduction-machine",
            "Abductors",
            "outer thigh",
            "seated hip abduction",
            "leg abductor machine",
        )
        checkMachine(
            "hip-adduction-machine",
            "Adductors",
            "inner thigh machine",
            "seated hip adduction",
            "leg adductor machine",
        )
    }

    @Test
    fun serratusPushUpIsSearchableByEitherName() {
        val exercises = ExerciseCatalog.exercises()
        val terms = exercises.associate { it.id to exerciseSearchTerms(it) }
        val exercise = exercises.single { it.id == catalogId("serratus-push-up") }
        assertEquals(ExerciseType.REPETITIONS, exercise.type)
        assertFalse(exercise.weighted)
        for (query in listOf("serratus pushups", "scapular push-up")) {
            assertEquals(listOf(exercise), exercises.searchExercises(query, terms, emptyMap()))
        }
        assertTrue(
            exercises.searchExercises("pushups", terms, emptyMap()).any {
                it.id == catalogId("push-up")
            }
        )
    }

    @Test
    fun exerciseSearchRanksByRecencyThenWholeNameSubstring() {
        val hang = catalogId("dead-hang")
        val romanianDeadlift = catalogId("dumbbell-romanian-deadlift")
        val deadlift = catalogId("deadlift")
        val exercises =
            ExerciseCatalog.exercises().filter {
                it.id in setOf(romanianDeadlift, deadlift, hang, catalogId("barbell-squat"))
            }
        val searchTerms = exercises.associate { it.id to exerciseSearchTerms(it) }

        assertEquals(
            listOf(hang, deadlift, romanianDeadlift),
            exercises.searchExercises("  DEAD Ha  ", searchTerms, emptyMap()).map { it.id },
        )
        assertEquals(
            listOf(romanianDeadlift, hang, deadlift),
            exercises.searchExercises("dead ha", searchTerms, mapOf(romanianDeadlift to 1L)).map {
                it.id
            },
        )
    }
}
