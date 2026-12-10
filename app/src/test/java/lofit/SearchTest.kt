package lofit

import org.junit.Assert.*
import org.junit.Test

class SearchTest {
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
