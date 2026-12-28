package lofit

internal class RoutineImport(
    val incoming: Routine,
    val catalog: Map<Long, Exercise>,
    suggested: Routine?,
) {
    private val createDraft = incoming.editableCopy()
    private val merges = mutableMapOf<Long, Merge>()
    private val source = incoming.editableCopy()

    var merging = false
        set(value) {
            if (value && !field) applyCreateSetEdits()
            field = value
        }

    // Compare in the same block order as compare(), independent of any card reordering.
    private fun applyCreateSetEdits() {
        val byId = createDraft.exercises.associateBy { it.id }
        source.exercises.exerciseBlocks().flatten().forEachIndexed { index, original ->
            val edited = byId[original.id]?.plannedSets ?: return@forEachIndexed
            if (edited.prescription() == original.plannedSets.prescription()) return@forEachIndexed
            original.plannedSets.replaceWithCopiesOf(edited)
            for (state in merges.values) {
                val row = state.rows[index]
                row.updateImportedSets(edited)
                choose(state, row, true)
            }
        }
    }

    private inner class Merge(val target: Routine) {
        val rows = compare(target.editableCopy())
        val editor = target.copy(exercises = orderedRows(target, rows))
    }

    private var merge: Merge? = null

    init {
        suggested?.let(::select)
    }

    val target
        get() = merge?.target

    val rows
        get() = merge?.rows.orEmpty()

    val editor
        get() = if (merging) merge?.editor ?: createDraft else createDraft

    enum class Change(val label: String) {
        ADD("Add"),
        REMOVE("Remove"),
        EDIT("Edit"),
    }

    class Row(val saved: RoutineExercise?, val imported: RoutineExercise?) {
        var change =
            when {
                saved == null -> Change.ADD
                imported == null -> Change.REMOVE
                saved.copy(plannedSets = imported.plannedSets) != imported ||
                    saved.plannedSets.prescription() != imported.plannedSets.prescription() ->
                    Change.EDIT
                else -> null
            }
            private set

        fun updateImportedSets(sets: List<PlannedSet>) {
            requireNotNull(imported).plannedSets.replaceWithCopiesOf(sets)
            if (change == null) change = Change.EDIT
        }

        var accepted = change != null && imported != null
        val item
            get() =
                if (change == Change.EDIT && accepted) requireNotNull(imported)
                else saved ?: requireNotNull(imported)

        val included
            get() =
                when (change) {
                    Change.ADD -> accepted
                    Change.REMOVE -> !accepted
                    else -> true
                }
    }

    fun select(routine: Routine) {
        merge = merges.getOrPut(routine.id) { Merge(routine) }
    }

    fun choose(row: Row, accepted: Boolean) = choose(requireNotNull(merge), row, accepted)

    private fun choose(state: Merge, row: Row, accepted: Boolean) {
        if (row.change == null || row.accepted == accepted) return
        val items = state.editor.exercises
        val index = items.indexOfFirst { it === row.item }
        val regroup =
            row.change == Change.EDIT &&
                row.saved?.superset != row.imported?.superset &&
                items == orderedRows(state.target, state.rows)
        row.accepted = accepted
        if (regroup) {
            items.clear()
            items.addAll(orderedRows(state.target, state.rows))
        } else if (index >= 0) items[index] = row.item
    }

    // Imported row IDs are regenerated on recreation. Use file order for additions and
    // edits, and persistent saved row IDs for removals.
    private fun Row.selectionKey(index: Int) =
        if (imported == null) requireNotNull(saved).id else -(index + 1L)

    fun selection() =
        rows
            .mapIndexedNotNull { index, row ->
                if (row.accepted) row.selectionKey(index) else null
            }
            .toLongArray()

    fun restoreSelection(keys: Set<Long>) {
        rows.forEachIndexed { index, row ->
            choose(row, row.selectionKey(index) in keys)
        }
    }

    private fun compare(routine: Routine): List<Row> {
        val remaining = routine.exercises.toMutableList()
        // Match repeated movements once each, in order, within the same tag.
        val matches =
            source.editableCopy().exercises.map { item ->
                val index = remaining.indexOfFirst {
                    it.exerciseId == item.exerciseId && it.tag == item.tag
                }
                val saved = if (index >= 0) remaining.removeAt(index) else null
                if (saved == null) item else item.copy(id = saved.id)
            }
        val savedById = routine.exercises.associateBy { it.id }
        val pairs =
            routine.exercises
                .exerciseBlocks()
                .filter { it.size == 2 }
                .associate { pair -> pair.map { it.id } to pair.first().superset }
        // Equivalent pairs have different file IDs. Reuse the saved group so a one-sided
        // change to sets does not break an otherwise unchanged superset.
        val imported =
            matches.exerciseBlocks().flatMap { block ->
                val savedGroup = pairs[block.map { it.id }]
                val group = block.first().superset?.takeIf { block.size == 2 }
                val shared = savedGroup?.takeIf { it.restSeconds == group?.restSeconds } ?: group
                block.map { item -> Row(savedById[item.id], item.copy(superset = shared)) }
            }
        return imported + remaining.map { Row(it, null) }
    }

    val canSave
        get() = !merging || target != null

    private fun orderedRows(saved: Routine, rows: List<Row>): MutableList<RoutineExercise> {
        val positions = saved.exercises.mapIndexed { index, row -> row.id to index }.toMap()
        val savedGroups = saved.exercises.mapNotNull { it.superset }.toSet()
        val importedIds = rows.mapNotNull { it.imported?.id }.toSet()
        val blocks =
            rows
                .map { it.item }
                .exerciseBlocks()
                .filter { block -> block.any { it.id in importedIds } }
                .map { block ->
                    block.toMutableList().apply {
                        if (first().superset in savedGroups) sortBy { positions[it.id] }
                    }
                }
        val blockById = blocks.flatMap { block -> block.map { it.id to block } }.toMap()
        val items = rows.associate { it.item.id to it.item }

        // Keep each run of extras after its previous match. Leading extras go before
        // the first match, or at the bottom if the routines have nothing in common.
        val leading = mutableListOf<RoutineExercise>()
        var previous: MutableList<RoutineExercise>? = null
        for (savedItem in saved.exercises) {
            val block = blockById[savedItem.id]
            if (block == null) {
                (previous ?: leading).add(items.getValue(savedItem.id))
            } else {
                if (previous == null) block.addAll(0, leading)
                previous = block
            }
        }
        val ordered = blocks.flatten().toMutableList()
        if (previous == null) ordered.addAll(leading)
        return ordered
    }

    fun result(): Routine {
        if (!merging || target == null) return createDraft
        val included =
            editor.exercises.filter { item -> rows.none { it.item === item && !it.included } }
        val exercises =
            included.exerciseBlocks().flatMap { block ->
                val first = block.first()
                if (block.size == 1 && first.superset != null) listOf(first.copy(superset = null))
                else block
            }
        return editor.copy(exercises = exercises.toMutableList())
    }

    fun saveIn(data: AppData) {
        check(canSave)
        val result = result()
        val existing = data.exercises.mapTo(mutableSetOf()) { it.id }
        for (item in result.exercises) {
            if (existing.add(item.exerciseId)) data.exercises.add(catalog.getValue(item.exerciseId))
        }
        if (merging) {
            val saved = data.routines.single { it.id == result.id }
            saved.name = result.name
            saved.defaultRestSeconds = result.defaultRestSeconds
            saved.autoStartCardio = result.autoStartCardio
            saved.exercises.clear()
            saved.exercises.addAll(result.exercises)
        } else data.routines.add(result)
    }
}

private fun MutableList<PlannedSet>.replaceWithCopiesOf(sets: List<PlannedSet>) {
    clear()
    sets.mapTo(this) { it.copy() }
}
