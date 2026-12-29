package lofit

import org.junit.Assert.*
import org.junit.Test

class ExerciseIdTest {
    // Append new IDs to exercise-ids.txt. Mark removed entries "retired" permanently.
    // Includes old string IDs because backups convert those slugs to numeric IDs.
    @Test
    fun bundledIdsAreStableAndNeverReuseRetiredIds() {
        val reserved = mutableMapOf<Long, String>()
        val active = mutableSetOf<Long>()
        val ledger = requireNotNull(javaClass.getResourceAsStream("/exercise-ids.txt"))
        ledger.bufferedReader().useLines { lines ->
            for (line in lines) {
                val fields = line.split(' ')
                val id = fields[0].toLong()
                val slug = fields[1]
                assertEquals(slug, id, catalogId(slug))
                assertNull("ID $id already reserved by ${reserved[id]}", reserved.put(id, slug))
                if (fields.size == 2) active.add(id) else assertEquals("retired", fields[2])
            }
        }
        val catalog = ExerciseCatalog.exercises()
        assertEquals(catalog.size, catalog.map { it.id }.distinct().size)
        for (exercise in catalog) {
            assertTrue(
                "${exercise.name} (${exercise.id}) is unregistered or retired as ${reserved[exercise.id]}",
                active.remove(exercise.id),
            )
        }
        assertTrue("Mark removed IDs retired: ${active.map { reserved[it] }}", active.isEmpty())
    }
}
