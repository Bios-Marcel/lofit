package lofit

import android.Manifest
import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.pm.PackageManager
import android.os.Build
import android.os.PersistableBundle
import android.text.InputFilter
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal class McpSecurityActions(
    private val activity: AppCompatActivity,
    private val restart: () -> Unit,
    previousPermissions: () -> Set<String>,
    private val refresh: () -> Unit,
) {
    var startFailed = false
    var onAddressesChanged: (() -> Unit)? = null
    var interfaces: McpInterfaces? = null
        private set

    fun watchNetworks(enabled: Boolean) {
        if (!enabled) {
            interfaces?.close()
            interfaces = null
        } else if (interfaces == null) {
            interfaces =
                McpInterfaces(activity) {
                    activity.runOnUiThread { onAddressesChanged?.invoke() }
                }
        }
    }

    val keys by lazy { McpApiKeys(activity, previousPermissions()) }
    private val savePem =
        activity.registerForActivityResult(
            ActivityResultContracts.CreateDocument("application/x-pem-file")
        ) { uri ->
            if (uri != null)
                activity.lifecycleScope.launch {
                    val result =
                        withContext(Dispatchers.IO) {
                            runCatching {
                                val pem = McpTls.load().pem()
                                checkNotNull(activity.contentResolver.openOutputStream(uri, "wt"))
                                    .use {
                                        it.write(pem.toByteArray())
                                    }
                            }
                        }
                    toast(if (result.isSuccess) "PEM saved" else "Could not save PEM")
                }
        }

    private val localPermission =
        activity.registerForActivityResult(ActivityResultContracts.RequestPermission()) {
            refresh()
        }

    fun needsLocalPermission() =
        Build.VERSION.SDK_INT >= 37 &&
            activity.checkSelfPermission(Manifest.permission.ACCESS_LOCAL_NETWORK) !=
                PackageManager.PERMISSION_GRANTED

    fun allowLocalNetwork() {
        if (Build.VERSION.SDK_INT >= 37)
            localPermission.launch(Manifest.permission.ACCESS_LOCAL_NETWORK)
    }

    fun download() = savePem.launch("lofit-mcp-ca.pem")

    fun regenerate() {
        AlertDialog.Builder(activity)
            .setTitle("Regenerate certificate?")
            .setMessage(
                "All clients will need to be reconfigured with the new PEM. Existing API keys will still work."
            )
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Regenerate") { _, _ ->
                activity.lifecycleScope.launch {
                    val result =
                        withContext(Dispatchers.IO) {
                            runCatching { McpTls.load(regenerate = true) }
                        }
                    restart()
                    toast(
                        if (result.isSuccess) "Certificate regenerated"
                        else "Could not regenerate certificate"
                    )
                }
            }
            .show()
    }

    fun editPermissions(title: String, current: Set<String>, save: (Set<String>) -> Unit) {
        val options = McpTool.permissions.toTypedArray()
        val checked = BooleanArray(options.size) { options[it] in current }
        AlertDialog.Builder(activity)
            .setTitle(title)
            .setMultiChoiceItems(options, checked) { _, index, enabled -> checked[index] = enabled }
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Save") { _, _ ->
                val selected = options.filterIndexed { index, _ -> checked[index] }.toSet()
                runCatching { save(selected) }
                    .onSuccess { refresh() }
                    .onFailure { toast("Could not save permissions") }
            }
            .show()
    }

    fun addKey(ui: LofitViews) {
        val name =
            ui.textField("Key name").apply {
                contentDescription = "API key name"
                filters = arrayOf(InputFilter.LengthFilter(64))
            }
        val options = McpTool.permissions.toTypedArray()
        val checked = BooleanArray(options.size)
        val dialog =
            AlertDialog.Builder(activity)
                .setCustomTitle(
                    LinearLayout(activity).apply {
                        orientation = LinearLayout.VERTICAL
                        setPadding(ui.dp(20), ui.dp(16), ui.dp(20), ui.dp(8))
                        addView(ui.titleText("New API key"))
                        addView(
                            name,
                            LinearLayout.LayoutParams(-1, -2).apply { topMargin = ui.dp(12) },
                        )
                    }
                )
                .setMultiChoiceItems(options, checked) { _, index, enabled ->
                    checked[index] = enabled
                }
                .setNegativeButton("Cancel", null)
                .setPositiveButton("Create", null)
                .show()
        // AppCompat only checks the custom content for text inputs, not the dialog title.
        dialog.window?.clearFlags(WindowManager.LayoutParams.FLAG_ALT_FOCUSABLE_IM)
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
            val label = name.text.toString().trim()
            if (label.isEmpty()) {
                name.error = "Enter a name"
                return@setOnClickListener
            }
            val permissions = options.filterIndexed { index, _ -> checked[index] }.toSet()
            val token = runCatching {
                keys.create(label, permissions)
            }
                .getOrElse {
                    name.error =
                        if (it is IllegalArgumentException) "Name already used"
                        else "Could not save key"
                    return@setOnClickListener
                }
            dialog.dismiss()
            refresh()
            val secret =
                AlertDialog.Builder(activity)
                    .setTitle(label)
                    .setMessage("Copy this key now. It won’t be shown again.\n\n$token")
                    .setNegativeButton("Close", null)
                    .setPositiveButton("Copy") { _, _ ->
                        val clip = ClipData.newPlainText("Lofit API key", token)
                        clip.description.extras =
                            PersistableBundle().apply {
                                putBoolean(ClipDescription.EXTRA_IS_SENSITIVE, true)
                            }
                        activity.getSystemService(ClipboardManager::class.java).setPrimaryClip(clip)
                    }
                    .create()
            secret.window?.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
            secret.show()
        }
    }

    fun revoke(name: String) {
        AlertDialog.Builder(activity)
            .setTitle("Revoke API key?")
            .setMessage(
                "Clients using “$name” will lose access immediately when authentication is required."
            )
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Revoke") { _, _ ->
                runCatching { keys.revoke(name) }
                    .onSuccess { refresh() }
                    .onFailure { toast("Could not revoke key") }
            }
            .show()
    }

    private fun toast(message: String) = Toast.makeText(activity, message, Toast.LENGTH_LONG).show()
}
