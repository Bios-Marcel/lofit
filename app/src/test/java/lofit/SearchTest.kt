package lofit

import org.junit.Assert.*
import org.junit.Test

class SearchTest {
    @Test
    fun routineSearchUsesLatestCompletionByIdThenPhraseAndSavedOrder() {
        val unused = Routine(name = "Upper Body A")
        val older = Routine(name = "Upper Body B")
        val newest = Routine(name = "Upper Full Body")
        val partial = Routine(name = "Body Upper")
        val other = Routine(name = "Upper Body C")
        val routines = listOf(partial, unused, older, other, newest)
        val data = AppData()
        fun log(source: Routine?, time: Long) {
            data.history.add(
                WorkoutSession(
                    name = unused.name,
                    startedAt = 0,
                    completedAt = time,
                    sourceRoutine = source,
                )
            )
        }
        log(newest.copy(name = "Original"), 300)
        log(older, 200)
        log(newest, 100)
        log(null, 400)
        log(unused.copy(id = newId()), 500)
        val lastUsed = data.routineLastUsedAt()
        fun search(query: String, recentOnly: Boolean = true) =
            RoutineSearch(query, recentOnly).results(routines, lastUsed).routines

        assertEquals(listOf(newest, older), search(""))
        assertEquals(listOf(newest, older), search("upper body"))
        assertEquals(listOf(newest, older, partial, unused, other), search("", false))
        assertEquals(listOf(newest, older, unused, other, partial), search(" UPPER body ", false))
    }

    @Test
    fun routineSearchFallsBackWhenNoSavedRoutineHasBeenUsed() {
        val routines = listOf(Routine(name = "Push"), Routine(name = "Pull"))
        val results = RoutineSearch().results(routines, emptyMap())
        assertTrue(results.expanded)
        assertEquals(routines, results.routines)
        assertFalse(RoutineSearch().results(emptyList(), emptyMap()).expanded)
    }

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
    fun exerciseSearchMatchesEveryPartialWordIgnoringCase() {
        val exercises = AppData().exercisesByRecency()
        val terms = exercises.associate { it.id to exerciseSearchTerms(it) }
        fun matches(query: String) =
            exercises.searchExercises(query, terms, emptyMap()).map { it.name }

        assertTrue("Barbell Squat" in matches("SqUa BARB"))
        val pushUps = matches("push-up")
        assertTrue("Push-up" in pushUps)
        assertFalse("Weighted Push-up" in pushUps)
    }

    @Test
    fun romanianDeadliftsMatchByImplementAndHipBand() {
        val catalog = ExerciseCatalog.exercises()
        val terms = catalog.associate { it.id to exerciseSearchTerms(it) }
        fun results(query: String) =
            catalog.searchExercises(query, terms, emptyMap()).map { it.id }.sorted()

        val barbell = catalogId("barbell-romanian-deadlift")
        val dumbbell = catalogId("dumbbell-romanian-deadlift")
        val banded = catalogId("hip-banded-romanian-deadlift")
        val exercise = catalog.single { it.id == banded }
        assertTrue(exercise.weighted)
        assertFalse(exercise.asymmetric)
        assertEquals(ExerciseType.REPETITIONS, exercise.type)
        for (query in listOf("Romanian deadlift", "RDL")) {
            assertEquals(listOf(barbell, dumbbell, banded).sorted(), results(query))
            assertEquals(listOf(barbell, banded).sorted(), results("barbell $query"))
            assertEquals(listOf(banded), results("hip banded $query"))
            assertEquals(listOf(dumbbell), results("dumbbell $query"))
        }
    }

    @Test
    fun tibBarCurlsTrackWeightSeparatelyFromBodyweightRaises() {
        val catalog = ExerciseCatalog.exercises()
        val terms = catalog.associate { it.id to exerciseSearchTerms(it) }
        val curls = catalog.single { it.id == catalogId("tibialis-anterior-curls") }
        assertTrue(curls.weighted)
        assertFalse(curls.asymmetric)
        assertEquals(ExerciseType.REPETITIONS, curls.type)
        assertEquals(setOf("Tibialis anterior"), MuscleTargets(curls).primary)
        assertFalse(catalog.single { it.id == catalogId("tibialis-raise") }.weighted)
        for (query in listOf("tib bar", "tibbar", "tibialis anterior curls")) {
            assertEquals(listOf(curls), catalog.searchExercises(query, terms, emptyMap()))
        }
    }

    @Test
    fun commonRowNamesFindExistingMovements() {
        val catalog = ExerciseCatalog.exercises()
        val terms = catalog.associate { it.id to exerciseSearchTerms(it) }
        fun result(query: String) = catalog.searchExercises(query, terms, emptyMap()).single().id
        assertEquals(catalogId("bent-over-two-arm-long-bar-row"), result("landmine row"))
        assertEquals(catalogId("leverage-iso-row"), result("chest-supported machine row"))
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
