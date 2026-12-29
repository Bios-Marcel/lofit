package lofit

import android.net.Uri
import android.text.InputType
import android.util.Log
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ProgressBar
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import java.time.LocalDate
import java.util.concurrent.Executors
import net.lingala.zip4j.exception.ZipException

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
            it?.let { uri -> confirm(uri, restore = false) }
        }
    private val openDocument =
        activity.registerForActivityResult(ActivityResultContracts.OpenDocument()) {
            it?.let { uri -> confirm(uri, restore = true) }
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

    private fun confirm(uri: Uri, restore: Boolean) {
        val password =
            EditText(activity).apply {
                hint = if (restore) "Password if encrypted" else "Password (optional)"
                inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
                isSingleLine = true
                isSaveEnabled = false
            }
        val inset = (24 * activity.resources.displayMetrics.density).toInt()
        AlertDialog.Builder(activity)
            .setTitle(if (restore) "Restore backup?" else "Create backup?")
            .setMessage(
                if (restore)
                    "This replaces app data, including account credentials, progress photos and any saved voice profile. Only restore a ZIP you trust."
                else
                    "Your backup includes account credentials, progress photos and any saved voice profile. Leave the password blank for an unencrypted ZIP."
            )
            .setView(
                FrameLayout(activity).apply {
                    setPadding(inset, inset / 2, inset, 0)
                    addView(password)
                }
            )
            .setNegativeButton("Cancel", null)
            .setPositiveButton(if (restore) "Restore" else "Save") { _, _ ->
                val chars = CharArray(password.length()) { password.text[it] }
                password.text.clear()
                if (restore) prepare(uri, chars) else write(uri, chars)
            }
            .show()
    }

    private fun write(uri: Uri, password: CharArray) {
        val bar = begin("Preparing backup…")
        try {
            flush()
        } catch (error: Exception) {
            password.fill(Char.MIN_VALUE)
            finish("Backup failed", error)
            return
        }
        worker.execute {
            val result = runCatching {
                backups.withArchive(
                    password,
                    { percent ->
                        activity.runOnUiThread {
                            if (!bar.isAttachedToWindow) return@runOnUiThread
                            progress?.setTitle("Creating backup… $percent%")
                            bar.isIndeterminate = false
                            bar.progress = percent
                        }
                    },
                ) { archive ->
                    activity.runOnUiThread {
                        if (!bar.isAttachedToWindow) return@runOnUiThread
                        progress?.setTitle("Saving backup…")
                        bar.isIndeterminate = true
                    }
                    checkNotNull(activity.contentResolver.openOutputStream(uri, "wt")).use { output
                        ->
                        archive.inputStream().use { it.copyTo(output) }
                    }
                }
            }
            password.fill(Char.MIN_VALUE)
            activity.runOnUiThread {
                if (activity.isDestroyed || activity.isFinishing) return@runOnUiThread
                result.fold({ finish("Backup saved") }, { finish("Backup failed", it) })
            }
        }
    }

    private fun prepare(uri: Uri, password: CharArray) {
        begin("Checking backup…")
        worker.execute {
            val result = runCatching {
                checkNotNull(activity.contentResolver.openInputStream(uri)).use {
                    backups.prepare(it, password)
                }
            }
            password.fill(Char.MIN_VALUE)
            activity.runOnUiThread {
                if (activity.isDestroyed || activity.isFinishing) {
                    result.getOrNull()?.close()
                    return@runOnUiThread
                }
                result.fold(::apply) { error ->
                    val message =
                        if (error is ZipException) "Check the password and backup file"
                        else "Restore failed"
                    finish(message, error)
                }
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

    private fun begin(title: String): ProgressBar {
        val inset = (24 * activity.resources.displayMetrics.density).toInt()
        val bar =
            ProgressBar(activity, null, android.R.attr.progressBarStyleHorizontal).apply {
                isIndeterminate = true
            }
        progress =
            AlertDialog.Builder(activity)
                .setTitle(title)
                .setView(
                    FrameLayout(activity).apply {
                        setPadding(inset, inset / 2, inset, inset)
                        addView(bar)
                    }
                )
                .setCancelable(false)
                .show()
        return bar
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
