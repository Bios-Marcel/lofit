package lofit

import android.net.Uri
import android.util.Log
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import java.io.File
import java.time.LocalDate
import java.util.concurrent.Executors

internal class BackupActions(
    private val activity: AppCompatActivity,
    private val flush: () -> Unit,
    private val beforeRestore: () -> Unit,
    private val restoreFailed: () -> Unit,
    private val restored: () -> Unit,
) {
    private val backups by lazy { AppBackup(activity.applicationContext) }
    private val worker = Executors.newSingleThreadExecutor()
    private var progress: AlertDialog? = null

    private val createDocument =
        activity.registerForActivityResult(
            ActivityResultContracts.CreateDocument("application/zip")
        ) {
            it?.let(::write)
        }
    private val openDocument =
        activity.registerForActivityResult(ActivityResultContracts.OpenDocument()) {
            it?.let(::confirmRestore)
        }

    fun create() {
        createDocument.launch("lofit-backup-${LocalDate.now()}.zip")
    }

    fun select() {
        openDocument.launch(
            arrayOf("application/zip", "application/x-zip-compressed", "application/octet-stream")
        )
    }

    fun close() {
        progress?.dismiss()
        worker.shutdown()
    }

    private fun write(uri: Uri) {
        begin("Creating backup…")
        try {
            flush()
        } catch (error: Exception) {
            finish("Backup failed", error)
            return
        }
        worker.execute {
            val result = runCatching {
                val complete = File.createTempFile("lofit-export-", ".zip", activity.cacheDir)
                try {
                    complete.outputStream().use(backups::write)
                    checkNotNull(activity.contentResolver.openOutputStream(uri, "wt")).use { output
                        ->
                        complete.inputStream().use { it.copyTo(output) }
                    }
                } finally {
                    complete.delete()
                }
            }
            activity.runOnUiThread {
                if (activity.isDestroyed || activity.isFinishing) return@runOnUiThread
                result.fold({ finish("Backup saved") }, { finish("Backup failed", it) })
            }
        }
    }

    private fun confirmRestore(uri: Uri) {
        AlertDialog.Builder(activity)
            .setTitle("Restore backup?")
            .setMessage(
                "This replaces the current workouts, meals, goals, and body data with the selected backup."
            )
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Restore") { _, _ -> prepare(uri) }
            .show()
    }

    private fun prepare(uri: Uri) {
        begin("Checking backup…")
        worker.execute {
            val result = runCatching {
                checkNotNull(activity.contentResolver.openInputStream(uri)).use(backups::prepare)
            }
            activity.runOnUiThread {
                if (activity.isDestroyed || activity.isFinishing) {
                    result.getOrNull()?.close()
                    return@runOnUiThread
                }
                result.fold(::apply, { finish("Restore failed", it) })
            }
        }
    }

    private fun apply(backup: AppBackup.PreparedRestore) {
        try {
            beforeRestore()
        } catch (error: Exception) {
            backup.close()
            restoreFailed()
            finish("Restore failed", error)
            return
        }
        progress?.setTitle("Restoring backup…")
        worker.execute {
            val result = runCatching { backup.use(backups::restore) }
            activity.runOnUiThread {
                if (activity.isDestroyed || activity.isFinishing) return@runOnUiThread
                result.fold(
                    {
                        finish("Backup restored")
                        restored()
                    },
                    {
                        restoreFailed()
                        finish("Restore failed", it)
                    },
                )
            }
        }
    }

    private fun begin(title: String) {
        progress = AlertDialog.Builder(activity).setTitle(title).setCancelable(false).show()
    }

    private fun finish(message: String, error: Throwable? = null) {
        if (error != null) Log.w("LoFitBackup", message, error)
        progress?.dismiss()
        progress = null
        Toast.makeText(
                activity,
                message,
                if (error == null) Toast.LENGTH_SHORT else Toast.LENGTH_LONG,
            )
            .show()
    }
}
