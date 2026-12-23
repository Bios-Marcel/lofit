package lofit

import android.content.ContentValues
import android.database.sqlite.SQLiteDatabase
import androidx.core.database.sqlite.transaction
import java.util.concurrent.atomic.AtomicLong

// The app has one process, with UI drafts and background writers sharing the same sequence.
// Persist the high water mark in the transaction that first makes each ID durable.
private val lastId = AtomicLong()

internal fun newId(): Long = lastId.incrementAndGet()

internal fun SQLiteDatabase.loadIdSequence() {
    val saved = compileStatement("SELECT last_id FROM id_sequence").use { it.simpleQueryForLong() }
    check(saved in 0 until Long.MAX_VALUE) { "Invalid database ID sequence" }
    lastId.accumulateAndGet(saved, ::maxOf)
}

internal fun SQLiteDatabase.saveIdSequence() {
    val current = lastId.get()
    execSQL("UPDATE id_sequence SET last_id = ? WHERE last_id < ?", arrayOf(current, current))
}

internal inline fun <T> SQLiteDatabase.writeData(block: SQLiteDatabase.() -> T): T = transaction {
    block().also { saveIdSequence() }
}

// Bundled exercises have a separate, negative namespace. String.hashCode is specified on
// the JVM and independent of catalog order. Catalog tests check for collisions.
internal fun catalogId(slug: String): Long = -1L - (slug.hashCode().toLong() and 0xffffffffL)

internal fun SQLiteDatabase.updateById(table: String, id: Long, values: ContentValues): Int =
    update(table, values, "id = ?", arrayOf(id.toString()))
