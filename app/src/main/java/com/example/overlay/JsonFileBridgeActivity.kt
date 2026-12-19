package com.example.overlay

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.OpenableColumns
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.lifecycle.lifecycleScope
import com.example.PojavControlApp
import com.example.R
import com.example.util.PermissionGuards
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Zero-permission Storage Access Framework trampoline activity invoked when the user
 * clicks Import or Export directly from the floating overlay toolbar.
 */
class JsonFileBridgeActivity : ComponentActivity() {

    private var exportJsonPayload: String = ""

    private val openDocumentLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri == null) {
            finish()
            return@registerForActivityResult
        }
        val appContainer = PermissionGuards.safeAppContainer(this)
        if (appContainer == null) {
            finish()
            return@registerForActivityResult
        }
        lifecycleScope.launch {
            val result = withContext(Dispatchers.IO) {
                val displayName = resolveDocumentName(uri)
                runCatching {
                    contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() }
                        ?: throw IllegalStateException("Cannot read selected file")
                }.fold(
                    onSuccess = { raw -> appContainer.profileRepository.importFromJson(raw, displayName) },
                    onFailure = { Result.failure(it) }
                )
            }
            result.onSuccess { imported ->
                appContainer.settingsRepository.setActiveProfileId(imported.id)
                Toast.makeText(
                    this@JsonFileBridgeActivity,
                    "${getString(R.string.profile_imported_toast)}: ${imported.name}",
                    Toast.LENGTH_SHORT
                ).show()
            }.onFailure {
                Toast.makeText(
                    this@JsonFileBridgeActivity,
                    getString(R.string.import_failed_toast),
                    Toast.LENGTH_SHORT
                ).show()
            }
            finish()
        }
    }

    private val createDocumentLauncher = registerForActivityResult(
        ActivityResultContracts.CreateDocument("application/json")
    ) { uri ->
        if (uri == null) {
            finish()
            return@registerForActivityResult
        }
        lifecycleScope.launch {
            val saved = withContext(Dispatchers.IO) {
                runCatching {
                    contentResolver.openOutputStream(uri)?.bufferedWriter()?.use { writer ->
                        writer.write(exportJsonPayload)
                    } ?: throw IllegalStateException("Cannot write destination file")
                }.isSuccess
            }
            Toast.makeText(
                this@JsonFileBridgeActivity,
                if (saved) getString(R.string.profile_exported_toast) else "Export failed",
                Toast.LENGTH_SHORT
            ).show()
            finish()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val safeIntent = intent
        if (safeIntent == null) {
            finish()
            return
        }
        val mode = safeIntent.getStringExtra(EXTRA_MODE) ?: MODE_IMPORT
        try {
            if (mode == MODE_EXPORT) {
                exportJsonPayload = safeIntent.getStringExtra(EXTRA_JSON_PAYLOAD).orEmpty()
                val safeName = (safeIntent.getStringExtra(EXTRA_PROFILE_NAME) ?: "profile")
                    .replace(Regex("[^a-zA-Z0-9_-]"), "_")
                    .lowercase()
                createDocumentLauncher.launch("nexus_control_${safeName}.json")
            } else {
                openDocumentLauncher.launch(arrayOf("application/json", "text/plain", "*/*"))
            }
        } catch (e: RuntimeException) {
            Toast.makeText(this, "File picker unavailable on this device", Toast.LENGTH_SHORT).show()
            finish()
        }
    }

    private fun resolveDocumentName(uri: Uri): String? {
        return runCatching {
            contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (idx >= 0) cursor.getString(idx) else null
                } else {
                    null
                }
            }
        }.getOrNull() ?: uri.lastPathSegment
    }

    companion object {
        private const val EXTRA_MODE = "extra_mode"
        private const val EXTRA_PROFILE_NAME = "extra_profile_name"
        private const val EXTRA_JSON_PAYLOAD = "extra_json_payload"
        private const val MODE_IMPORT = "import"
        private const val MODE_EXPORT = "export"

        fun launchImport(context: Context) {
            val intent = Intent(context, JsonFileBridgeActivity::class.java).apply {
                putExtra(EXTRA_MODE, MODE_IMPORT)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
        }

        fun launchExport(context: Context, profileName: String, jsonPayload: String) {
            val intent = Intent(context, JsonFileBridgeActivity::class.java).apply {
                putExtra(EXTRA_MODE, MODE_EXPORT)
                putExtra(EXTRA_PROFILE_NAME, profileName)
                putExtra(EXTRA_JSON_PAYLOAD, jsonPayload)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
        }
    }
}
