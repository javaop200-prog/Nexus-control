package com.example.sandbox

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.provider.OpenableColumns
import android.view.KeyEvent
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import com.example.PojavControlApp
import com.example.R
import com.example.input.InputLogEvent
import com.example.model.KeyMappingCatalog
import com.example.model.OverlaySettings
import com.example.ui.hud.OverlayEditorHost
import com.example.ui.theme.JetBrainsMonoFamily
import com.example.ui.theme.MintCyan
import com.example.ui.theme.MintCyanContainer
import com.example.ui.theme.MonoBackgroundBrush
import com.example.ui.theme.NexusControlTheme
import com.example.ui.theme.ObsidianBorder
import com.example.ui.theme.ObsidianSurface
import com.example.ui.theme.ObsidianVoid
import com.example.ui.theme.StatusEmerald
import com.example.ui.theme.TacticalAzure
import com.example.ui.theme.TextPrimary
import com.example.ui.theme.TextSecondary
import com.example.util.DisplayRefreshOptimizer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Full-screen landscape HUD Sandbox & Live Key/Mouse Event Logger.
 * Runs the exact same OverlayEditorHost as the system overlay so players can build,
 * tune, and stress-test multi-touch combos, swipeable hotbars, and sensitivity before launching Minecraft.
 */
class HudSandboxActivity : ComponentActivity() {

    private var pendingExportJson: String = ""

    private val importLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri == null) return@registerForActivityResult
        val container = PojavControlApp.from(this).container
        lifecycleScope.launch {
            val result = withContext(Dispatchers.IO) {
                val displayName = runCatching {
                    contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                        if (c.moveToFirst()) {
                            val idx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                            if (idx >= 0) c.getString(idx) else null
                        } else null
                    }
                }.getOrNull() ?: uri.lastPathSegment
                runCatching {
                    contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() }
                        ?: throw IllegalStateException("Cannot open file")
                }.fold(
                    onSuccess = { raw -> container.profileRepository.importFromJson(raw, displayName) },
                    onFailure = { Result.failure(it) }
                )
            }
            result.onSuccess { imported ->
                container.settingsRepository.setActiveProfileId(imported.id)
                Toast.makeText(
                    this@HudSandboxActivity,
                    "Imported \"${imported.name}\" (${imported.controls.size} controls)",
                    Toast.LENGTH_SHORT
                ).show()
            }.onFailure {
                Toast.makeText(this@HudSandboxActivity, getString(R.string.import_failed_toast), Toast.LENGTH_SHORT).show()
            }
        }
    }

    private val exportLauncher = registerForActivityResult(
        ActivityResultContracts.CreateDocument("application/json")
    ) { uri ->
        if (uri == null) return@registerForActivityResult
        lifecycleScope.launch {
            val ok = withContext(Dispatchers.IO) {
                runCatching {
                    contentResolver.openOutputStream(uri)?.bufferedWriter()?.use { it.write(pendingExportJson) }
                }.isSuccess
            }
            Toast.makeText(
                this@HudSandboxActivity,
                if (ok) getString(R.string.profile_exported_toast) else "Export failed",
                Toast.LENGTH_SHORT
            ).show()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        DisplayRefreshOptimizer.applyHighRefreshRate(this)
        enableEdgeToEdge()
        hideSystemBars()

        val startInEditMode = intent.getBooleanExtra(EXTRA_START_EDIT_MODE, true)
        val container = PojavControlApp.from(this).container

        setContent {
            val profiles by container.profileRepository.profilesFlow.collectAsStateWithLifecycle(initialValue = emptyList())
            val settings by container.settingsRepository.settingsFlow.collectAsStateWithLifecycle(initialValue = OverlaySettings())
            val activeCodes by container.inputDispatcher.activeCodes.collectAsStateWithLifecycle()
            val recentEvents by container.inputDispatcher.recentEvents.collectAsStateWithLifecycle()
            val activeProfile = profiles.firstOrNull { it.id == settings.activeProfileId } ?: profiles.firstOrNull()

            var yawDeg by remember { mutableFloatStateOf(0f) }
            var pitchDeg by remember { mutableFloatStateOf(0f) }
            var loggerExpanded by remember { mutableStateOf(true) }

            NexusControlTheme(appTheme = settings.appTheme) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(MonoBackgroundBrush)
                ) {
                    // 1. Live Voxel Horizon & Crosshair Aim Stage
                    SandboxAimBackdrop(
                        yawDeg = yawDeg,
                        pitchDeg = pitchDeg,
                        activeCodes = activeCodes
                    )

                    // 2. Shared Pojav HUD Canvas & Editor Host
                    OverlayEditorHost(
                        profiles = profiles,
                        activeProfile = activeProfile,
                        settings = settings,
                        inputDispatcher = container.inputDispatcher,
                        initialEditMode = startInEditMode,
                        enableBackgroundTouchLook = true,
                        exitLabel = "Exit Sandbox",
                        onSelectProfile = { id ->
                            lifecycleScope.launch { container.settingsRepository.setActiveProfileId(id) }
                        },
                        onSaveProfile = { updated ->
                            lifecycleScope.launch { container.profileRepository.saveProfile(updated) }
                        },
                        onCreateProfile = { name, clone ->
                            lifecycleScope.launch {
                                val created = container.profileRepository.createProfile(name, clone)
                                container.settingsRepository.setActiveProfileId(created.id)
                            }
                        },
                        onDeleteProfile = { id ->
                            lifecycleScope.launch {
                                val deleted = container.profileRepository.deleteProfile(id)
                                if (deleted && settings.activeProfileId == id) {
                                    val fallback = profiles.firstOrNull { it.id != id }?.id ?: "default"
                                    container.settingsRepository.setActiveProfileId(fallback)
                                }
                            }
                        },
                        onToggleVirtualCursor = { enabled ->
                            lifecycleScope.launch { container.settingsRepository.setVirtualCursorEnabled(enabled) }
                        },
                        onCycleOverlayInputMode = { nextMode ->
                            lifecycleScope.launch {
                                container.settingsRepository.applyOverlayInputMode(nextMode, enabled = true)
                            }
                        },
                        onToggleGridSnap = { enabled ->
                            lifecycleScope.launch {
                                container.settingsRepository.updateGridSnap(enabled, settings.gridSnapSizeDp)
                            }
                        },
                        onTriggerImportJson = {
                            importLauncher.launch(arrayOf("application/json", "text/plain", "*/*"))
                        },
                        onTriggerExportJson = { profileToExport ->
                            pendingExportJson = container.profileRepository.exportToJson(profileToExport)
                            val safe = profileToExport.name.replace(Regex("[^a-zA-Z0-9_-]"), "_").lowercase()
                            exportLauncher.launch("nexus_control_${safe}.json")
                        },
                        onCameraLookDelta = { dx, dy ->
                            yawDeg = (yawDeg + dx * 0.22f) % 360f
                            pitchDeg = (pitchDeg + dy * 0.22f).coerceIn(-89f, 89f)
                        },
                        onCloseOrStop = { finish() },
                        modifier = Modifier.windowInsetsPadding(WindowInsets.safeDrawing)
                    )

                    // 3. Collapsible Live Key & Mouse Event Logger
                    LiveInputLoggerPanel(
                        expanded = loggerExpanded,
                        activeCodes = activeCodes,
                        events = recentEvents,
                        yawDeg = yawDeg,
                        pitchDeg = pitchDeg,
                        onToggleExpanded = { loggerExpanded = !loggerExpanded },
                        onClearLogs = { container.inputDispatcher.clearLogs() },
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .windowInsetsPadding(WindowInsets.safeDrawing)
                            .padding(top = 56.dp, end = 12.dp)
                    )
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        val container = PojavControlApp.from(this).container
        container.inputDispatcher.sandboxOnlyMode = true
        container.inputDispatcher.loggingEnabled = true
    }

    override fun onPause() {
        val container = PojavControlApp.from(this).container
        container.inputDispatcher.releaseAll()
        container.inputDispatcher.sandboxOnlyMode = false
        container.inputDispatcher.loggingEnabled = false
        super.onPause()
    }

    override fun onDestroy() {
        val container = PojavControlApp.from(this).container
        container.inputDispatcher.releaseAll()
        container.inputDispatcher.sandboxOnlyMode = false
        container.inputDispatcher.loggingEnabled = false
        super.onDestroy()
    }

    private fun hideSystemBars() {
        val controller = WindowCompat.getInsetsController(window, window.decorView)
        controller.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        controller.hide(WindowInsetsCompat.Type.systemBars())
    }

    companion object {
        private const val EXTRA_START_EDIT_MODE = "extra_start_edit_mode"

        fun createIntent(context: Context, startInEditMode: Boolean = true): Intent {
            return Intent(context, HudSandboxActivity::class.java).apply {
                putExtra(EXTRA_START_EDIT_MODE, startInEditMode)
            }
        }
    }
}

@Composable
private fun SandboxAimBackdrop(
    yawDeg: Float,
    pitchDeg: Float,
    activeCodes: Set<Int>
) {
    val movingForward = KeyEvent.KEYCODE_W in activeCodes
    val movingBack = KeyEvent.KEYCODE_S in activeCodes
    val movingLeft = KeyEvent.KEYCODE_A in activeCodes
    val movingRight = KeyEvent.KEYCODE_D in activeCodes
    val sprinting = KeyEvent.KEYCODE_CTRL_LEFT in activeCodes || KeyEvent.KEYCODE_CTRL_RIGHT in activeCodes
    val accentColor = MintCyan
    val secondaryColor = TacticalAzure

    Canvas(modifier = Modifier.fillMaxSize()) {
        val w = size.width
        val h = size.height
        val horizonY = (h * 0.5f - pitchDeg * 3.2f).coerceIn(h * 0.15f, h * 0.85f)
        val gridSpacing = 54f
        val xShift = ((-yawDeg * 4.5f) % gridSpacing + gridSpacing) % gridSpacing

        // Horizon line
        drawLine(
            color = accentColor.copy(alpha = 0.24f),
            start = Offset(0f, horizonY),
            end = Offset(w, horizonY),
            strokeWidth = 1.6f
        )

        // Vertical world grid lines shifting with yaw
        var x = xShift
        while (x < w) {
            drawLine(
                color = secondaryColor.copy(alpha = 0.08f),
                start = Offset(x, 0f),
                end = Offset(x, h),
                strokeWidth = 1f
            )
            x += gridSpacing
        }

        // Ground perspective lines below horizon
        for (i in 1..6) {
            val y = horizonY + (i * i) * 14f
            if (y < h) {
                drawLine(
                    color = accentColor.copy(alpha = 0.09f),
                    start = Offset(0f, y),
                    end = Offset(w, y),
                    strokeWidth = 1f
                )
            }
        }

        // Crisp center Minecraft-style crosshair
        val cx = w / 2f
        val cy = h / 2f
        val arm = 12f
        val crossColor = if (sprinting) accentColor else Color.White.copy(alpha = 0.85f)
        drawLine(crossColor, Offset(cx - arm, cy), Offset(cx + arm, cy), strokeWidth = 2.4f)
        drawLine(crossColor, Offset(cx, cy - arm), Offset(cx, cy + arm), strokeWidth = 2.4f)

        // Movement vector arrow around center when WASD is active
        val vx = (if (movingRight) 1f else 0f) - (if (movingLeft) 1f else 0f)
        val vy = (if (movingBack) 1f else 0f) - (if (movingForward) 1f else 0f)
        if (vx != 0f || vy != 0f) {
            val len = if (sprinting) 46f else 30f
            drawLine(
                color = if (sprinting) accentColor else secondaryColor,
                start = Offset(cx, cy),
                end = Offset(cx + vx * len, cy + vy * len),
                strokeWidth = 4f
            )
            drawCircle(
                color = if (sprinting) accentColor else secondaryColor,
                radius = 5f,
                center = Offset(cx + vx * len, cy + vy * len)
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun LiveInputLoggerPanel(
    expanded: Boolean,
    activeCodes: Set<Int>,
    events: List<InputLogEvent>,
    yawDeg: Float,
    pitchDeg: Float,
    onToggleExpanded: () -> Unit,
    onClearLogs: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        modifier = modifier.width(if (expanded) 248.dp else 132.dp),
        shape = RoundedCornerShape(12.dp),
        color = ObsidianVoid.copy(alpha = 0.84f),
        border = BorderStroke(1.dp, ObsidianBorder)
    ) {
        Column(modifier = Modifier.padding(8.dp)) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .minimumInteractiveComponentSize()
                    .clickable(onClick = onToggleExpanded)
                    .testTag("sandbox_logger_toggle"),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        Icons.Filled.Terminal,
                        contentDescription = "Key logger",
                        tint = MintCyan,
                        modifier = Modifier.size(15.dp)
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = if (expanded) "Key Logger (${events.size})" else "Key Log",
                        fontFamily = JetBrainsMonoFamily,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        color = MintCyan
                    )
                }
                if (expanded) {
                    IconButton(
                        onClick = onClearLogs,
                        modifier = Modifier.testTag("sandbox_clear_logs")
                    ) {
                        Icon(
                            Icons.Filled.DeleteSweep,
                            contentDescription = "Clear key logs",
                            tint = TextSecondary,
                            modifier = Modifier.size(15.dp)
                        )
                    }
                }
            }

            if (expanded) {
                Spacer(Modifier.height(4.dp))
                Text(
                    text = "AIM YAW:${yawDeg.toInt()}° PITCH:${pitchDeg.toInt()}°",
                    fontFamily = JetBrainsMonoFamily,
                    fontSize = 9.sp,
                    color = TextSecondary
                )

                // Active held key badges
                if (activeCodes.isNotEmpty()) {
                    Spacer(Modifier.height(5.dp))
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        activeCodes.forEach { code ->
                            Surface(
                                shape = RoundedCornerShape(5.dp),
                                color = MintCyanContainer,
                                border = BorderStroke(1.dp, MintCyan)
                            ) {
                                Text(
                                    text = KeyMappingCatalog.resolveShortLabel(code),
                                    fontFamily = JetBrainsMonoFamily,
                                    fontSize = 9.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = MintCyan,
                                    modifier = Modifier.padding(horizontal = 5.dp, vertical = 2.dp)
                                )
                            }
                        }
                    }
                }

                Spacer(Modifier.height(6.dp))

                if (events.isEmpty()) {
                    Text(
                        text = "Switch to Play Mode & tap buttons, drag Joystick, or swipe hotbar to inspect events.",
                        style = MaterialTheme.typography.bodySmall,
                        fontSize = 10.sp,
                        color = TextSecondary
                    )
                } else {
                    LazyColumn(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 136.dp),
                        verticalArrangement = Arrangement.spacedBy(3.dp)
                    ) {
                        items(events.take(18), key = { it.id }) { ev ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .background(ObsidianSurface.copy(alpha = 0.7f), RoundedCornerShape(4.dp))
                                    .padding(horizontal = 5.dp, vertical = 2.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = "${ev.actionLabel} ${ev.keyLabel}",
                                    fontFamily = JetBrainsMonoFamily,
                                    fontSize = 9.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = if (ev.isDown) StatusEmerald else TextSecondary
                                )
                                Text(
                                    text = ev.detail,
                                    fontFamily = JetBrainsMonoFamily,
                                    fontSize = 8.sp,
                                    color = TextPrimary.copy(alpha = 0.75f)
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
