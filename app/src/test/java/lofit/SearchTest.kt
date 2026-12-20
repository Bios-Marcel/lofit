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
    fun serratusPushUpIsSearchableByEitherName() {
        val exercises = ExerciseCatalog.exercises()
        val terms = exercises.associate { it.id to exerciseSearchTerms(it) }
        val exercise = exercises.single { it.id == "serratus-push-up" }
        assertEquals(ExerciseType.REPETITIONS, exercise.type)
        assertFalse(exercise.weighted)
        for (query in listOf("serratus pushups", "scapular push-up")) {
            assertEquals(listOf(exercise), exercises.searchExercises(query, terms, emptyMap()))
        }
        assertTrue(
            exercises.searchExercises("pushups", terms, emptyMap()).any { it.id == "push-up" }
        )
    }

    @Test
    fun exerciseSearchRanksByRecencyThenWholeNameSubstring() {
        val hang = "dead-hang"
        val romanianDeadlift = "dumbbell-romanian-deadlift"
        val deadlift = "deadlift"
        val exercises =
            ExerciseCatalog.exercises().filter {
                it.id in setOf(romanianDeadlift, deadlift, hang, "barbell-squat")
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
