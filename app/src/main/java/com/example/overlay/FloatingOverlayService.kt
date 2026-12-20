package com.example.overlay

import android.annotation.SuppressLint
import android.app.AlertDialog
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.content.res.Configuration
import android.graphics.Color as AndroidColor
import android.graphics.PixelFormat
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.hardware.display.DisplayManager
import android.hardware.input.InputManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.util.DisplayMetrics
import android.util.TypedValue
import android.view.Choreographer
import android.view.Display
import android.view.Gravity
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.GridOn
import androidx.compose.material.icons.filled.Mouse
import androidx.compose.material.icons.filled.PowerSettingsNew
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import com.example.MainActivity
import com.example.PojavControlApp
import com.example.R
import com.example.input.ControlAccessibilityService
import com.example.input.KeyEventMetadata
import com.example.input.NexusPointerTable
import com.example.input.NexusTouchEngine
import com.example.input.ShizukuBridge
import com.example.input.ShizukuDiagnostics
import com.example.input.ShizukuStatus
import com.example.util.LogBuffer
import com.example.model.CameraLookMode
import com.example.model.ControlProfile
import com.example.model.ControlType
import com.example.model.CursorMode
import com.example.model.DrawerOrientation
import com.example.model.MacroExecutionMode
import com.example.model.MacroSlot
import com.example.model.MouseKeyCodes
import com.example.model.OverlayControl
import com.example.model.OverlayInputMode
import com.example.model.OverlaySettings
import com.example.ui.hud.AddControlModal
import com.example.ui.hud.ControlPropertiesModal
import com.example.ui.hud.ProfilesOverlayModal
import com.example.ui.hud.TopEditorToolbar
import com.example.ui.theme.EditToolbarBg
import com.example.ui.theme.JetBrainsMonoFamily
import com.example.ui.theme.MintCyan
import com.example.ui.theme.ObsidianBorder
import com.example.ui.theme.ObsidianSurfaceElevated
import com.example.ui.theme.NexusControlTheme
import com.example.ui.theme.StatusAmber
import com.example.ui.theme.StatusCrimson
import com.example.ui.theme.StatusEmerald
import com.example.ui.theme.TacticalAzure
import java.util.concurrent.atomic.AtomicInteger
import com.example.ui.theme.TextPrimary
import com.example.ui.theme.TextSecondary
import com.example.ui.theme.springPressScale
import com.example.util.DisplayRefreshOptimizer
import com.example.util.ExpressionEvaluator
import com.example.util.PermissionGuards
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import java.util.Locale
import java.util.UUID
import kotlin.math.round
import kotlin.math.roundToInt

/**
 * Android 14–16 Foreground System Overlay Service engineered for zero touch-blocking and
 * zero Edit-Mode freezes:
 *
 * 1. BOTH Play Mode and Edit Mode render every control (Button, Joystick, Drawer) as its own
 *    tight WRAP_CONTENT native window with:
 *      FLAG_NOT_FOCUSABLE | FLAG_NOT_TOUCH_MODAL | FLAG_SPLIT_TOUCH | FLAG_LAYOUT_IN_SCREEN
 *    No full-screen touch-blocking container is ever mounted while moving/resizing controls,
 *    so empty screen areas pass through cleanly and the screen can never lock up.
 * 2. In Edit Mode, controls are dragged and corner-resized directly via native MotionEvents
 *    + WindowManager.updateViewLayout at full display refresh rate, and tapped to open the
 *    Control Properties dialog.
 * 3. Every transient Compose overlay window (Top Editor Toolbar, Floating Ball Quick Menu,
 *    and Modal Dialogs) receives its own isolated OverlayComposeWindowOwner lifecycle, and
 *    every WindowManager transition triggered from Compose is posted via mainHandler.post
 *    so no ComposeView is ever detached synchronously inside its own click handler.
 */
class FloatingOverlayService :
    Service(),
    SwipeControlCoordinator,
    ControlEditCallbacks {

    private data class AttachedControlWindow(
        val control: OverlayControl,
        val view: View,
        val params: WindowManager.LayoutParams,
        val rectPx: RectF,
        val parentDrawerId: String? = null
    )

    private data class ManagedComposeWindow(
        val view: ComposeView,
        val owner: OverlayComposeWindowOwner,
        val params: WindowManager.LayoutParams
    )

    private data class ControlRenderSignature(
        val controls: List<OverlayControl>,
        val isEditMode: Boolean,
        val isHudVisible: Boolean,
        val swipeThresholdDp: Float,
        val screenW: Int,
        val screenH: Int,
        val expandedDrawers: Set<String>
    )

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val mainHandler = Handler(Looper.getMainLooper())

    private lateinit var windowManager: WindowManager
    private lateinit var displayManager: DisplayManager

    // Individual small WRAP_CONTENT control windows (used in BOTH Play Mode & Edit Mode)
    private val controlWindows = mutableListOf<AttachedControlWindow>()
    private val expandedDrawerIds = mutableSetOf<String>()

    // Immutable thread-safe snapshot of attached control & toggle-ball bounds for off-main-thread
    // reads from InputDispatcher (prevents ConcurrentModificationException during macro/mouse clicks)
    @Volatile
    private var occlusionRectsSnapshot: List<RectF> = emptyList()

    // Lock-free snapshot of mapped MOUSE_LMB / MOUSE_RMB / MOUSE_MMB control screen centers
    @Volatile
    private var mappedMousePointsSnapshot: Map<Int, Pair<Float, Float>> = emptyMap()

    // Always-alive tight WRAP_CONTENT native Floating Toggle Ball
    private var toggleBallView: PlayToggleBallView? = null
    private var toggleBallParams: WindowManager.LayoutParams? = null
    private var pendingToggleBallLiftAfterDrag: Boolean = false

    // Pinned, non-draggable floating Mode Cycle Button (M-A <-> M-C) visible across all layouts
    private var cursorModeToggleView: PlayCursorModeToggleView? = null
    private var cursorModeToggleParams: WindowManager.LayoutParams? = null
    private var pendingCursorModeLiftAfterDrag: Boolean = false

    // Lightweight translucent floating "LOG" debug HUD button & AlertDialog
    private var debugLogButtonView: TextView? = null
    private var debugLogButtonParams: WindowManager.LayoutParams? = null
    private var debugLogDialog: AlertDialog? = null

    // Clean 4-layer core: unified multi-touch engine + always-on-top cursor + optional Tier C fallback
    private var touchEngine: NexusTouchEngine? = null
    private var cursorOverlay: NexusCursorOverlay? = null
    private var tierCFallbackSurface: NexusTierCFallbackSurface? = null
    private var tierCFallbackParams: WindowManager.LayoutParams? = null
    @Volatile
    private var tierCFallbackActive: Boolean = false
    private val restoreTierCTouchableRunnable = Runnable {
        setTierCFallbackPassThrough(false)
    }

    @Volatile
    private var mcCursorX: Float = 960f

    @Volatile
    private var mcCursorY: Float = 540f

    @Volatile
    private var isMcLmbHeld: Boolean = false

    @Volatile
    private var isMcRmbHeld: Boolean = false

    private var hasPerformedShutdownCleanup: Boolean = false

    // Isolated Compose windows (each with its own OverlayComposeWindowOwner)
    private var quickMenuWindow: ManagedComposeWindow? = null
    private var lastQuickMenuOutsideDismissMs: Long = 0L
    private var toolbarWindow: ManagedComposeWindow? = null
    private var activeModalWindow: ManagedComposeWindow? = null

    // Observable state shared with Toolbar & Modals
    private val profilesFlowState = MutableStateFlow<List<ControlProfile>>(emptyList())
    private val activeProfileFlowState = MutableStateFlow<ControlProfile?>(null)
    private val settingsFlowState = MutableStateFlow(OverlaySettings())
    private val hasUnsavedChangesState = MutableStateFlow(false)
    private val isMultiSelectModeFlowState = MutableStateFlow(false)
    private val selectedControlIdsFlowState = MutableStateFlow<Set<String>>(emptySet())

    private val loggedMouseMoveCount = AtomicInteger(0)
    private val loggedMouseButtonCount = AtomicInteger(0)
    private var lastLoggedV2ModeState: String? = null
    private var lastObservedCameraLookMode: CameraLookMode? = null
    private var lastObservedCursorMode: CursorMode? = null
    private var lastObservedCursorEnabled: Boolean? = null

    // Edit Mode draft state
    private var draftProfileId: String? = null
    private var draftControls: MutableList<OverlayControl> = mutableListOf()

    @Volatile
    private var isEditMode: Boolean = false
    private var isToolbarVisible: Boolean = true
    @Volatile
    private var isHudVisible: Boolean = true
    private var observersStarted: Boolean = false
    @Volatile
    private var isDestroyed: Boolean = false
    @Volatile
    private var lastScreenWidthPx: Int = 0
    @Volatile
    private var lastScreenHeightPx: Int = 0
    private var cachedMaxRefreshRateHz: Float = 60f
    private var lastControlRenderSignature: ControlRenderSignature? = null

    // VSync-coalesced WindowManager.updateViewLayout batcher: collapses 240Hz-480Hz touch
    // digitizer drag/resize events to at most ONE Binder IPC per 120Hz VSync frame per window.
    private val pendingLayoutUpdates = LinkedHashMap<View, WindowManager.LayoutParams>()
    private var layoutBatchScheduled: Boolean = false
    private val layoutBatchFrameCallback = Choreographer.FrameCallback {
        layoutBatchScheduled = false
        if (isDestroyed || pendingLayoutUpdates.isEmpty()) {
            pendingLayoutUpdates.clear()
            return@FrameCallback
        }
        val iterator = pendingLayoutUpdates.entries.iterator()
        while (iterator.hasNext()) {
            val entry = iterator.next()
            val v = entry.key
            val p = entry.value
            iterator.remove()
            if (v.isAttachedToWindow) {
                runCatching { windowManager.updateViewLayout(v, p) }
            }
        }
    }

    private fun safeAddView(view: View, params: WindowManager.LayoutParams): Boolean {
        if (isDestroyed || !PermissionGuards.safeCanDrawOverlays(this)) return false
        if (view.isAttachedToWindow || view.parent != null) {
            return safeUpdateViewLayout(view, params)
        }
        return try {
            windowManager.addView(view, params)
            true
        } catch (e: SecurityException) {
            android.util.Log.e(TAG, "Overlay addView denied (permission revoked?): ${e.message}")
            reportWarning("Overlay permission was revoked — re-grant 'Display over other apps'")
            false
        } catch (e: IllegalStateException) {
            android.util.Log.e(TAG, "Overlay addView invalid state: ${e.message}")
            false
        } catch (e: NullPointerException) {
            android.util.Log.e(TAG, "Overlay addView null state: ${e.message}")
            false
        } catch (t: Throwable) {
            android.util.Log.e(TAG, "Overlay addView failed", t)
            false
        }
    }

    private fun safeUpdateViewLayout(view: View?, params: WindowManager.LayoutParams): Boolean {
        if (isDestroyed || view == null || !view.isAttachedToWindow) return false
        return runCatching { windowManager.updateViewLayout(view, params) }.isSuccess
    }

    private fun safeRemoveView(view: View?) {
        if (view == null) return
        cancelBatchedLayoutUpdate(view)
        if (!view.isAttachedToWindow && view.parent == null) return
        runCatching { windowManager.removeViewImmediate(view) }
            .onFailure {
                if (view.isAttachedToWindow || view.parent != null) {
                    runCatching { windowManager.removeView(view) }
                }
            }
    }

    private fun scheduleBatchedLayoutUpdate(view: View?, params: WindowManager.LayoutParams) {
        if (isDestroyed || view == null || !view.isAttachedToWindow) return
        pendingLayoutUpdates[view] = params
        if (!layoutBatchScheduled) {
            layoutBatchScheduled = true
            Choreographer.getInstance().postFrameCallback(layoutBatchFrameCallback)
        }
    }

    private fun flushBatchedLayoutUpdateNow(view: View?, params: WindowManager.LayoutParams) {
        if (isDestroyed || view == null) return
        pendingLayoutUpdates.remove(view)
        safeUpdateViewLayout(view, params)
    }

    private fun cancelBatchedLayoutUpdate(view: View?) {
        if (view != null) {
            pendingLayoutUpdates.remove(view)
        }
    }

    private fun cancelAllBatchedLayoutUpdates() {
        if (layoutBatchScheduled) {
            layoutBatchScheduled = false
            runCatching { Choreographer.getInstance().removeFrameCallback(layoutBatchFrameCallback) }
        }
        pendingLayoutUpdates.clear()
    }

    private val displayListener = object : DisplayManager.DisplayListener {
        override fun onDisplayAdded(displayId: Int) = Unit
        override fun onDisplayRemoved(displayId: Int) = Unit
        override fun onDisplayChanged(displayId: Int) {
            if (isDestroyed) return
            syncDisplayRefreshRate()
            val (w, h) = getScreenDimensionsPx()
            if (w != lastScreenWidthPx || h != lastScreenHeightPx) {
                lastScreenWidthPx = w
                lastScreenHeightPx = h
                dismissQuickMenu()
                val rebuilt = rebuildControlWindows()
                reclampToggleBall()
                reclampCursorModeToggle()
                reclampDebugLogButton()
                if (rebuilt) {
                    ensureToggleBallOnTop()
                }
                reclampVirtualCursorOverlay(w, h)
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        try {
            windowManager = getSystemService(Context.WINDOW_SERVICE) as WindowManager
            displayManager = getSystemService(Context.DISPLAY_SERVICE) as DisplayManager
            displayManager.registerDisplayListener(displayListener, mainHandler)
            val (w, h) = getScreenDimensionsPx()
            lastScreenWidthPx = w
            lastScreenHeightPx = h
            syncDisplayRefreshRate()
            createNotificationChannel()
        } catch (e: SecurityException) {
            android.util.Log.e(TAG, "Overlay service init denied: ${e.message}")
            reportWarning("Overlay service lacked system permissions on startup")
            stopSelf()
        } catch (e: IllegalStateException) {
            android.util.Log.e(TAG, "Overlay service init invalid state: ${e.message}")
            reportWarning("Overlay service failed to initialize — please reopen app")
            stopSelf()
        } catch (e: NullPointerException) {
            android.util.Log.e(TAG, "Overlay service init encountered null system service: ${e.message}")
            reportWarning("System window service unavailable — restart Nexus Control")
            stopSelf()
        }
    }

    private fun tryPromoteToForeground(): Boolean {
        return try {
            createNotificationChannel()
            val notification = buildNotification()
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                ServiceCompat.startForeground(
                    this,
                    NOTIFICATION_ID,
                    notification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
                )
            } else {
                startForeground(NOTIFICATION_ID, notification)
            }
            true
        } catch (e: SecurityException) {
            android.util.Log.e(TAG, "startForeground denied: ${e.message}")
            reportWarning("Notification/foreground service permission denied — re-enable notifications")
            false
        } catch (e: IllegalStateException) {
            android.util.Log.e(TAG, "startForeground disallowed in current state: ${e.message}")
            reportWarning("Android blocked starting overlay in background — launch from Nexus Control")
            false
        } catch (e: NullPointerException) {
            android.util.Log.e(TAG, "startForeground hit null notification state: ${e.message}")
            reportWarning("Overlay notification failed to build — reopen Nexus Control")
            false
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            performFullShutdownCleanup()
            stopSelf()
            return START_NOT_STICKY
        }

        // Android 12–16 (API 31–36): always satisfy startForegroundService() contract BEFORE
        // returning early with stopSelf(), preventing ForegroundServiceDidNotStartInTimeException.
        val promoted = tryPromoteToForeground()

        if (!PermissionGuards.safeCanDrawOverlays(this)) {
            reportWarning("Overlay permission missing — grant 'Display over other apps' to start")
            performFullShutdownCleanup()
            stopSelf()
            return START_NOT_STICKY
        }

        val appContainer = PermissionGuards.safeAppContainer(this)
        if (appContainer == null) {
            reportWarning("App state not initialized yet — reopen Nexus Control and retry")
            performFullShutdownCleanup()
            stopSelf()
            return START_NOT_STICKY
        }

        if (!::windowManager.isInitialized || !::displayManager.isInitialized) {
            reportWarning("Overlay window manager unavailable — restart Nexus Control")
            performFullShutdownCleanup()
            stopSelf()
            return START_NOT_STICKY
        }

        if (!promoted) {
            performFullShutdownCleanup()
            stopSelf()
            return START_NOT_STICKY
        }

        isDestroyed = false
        hasPerformedShutdownCleanup = false

        clearWarning()
        val (w, h) = getScreenDimensionsPx()
        lastScreenWidthPx = w
        lastScreenHeightPx = h
        mcCursorX = w * 0.5f
        mcCursorY = h * 0.5f
        syncDisplayRefreshRate()
        appContainer.inputDispatcher.sandboxOnlyMode = false
        appContainer.inputDispatcher.loggingEnabled = false

        touchEngine?.shutdown()
        val engine = NexusTouchEngine(appContainer.shizukuBridge)
        touchEngine = engine
        cursorOverlay?.destroy()
        cursorOverlay = NexusCursorOverlay(this, windowManager)
        detachTierCFallbackSurface()

        appContainer.inputDispatcher.touchEngine = engine
        appContainer.inputDispatcher.cursorPositionProvider = { mcCursorX to mcCursorY }
        appContainer.inputDispatcher.mappedMouseButtonPointResolver = ::resolveMappedMouseButtonPoint
        appContainer.inputDispatcher.onMouseButtonInjectResult = { button, isDown, x, y, mapped, pointerId, ok ->
            logCoreClickIfNeeded(
                button = button,
                isDown = isDown,
                mode = if (isMcCursorModeActive()) "M-C" else "M-A",
                tx = x,
                ty = y,
                mapped = mapped,
                pointerId = pointerId,
                ok = ok
            )
        }
        appContainer.inputDispatcher.onToggleVirtualCursor = {
            postSafe {
                val next = !settingsFlowState.value.virtualCursorEnabled
                serviceScope.launch {
                    appContainer.settingsRepository.setVirtualCursorEnabled(next)
                }
            }
        }
        appContainer.inputDispatcher.onKeyboardRequiresShizukuWarning = { _, message ->
            postSafe {
                Toast.makeText(this@FloatingOverlayService, message, Toast.LENGTH_LONG).show()
            }
        }

        val requestedEdit = intent?.getBooleanExtra(EXTRA_START_EDIT_MODE, false) ?: false
        loggedMouseMoveCount.set(0)
        loggedMouseButtonCount.set(0)
        lastLoggedV2ModeState = null
        isMcLmbHeld = false
        isMcRmbHeld = false
        appContainer.shizukuBridge.onConnectionLost = {
            isMcLmbHeld = false
            isMcRmbHeld = false
            touchEngine?.releaseAllPointers()
            appContainer.inputDispatcher.releaseAll()
        }
        appContainer.shizukuBridge.onTierCFallbackChanged = { needed ->
            postSafe {
                tierCFallbackActive = needed
                syncTierCFallbackSurface()
            }
        }
        appContainer.shizukuBridge.setMouseInputListener(shizukuMouseInputListener)
        appContainer.shizukuBridge.activateOverlaySession(enableVirtualKeyboard = !requestedEdit)
        _isRunning.value = true

        startObservingStateIfNeeded()
        if (requestedEdit) {
            enterEditMode()
        } else {
            isEditMode = false
            syncAllOverlayWindows()
        }

        return START_STICKY
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        if (isDestroyed || !::windowManager.isInitialized || !::displayManager.isInitialized) return
        syncDisplayRefreshRate()
        val (w, h) = getScreenDimensionsPx()
        lastScreenWidthPx = w
        lastScreenHeightPx = h
        dismissQuickMenu()
        val rebuilt = rebuildControlWindows()
        reclampToggleBall()
        reclampCursorModeToggle()
        reclampDebugLogButton()
        if (rebuilt) {
            ensureToggleBallOnTop()
        }
        reclampVirtualCursorOverlay(w, h)
    }

    private fun syncDisplayRefreshRate() {
        val maxSupportedHz = DisplayRefreshOptimizer.resolveMaxRefreshRateHz(this)
        cachedMaxRefreshRateHz = maxSupportedHz
    }

    private fun startObservingStateIfNeeded() {
        if (observersStarted) return
        val appContainer = PermissionGuards.safeAppContainer(this) ?: return
        observersStarted = true

        serviceScope.launch {
            combine(
                appContainer.profileRepository.profilesFlow,
                appContainer.settingsRepository.settingsFlow
            ) { profiles, settings ->
                val active = profiles.firstOrNull { it.id == settings.activeProfileId } ?: profiles.firstOrNull()
                Triple(profiles, active, settings)
            }.collect { (profiles, active, settings) ->
                val previousProfile = activeProfileFlowState.value
                val lookModeChanged = lastObservedCameraLookMode != null &&
                    lastObservedCameraLookMode != settings.cameraLookMode
                val cursorModeChanged = lastObservedCursorMode != null &&
                    lastObservedCursorMode != settings.cursorMode
                val cursorDisabled = lastObservedCursorEnabled == true && !settings.virtualCursorEnabled
                lastObservedCameraLookMode = settings.cameraLookMode
                lastObservedCursorMode = settings.cursorMode
                lastObservedCursorEnabled = settings.virtualCursorEnabled

                profilesFlowState.value = profiles
                activeProfileFlowState.value = active
                settingsFlowState.value = settings
                appContainer.inputDispatcher.cameraLookMode = settings.cameraLookMode
                appContainer.inputDispatcher.updateMouseCpsLimits(
                    lmbUnlimited = settings.lmbCpsUnlimited,
                    lmbMaxCps = settings.lmbMaxCps,
                    rmbUnlimited = settings.rmbCpsUnlimited,
                    rmbMaxCps = settings.rmbMaxCps
                )
                toggleBallView?.updateCpsState(
                    lmbUnlimited = settings.lmbCpsUnlimited,
                    lmbMaxCps = settings.lmbMaxCps,
                    rmbUnlimited = settings.rmbCpsUnlimited,
                    rmbMaxCps = settings.rmbMaxCps
                )

                var rebuilt = false
                if (isEditMode) {
                    val profileSwitched = active != null && active.id != draftProfileId
                    val externalImportOrFirstLoad = (active != null && draftProfileId == null) ||
                        (active != null && previousProfile != null &&
                            active.id == previousProfile.id &&
                            active.updatedAt != previousProfile.updatedAt &&
                            !hasUnsavedChangesState.value)

                    if (profileSwitched || externalImportOrFirstLoad) {
                        loadDraftFromProfile(active)
                        rebuilt = rebuildControlWindows()
                    }
                } else {
                    rebuilt = rebuildControlWindows()
                }
                if (rebuilt) {
                    ensureToggleBallOnTop()
                }
                if (lookModeChanged || cursorModeChanged || cursorDisabled) {
                    resetCameraLookStateForModeTransition()
                }
                syncVirtualMouseWindows()
            }
        }

        serviceScope.launch {
            combine(
                appContainer.shizukuBridge.status,
                ControlAccessibilityService.isConnected
            ) { shizuku, a11y -> Pair(shizuku, a11y) }
                .collect { (shizuku, a11y) ->
                    toggleBallView?.updateState(shizuku, a11y, isHudVisible, isEditMode)
                }
        }
    }

    // ==================== MODE TRANSITIONS (SAFE & NON-BLOCKING) ====================

    private fun postSafe(block: () -> Unit) {
        mainHandler.post {
            if (!isDestroyed) {
                block()
            }
        }
    }

    private fun loadDraftFromProfile(profile: ControlProfile?) {
        draftProfileId = profile?.id
        draftControls = profile?.controls?.toMutableList() ?: mutableListOf()
        hasUnsavedChangesState.value = false
        selectedControlIdsFlowState.value = emptySet()
    }

    private fun enterEditMode() {
        if (isDestroyed) return
        val appContainer = PojavControlApp.from(this).container
        appContainer.inputDispatcher.releaseAll()
        // Disconnect virtual USB keyboard in Edit Mode so Android's soft keyboard (IME) pops up
        // cleanly when editing button labels or profile names.
        appContainer.shizukuBridge.setVirtualKeyboardEnabled(false)
        resetCameraLookStateForModeTransition()
        dismissQuickMenu()
        dismissActiveModal()
        expandedDrawerIds.clear()

        isEditMode = true
        isToolbarVisible = true
        isMultiSelectModeFlowState.value = false
        selectedControlIdsFlowState.value = emptySet()
        loadDraftFromProfile(activeProfileFlowState.value)
        syncAllOverlayWindows()
    }

    private fun ensureOverlayPermissionOrShutdown(): Boolean {
        if (isDestroyed) return false
        if (!PermissionGuards.safeCanDrawOverlays(this)) {
            reportWarning("Overlay permission was revoked — overlay paused safely")
            performFullShutdownCleanup()
            stopSelf()
            return false
        }
        return true
    }

    private fun exitEditMode(autoSaveDraft: Boolean) {
        if (isDestroyed) return
        dismissQuickMenu()
        dismissActiveModal()
        detachToolbarWindow()

        if (autoSaveDraft && hasUnsavedChangesState.value) {
            activeProfileFlowState.value = activeProfileFlowState.value?.copy(
                controls = draftControls.toList()
            )
            persistDraftProfile(showToast = false)
        }

        isMultiSelectModeFlowState.value = false
        selectedControlIdsFlowState.value = emptySet()
        isEditMode = false
        PojavControlApp.from(this).container.shizukuBridge.setVirtualKeyboardEnabled(true)
        syncAllOverlayWindows()
    }

    private fun syncAllOverlayWindows() {
        if (!ensureOverlayPermissionOrShutdown()) return
        PojavControlApp.from(this).container.inputDispatcher.sandboxOnlyMode = false

        val (sw, sh) = cachedScreenDimensionsPx()
        cursorOverlay?.attachIfNeeded(sw, sh, settingsFlowState.value.virtualCursorSizeDp)
        syncTierCFallbackSurface()

        rebuildControlWindows()

        if (isEditMode && isToolbarVisible) {
            attachToolbarWindowIfNeeded()
        } else {
            detachToolbarWindow()
        }

        // Always keep the native Floating Toggle Ball, Cursor Mode Toggle & Debug LOG button on top
        ensureToggleBallOnTop()
        syncCursorModeToggleWindow()
        ensureDebugLogButtonOnTop()

        syncVirtualMouseWindows()
    }

    private fun persistDraftProfile(showToast: Boolean) {
        val base = activeProfileFlowState.value ?: ControlProfile(id = "default", name = "default")
        val snapshotControls = draftControls.toList()
        val updated = base.copy(controls = snapshotControls)
        val appContainer = PojavControlApp.from(this).container
        serviceScope.launch {
            runCatching {
                appContainer.profileRepository.saveProfile(updated)
            }.onSuccess {
                if (draftControls == snapshotControls) {
                    hasUnsavedChangesState.value = false
                }
                if (showToast && !isDestroyed) {
                    Toast.makeText(
                        this@FloatingOverlayService,
                        "Saved \"${updated.name}\" (${updated.controls.size} controls)",
                        Toast.LENGTH_SHORT
                    ).show()
                }
            }.onFailure {
                if (!isDestroyed) {
                    Toast.makeText(
                        this@FloatingOverlayService,
                        "Failed to save \"${updated.name}\"",
                        Toast.LENGTH_SHORT
                    ).show()
                }
            }
        }
    }

    // ==================== WINDOW PARAMS & SAFE TOUCH PASS-THROUGH ====================

    private fun overlayWindowType(): Int {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        } else {
            @Suppress("DEPRECATION")
            WindowManager.LayoutParams.TYPE_PHONE
        }
    }

    private fun resolveSafeTouchAlpha(): Float {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val im = getSystemService(Context.INPUT_SERVICE) as? InputManager
            val maxAllowed = im?.maximumObscuringOpacityForTouch ?: 0.8f
            return maxAllowed.coerceIn(0.5f, 0.8f)
        }
        return 0.95f
    }

    private fun applyCutoutMode(params: WindowManager.LayoutParams) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            params.layoutInDisplayCutoutMode =
                WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
        } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            params.layoutInDisplayCutoutMode =
                WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
        }
    }

    private fun createWrapContentOverlayParams(
        x: Int,
        y: Int,
        watchOutsideTouch: Boolean = false
    ): WindowManager.LayoutParams {
        var flags = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
            WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
            WindowManager.LayoutParams.FLAG_SPLIT_TOUCH or
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
        if (watchOutsideTouch) {
            flags = flags or WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH
        }
        return WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            overlayWindowType(),
            flags,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            this.x = x
            this.y = y
            alpha = resolveSafeTouchAlpha()
            applyCutoutMode(this)
            DisplayRefreshOptimizer.applyHighRefreshRateToOverlayParams(this, cachedMaxRefreshRateHz)
        }
    }

    private fun createToolbarWindowParams(): WindowManager.LayoutParams {
        val flags = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
            WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
            WindowManager.LayoutParams.FLAG_SPLIT_TOUCH or
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
        return WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            overlayWindowType(),
            flags,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = 0
            y = 0
            alpha = resolveSafeTouchAlpha()
            applyCutoutMode(this)
            DisplayRefreshOptimizer.applyHighRefreshRateToOverlayParams(this, cachedMaxRefreshRateHz)
        }
    }

    private fun createFocusableModalParams(): WindowManager.LayoutParams {
        // Deliberately omits FLAG_NOT_FOCUSABLE so OutlinedTextField accepts soft-keyboard input.
        val flags = WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
        return WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            overlayWindowType(),
            flags,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            softInputMode = WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE
            applyCutoutMode(this)
            DisplayRefreshOptimizer.applyHighRefreshRateToOverlayParams(this, cachedMaxRefreshRateHz)
        }
    }

    private fun getScreenDimensionsPx(): Pair<Int, Int> {
        return try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                val bounds = windowManager.currentWindowMetrics.bounds
                Pair(bounds.width().coerceAtLeast(1), bounds.height().coerceAtLeast(1))
            } else {
                val dm = DisplayMetrics()
                @Suppress("DEPRECATION")
                windowManager.defaultDisplay?.getRealMetrics(dm)
                Pair(dm.widthPixels.coerceAtLeast(1), dm.heightPixels.coerceAtLeast(1))
            }
        } catch (e: IllegalStateException) {
            android.util.Log.w(TAG, "getScreenDimensionsPx invalid state: ${e.message}")
            Pair(resources.displayMetrics.widthPixels.coerceAtLeast(1), resources.displayMetrics.heightPixels.coerceAtLeast(1))
        } catch (e: NullPointerException) {
            android.util.Log.w(TAG, "getScreenDimensionsPx null display: ${e.message}")
            Pair(resources.displayMetrics.widthPixels.coerceAtLeast(1), resources.displayMetrics.heightPixels.coerceAtLeast(1))
        }
    }

    private fun cachedScreenDimensionsPx(): Pair<Int, Int> {
        if (lastScreenWidthPx > 0 && lastScreenHeightPx > 0) {
            return Pair(lastScreenWidthPx, lastScreenHeightPx)
        }
        val dims = getScreenDimensionsPx()
        lastScreenWidthPx = dims.first
        lastScreenHeightPx = dims.second
        return dims
    }

    private fun resolveUnobstructedCameraZonePoint(
        preferredX: Float,
        preferredY: Float,
        minX: Float,
        maxX: Float,
        minY: Float,
        maxY: Float
    ): Pair<Float, Float> {
        val startX = preferredX.coerceIn(minX, maxX)
        val startY = preferredY.coerceIn(minY, maxY)
        if (!isPointOccludedByOverlay(startX, startY)) {
            return Pair(startX, startY)
        }
        val radii = floatArrayOf(32f, 72f, 128f, 192f)
        val dirX = floatArrayOf(0f, -1f, 1f, 0f, -0.707f, 0.707f, -0.707f, 0.707f)
        val dirY = floatArrayOf(-1f, 0f, 0f, 1f, -0.707f, -0.707f, 0.707f, 0.707f)
        for (r in radii) {
            for (d in dirX.indices) {
                val cx = (startX + dirX[d] * r).coerceIn(minX, maxX)
                val cy = (startY + dirY[d] * r).coerceIn(minY, maxY)
                if (!isPointOccludedByOverlay(cx, cy)) {
                    return Pair(cx, cy)
                }
            }
        }
        return Pair(startX, startY)
    }

    private val rawScreenLocTmp = IntArray(2)

    private fun resolveControlRawScreenRect(win: AttachedControlWindow): RectF {
        val v = win.view
        if (v.isAttachedToWindow && v.width > 0 && v.height > 0) {
            v.getLocationOnScreen(rawScreenLocTmp)
            val left = rawScreenLocTmp[0].toFloat()
            val top = rawScreenLocTmp[1].toFloat()
            return RectF(left, top, left + v.width.toFloat(), top + v.height.toFloat())
        }
        return RectF(win.rectPx)
    }

    private fun refreshOcclusionSnapshot() {
        val rects = ArrayList<RectF>(controlWindows.size + 1)
        val mappedPoints = HashMap<Int, Pair<Float, Float>>(3)
        for (i in controlWindows.indices) {
            val win = controlWindows[i]
            val r = resolveControlRawScreenRect(win)
            rects.add(r)
            if (!isEditMode && win.control.type != ControlType.JOYSTICK && !win.control.isMacroEnabled()) {
                val effectiveCode = resolveEffectiveButtonKeyCode(win.control)
                if (effectiveCode == MouseKeyCodes.MOUSE_LMB ||
                    effectiveCode == MouseKeyCodes.MOUSE_RMB ||
                    effectiveCode == MouseKeyCodes.MOUSE_MMB
                ) {
                    mappedPoints.putIfAbsent(effectiveCode, Pair(r.centerX(), r.centerY()))
                }
            }
        }
        val ball = toggleBallView
        val bp = toggleBallParams
        if (ball != null && bp != null) {
            val bw = if (ball.width > 0) ball.width else (48f * resources.displayMetrics.density).roundToInt()
            val bh = if (ball.height > 0) ball.height else bw
            rects.add(RectF(bp.x.toFloat(), bp.y.toFloat(), (bp.x + bw).toFloat(), (bp.y + bh).toFloat()))
        }
        val modeBtn = cursorModeToggleView
        val mp = cursorModeToggleParams
        if (modeBtn != null && mp != null) {
            val mw = if (modeBtn.width > 0) modeBtn.width else (48f * resources.displayMetrics.density).roundToInt()
            val mh = if (modeBtn.height > 0) modeBtn.height else mw
            rects.add(RectF(mp.x.toFloat(), mp.y.toFloat(), (mp.x + mw).toFloat(), (mp.y + mh).toFloat()))
        }
        val logBtn = debugLogButtonView
        val lp = debugLogButtonParams
        if (logBtn != null && lp != null) {
            val lw = if (logBtn.width > 0) logBtn.width else (48f * resources.displayMetrics.density).roundToInt()
            val lh = if (logBtn.height > 0) logBtn.height else lw
            rects.add(RectF(lp.x.toFloat(), lp.y.toFloat(), (lp.x + lw).toFloat(), (lp.y + lh).toFloat()))
        }
        occlusionRectsSnapshot = rects
        mappedMousePointsSnapshot = mappedPoints
    }

    private fun resolveMappedMouseButtonPoint(code: Int): Pair<Float, Float>? {
        return mappedMousePointsSnapshot[code]
    }

    private fun isPointOccludedByOverlay(x: Float, y: Float): Boolean {
        val pad = 4f
        val snapshot = occlusionRectsSnapshot
        for (i in snapshot.indices) {
            val r = snapshot[i]
            if (x >= r.left - pad && x <= r.right + pad && y >= r.top - pad && y <= r.bottom + pad) {
                return true
            }
        }
        return false
    }

    // ==================== INDIVIDUAL CONTROL WINDOWS (PLAY + EDIT) ====================

    private fun activeControlList(): List<OverlayControl> {
        return if (isEditMode) {
            draftControls.toList()
        } else {
            activeProfileFlowState.value?.controls ?: emptyList()
        }
    }

    private fun rebuildControlWindows(force: Boolean = false): Boolean {
        if (!ensureOverlayPermissionOrShutdown()) return false
        val controls = activeControlList()
        val (screenW, screenH) = cachedScreenDimensionsPx()
        val swipeThresholdDp = settingsFlowState.value.swipeThresholdDp
        val signature = ControlRenderSignature(
            controls = controls,
            isEditMode = isEditMode,
            isHudVisible = isHudVisible,
            swipeThresholdDp = swipeThresholdDp,
            screenW = screenW,
            screenH = screenH,
            expandedDrawers = if (isEditMode) emptySet() else expandedDrawerIds.toSet()
        )
        if (!force && signature == lastControlRenderSignature) {
            return false
        }

        clearControlWindows()
        lastControlRenderSignature = signature
        if ((!isEditMode && !isHudVisible) || controls.isEmpty()) {
            refreshOcclusionSnapshot()
            return true
        }

        val appContainer = PojavControlApp.from(this).container
        val density = resources.displayMetrics.density
        val screenWidthDp = screenW / density
        val screenHeightDp = screenH / density
        val swipeThreshPx = swipeThresholdDp * density
        val editCallbacks: ControlEditCallbacks? = if (isEditMode) this else null

        controls.forEach { ctrl ->
            val evalCtx = ExpressionEvaluator.Context(
                screenWidthDp = screenWidthDp,
                screenHeightDp = screenHeightDp,
                controlWidthDp = ctrl.widthDp,
                controlHeightDp = ctrl.heightDp,
                density = density
            )
            val xDp = ExpressionEvaluator.evaluateOrDefault(ctrl.xExpression, evalCtx, 40f)
                .coerceIn(0f, (screenWidthDp - ctrl.widthDp).coerceAtLeast(0f))
            val yDp = ExpressionEvaluator.evaluateOrDefault(ctrl.yExpression, evalCtx, 40f)
                .coerceIn(0f, (screenHeightDp - ctrl.heightDp).coerceAtLeast(0f))

            val leftPx = (xDp * density).roundToInt()
            val topPx = (yDp * density).roundToInt()
            val widthPx = (ctrl.widthDp * density).roundToInt().coerceAtLeast(24)
            val heightPx = (ctrl.heightDp * density).roundToInt().coerceAtLeast(24)

            val view: View = when (ctrl.type) {
                ControlType.BUTTON, ControlType.MACRO -> PlayControlButtonView(
                    context = this,
                    control = ctrl,
                    targetWidthPx = widthPx,
                    targetHeightPx = heightPx,
                    isEditMode = isEditMode,
                    swipeThresholdPx = swipeThreshPx,
                    inputDispatcher = appContainer.inputDispatcher,
                    swipeCoordinator = this,
                    editCallbacks = editCallbacks,
                    initialBulkSelected = isEditMode &&
                        isMultiSelectModeFlowState.value &&
                        ctrl.id in selectedControlIdsFlowState.value
                )
                ControlType.JOYSTICK -> PlayJoystickView(
                    context = this,
                    control = ctrl,
                    targetWidthPx = widthPx,
                    targetHeightPx = heightPx,
                    isEditMode = isEditMode,
                    inputDispatcher = appContainer.inputDispatcher,
                    editCallbacks = editCallbacks
                )
                ControlType.DRAWER -> {
                    var headerRef: PlayDrawerHeaderView? = null
                    val drawerView = PlayDrawerHeaderView(
                        context = this,
                        control = ctrl,
                        targetWidthPx = widthPx,
                        targetHeightPx = heightPx,
                        isEditMode = isEditMode,
                        expanded = !isEditMode && ctrl.id in expandedDrawerIds,
                        onToggleExpanded = {
                            headerRef?.let { toggleDrawerExpanded(ctrl, it) }
                        },
                        editCallbacks = editCallbacks
                    )
                    headerRef = drawerView
                    drawerView
                }
            }

            addControlWindow(ctrl, view, leftPx, topPx, widthPx, heightPx)

            // Attach expanded Drawer children in Play Mode as individual WRAP_CONTENT windows
            if (!isEditMode && ctrl.type == ControlType.DRAWER && ctrl.id in expandedDrawerIds) {
                attachDrawerChildWindows(ctrl, leftPx, topPx, widthPx, heightPx, screenW, screenH, density, swipeThreshPx)
            }
        }
        refreshOcclusionSnapshot()
        return true
    }

    private fun attachDrawerChildWindows(
        ctrl: OverlayControl,
        leftPx: Int,
        topPx: Int,
        widthPx: Int,
        heightPx: Int,
        screenW: Int,
        screenH: Int,
        density: Float,
        swipeThreshPx: Float
    ) {
        val appContainer = PojavControlApp.from(this).container
        val gapPx = (4f * density).roundToInt()
        val flipUp = ctrl.drawerOrientation == DrawerOrientation.VERTICAL &&
            (topPx + heightPx + ctrl.children.size * (heightPx + gapPx) > screenH)
        val flipLeft = ctrl.drawerOrientation == DrawerOrientation.HORIZONTAL &&
            (leftPx + widthPx + ctrl.children.size * (widthPx + gapPx) > screenW)

        var curX = if (ctrl.drawerOrientation == DrawerOrientation.HORIZONTAL) {
            if (flipLeft) leftPx - gapPx else leftPx + widthPx + gapPx
        } else leftPx

        var curY = if (ctrl.drawerOrientation == DrawerOrientation.VERTICAL) {
            if (flipUp) topPx - gapPx else topPx + heightPx + gapPx
        } else topPx

        ctrl.children.forEach { child ->
            val cW = (child.widthDp * density).roundToInt().coerceAtLeast(24)
            val cH = (child.heightDp * density).roundToInt().coerceAtLeast(24)
            val childLeft =
                if (ctrl.drawerOrientation == DrawerOrientation.HORIZONTAL && flipLeft) curX - cW else curX
            val childTop =
                if (ctrl.drawerOrientation == DrawerOrientation.VERTICAL && flipUp) curY - cH else curY

            val childView = PlayControlButtonView(
                context = this,
                control = child,
                targetWidthPx = cW,
                targetHeightPx = cH,
                isEditMode = false,
                swipeThresholdPx = swipeThreshPx,
                inputDispatcher = appContainer.inputDispatcher,
                swipeCoordinator = this,
                editCallbacks = null
            )
            addControlWindow(child, childView, childLeft, childTop, cW, cH, parentDrawerId = ctrl.id)

            if (ctrl.drawerOrientation == DrawerOrientation.VERTICAL) {
                curY = if (flipUp) childTop - gapPx else childTop + cH + gapPx
            } else {
                curX = if (flipLeft) childLeft - gapPx else childLeft + cW + gapPx
            }
        }
    }

    /**
     * Incrementally expands or collapses only the targeted Drawer's child windows in Play Mode,
     * leaving active Joysticks, Buttons, and Camera gestures completely uninterrupted.
     */
    private fun toggleDrawerExpanded(drawerControl: OverlayControl, drawerHeaderView: PlayDrawerHeaderView) {
        if (isDestroyed || isEditMode) return
        val currentlyExpanded = drawerControl.id in expandedDrawerIds
        if (currentlyExpanded) {
            expandedDrawerIds.remove(drawerControl.id)
            drawerHeaderView.setExpanded(false)
            val iter = controlWindows.iterator()
            while (iter.hasNext()) {
                val item = iter.next()
                if (item.parentDrawerId == drawerControl.id) {
                    iter.remove()
                    cancelBatchedLayoutUpdate(item.view)
                    (item.view as? PlayControlButtonView)?.releaseIfHeld()
                    runCatching { windowManager.removeViewImmediate(item.view) }
                        .onFailure { runCatching { windowManager.removeView(item.view) } }
                }
            }
        } else {
            if (!ensureOverlayPermissionOrShutdown()) return
            expandedDrawerIds.add(drawerControl.id)
            drawerHeaderView.setExpanded(true)
            val headerItem = controlWindows.firstOrNull { it.view === drawerHeaderView }
                ?: controlWindows.firstOrNull { it.control.id == drawerControl.id }
            if (headerItem != null) {
                val (screenW, screenH) = cachedScreenDimensionsPx()
                val density = resources.displayMetrics.density
                val swipeThreshPx = settingsFlowState.value.swipeThresholdDp * density
                attachDrawerChildWindows(
                    ctrl = drawerControl,
                    leftPx = headerItem.params.x,
                    topPx = headerItem.params.y,
                    widthPx = headerItem.rectPx.width().roundToInt().coerceAtLeast(24),
                    heightPx = headerItem.rectPx.height().roundToInt().coerceAtLeast(24),
                    screenW = screenW,
                    screenH = screenH,
                    density = density,
                    swipeThreshPx = swipeThreshPx
                )
            }
        }
        lastControlRenderSignature = lastControlRenderSignature?.copy(
            expandedDrawers = expandedDrawerIds.toSet()
        )
        refreshOcclusionSnapshot()
        ensureToggleBallOnTop()
        cursorOverlay?.ensureOnTop()
    }

    private fun isMappedMouseButtonPassThroughControl(control: OverlayControl): Boolean {
        if (isEditMode || control.type == ControlType.JOYSTICK || control.type == ControlType.DRAWER || control.isMacroEnabled()) {
            return false
        }
        val effectiveCode = resolveEffectiveButtonKeyCode(control)
        return effectiveCode == MouseKeyCodes.MOUSE_LMB || effectiveCode == MouseKeyCodes.MOUSE_RMB
    }

    private fun addControlWindow(
        control: OverlayControl,
        view: View,
        leftPx: Int,
        topPx: Int,
        widthPx: Int,
        heightPx: Int,
        parentDrawerId: String? = null
    ) {
        val params = createWrapContentOverlayParams(x = leftPx, y = topPx)
        if (isMappedMouseButtonPassThroughControl(control)) {
            params.flags = params.flags or
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
        }
        if (safeAddView(view, params)) {
            controlWindows.add(
                AttachedControlWindow(
                    control = control,
                    view = view,
                    params = params,
                    rectPx = RectF(
                        leftPx.toFloat(),
                        topPx.toFloat(),
                        (leftPx + widthPx).toFloat(),
                        (topPx + heightPx).toFloat()
                    ),
                    parentDrawerId = parentDrawerId
                )
            )
            if (!isEditMode && control.type != ControlType.JOYSTICK && !control.isMacroEnabled()) {
                val effectiveCode = resolveEffectiveButtonKeyCode(control)
                if (effectiveCode == MouseKeyCodes.MOUSE_LMB ||
                    effectiveCode == MouseKeyCodes.MOUSE_RMB ||
                    effectiveCode == MouseKeyCodes.MOUSE_MMB
                ) {
                    view.post {
                        if (!isDestroyed && view.isAttachedToWindow) {
                            refreshOcclusionSnapshot()
                        }
                    }
                }
            }
        }
    }

    private fun clearControlWindows() {
        lastControlRenderSignature = null
        controlWindows.forEach { item ->
            cancelBatchedLayoutUpdate(item.view)
            when (val v = item.view) {
                is PlayControlButtonView -> v.releaseIfHeld()
                is PlayJoystickView -> v.releaseAllKeys()
            }
            runCatching { windowManager.removeViewImmediate(item.view) }
                .onFailure { runCatching { windowManager.removeView(item.view) } }
        }
        controlWindows.clear()
        refreshOcclusionSnapshot()
    }

    // ==================== NATIVE EDIT-MODE DRAG, RESIZE & TAP CALLBACKS ====================

    override fun onControlDragDelta(controlId: String, dxPx: Int, dyPx: Int) {
        val item = controlWindows.firstOrNull { it.control.id == controlId } ?: return
        val (sw, sh) = cachedScreenDimensionsPx()
        val w = item.rectPx.width().roundToInt()
        val h = item.rectPx.height().roundToInt()
        val nextX = (item.params.x + dxPx).coerceIn(0, (sw - w).coerceAtLeast(0))
        val nextY = (item.params.y + dyPx).coerceIn(0, (sh - h).coerceAtLeast(0))
        if (nextX == item.params.x && nextY == item.params.y) return
        item.params.x = nextX
        item.params.y = nextY
        item.rectPx.offsetTo(nextX.toFloat(), nextY.toFloat())
        scheduleBatchedLayoutUpdate(item.view, item.params)
    }

    override fun onControlDragEnd(controlId: String) {
        val item = controlWindows.firstOrNull { it.control.id == controlId } ?: return
        val density = resources.displayMetrics.density
        val (sw, sh) = cachedScreenDimensionsPx()
        val screenWidthDp = sw / density
        val screenHeightDp = sh / density
        val settings = settingsFlowState.value

        var xDp = item.params.x / density
        var yDp = item.params.y / density
        if (settings.gridSnapEnabled && settings.gridSnapSizeDp > 0) {
            val step = settings.gridSnapSizeDp.toFloat()
            xDp = (round(xDp / step) * step).coerceIn(0f, (screenWidthDp - item.control.widthDp).coerceAtLeast(0f))
            yDp = (round(yDp / step) * step).coerceIn(0f, (screenHeightDp - item.control.heightDp).coerceAtLeast(0f))
            val snappedX = (xDp * density).roundToInt()
            val snappedY = (yDp * density).roundToInt()
            item.params.x = snappedX
            item.params.y = snappedY
            item.rectPx.offsetTo(snappedX.toFloat(), snappedY.toFloat())
        }
        flushBatchedLayoutUpdateNow(item.view, item.params)
        refreshOcclusionSnapshot()

        val idx = draftControls.indexOfFirst { it.id == controlId }
        if (idx >= 0) {
            val current = draftControls[idx]
            val newXExpr = ExpressionEvaluator.toResponsiveExpression(
                posDp = xDp,
                screenSpanDp = screenWidthDp,
                controlSpanDp = current.widthDp,
                screenVar = "\$screen_width",
                sizeVar = "\$width"
            )
            val newYExpr = ExpressionEvaluator.toResponsiveExpression(
                posDp = yDp,
                screenSpanDp = screenHeightDp,
                controlSpanDp = current.heightDp,
                screenVar = "\$screen_height",
                sizeVar = "\$height"
            )
            draftControls[idx] = current.copy(xExpression = newXExpr, yExpression = newYExpr)
            hasUnsavedChangesState.value = true
        }
    }

    override fun onControlResizeDelta(controlId: String, newWidthPx: Int, newHeightPx: Int) {
        val item = controlWindows.firstOrNull { it.control.id == controlId } ?: return
        item.rectPx.right = item.rectPx.left + newWidthPx
        item.rectPx.bottom = item.rectPx.top + newHeightPx
        scheduleBatchedLayoutUpdate(item.view, item.params)
    }

    override fun onControlResizeEnd(controlId: String, finalWidthPx: Int, finalHeightPx: Int) {
        val item = controlWindows.firstOrNull { it.control.id == controlId } ?: return
        flushBatchedLayoutUpdateNow(item.view, item.params)
        refreshOcclusionSnapshot()
        val density = resources.displayMetrics.density
        val (sw, sh) = cachedScreenDimensionsPx()
        val screenWidthDp = sw / density
        val screenHeightDp = sh / density

        val newWidthDp = (finalWidthPx / density).coerceIn(24f, 360f)
        val newHeightDp = (finalHeightPx / density).coerceIn(24f, 360f)
        val xDp = (item.params.x / density).coerceIn(0f, (screenWidthDp - newWidthDp).coerceAtLeast(0f))
        val yDp = (item.params.y / density).coerceIn(0f, (screenHeightDp - newHeightDp).coerceAtLeast(0f))

        val idx = draftControls.indexOfFirst { it.id == controlId }
        if (idx >= 0) {
            val current = draftControls[idx]
            val newXExpr = ExpressionEvaluator.toResponsiveExpression(
                posDp = xDp,
                screenSpanDp = screenWidthDp,
                controlSpanDp = newWidthDp,
                screenVar = "\$screen_width",
                sizeVar = "\$width"
            )
            val newYExpr = ExpressionEvaluator.toResponsiveExpression(
                posDp = yDp,
                screenSpanDp = screenHeightDp,
                controlSpanDp = newHeightDp,
                screenVar = "\$screen_height",
                sizeVar = "\$height"
            )
            draftControls[idx] = current.copy(
                widthDp = newWidthDp,
                heightDp = newHeightDp,
                xExpression = newXExpr,
                yExpression = newYExpr
            )
            hasUnsavedChangesState.value = true
        }
    }

    override fun onControlEditTap(controlId: String) {
        postSafe {
            val target = draftControls.firstOrNull { it.id == controlId } ?: return@postSafe
            if (isMultiSelectModeFlowState.value) {
                if (target.type == ControlType.BUTTON || target.type == ControlType.MACRO) {
                    val current = selectedControlIdsFlowState.value
                    val nowSelected = controlId !in current
                    selectedControlIdsFlowState.value = if (nowSelected) current + controlId else current - controlId
                    val btnView = controlWindows.firstOrNull { it.control.id == controlId }?.view as? PlayControlButtonView
                    btnView?.setEditBulkSelected(nowSelected)
                } else {
                    Toast.makeText(this, "Swipeable applies to buttons & macros", Toast.LENGTH_SHORT).show()
                }
            } else {
                showControlPropertiesModal(target)
            }
        }
    }

    private fun toggleMultiSelectMode() {
        val next = !isMultiSelectModeFlowState.value
        isMultiSelectModeFlowState.value = next
        if (!next) {
            selectedControlIdsFlowState.value = emptySet()
            refreshBulkSelectionVisuals(emptySet())
        }
    }

    private fun selectAllButtonsInEdit() {
        val allIds = draftControls
            .filter { it.type == ControlType.BUTTON || it.type == ControlType.MACRO }
            .map { it.id }
            .toSet()
        selectedControlIdsFlowState.value = allIds
        refreshBulkSelectionVisuals(allIds)
    }

    private fun clearBulkSelection() {
        selectedControlIdsFlowState.value = emptySet()
        refreshBulkSelectionVisuals(emptySet())
    }

    private fun refreshBulkSelectionVisuals(selectedIds: Set<String>) {
        for (i in controlWindows.indices) {
            val item = controlWindows[i]
            val btnView = item.view as? PlayControlButtonView ?: continue
            btnView.setEditBulkSelected(item.control.id in selectedIds)
        }
    }

    private fun applyBulkSwipeable(enabled: Boolean) {
        val selectedIds = selectedControlIdsFlowState.value
        if (selectedIds.isEmpty()) return
        var updatedCount = 0
        for (i in draftControls.indices) {
            val ctrl = draftControls[i]
            if (ctrl.id in selectedIds && (ctrl.type == ControlType.BUTTON || ctrl.type == ControlType.MACRO)) {
                draftControls[i] = ctrl.copy(swipeable = enabled)
                updatedCount++
            }
        }
        if (updatedCount > 0) {
            persistDraftProfile(showToast = false)
            rebuildControlWindows(force = true)
            ensureToggleBallOnTop()
            Toast.makeText(
                this,
                "Swipeable ${if (enabled) "ON" else "OFF"} for $updatedCount ${if (updatedCount == 1) "button" else "buttons"}",
                Toast.LENGTH_SHORT
            ).show()
        }
    }

    // ==================== SWIPEABLE HOTBAR & LMB/RMB COORDINATION (PLAY MODE) ====================

    override fun findSwipeableControlAt(rawX: Float, rawY: Float): SwipeableTarget? {
        if (isEditMode) return null
        for (i in controlWindows.indices.reversed()) {
            val item = controlWindows[i]
            if ((item.control.type == ControlType.BUTTON || item.control.type == ControlType.MACRO) &&
                item.control.swipeable &&
                !item.control.isToggle &&
                item.rectPx.contains(rawX, rawY)
            ) {
                val isMacro = item.control.isMacroEnabled()
                return SwipeableTarget(
                    controlId = item.control.id,
                    keyCode = resolveEffectiveButtonKeyCode(item.control),
                    name = item.control.name,
                    extraKeyCodes = item.control.extraKeyCodes,
                    isMacro = isMacro,
                    macroSlots = if (isMacro) item.control.effectiveMacroSlots() else emptyList(),
                    macroExecutionMode = item.control.effectiveMacroExecutionMode()
                )
            }
        }
        return null
    }

    override fun setExternalPressedVisual(controlId: String, pressed: Boolean) {
        val target = controlWindows.firstOrNull { it.control.id == controlId }?.view as? PlayControlButtonView
        target?.setExternalPressed(pressed)
    }

    // ==================== ALWAYS-ALIVE NATIVE FLOATING TOGGLE BALL ====================

    private fun ensureToggleBallOnTop() {
        val existing = toggleBallView
        val existingParams = toggleBallParams
        val appContainer = PojavControlApp.from(this).container

        if (existing != null && existingParams != null) {
            existing.updateState(
                shizukuStatus = appContainer.shizukuBridge.status.value,
                accessibilityConnected = ControlAccessibilityService.isConnected.value,
                hudVisible = isHudVisible,
                isEditMode = isEditMode
            )
            val currentSettings = settingsFlowState.value
            existing.updateCpsState(
                lmbUnlimited = currentSettings.lmbCpsUnlimited,
                lmbMaxCps = currentSettings.lmbMaxCps,
                rmbUnlimited = currentSettings.rmbCpsUnlimited,
                rmbMaxCps = currentSettings.rmbMaxCps
            )
            if (existing.hasActiveTouch()) {
                pendingToggleBallLiftAfterDrag = true
            } else {
                pendingToggleBallLiftAfterDrag = false
                // Re-attach native ball view so it stays above newly created control/toolbar windows
                safeRemoveView(existing)
                safeAddView(existing, existingParams)
            }
            ensureCursorModeToggleOnTop()
            ensureDebugLogButtonOnTop()
            if (isMcCursorModeActive()) {
                cursorOverlay?.ensureOnTop()
            }
            return
        }

        val density = resources.displayMetrics.density
        val sizePx = (48f * density).roundToInt()
        val marginPx = (10f * density).roundToInt()
        val startY = (68f * density).roundToInt()

        val params = createWrapContentOverlayParams(x = marginPx, y = startY)

        val ball = PlayToggleBallView(
            context = this,
            targetSizePx = sizePx,
            onTap = {
                postSafe {
                    if (pendingToggleBallLiftAfterDrag) {
                        pendingToggleBallLiftAfterDrag = false
                        ensureToggleBallOnTop()
                    }
                    toggleQuickMenu()
                }
            },
            onDragStart = { postSafe { if (quickMenuWindow != null) dismissQuickMenu() } },
            onDragDelta = { dx, dy ->
                val (sw, sh) = cachedScreenDimensionsPx()
                val nextX = (params.x + dx).coerceIn(marginPx, (sw - sizePx - marginPx).coerceAtLeast(marginPx))
                val nextY = (params.y + dy).coerceIn(marginPx, (sh - sizePx - marginPx).coerceAtLeast(marginPx))
                if (nextX != params.x || nextY != params.y) {
                    params.x = nextX
                    params.y = nextY
                    scheduleBatchedLayoutUpdate(toggleBallView, params)
                }
            },
            onDragEnd = {
                val (sw, _) = cachedScreenDimensionsPx()
                params.x =
                    if (params.x + sizePx / 2 < sw / 2) marginPx
                    else (sw - sizePx - marginPx).coerceAtLeast(marginPx)
                flushBatchedLayoutUpdateNow(toggleBallView, params)
                refreshOcclusionSnapshot()
                if (pendingToggleBallLiftAfterDrag) {
                    pendingToggleBallLiftAfterDrag = false
                    postSafe { ensureToggleBallOnTop() }
                }
            }
        ).apply {
            updateState(
                shizukuStatus = appContainer.shizukuBridge.status.value,
                accessibilityConnected = ControlAccessibilityService.isConnected.value,
                hudVisible = isHudVisible,
                isEditMode = isEditMode
            )
            val currentSettings = settingsFlowState.value
            updateCpsState(
                lmbUnlimited = currentSettings.lmbCpsUnlimited,
                lmbMaxCps = currentSettings.lmbMaxCps,
                rmbUnlimited = currentSettings.rmbCpsUnlimited,
                rmbMaxCps = currentSettings.rmbMaxCps
            )
        }

        toggleBallParams = params
        toggleBallView = ball
        runCatching { windowManager.addView(ball, params) }
        refreshOcclusionSnapshot()
    }

    private fun reclampToggleBall() {
        val ball = toggleBallView ?: return
        val params = toggleBallParams ?: return
        val density = resources.displayMetrics.density
        val sizePx = (48f * density).roundToInt()
        val marginPx = (10f * density).roundToInt()
        val (sw, sh) = getScreenDimensionsPx()
        params.x = params.x.coerceIn(marginPx, (sw - sizePx - marginPx).coerceAtLeast(marginPx))
        params.y = params.y.coerceIn(marginPx, (sh - sizePx - marginPx).coerceAtLeast(marginPx))
        runCatching { windowManager.updateViewLayout(ball, params) }
        refreshOcclusionSnapshot()
    }

    private fun detachToggleBall() {
        toggleBallView?.let { v ->
            runCatching { windowManager.removeViewImmediate(v) }
                .onFailure { runCatching { windowManager.removeView(v) } }
        }
        toggleBallView = null
        toggleBallParams = null
        refreshOcclusionSnapshot()
    }

    // ==================== PINNED FLOATING MODE CYCLE BUTTON (M-A <-> M-C) ====================

    private fun pinnedModeCycleAnchorPx(
        screenW: Int,
        screenH: Int,
        sizePx: Int,
        marginPx: Int
    ): Pair<Int, Int> {
        val density = resources.displayMetrics.density
        val x = marginPx.coerceIn(marginPx, (screenW - sizePx - marginPx).coerceAtLeast(marginPx))
        val y = ((68f * density).roundToInt() + (56f * density).roundToInt())
            .coerceIn(marginPx, (screenH - sizePx - marginPx).coerceAtLeast(marginPx))
        return x to y
    }

    private fun syncCursorModeToggleWindow() {
        if (isDestroyed || !PermissionGuards.safeCanDrawOverlays(this)) return
        val settings = settingsFlowState.value
        val activeInputMode = settings.resolveOverlayInputMode()
        val density = resources.displayMetrics.density
        val sizePx = (48f * density).roundToInt()
        val marginPx = (10f * density).roundToInt()
        val (sw, sh) = cachedScreenDimensionsPx()
        val (pinX, pinY) = pinnedModeCycleAnchorPx(sw, sh, sizePx, marginPx)

        val existing = cursorModeToggleView
        val existingParams = cursorModeToggleParams
        if (existing != null && existingParams != null) {
            existing.updateState(settings.virtualCursorEnabled, activeInputMode)
            if (existingParams.x != pinX || existingParams.y != pinY) {
                existingParams.x = pinX
                existingParams.y = pinY
                if (existing.isAttachedToWindow) {
                    runCatching { windowManager.updateViewLayout(existing, existingParams) }
                    refreshOcclusionSnapshot()
                }
            }
            return
        }

        val params = createWrapContentOverlayParams(x = pinX, y = pinY)
        val toggleView = PlayCursorModeToggleView(
            context = this,
            targetSizePx = sizePx,
            onTap = {
                postSafe {
                    if (pendingCursorModeLiftAfterDrag) {
                        pendingCursorModeLiftAfterDrag = false
                        ensureCursorModeToggleOnTop()
                    }
                    cycleOverlayInputModeFromButton()
                }
            }
        ).apply {
            updateState(settings.virtualCursorEnabled, activeInputMode)
        }

        cursorModeToggleParams = params
        cursorModeToggleView = toggleView
        runCatching { windowManager.addView(toggleView, params) }
        refreshOcclusionSnapshot()
    }

    private fun ensureCursorModeToggleOnTop() {
        if (isDestroyed || !PermissionGuards.safeCanDrawOverlays(this)) return
        val existing = cursorModeToggleView ?: return
        val existingParams = cursorModeToggleParams ?: return
        val settings = settingsFlowState.value
        existing.updateState(settings.virtualCursorEnabled, settings.resolveOverlayInputMode())
        if (existing.hasActiveTouch()) {
            pendingCursorModeLiftAfterDrag = true
            return
        }
        pendingCursorModeLiftAfterDrag = false
        safeRemoveView(existing)
        safeAddView(existing, existingParams)
    }

    private fun reclampCursorModeToggle() {
        val view = cursorModeToggleView ?: return
        val params = cursorModeToggleParams ?: return
        val density = resources.displayMetrics.density
        val sizePx = (48f * density).roundToInt()
        val marginPx = (10f * density).roundToInt()
        val (sw, sh) = getScreenDimensionsPx()
        val (pinX, pinY) = pinnedModeCycleAnchorPx(sw, sh, sizePx, marginPx)
        params.x = pinX
        params.y = pinY
        runCatching { windowManager.updateViewLayout(view, params) }
        refreshOcclusionSnapshot()
    }

    private fun detachCursorModeToggle() {
        cursorModeToggleView?.let { v ->
            v.resetTouchState()
            runCatching { windowManager.removeViewImmediate(v) }
                .onFailure { runCatching { windowManager.removeView(v) } }
        }
        cursorModeToggleView = null
        cursorModeToggleParams = null
        refreshOcclusionSnapshot()
    }

    // ==================== FLOATING DEBUG LOG HUD & VIEWER DIALOG ====================

    private fun debugLogButtonAnchorPx(
        screenW: Int,
        screenH: Int,
        btnSizePx: Int,
        marginPx: Int
    ): Pair<Int, Int> {
        val x = (screenW - btnSizePx - marginPx).coerceAtLeast(marginPx)
        val y = marginPx.coerceIn(0, (screenH - btnSizePx).coerceAtLeast(0))
        return x to y
    }

    private fun ensureDebugLogButtonOnTop() {
        if (isDestroyed || !PermissionGuards.safeCanDrawOverlays(this)) return
        val existing = debugLogButtonView
        val existingParams = debugLogButtonParams
        if (existing != null && existingParams != null) {
            safeRemoveView(existing)
            safeAddView(existing, existingParams)
            return
        }

        val density = resources.displayMetrics.density
        val sizePx = (48f * density).roundToInt()
        val marginPx = (10f * density).roundToInt()
        val (sw, sh) = cachedScreenDimensionsPx()
        val (anchorX, anchorY) = debugLogButtonAnchorPx(sw, sh, sizePx, marginPx)
        val params = createWrapContentOverlayParams(x = anchorX, y = anchorY)

        val button = TextView(this).apply {
            text = "LOG"
            contentDescription = "Open error log viewer"
            setTextColor(AndroidColor.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
            gravity = Gravity.CENTER
            minWidth = sizePx
            minHeight = sizePx
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(AndroidColor.argb(145, 18, 22, 30))
                setStroke((1.5f * density).roundToInt().coerceAtLeast(1), AndroidColor.argb(170, 255, 255, 255))
            }
            setOnClickListener {
                postSafe { showErrorLogDialog() }
            }
        }

        debugLogButtonParams = params
        debugLogButtonView = button
        safeAddView(button, params)
        refreshOcclusionSnapshot()
    }

    private fun reclampDebugLogButton() {
        val view = debugLogButtonView ?: return
        val params = debugLogButtonParams ?: return
        val density = resources.displayMetrics.density
        val sizePx = (48f * density).roundToInt()
        val marginPx = (10f * density).roundToInt()
        val (sw, sh) = getScreenDimensionsPx()
        val (anchorX, anchorY) = debugLogButtonAnchorPx(sw, sh, sizePx, marginPx)
        params.x = anchorX
        params.y = anchorY
        safeUpdateViewLayout(view, params)
        refreshOcclusionSnapshot()
    }

    private fun showErrorLogDialog() {
        if (isDestroyed || !PermissionGuards.safeCanDrawOverlays(this)) return
        runCatching { debugLogDialog?.dismiss() }
        debugLogDialog = null

        val logsText = LogBuffer.getLogs()
        val density = resources.displayMetrics.density
        val padPx = (16f * density).roundToInt()

        val textView = TextView(this).apply {
            text = logsText
            setTextColor(AndroidColor.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            typeface = Typeface.MONOSPACE
            setTextIsSelectable(true)
            setPadding(padPx, padPx / 2, padPx, padPx / 2)
        }
        val scrollView = ScrollView(this).apply {
            addView(textView)
        }

        val dialog = AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
            .setTitle("Nexus Control Error Logs")
            .setView(scrollView)
            .setPositiveButton("Copy Log") { _, _ ->
                val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                clipboard?.setPrimaryClip(ClipData.newPlainText("Nexus Control Error Logs", logsText))
                Toast.makeText(this, "Error logs copied to clipboard", Toast.LENGTH_SHORT).show()
            }
            .setNeutralButton("Clear") { _, _ ->
                LogBuffer.clear()
                Toast.makeText(this, "Logs cleared", Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton("Close", null)
            .create()

        dialog.window?.setType(overlayWindowType())
        dialog.setOnDismissListener {
            if (debugLogDialog === dialog) {
                debugLogDialog = null
            }
        }
        debugLogDialog = dialog
        runCatching { dialog.show() }
            .onFailure { t ->
                LogBuffer.log(t)
                Toast.makeText(this, "Unable to show log dialog: ${t.javaClass.simpleName}", Toast.LENGTH_SHORT).show()
            }
    }

    private fun detachDebugLogButton() {
        runCatching { debugLogDialog?.dismiss() }
        debugLogDialog = null
        debugLogButtonView?.let { v ->
            runCatching { windowManager.removeViewImmediate(v) }
                .onFailure { runCatching { windowManager.removeView(v) } }
        }
        debugLogButtonView = null
        debugLogButtonParams = null
        refreshOcclusionSnapshot()
    }

    private fun resetAllActiveInputsForModeSwitch() {
        for (i in controlWindows.indices) {
            when (val v = controlWindows[i].view) {
                is PlayControlButtonView -> v.releaseIfHeld()
                is PlayJoystickView -> v.releaseAllKeys()
            }
        }
        cursorModeToggleView?.resetTouchState()
        resetCameraLookStateForModeTransition()
        PojavControlApp.from(this).container.inputDispatcher.releaseAll()
    }

    private fun cycleOverlayInputModeFromButton() {
        val settings = settingsFlowState.value
        val currentMode = settings.resolveOverlayInputMode()
        // If the cursor system was disabled while sitting on M-C (or M-A), first enable
        // the displayed mode instead of skipping past M-C straight into M-A.
        val targetMode = if (!settings.virtualCursorEnabled) {
            currentMode
        } else {
            currentMode.next()
        }
        applyOverlayInputModeImmediate(mode = targetMode, showToast = true)
    }

    private fun applyOverlayInputModeImmediate(
        mode: OverlayInputMode,
        showToast: Boolean
    ) {
        val appContainer = PojavControlApp.from(this).container
        val (sw, sh) = cachedScreenDimensionsPx()
        resetAllActiveInputsForModeSwitch()

        if (mode == OverlayInputMode.MODE_C_VIRTUAL_MOUSE) {
            mcCursorX = mcCursorX.coerceIn(0f, (sw - 1).coerceAtLeast(1).toFloat())
            mcCursorY = mcCursorY.coerceIn(0f, (sh - 1).coerceAtLeast(1).toFloat())
        }

        val currentSettings = settingsFlowState.value
        val nextCameraLookMode = mode.cameraLookMode ?: currentSettings.cameraLookMode
        val updatedSettings = currentSettings.copy(
            virtualCursorEnabled = true,
            cursorMode = mode.cursorMode,
            cameraLookMode = nextCameraLookMode
        )
        settingsFlowState.value = updatedSettings
        lastObservedCursorEnabled = true
        lastObservedCursorMode = mode.cursorMode
        lastObservedCameraLookMode = nextCameraLookMode
        appContainer.inputDispatcher.cameraLookMode = nextCameraLookMode

        syncVirtualMouseWindows()
        cursorModeToggleView?.updateState(true, mode)
        serviceScope.launch {
            appContainer.settingsRepository.applyOverlayInputMode(mode, enabled = true)
        }
        if (showToast) {
            Toast.makeText(
                this,
                "${mode.badgeLabel} · ${mode.displayName}",
                Toast.LENGTH_SHORT
            ).show()
        }
    }

    private fun applyCursorModeImmediate(
        enabled: Boolean,
        mode: CursorMode,
        showToast: Boolean
    ) {
        val appContainer = PojavControlApp.from(this).container
        val (sw, sh) = cachedScreenDimensionsPx()
        resetAllActiveInputsForModeSwitch()

        if (enabled && mode == CursorMode.VISIBLE) {
            mcCursorX = mcCursorX.coerceIn(0f, (sw - 1).coerceAtLeast(1).toFloat())
            mcCursorY = mcCursorY.coerceIn(0f, (sh - 1).coerceAtLeast(1).toFloat())
        }
        val updatedSettings = settingsFlowState.value.copy(
            virtualCursorEnabled = enabled,
            cursorMode = mode
        )
        settingsFlowState.value = updatedSettings
        lastObservedCursorEnabled = enabled
        lastObservedCursorMode = mode
        syncVirtualMouseWindows()
        cursorModeToggleView?.updateState(enabled, updatedSettings.resolveOverlayInputMode())
        serviceScope.launch {
            appContainer.settingsRepository.setVirtualCursorState(enabled, mode)
        }
        if (showToast) {
            val activeInputMode = updatedSettings.resolveOverlayInputMode()
            val msg = if (!enabled) {
                "Cursor Lock OFF — native touch restored"
            } else {
                "${activeInputMode.badgeLabel} · ${activeInputMode.displayName}"
            }
            Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
        }
    }

    private fun applyCameraLookModeImmediate(
        mode: CameraLookMode,
        showToast: Boolean
    ) {
        val appContainer = PojavControlApp.from(this).container
        resetAllActiveInputsForModeSwitch()
        val updatedSettings = settingsFlowState.value.copy(cameraLookMode = mode)
        settingsFlowState.value = updatedSettings
        lastObservedCameraLookMode = mode
        appContainer.inputDispatcher.cameraLookMode = mode
        syncVirtualMouseWindows()
        cursorModeToggleView?.updateState(
            updatedSettings.virtualCursorEnabled,
            updatedSettings.resolveOverlayInputMode()
        )
        serviceScope.launch {
            appContainer.settingsRepository.setCameraLookMode(mode)
        }
        if (showToast) {
            Toast.makeText(this, "Camera Look: ${mode.displayName}", Toast.LENGTH_SHORT).show()
        }
    }

    // ==================== UNIFIED MOUSE PIPELINE (M-A CAMERA LOOK & M-C VIRTUAL CURSOR) ====================

    private fun shouldShowVirtualCursor(): Boolean {
        return !isEditMode && isHudVisible && settingsFlowState.value.virtualCursorEnabled
    }

    private fun isMcCursorModeActive(): Boolean {
        return shouldShowVirtualCursor() && settingsFlowState.value.cursorMode == CursorMode.VISIBLE
    }

    private fun attachTierCFallbackSurface() {
        if (isDestroyed || !PermissionGuards.safeCanDrawOverlays(this)) return
        if (tierCFallbackSurface != null) return
        val params = NexusTierCFallbackSurface.buildWindowParams(passThrough = false)
        val surface = NexusTierCFallbackSurface(
            context = this,
            onMouseDelta = { dx, dy -> shizukuMouseInputListener.onMouseMove(dx, dy) },
            onMouseButton = { btn, isDown -> shizukuMouseInputListener.onMouseButton(btn, isDown) }
        )
        if (safeAddView(surface, params)) {
            tierCFallbackSurface = surface
            tierCFallbackParams = params
            ensureToggleBallOnTop()
        }
    }

    private fun detachTierCFallbackSurface() {
        mainHandler.removeCallbacks(restoreTierCTouchableRunnable)
        val surface = tierCFallbackSurface
        tierCFallbackSurface = null
        tierCFallbackParams = null
        if (surface != null) {
            safeRemoveView(surface)
        }
    }

    private fun setTierCFallbackPassThrough(passThrough: Boolean) {
        val surface = tierCFallbackSurface ?: return
        val params = tierCFallbackParams ?: return
        val nextFlags = if (passThrough) {
            params.flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
        } else {
            params.flags and WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE.inv()
        }
        if (params.flags != nextFlags) {
            params.flags = nextFlags
            safeUpdateViewLayout(surface, params)
        }
    }

    private fun syncTierCFallbackSurface() {
        val shouldAttach = tierCFallbackActive && !isEditMode && isHudVisible
        if (shouldAttach) {
            attachTierCFallbackSurface()
        } else {
            detachTierCFallbackSurface()
        }
    }

    private fun logCoreClickIfNeeded(
        button: Int,
        isDown: Boolean,
        mode: String,
        tx: Int,
        ty: Int,
        mapped: Boolean,
        pointerId: Int,
        ok: Boolean
    ) {
        if (loggedMouseButtonCount.getAndIncrement() < 5) {
            LogBuffer.log(
                "CORE_CLICK: btn=$button down=$isDown mode=$mode " +
                    "target=($tx,$ty) mapped=$mapped pointerId=$pointerId ok=$ok"
            )
        }
    }

    private fun syncVirtualMouseWindows() {
        if (isDestroyed) return
        val settings = settingsFlowState.value
        val appContainer = PojavControlApp.from(this).container
        appContainer.inputDispatcher.cameraLookMode = settings.cameraLookMode

        val activeMode = settings.resolveOverlayInputMode()
        cursorModeToggleView?.updateState(
            settings.virtualCursorEnabled,
            activeMode
        )

        val (sw, sh) = cachedScreenDimensionsPx()
        val cursorVisible = isMcCursorModeActive()
        if (cursorVisible) {
            touchEngine?.releaseCamera()
            mcCursorX = mcCursorX.coerceIn(0f, (sw - 1).coerceAtLeast(1).toFloat())
            mcCursorY = mcCursorY.coerceIn(0f, (sh - 1).coerceAtLeast(1).toFloat())
            cursorOverlay?.show(
                x = mcCursorX,
                y = mcCursorY,
                sizeDp = settings.virtualCursorSizeDp,
                screenW = sw,
                screenH = sh
            )
            cursorOverlay?.ensureOnTop()
        } else {
            isMcLmbHeld = false
            isMcRmbHeld = false
            touchEngine?.up(KeyEventMetadata.POINTER_ID_VIRTUAL_CURSOR, mcCursorX, mcCursorY, minHoldMs = 0L)
            cursorOverlay?.hide()
        }
        syncTierCFallbackSurface()

        val modeStateKey = "${activeMode.badgeLabel}:$cursorVisible:${sw}x${sh}"
        if (modeStateKey != lastLoggedV2ModeState) {
            lastLoggedV2ModeState = modeStateKey
            LogBuffer.log("CORE_MODE: mode=${activeMode.badgeLabel} cursorVisible=$cursorVisible bounds=${sw}x${sh}")
        }
    }

    private fun resetCameraLookStateForModeTransition() {
        isMcLmbHeld = false
        isMcRmbHeld = false
        touchEngine?.releaseAllPointers()
    }

    private fun reclampVirtualCursorOverlay(screenW: Int, screenH: Int) {
        val maxX = (screenW - 1).coerceAtLeast(1).toFloat()
        val maxY = (screenH - 1).coerceAtLeast(1).toFloat()
        mcCursorX = mcCursorX.coerceIn(0f, maxX)
        mcCursorY = mcCursorY.coerceIn(0f, maxY)
        cursorOverlay?.onScreenDimensionsChanged(screenW, screenH)
    }

    private fun scaleCursorDelta(dx: Float, dy: Float, settings: OverlaySettings): Pair<Float, Float> {
        val baseSens = settings.cameraSensitivity.coerceIn(0.1f, 5.0f)
        val cursorMult = settings.virtualCursorSpeed.coerceIn(0.1f, 5.0f)
        val effectiveSens = (baseSens * cursorMult).coerceIn(0.1f, 5.0f)
        val scaledDx = dx * effectiveSens * settings.sensitivityXMultiplier.coerceIn(0.2f, 3.0f)
        val scaledDy = dy * effectiveSens * settings.sensitivityYMultiplier.coerceIn(0.2f, 3.0f)
        return scaledDx to scaledDy
    }

    private val shizukuMouseInputListener = object : ShizukuBridge.MouseInputListener {
        override fun onMouseMove(dx: Int, dy: Int) {
            if (isDestroyed || isEditMode || !isHudVisible) return
            if (dx == 0 && dy == 0) return

            val settings = settingsFlowState.value
            if (settings.cursorMode == CursorMode.VISIBLE && !settings.virtualCursorEnabled) return

            val isMc = isMcCursorModeActive()
            val (sw, sh) = cachedScreenDimensionsPx()
            val (scaledDx, scaledDy) = scaleCursorDelta(dx.toFloat(), dy.toFloat(), settings)
            if (scaledDx == 0f && scaledDy == 0f) return

            if (isMc) {
                val maxX = (sw - 1).coerceAtLeast(1).toFloat()
                val maxY = (sh - 1).coerceAtLeast(1).toFloat()
                val nextX = (mcCursorX + scaledDx).coerceIn(0f, maxX)
                val nextY = (mcCursorY + scaledDy).coerceIn(0f, maxY)
                mcCursorX = nextX
                mcCursorY = nextY
                cursorOverlay?.updatePosition(nextX, nextY)

                if (loggedMouseMoveCount.getAndIncrement() < 5) {
                    LogBuffer.log("CORE_MOVE: dx=$dx dy=$dy mode=M-C pos=(${nextX.toInt()},${nextY.toInt()})")
                }

                if (isMcLmbHeld) {
                    touchEngine?.move(KeyEventMetadata.POINTER_ID_VIRTUAL_CURSOR, nextX, nextY)
                } else if (!isMcRmbHeld) {
                    touchEngine?.dispatchMouseHover(nextX, nextY)
                }
            } else {
                if (loggedMouseMoveCount.getAndIncrement() < 5) {
                    LogBuffer.log("CORE_MOVE: dx=$dx dy=$dy mode=M-A pos=(${mcCursorX.toInt()},${mcCursorY.toInt()})")
                }
                touchEngine?.applyCameraDelta(
                    dx = scaledDx,
                    dy = scaledDy,
                    screenWidthPx = sw,
                    screenHeightPx = sh,
                    anchorResolver = ::resolveUnobstructedCameraZonePoint
                )
            }
        }

        override fun onMouseButton(button: Int, isDown: Boolean) {
            if (isDestroyed || isEditMode || !isHudVisible) return
            val settings = settingsFlowState.value
            if (settings.cursorMode == CursorMode.VISIBLE && !settings.virtualCursorEnabled) return

            if (tierCFallbackActive && isDown) {
                postSafe {
                    setTierCFallbackPassThrough(true)
                    mainHandler.removeCallbacks(restoreTierCTouchableRunnable)
                }
            } else if (tierCFallbackActive && !isDown && !isMcLmbHeld && !isMcRmbHeld) {
                postSafe {
                    mainHandler.removeCallbacks(restoreTierCTouchableRunnable)
                    mainHandler.postDelayed(restoreTierCTouchableRunnable, 60L)
                }
            }

            val isMc = isMcCursorModeActive()
            val appContainer = PermissionGuards.safeAppContainer(this@FloatingOverlayService) ?: return
            if (isMc) {
                when (button) {
                    MotionEvent.BUTTON_PRIMARY -> {
                        isMcLmbHeld = isDown
                        val cx = mcCursorX
                        val cy = mcCursorY
                        val engine = touchEngine
                        if (engine != null) {
                            engine.setPointer(
                                pointerId = KeyEventMetadata.POINTER_ID_VIRTUAL_CURSOR,
                                x = cx,
                                y = cy,
                                pressed = isDown,
                                minHoldMs = NexusPointerTable.MIN_CLICK_HOLD_MS,
                                onResult = { ok ->
                                    logCoreClickIfNeeded(
                                        button = button,
                                        isDown = isDown,
                                        mode = "M-C",
                                        tx = cx.toInt(),
                                        ty = cy.toInt(),
                                        mapped = false,
                                        pointerId = KeyEventMetadata.POINTER_ID_VIRTUAL_CURSOR,
                                        ok = ok
                                    )
                                }
                            )
                        } else {
                            logCoreClickIfNeeded(
                                button = button,
                                isDown = isDown,
                                mode = "M-C",
                                tx = cx.toInt(),
                                ty = cy.toInt(),
                                mapped = false,
                                pointerId = KeyEventMetadata.POINTER_ID_VIRTUAL_CURSOR,
                                ok = false
                            )
                        }
                    }
                    MotionEvent.BUTTON_SECONDARY -> {
                        isMcRmbHeld = isDown
                        val mappedRmb = resolveMappedMouseButtonPoint(MouseKeyCodes.MOUSE_RMB)
                        if (mappedRmb != null) {
                            appContainer.inputDispatcher.sendControlAction(
                                code = MouseKeyCodes.MOUSE_RMB,
                                pressed = isDown,
                                sourceTag = "PhysicalMouse"
                            )
                        } else {
                            val cx = mcCursorX
                            val cy = mcCursorY
                            val engine = touchEngine
                            if (engine != null) {
                                engine.setPointer(
                                    pointerId = KeyEventMetadata.MAPPED_RMB_POINTER_ID,
                                    x = cx,
                                    y = cy,
                                    pressed = isDown,
                                    minHoldMs = NexusPointerTable.MIN_CLICK_HOLD_MS,
                                    onResult = { ok ->
                                        logCoreClickIfNeeded(
                                            button = button,
                                            isDown = isDown,
                                            mode = "M-C",
                                            tx = cx.toInt(),
                                            ty = cy.toInt(),
                                            mapped = false,
                                            pointerId = KeyEventMetadata.MAPPED_RMB_POINTER_ID,
                                            ok = ok
                                        )
                                    }
                                )
                            } else {
                                logCoreClickIfNeeded(
                                    button = button,
                                    isDown = isDown,
                                    mode = "M-C",
                                    tx = cx.toInt(),
                                    ty = cy.toInt(),
                                    mapped = false,
                                    pointerId = KeyEventMetadata.MAPPED_RMB_POINTER_ID,
                                    ok = false
                                )
                            }
                        }
                    }
                    MotionEvent.BUTTON_TERTIARY -> {
                        appContainer.inputDispatcher.sendControlAction(
                            code = MouseKeyCodes.MOUSE_MMB,
                            pressed = isDown,
                            sourceTag = "PhysicalMouse"
                        )
                    }
                }
            } else {
                val code = when (button) {
                    MotionEvent.BUTTON_PRIMARY -> MouseKeyCodes.MOUSE_LMB
                    MotionEvent.BUTTON_SECONDARY -> MouseKeyCodes.MOUSE_RMB
                    MotionEvent.BUTTON_TERTIARY -> MouseKeyCodes.MOUSE_MMB
                    else -> return
                }
                appContainer.inputDispatcher.sendControlAction(
                    code = code,
                    pressed = isDown,
                    sourceTag = "PhysicalMouse"
                )
            }
        }
    }

    // ==================== FLOATING BALL QUICK MENU (ISOLATED COMPOSE WINDOW) ====================

    @SuppressLint("ClickableViewAccessibility")
    private fun toggleQuickMenu() {
        if (quickMenuWindow != null) {
            dismissQuickMenu()
            return
        }
        if (!ensureOverlayPermissionOrShutdown()) return
        resetCameraLookStateForModeTransition()
        // Prevent ACTION_OUTSIDE (on ACTION_DOWN) + ball onTap() (on ACTION_UP) from
        // immediately re-opening the menu when the user taps the ball to close it.
        if (SystemClock.uptimeMillis() - lastQuickMenuOutsideDismissMs < 320L) {
            return
        }
        val ballParams = toggleBallParams ?: return
        val density = resources.displayMetrics.density
        val (sw, sh) = getScreenDimensionsPx()
        val ballSizePx = (48f * density).roundToInt()
        val marginPx = (8f * density).roundToInt()
        val gapPx = (8f * density).roundToInt()
        val approxMenuWidthPx = (244f * density).roundToInt()
        val maxMenuHeightDp = ((sh / density) - 20f).coerceIn(180f, 420f)
        val approxMenuHeightPx = (maxMenuHeightDp * density).roundToInt()

        // Always open the Quick Menu horizontally BESIDE the floating ball (never over it)
        // so tapping the ball can never land on menu actions like Stop Overlay.
        val ballCenterX = ballParams.x + ballSizePx / 2
        val menuX = if (ballCenterX < sw / 2) {
            (ballParams.x + ballSizePx + gapPx)
                .coerceAtMost((sw - approxMenuWidthPx - marginPx).coerceAtLeast(marginPx))
        } else {
            (ballParams.x - approxMenuWidthPx - gapPx)
                .coerceAtLeast(marginPx)
        }
        val menuY = ballParams.y.coerceIn(
            marginPx,
            (sh - approxMenuHeightPx - marginPx).coerceAtLeast(marginPx)
        )

        val appContainer = PojavControlApp.from(this).container
        val menuParams = createWrapContentOverlayParams(x = menuX, y = menuY, watchOutsideTouch = true)

        val (menuView, owner) = OverlayComposeWindowOwner.createComposeView(this) {
            val diag by appContainer.shizukuBridge.diagnostics.collectAsState()
            val a11yOn by ControlAccessibilityService.isConnected.collectAsState()
            val settings by settingsFlowState.collectAsState()

            NexusControlTheme(appTheme = settings.appTheme) {
                OverlayQuickMenuCard(
                    diagnostics = diag,
                    accessibilityConnected = a11yOn,
                    isEditMode = isEditMode,
                    isToolbarVisible = isToolbarVisible,
                    isHudVisible = isHudVisible,
                    isGridSnapEnabled = settings.gridSnapEnabled,
                    isVirtualCursorEnabled = settings.virtualCursorEnabled,
                    cursorMode = settings.cursorMode,
                    cameraLookMode = settings.cameraLookMode,
                    cursorSensitivity = (settings.cameraSensitivity * settings.virtualCursorSpeed).coerceIn(0.1f, 5.0f),
                    xAxisMultiplier = settings.sensitivityXMultiplier,
                    yAxisMultiplier = settings.sensitivityYMultiplier,
                    mouseAccelerationEnabled = settings.mouseAccelerationEnabled,
                    mouseAccelerationStrength = settings.mouseAccelerationStrength,
                    cameraSmoothing = settings.cameraSmoothing,
                    lmbCpsUnlimited = settings.lmbCpsUnlimited,
                    lmbMaxCps = settings.lmbMaxCps,
                    rmbCpsUnlimited = settings.rmbCpsUnlimited,
                    rmbMaxCps = settings.rmbMaxCps,
                    maxHeightDp = maxMenuHeightDp,
                    onDismiss = { postSafe { dismissQuickMenu() } },
                    onPreviewMouseCpsLimits = { lmbUnlimited, lmbMaxCps, rmbUnlimited, rmbMaxCps ->
                        val cleanLmb = lmbMaxCps.coerceIn(OverlaySettings.MIN_MOUSE_CPS, OverlaySettings.MAX_MOUSE_CPS)
                        val cleanRmb = rmbMaxCps.coerceIn(OverlaySettings.MIN_MOUSE_CPS, OverlaySettings.MAX_MOUSE_CPS)
                        // Instant 120Hz in-memory + Shizuku throttle + floating ball readout update — ZERO disk I/O
                        settingsFlowState.value = settingsFlowState.value.copy(
                            lmbCpsUnlimited = lmbUnlimited,
                            lmbMaxCps = cleanLmb,
                            rmbCpsUnlimited = rmbUnlimited,
                            rmbMaxCps = cleanRmb
                        )
                        appContainer.inputDispatcher.updateMouseCpsLimits(
                            lmbUnlimited = lmbUnlimited,
                            lmbMaxCps = cleanLmb,
                            rmbUnlimited = rmbUnlimited,
                            rmbMaxCps = cleanRmb
                        )
                        toggleBallView?.updateCpsState(
                            lmbUnlimited = lmbUnlimited,
                            lmbMaxCps = cleanLmb,
                            rmbUnlimited = rmbUnlimited,
                            rmbMaxCps = cleanRmb
                        )
                    },
                    onUpdateMouseCpsLimits = { lmbUnlimited, lmbMaxCps, rmbUnlimited, rmbMaxCps ->
                        val cleanLmb = lmbMaxCps.coerceIn(OverlaySettings.MIN_MOUSE_CPS, OverlaySettings.MAX_MOUSE_CPS)
                        val cleanRmb = rmbMaxCps.coerceIn(OverlaySettings.MIN_MOUSE_CPS, OverlaySettings.MAX_MOUSE_CPS)
                        settingsFlowState.value = settingsFlowState.value.copy(
                            lmbCpsUnlimited = lmbUnlimited,
                            lmbMaxCps = cleanLmb,
                            rmbCpsUnlimited = rmbUnlimited,
                            rmbMaxCps = cleanRmb
                        )
                        appContainer.inputDispatcher.updateMouseCpsLimits(
                            lmbUnlimited = lmbUnlimited,
                            lmbMaxCps = cleanLmb,
                            rmbUnlimited = rmbUnlimited,
                            rmbMaxCps = cleanRmb
                        )
                        toggleBallView?.updateCpsState(
                            lmbUnlimited = lmbUnlimited,
                            lmbMaxCps = cleanLmb,
                            rmbUnlimited = rmbUnlimited,
                            rmbMaxCps = cleanRmb
                        )
                        serviceScope.launch {
                            appContainer.settingsRepository.updateMouseCpsLimits(
                                lmbUnlimited = lmbUnlimited,
                                lmbMaxCps = cleanLmb,
                                rmbUnlimited = rmbUnlimited,
                                rmbMaxCps = cleanRmb
                            )
                        }
                    },
                    onPreviewSensitivity = { master, xMult, yMult ->
                        val cleanMaster = ((master.coerceIn(0.1f, 5.0f) * 20f).roundToInt() / 20f).coerceIn(0.1f, 5.0f)
                        val cleanX = ((xMult.coerceIn(0.2f, 3.0f) * 20f).roundToInt() / 20f).coerceIn(0.2f, 3.0f)
                        val cleanY = ((yMult.coerceIn(0.2f, 3.0f) * 20f).roundToInt() / 20f).coerceIn(0.2f, 3.0f)
                        // Instant 120Hz in-memory update — zero disk I/O during active slider drag
                        settingsFlowState.value = settingsFlowState.value.copy(
                            cameraSensitivity = cleanMaster,
                            virtualCursorSpeed = 1.0f,
                            sensitivityXMultiplier = cleanX,
                            sensitivityYMultiplier = cleanY
                        )
                    },
                    onUpdateSensitivity = { master, xMult, yMult ->
                        val cleanMaster = ((master.coerceIn(0.1f, 5.0f) * 20f).roundToInt() / 20f).coerceIn(0.1f, 5.0f)
                        val cleanX = ((xMult.coerceIn(0.2f, 3.0f) * 20f).roundToInt() / 20f).coerceIn(0.2f, 3.0f)
                        val cleanY = ((yMult.coerceIn(0.2f, 3.0f) * 20f).roundToInt() / 20f).coerceIn(0.2f, 3.0f)
                        settingsFlowState.value = settingsFlowState.value.copy(
                            cameraSensitivity = cleanMaster,
                            virtualCursorSpeed = 1.0f,
                            sensitivityXMultiplier = cleanX,
                            sensitivityYMultiplier = cleanY
                        )
                        serviceScope.launch {
                            appContainer.settingsRepository.updateInGameCursorSensitivity(
                                master = cleanMaster,
                                xMult = cleanX,
                                yMult = cleanY
                            )
                        }
                    },
                    onPreviewAcceleration = { enabled, strength, smoothing ->
                        val cleanStrength = ((strength.coerceIn(0f, 2f) * 20f).roundToInt() / 20f).coerceIn(0f, 2f)
                        val cleanSmooth = ((smoothing.coerceIn(0f, 1f) * 20f).roundToInt() / 20f).coerceIn(0f, 1f)
                        // Instant 120Hz in-memory update — zero disk I/O during active slider drag
                        val updated = settingsFlowState.value.copy(
                            mouseAccelerationEnabled = enabled,
                            mouseAccelerationStrength = cleanStrength,
                            cameraSmoothing = cleanSmooth
                        )
                        settingsFlowState.value = updated
                    },
                    onUpdateAcceleration = { enabled, strength, smoothing ->
                        val cleanStrength = ((strength.coerceIn(0f, 2f) * 20f).roundToInt() / 20f).coerceIn(0f, 2f)
                        val cleanSmooth = ((smoothing.coerceIn(0f, 1f) * 20f).roundToInt() / 20f).coerceIn(0f, 1f)
                        val updated = settingsFlowState.value.copy(
                            mouseAccelerationEnabled = enabled,
                            mouseAccelerationStrength = cleanStrength,
                            cameraSmoothing = cleanSmooth
                        )
                        settingsFlowState.value = updated
                        serviceScope.launch {
                            appContainer.settingsRepository.updateMouseAcceleration(
                                enabled = enabled,
                                strength = cleanStrength,
                                smoothing = cleanSmooth
                            )
                        }
                    },
                    onSelectCursorMode = { mode ->
                        postSafe {
                            applyCursorModeImmediate(enabled = true, mode = mode, showToast = false)
                        }
                    },
                    onSelectCameraLookMode = { lookMode ->
                        postSafe {
                            applyCameraLookModeImmediate(mode = lookMode, showToast = true)
                        }
                    },
                    onToggleEditMode = {
                        postSafe {
                            if (isEditMode) {
                                exitEditMode(autoSaveDraft = true)
                            } else {
                                enterEditMode()
                            }
                        }
                    },
                    onToggleToolbar = {
                        postSafe {
                            dismissQuickMenu()
                            isToolbarVisible = !isToolbarVisible
                            if (isEditMode && isToolbarVisible) {
                                attachToolbarWindowIfNeeded()
                                ensureToggleBallOnTop()
                            } else {
                                detachToolbarWindow()
                            }
                        }
                    },
                    onToggleGridSnap = {
                        val nextSnap = !settings.gridSnapEnabled
                        serviceScope.launch {
                            appContainer.settingsRepository.updateGridSnap(nextSnap, settings.gridSnapSizeDp)
                        }
                    },
                    onToggleHud = {
                        postSafe {
                            dismissQuickMenu()
                            isHudVisible = !isHudVisible
                            if (!isHudVisible) {
                                appContainer.inputDispatcher.cancelAllMacros("HudHidden")
                                resetCameraLookStateForModeTransition()
                            }
                            toggleBallView?.updateState(diag.status, a11yOn, isHudVisible, isEditMode)
                            syncAllOverlayWindows()
                        }
                    },
                    onToggleCursor = {
                        postSafe {
                            dismissQuickMenu()
                            val nextEnabled = !settings.virtualCursorEnabled
                            applyCursorModeImmediate(
                                enabled = nextEnabled,
                                mode = settings.cursorMode,
                                showToast = true
                            )
                        }
                    },
                    onReconnectShizuku = {
                        postSafe {
                            val result = appContainer.shizukuBridge.reconnectNow()
                            if (result == com.example.input.ShizukuActivationResult.SHIZUKU_NOT_RUNNING) {
                                appContainer.shizukuBridge.openShizukuApp(this@FloatingOverlayService)
                                Toast.makeText(
                                    this@FloatingOverlayService,
                                    "Opening Shizuku — start the service then return to your game",
                                    Toast.LENGTH_SHORT
                                ).show()
                            } else if (result == com.example.input.ShizukuActivationResult.SHIZUKU_NOT_INSTALLED) {
                                Toast.makeText(
                                    this@FloatingOverlayService,
                                    "Shizuku app is not installed",
                                    Toast.LENGTH_SHORT
                                ).show()
                            }
                        }
                    },
                    onStopOverlay = {
                        postSafe {
                            performFullShutdownCleanup()
                            stopSelf()
                        }
                    }
                )
            }
        }

        menuView.setOnTouchListener { _, event ->
            if (event.actionMasked == MotionEvent.ACTION_OUTSIDE) {
                lastQuickMenuOutsideDismissMs = SystemClock.uptimeMillis()
                postSafe { dismissQuickMenu() }
            }
            false
        }

        val managed = ManagedComposeWindow(menuView, owner, menuParams)
        quickMenuWindow = managed
        if (safeAddView(menuView, menuParams)) {
            owner.moveToResumed()
        } else {
            owner.destroy()
            quickMenuWindow = null
        }
    }

    private fun dismissQuickMenu() {
        val managed = quickMenuWindow ?: return
        quickMenuWindow = null
        detachManagedComposeWindow(managed)
    }

    // ==================== TOP FLOATING EDITOR TOOLBAR (ISOLATED COMPOSE WINDOW) ====================

    private fun attachToolbarWindowIfNeeded() {
        if (toolbarWindow != null) return

        val appContainer = PojavControlApp.from(this).container
        val params = createToolbarWindowParams()

        val (toolbarView, owner) = OverlayComposeWindowOwner.createComposeView(this) {
            val profiles by profilesFlowState.collectAsState()
            val activeProfile by activeProfileFlowState.collectAsState()
            val unsaved by hasUnsavedChangesState.collectAsState()
            val multiSelect by isMultiSelectModeFlowState.collectAsState()
            val selectedIds by selectedControlIdsFlowState.collectAsState()
            val settings by settingsFlowState.collectAsState()

            NexusControlTheme(appTheme = settings.appTheme) {
                TopEditorToolbar(
                    profiles = profiles,
                    activeProfile = activeProfile,
                    hasUnsavedChanges = unsaved,
                    isMultiSelectMode = multiSelect,
                    selectedCount = selectedIds.size,
                    onToggleMultiSelectMode = {
                        postSafe { toggleMultiSelectMode() }
                    },
                    onSelectAllButtons = {
                        postSafe { selectAllButtonsInEdit() }
                    },
                    onClearSelection = {
                        postSafe { clearBulkSelection() }
                    },
                    onBulkSetSwipeable = { enabled ->
                        postSafe { applyBulkSwipeable(enabled) }
                    },
                    onSelectProfile = { id ->
                        postSafe {
                            isMultiSelectModeFlowState.value = false
                            selectedControlIdsFlowState.value = emptySet()
                            serviceScope.launch { appContainer.settingsRepository.setActiveProfileId(id) }
                        }
                    },
                    onOpenProfiles = {
                        postSafe { showProfilesModal() }
                    },
                    onHideToolbar = {
                        postSafe {
                            isToolbarVisible = false
                            detachToolbarWindow()
                            Toast.makeText(
                                this@FloatingOverlayService,
                                "Toolbar hidden — tap EDIT ball to show or exit",
                                Toast.LENGTH_SHORT
                            ).show()
                        }
                    },
                    onOpenAdd = {
                        postSafe { showAddControlModal() }
                    },
                    onSave = {
                        postSafe { persistDraftProfile(showToast = true) }
                    },
                    onImport = {
                        postSafe {
                            JsonFileBridgeActivity.launchImport(this@FloatingOverlayService)
                        }
                    },
                    onExport = {
                        postSafe {
                            val base = activeProfileFlowState.value ?: ControlProfile(id = "default", name = "default")
                            val snapshot = base.copy(controls = draftControls.toList())
                            JsonFileBridgeActivity.launchExport(
                                context = this@FloatingOverlayService,
                                profileName = snapshot.name,
                                jsonPayload = appContainer.profileRepository.exportToJson(snapshot)
                            )
                        }
                    },
                    onClose = {
                        postSafe { exitEditMode(autoSaveDraft = true) }
                    }
                )
            }
        }

        val managed = ManagedComposeWindow(toolbarView, owner, params)
        toolbarWindow = managed
        if (safeAddView(toolbarView, params)) {
            owner.moveToResumed()
            ensureToggleBallOnTop()
        } else {
            owner.destroy()
            toolbarWindow = null
        }
    }

    private fun detachToolbarWindow() {
        val managed = toolbarWindow ?: return
        toolbarWindow = null
        detachManagedComposeWindow(managed)
    }

    // ==================== FOCUSABLE MODAL WINDOWS (ADD / PROFILES / PROPERTIES) ====================

    private fun showModalWindow(content: @Composable () -> Unit) {
        dismissQuickMenu()
        dismissActiveModal()
        resetCameraLookStateForModeTransition()
        if (!ensureOverlayPermissionOrShutdown()) return

        val params = createFocusableModalParams()
        val (modalView, owner) = OverlayComposeWindowOwner.createComposeView(this) {
            val settings by settingsFlowState.collectAsState()
            NexusControlTheme(appTheme = settings.appTheme) {
                content()
            }
        }

        // Allow hardware/gesture Back press to dismiss the open modal cleanly
        modalView.isFocusableInTouchMode = true
        modalView.setOnKeyListener { _, keyCode, event ->
            if (keyCode == KeyEvent.KEYCODE_BACK && event.action == KeyEvent.ACTION_UP) {
                postSafe { dismissActiveModal() }
                true
            } else {
                false
            }
        }

        val managed = ManagedComposeWindow(modalView, owner, params)
        activeModalWindow = managed
        if (safeAddView(modalView, params)) {
            owner.moveToResumed()
            modalView.requestFocus()
        } else {
            owner.destroy()
            activeModalWindow = null
        }
    }

    private fun dismissActiveModal() {
        val managed = activeModalWindow ?: return
        activeModalWindow = null
        detachManagedComposeWindow(managed)
    }

    private fun showAddControlModal() {
        showModalWindow {
            AddControlModal(
                onAddType = { type ->
                    postSafe {
                        val created = createNewControl(type)
                        dismissActiveModal()
                        showControlPropertiesModal(created, isNewControl = true)
                    }
                },
                onDismiss = { postSafe { dismissActiveModal() } }
            )
        }
    }

    private fun showProfilesModal() {
        val appContainer = PojavControlApp.from(this).container
        showModalWindow {
            val profiles by profilesFlowState.collectAsState()
            val activeProfile by activeProfileFlowState.collectAsState()

            ProfilesOverlayModal(
                profiles = profiles,
                activeProfileId = activeProfile?.id ?: "default",
                onSelectProfile = { id ->
                    postSafe {
                        dismissActiveModal()
                        serviceScope.launch { appContainer.settingsRepository.setActiveProfileId(id) }
                    }
                },
                onCreateProfile = { name, clone ->
                    postSafe {
                        val source = if (clone) activeProfileFlowState.value?.copy(controls = draftControls.toList()) else null
                        dismissActiveModal()
                        serviceScope.launch {
                            val created = appContainer.profileRepository.createProfile(name, source)
                            appContainer.settingsRepository.setActiveProfileId(created.id)
                        }
                    }
                },
                onDeleteProfile = { id ->
                    serviceScope.launch {
                        val deleted = appContainer.profileRepository.deleteProfile(id)
                        if (deleted && settingsFlowState.value.activeProfileId == id) {
                            val fallback = profilesFlowState.value.firstOrNull { it.id != id }?.id ?: "default"
                            appContainer.settingsRepository.setActiveProfileId(fallback)
                        }
                    }
                },
                onDismiss = { postSafe { dismissActiveModal() } }
            )
        }
    }

    private fun showControlPropertiesModal(
        control: OverlayControl,
        isNewControl: Boolean = false
    ) {
        val density = resources.displayMetrics.density
        val (sw, sh) = getScreenDimensionsPx()
        val screenWidthDp = sw / density
        val screenHeightDp = sh / density

        showModalWindow {
            ControlPropertiesModal(
                control = control,
                screenWidthDp = screenWidthDp,
                screenHeightDp = screenHeightDp,
                onSave = { updated ->
                    postSafe {
                        val idx = draftControls.indexOfFirst { it.id == updated.id }
                        if (idx >= 0) {
                            draftControls[idx] = updated
                        } else {
                            draftControls.add(updated)
                        }
                        persistDraftProfile(showToast = true)
                        dismissActiveModal()
                        rebuildControlWindows(force = true)
                        ensureToggleBallOnTop()
                    }
                },
                onClone = { cloned ->
                    postSafe {
                        if (draftControls.none { it.id == control.id }) {
                            draftControls.add(control)
                        }
                        draftControls.add(cloned)
                        persistDraftProfile(showToast = false)
                        dismissActiveModal()
                        rebuildControlWindows(force = true)
                        ensureToggleBallOnTop()
                        Toast.makeText(
                            this@FloatingOverlayService,
                            "Cloned \"${cloned.name}\"",
                            Toast.LENGTH_SHORT
                        ).show()
                    }
                },
                onDelete = {
                    postSafe {
                        val removed = draftControls.removeAll { it.id == control.id }
                        if (removed) {
                            persistDraftProfile(showToast = true)
                        }
                        dismissActiveModal()
                        rebuildControlWindows(force = true)
                        ensureToggleBallOnTop()
                    }
                },
                onDismiss = { postSafe { dismissActiveModal() } }
            )
        }
    }

    private fun detachManagedComposeWindow(managed: ManagedComposeWindow) {
        safeRemoveView(managed.view)
        managed.owner.destroy()
    }

    private fun createNewControl(type: ControlType): OverlayControl {
        return when (type) {
            ControlType.BUTTON -> OverlayControl(
                id = UUID.randomUUID().toString(),
                type = ControlType.BUTTON,
                name = "Key",
                keyCode = KeyEvent.KEYCODE_SPACE,
                xExpression = "(\$screen_width - \$width) * 0.5",
                yExpression = "(\$screen_height - \$height) * 0.5",
                widthDp = 60f,
                heightDp = 56f,
                opacity = 85,
                bgArgb = "#4D000000",
                strokeArgb = "#FFFFFFFF"
            )
            ControlType.MACRO -> {
                val macroIndex = draftControls.count { it.type == ControlType.MACRO } + 1
                val offsetStep = ((macroIndex - 1) % 5) * 18
                OverlayControl(
                    id = UUID.randomUUID().toString(),
                    type = ControlType.MACRO,
                    name = "Macro $macroIndex",
                    keyCode = MouseKeyCodes.MOUSE_RMB,
                    extraKeyCodes = listOf(MouseKeyCodes.MOUSE_LMB),
                    macroSlots = listOf(
                        MacroSlot(keyCode = MouseKeyCodes.MOUSE_RMB, delayMs = 0),
                        MacroSlot(keyCode = MouseKeyCodes.MOUSE_LMB, delayMs = 40)
                    ),
                    macroExecutionMode = MacroExecutionMode.SEQUENTIAL,
                    simultaneousMode = false,
                    macroDelayMs = 40,
                    xExpression = "(\$screen_width - \$width) * 0.5 + $offsetStep",
                    yExpression = "(\$screen_height - \$height) * 0.5 + $offsetStep",
                    widthDp = 64f,
                    heightDp = 54f,
                    opacity = 85,
                    bgArgb = "#591A1A1C",
                    strokeArgb = "#FFD1D1D6"
                )
            }
            ControlType.JOYSTICK -> OverlayControl(
                id = UUID.randomUUID().toString(),
                type = ControlType.JOYSTICK,
                name = "WASD",
                keyCode = KeyEvent.KEYCODE_W,
                xExpression = "36",
                yExpression = "\$screen_height - \$height - 40",
                widthDp = 126f,
                heightDp = 126f,
                opacity = 85,
                bgArgb = "#5918181A",
                strokeArgb = "#CCB4B4BA",
                autoSprint = true,
                sprintKeyCode = KeyEvent.KEYCODE_CTRL_LEFT,
                joystickShape = com.example.model.JoystickShape.SQUARE
            )
            ControlType.DRAWER -> OverlayControl(
                id = UUID.randomUUID().toString(),
                type = ControlType.DRAWER,
                name = "Drawer",
                keyCode = KeyEvent.KEYCODE_F1,
                xExpression = "\$screen_width - \$width - 36",
                yExpression = "72",
                widthDp = 64f,
                heightDp = 44f,
                opacity = 90,
                bgArgb = "#59141416",
                strokeArgb = "#FFE5E5EA",
                drawerOrientation = DrawerOrientation.VERTICAL,
                children = listOf(
                    OverlayControl(
                        id = UUID.randomUUID().toString(),
                        type = ControlType.BUTTON,
                        name = "PRI",
                        keyCode = MouseKeyCodes.MOUSE_LMB,
                        widthDp = 64f,
                        heightDp = 42f,
                        swipeable = true
                    ),
                    OverlayControl(
                        id = UUID.randomUUID().toString(),
                        type = ControlType.BUTTON,
                        name = "SEC",
                        keyCode = MouseKeyCodes.MOUSE_RMB,
                        widthDp = 64f,
                        heightDp = 42f,
                        swipeable = true
                    )
                )
            )
        }
    }

    // ==================== NOTIFICATION & LIFECYCLE ====================

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                getString(R.string.overlay_notification_channel_name),
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = getString(R.string.overlay_notification_channel_desc)
                setShowBadge(false)
            }
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
            runCatching { nm.createNotificationChannel(channel) }
        }
    }

    private fun buildNotification(): Notification {
        val openDashboardIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
        }
        val contentPendingIntent = PendingIntent.getActivity(
            this,
            100,
            openDashboardIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val stopIntent = Intent(this, FloatingOverlayService::class.java).apply {
            action = ACTION_STOP
        }
        val stopPendingIntent = PendingIntent.getService(
            this,
            101,
            stopIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle(getString(R.string.overlay_notification_title))
            .setContentText(getString(R.string.overlay_notification_body))
            .setOngoing(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setContentIntent(contentPendingIntent)
            .addAction(0, getString(R.string.action_stop_overlay), stopPendingIntent)
            .build()
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (level >= TRIM_MEMORY_UI_HIDDEN || level >= TRIM_MEMORY_RUNNING_LOW) {
            dismissQuickMenu()
        }
    }

    /**
     * Complete, idempotent teardown executed both from Stop Overlay actions and [onDestroy]:
     *  - Releases all held keys/mouse buttons and detaches InputDispatcher hooks.
     *  - Immediately closes & destroys `/dev/uinput` virtual USB HID keyboard, clears IInputManager
     *    bindings, cancels reconnect loops, and unbinds/destroys Shizuku UserService so Android
     *    restores the system on-screen soft keyboard (IME) right away.
     *  - Removes all overlay windows cleanly from WindowManager (releasing all FLAG_NOT_FOCUSABLE /
     *    FLAG_NOT_TOUCH_MODAL / FLAG_ALT_FOCUSABLE_IM overlay flags).
     *  - Stops foreground service notification and cancels all coroutines/handlers/listeners.
     */
    private fun performFullShutdownCleanup() {
        if (hasPerformedShutdownCleanup) return
        hasPerformedShutdownCleanup = true
        isDestroyed = true
        _isRunning.value = false

        cancelAllBatchedLayoutUpdates()
        mainHandler.removeCallbacksAndMessages(null)
        runCatching {
            if (::displayManager.isInitialized) {
                displayManager.unregisterDisplayListener(displayListener)
            }
        }

        val appContainer = PermissionGuards.safeAppContainer(this)
        if (appContainer != null) {
            val dispatcher = appContainer.inputDispatcher
            dispatcher.mappedMouseButtonPointResolver = null
            dispatcher.onMouseButtonInjectResult = null
            dispatcher.touchEngine = null
            dispatcher.cursorPositionProvider = null
            dispatcher.onToggleVirtualCursor = null
            dispatcher.onKeyboardRequiresShizukuWarning = null
            dispatcher.releaseAllAndAwait(timeoutMs = 180L)

            // Disconnect virtual USB HID keyboard & tear down Shizuku UserService session
            appContainer.shizukuBridge.onConnectionLost = null
            appContainer.shizukuBridge.onTierCFallbackChanged = null
            appContainer.shizukuBridge.setMouseInputListener(null)
            appContainer.shizukuBridge.disconnectOverlaySession(awaitTeardownMs = 250L)
        }

        isMcLmbHeld = false
        isMcRmbHeld = false
        touchEngine?.shutdown()
        touchEngine = null

        dismissQuickMenu()
        dismissActiveModal()
        detachToolbarWindow()
        detachTierCFallbackSurface()
        cursorOverlay?.destroy()
        cursorOverlay = null
        clearControlWindows()
        detachDebugLogButton()
        detachCursorModeToggle()
        detachToggleBall()

        runCatching {
            ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        }
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        super.onTaskRemoved(rootIntent)
        if (!isDestroyed) {
            postSafe {
                resetCameraLookStateForModeTransition()
                val dispatcher = PojavControlApp.from(this).container.inputDispatcher
                dispatcher.cancelAllMacros("TaskRemoved")
                dispatcher.releaseAll()
            }
        }
    }

    override fun onDestroy() {
        performFullShutdownCleanup()
        serviceScope.cancel()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    companion object {
        private const val TAG = "FloatingOverlayService"
        private const val CHANNEL_ID = "pojav_control_overlay_channel"
        private const val NOTIFICATION_ID = 7001
        const val ACTION_START = "com.example.action.START_OVERLAY"
        const val ACTION_STOP = "com.example.action.STOP_OVERLAY"
        const val EXTRA_START_EDIT_MODE = "extra_start_edit_mode"

        private val _isRunning = MutableStateFlow(false)
        val isRunning: StateFlow<Boolean> = _isRunning.asStateFlow()

        private val _lastWarning = MutableStateFlow<String?>(null)
        val lastWarning: StateFlow<String?> = _lastWarning.asStateFlow()

        fun reportWarning(message: String) {
            _lastWarning.value = message
        }

        fun clearWarning() {
            _lastWarning.value = null
        }

        fun start(context: Context, editMode: Boolean = false): Boolean {
            if (!PermissionGuards.safeCanDrawOverlays(context)) {
                reportWarning("Overlay permission missing — grant 'Display over other apps'")
                return false
            }
            val intent = Intent(context, FloatingOverlayService::class.java).apply {
                action = ACTION_START
                putExtra(EXTRA_START_EDIT_MODE, editMode)
            }
            return try {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    context.startForegroundService(intent)
                } else {
                    context.startService(intent)
                }
                true
            } catch (e: SecurityException) {
                android.util.Log.e(TAG, "Failed to start overlay service (SecurityException)", e)
                reportWarning("Permission denied while starting overlay — check system permissions")
                false
            } catch (e: IllegalStateException) {
                android.util.Log.e(TAG, "Failed to start overlay service (IllegalStateException)", e)
                reportWarning("Android blocked overlay launch — open Nexus Control and try again")
                false
            } catch (e: NullPointerException) {
                android.util.Log.e(TAG, "Failed to start overlay service (NullPointerException)", e)
                reportWarning("Overlay service could not start — please restart the app")
                false
            }
        }

        fun stop(context: Context) {
            val intent = Intent(context, FloatingOverlayService::class.java).apply {
                action = ACTION_STOP
            }
            try {
                context.startService(intent)
            } catch (e: SecurityException) {
                android.util.Log.w(TAG, "stop overlay denied: ${e.message}")
            } catch (e: IllegalStateException) {
                android.util.Log.w(TAG, "stop overlay invalid state: ${e.message}")
            } catch (e: NullPointerException) {
                android.util.Log.w(TAG, "stop overlay hit null state: ${e.message}")
            }
        }
    }
}

@Composable
private fun OverlayQuickMenuCard(
    diagnostics: ShizukuDiagnostics,
    accessibilityConnected: Boolean,
    isEditMode: Boolean,
    isToolbarVisible: Boolean,
    isHudVisible: Boolean,
    isGridSnapEnabled: Boolean,
    isVirtualCursorEnabled: Boolean,
    cursorMode: CursorMode,
    cameraLookMode: CameraLookMode,
    cursorSensitivity: Float,
    xAxisMultiplier: Float,
    yAxisMultiplier: Float,
    mouseAccelerationEnabled: Boolean,
    mouseAccelerationStrength: Float,
    cameraSmoothing: Float,
    lmbCpsUnlimited: Boolean,
    lmbMaxCps: Int,
    rmbCpsUnlimited: Boolean,
    rmbMaxCps: Int,
    maxHeightDp: Float,
    onDismiss: () -> Unit,
    onPreviewMouseCpsLimits: (lmbUnlimited: Boolean, lmbMaxCps: Int, rmbUnlimited: Boolean, rmbMaxCps: Int) -> Unit,
    onUpdateMouseCpsLimits: (lmbUnlimited: Boolean, lmbMaxCps: Int, rmbUnlimited: Boolean, rmbMaxCps: Int) -> Unit,
    onPreviewSensitivity: (master: Float, xMult: Float, yMult: Float) -> Unit,
    onUpdateSensitivity: (master: Float, xMult: Float, yMult: Float) -> Unit,
    onPreviewAcceleration: (enabled: Boolean, strength: Float, smoothing: Float) -> Unit,
    onUpdateAcceleration: (enabled: Boolean, strength: Float, smoothing: Float) -> Unit,
    onSelectCursorMode: (CursorMode) -> Unit,
    onSelectCameraLookMode: (CameraLookMode) -> Unit,
    onToggleEditMode: () -> Unit,
    onToggleToolbar: () -> Unit,
    onToggleGridSnap: () -> Unit,
    onToggleHud: () -> Unit,
    onToggleCursor: () -> Unit,
    onReconnectShizuku: () -> Unit,
    onStopOverlay: () -> Unit
) {
    var showAxisTuning by remember { mutableStateOf(false) }
    var confirmStopArmed by remember { mutableStateOf(false) }
    val mintSliderColors = SliderDefaults.colors(
        thumbColor = MintCyan,
        activeTrackColor = MintCyan,
        inactiveTrackColor = ObsidianBorder
    )
    val azureSliderColors = SliderDefaults.colors(
        thumbColor = TacticalAzure,
        activeTrackColor = TacticalAzure,
        inactiveTrackColor = ObsidianBorder
    )

    LaunchedEffect(confirmStopArmed) {
        if (confirmStopArmed) {
            delay(3_000L)
            confirmStopArmed = false
        }
    }

    val statusColor = when {
        diagnostics.status == ShizukuStatus.CONNECTED -> StatusEmerald
        diagnostics.isReconnecting || diagnostics.status == ShizukuStatus.CONNECTING -> StatusAmber
        accessibilityConnected -> StatusAmber
        else -> StatusCrimson
    }
    val statusHeadline = when {
        diagnostics.status == ShizukuStatus.CONNECTED -> "Nexus Control · Shizuku (${diagnostics.injectedCount})"
        diagnostics.isReconnecting -> "Nexus Control · Reconnecting..."
        diagnostics.status == ShizukuStatus.CONNECTING -> "Nexus Control · Binding..."
        diagnostics.status == ShizukuStatus.PERMISSION_REQUIRED -> "Nexus Control · Auth Needed"
        accessibilityConnected -> "Nexus Control · Accessibility"
        else -> "Nexus Control · Offline"
    }

    Surface(
        shape = RoundedCornerShape(14.dp),
        color = EditToolbarBg,
        border = BorderStroke(1.dp, if (isEditMode) MintCyan else ObsidianBorder),
        shadowElevation = 10.dp
    ) {
        Column(
            modifier = Modifier
                .width(244.dp)
                .heightIn(max = maxHeightDp.dp)
                .verticalScroll(rememberScrollState())
                .padding(8.dp),
            verticalArrangement = Arrangement.spacedBy(5.dp)
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 6.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    modifier = Modifier
                        .size(8.dp)
                        .clip(CircleShape)
                        .background(statusColor)
                )
                Spacer(Modifier.width(7.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = if (isEditMode) "EDIT MODE — Drag / Resize / Tap" else statusHeadline,
                        fontFamily = JetBrainsMonoFamily,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Bold,
                        color = if (isEditMode) MintCyan else statusColor
                    )
                    Text(
                        text = if (isEditMode) {
                            "Empty areas stay live for game"
                        } else {
                            diagnostics.lastError ?: diagnostics.activeChannel
                        },
                        fontSize = 9.sp,
                        color = if (!isEditMode && diagnostics.lastError != null) StatusCrimson else TextSecondary
                    )
                }
                Box(
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .size(28.dp)
                        .clip(CircleShape)
                        .clickable(onClick = onDismiss),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Filled.Close,
                        contentDescription = "Close quick menu",
                        tint = TextSecondary,
                        modifier = Modifier.size(16.dp)
                    )
                }
            }

            HorizontalDivider(color = ObsidianBorder.copy(alpha = 0.6f))

            if (!isEditMode && diagnostics.status != ShizukuStatus.CONNECTED) {
                OverlayMenuAction(
                    icon = Icons.Filled.Refresh,
                    label = when (diagnostics.status) {
                        ShizukuStatus.PERMISSION_REQUIRED -> "Authorize Shizuku"
                        ShizukuStatus.UNAVAILABLE -> if (diagnostics.shizukuAppInstalled) "Open Shizuku" else "Reconnect Shizuku"
                        else -> "Reconnect Shizuku"
                    },
                    tint = StatusAmber,
                    onClick = onReconnectShizuku
                )
            }

            if (isEditMode) {
                OverlayMenuAction(
                    icon = Icons.Filled.Check,
                    label = "Save & Exit Edit",
                    tint = MintCyan,
                    onClick = onToggleEditMode
                )
                OverlayMenuAction(
                    icon = Icons.Filled.Tune,
                    label = if (isToolbarVisible) "Hide Toolbar" else "Show Toolbar",
                    tint = TextPrimary,
                    onClick = onToggleToolbar
                )
                OverlayMenuAction(
                    icon = Icons.Filled.GridOn,
                    label = if (isGridSnapEnabled) "Grid Snap: ON" else "Grid Snap: OFF",
                    tint = if (isGridSnapEnabled) MintCyan else TextPrimary,
                    onClick = onToggleGridSnap
                )
            } else {
                OverlayMenuAction(
                    icon = Icons.Filled.Mouse,
                    label = if (isVirtualCursorEnabled) "Cursor System: ON" else "Cursor System: OFF",
                    tint = if (isVirtualCursorEnabled) MintCyan else TextPrimary,
                    onClick = onToggleCursor
                )

                // Instant Cursor Mode Selector: Camera 360° vs Visible UI Pointer
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(5.dp)
                ) {
                    val camSelected = isVirtualCursorEnabled && cursorMode == CursorMode.CAMERA
                    val visSelected = isVirtualCursorEnabled && cursorMode == CursorMode.VISIBLE
                    Surface(
                        modifier = Modifier
                            .weight(1f)
                            .clickable { onSelectCursorMode(CursorMode.CAMERA) },
                        shape = RoundedCornerShape(8.dp),
                        color = if (camSelected) MintCyan.copy(alpha = 0.2f) else ObsidianSurfaceElevated,
                        border = BorderStroke(1.dp, if (camSelected) MintCyan else ObsidianBorder)
                    ) {
                        Box(
                            contentAlignment = Alignment.Center,
                            modifier = Modifier.padding(vertical = 7.dp)
                        ) {
                            Text(
                                text = "Camera 360°",
                                fontFamily = JetBrainsMonoFamily,
                                fontSize = 10.sp,
                                fontWeight = FontWeight.Bold,
                                color = if (camSelected) MintCyan else TextSecondary
                            )
                        }
                    }
                    Surface(
                        modifier = Modifier
                            .weight(1f)
                            .clickable { onSelectCursorMode(CursorMode.VISIBLE) },
                        shape = RoundedCornerShape(8.dp),
                        color = if (visSelected) TacticalAzure.copy(alpha = 0.22f) else ObsidianSurfaceElevated,
                        border = BorderStroke(1.dp, if (visSelected) TacticalAzure else ObsidianBorder)
                    ) {
                        Box(
                            contentAlignment = Alignment.Center,
                            modifier = Modifier.padding(vertical = 7.dp)
                        ) {
                            Text(
                                text = "Visible UI",
                                fontFamily = JetBrainsMonoFamily,
                                fontSize = 10.sp,
                                fontWeight = FontWeight.Bold,
                                color = if (visSelected) TacticalAzure else TextSecondary
                            )
                        }
                    }
                }

                // Camera Look Mode Selector: Mode A (Native Mouse)
                Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Text(
                        text = "CAMERA LOOK MODE",
                        fontFamily = JetBrainsMonoFamily,
                        fontSize = 9.sp,
                        fontWeight = FontWeight.Bold,
                        color = TextSecondary,
                        modifier = Modifier.padding(horizontal = 2.dp)
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(5.dp)
                    ) {
                        CameraLookMode.entries.forEach { lookMode ->
                            val selected = cameraLookMode == lookMode
                            Surface(
                                modifier = Modifier
                                    .weight(1f)
                                    .heightIn(min = 48.dp)
                                    .clickable { onSelectCameraLookMode(lookMode) }
                                    .testTag("quick_menu_camera_look_${lookMode.name.lowercase(Locale.US)}"),
                                shape = RoundedCornerShape(8.dp),
                                color = if (selected) MintCyan.copy(alpha = 0.18f) else ObsidianSurfaceElevated,
                                border = BorderStroke(1.dp, if (selected) MintCyan else ObsidianBorder)
                            ) {
                                Box(
                                    contentAlignment = Alignment.Center,
                                    modifier = Modifier.padding(vertical = 8.dp, horizontal = 4.dp)
                                ) {
                                    Text(
                                        text = lookMode.shortLabel,
                                        fontFamily = JetBrainsMonoFamily,
                                        fontSize = 9.5.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = if (selected) MintCyan else TextSecondary,
                                        maxLines = 1
                                    )
                                }
                            }
                        }
                    }
                }

                // Live In-Game Cursor Sensitivity & Touch Acceleration Editor
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(10.dp),
                    color = ObsidianSurfaceElevated,
                    border = BorderStroke(1.dp, ObsidianBorder.copy(alpha = 0.7f))
                ) {
                    Column(
                        modifier = Modifier.padding(horizontal = 9.dp, vertical = 7.dp),
                        verticalArrangement = Arrangement.spacedBy(5.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                text = "CURSOR SENSITIVITY",
                                fontFamily = JetBrainsMonoFamily,
                                fontSize = 9.5.sp,
                                fontWeight = FontWeight.Bold,
                                color = TextSecondary
                            )
                            Surface(
                                shape = RoundedCornerShape(5.dp),
                                color = EditToolbarBg,
                                border = BorderStroke(1.dp, MintCyan.copy(alpha = 0.5f))
                            ) {
                                Text(
                                    text = String.format(Locale.US, "%.2fx", cursorSensitivity),
                                    fontFamily = JetBrainsMonoFamily,
                                    fontSize = 10.5.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = MintCyan,
                                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                )
                            }
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Surface(
                                shape = RoundedCornerShape(6.dp),
                                color = EditToolbarBg,
                                border = BorderStroke(1.dp, ObsidianBorder),
                                modifier = Modifier.clickable {
                                    onUpdateSensitivity(cursorSensitivity - 0.1f, xAxisMultiplier, yAxisMultiplier)
                                }
                            ) {
                                Text(
                                    text = "−",
                                    fontFamily = JetBrainsMonoFamily,
                                    fontSize = 14.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = TextPrimary,
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                                )
                            }

                            com.example.ui.theme.MonoSmoothSlider(
                                value = cursorSensitivity.coerceIn(0.1f, 5.0f),
                                valueRange = 0.1f..5.0f,
                                compact = true,
                                onLiveChange = { next ->
                                    onPreviewSensitivity(next, xAxisMultiplier, yAxisMultiplier)
                                },
                                onValueChangeFinished = { committed ->
                                    onUpdateSensitivity(committed, xAxisMultiplier, yAxisMultiplier)
                                },
                                modifier = Modifier.weight(1f),
                                colors = mintSliderColors
                            )

                            Surface(
                                shape = RoundedCornerShape(6.dp),
                                color = EditToolbarBg,
                                border = BorderStroke(1.dp, ObsidianBorder),
                                modifier = Modifier.clickable {
                                    onUpdateSensitivity(cursorSensitivity + 0.1f, xAxisMultiplier, yAxisMultiplier)
                                }
                            ) {
                                Text(
                                    text = "+",
                                    fontFamily = JetBrainsMonoFamily,
                                    fontSize = 14.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = MintCyan,
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                                )
                            }
                        }

                        // Quick live sensitivity presets
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            listOf(0.5f, 1.0f, 2.0f, 3.5f).forEach { preset ->
                                val selected = kotlin.math.abs(cursorSensitivity - preset) < 0.08f
                                Surface(
                                    modifier = Modifier
                                        .weight(1f)
                                        .clickable {
                                            onUpdateSensitivity(preset, xAxisMultiplier, yAxisMultiplier)
                                        },
                                    shape = RoundedCornerShape(6.dp),
                                    color = if (selected) MintCyan.copy(alpha = 0.18f) else EditToolbarBg,
                                    border = BorderStroke(1.dp, if (selected) MintCyan else ObsidianBorder)
                                ) {
                                    Box(
                                        contentAlignment = Alignment.Center,
                                        modifier = Modifier.padding(vertical = 4.dp)
                                    ) {
                                        Text(
                                            text = "${preset}x",
                                            fontFamily = JetBrainsMonoFamily,
                                            fontSize = 9.5.sp,
                                            fontWeight = FontWeight.Bold,
                                            color = if (selected) MintCyan else TextSecondary
                                        )
                                    }
                                }
                            }
                        }

                        // Dynamic Mouse Touch Acceleration quick toggle + strength slider
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                text = "TOUCH ACCELERATION",
                                fontFamily = JetBrainsMonoFamily,
                                fontSize = 9.sp,
                                fontWeight = FontWeight.Bold,
                                color = TextSecondary
                            )
                            Surface(
                                shape = RoundedCornerShape(5.dp),
                                color = if (mouseAccelerationEnabled) MintCyan.copy(alpha = 0.18f) else EditToolbarBg,
                                border = BorderStroke(1.dp, if (mouseAccelerationEnabled) MintCyan else ObsidianBorder),
                                modifier = Modifier.clickable {
                                    onUpdateAcceleration(
                                        !mouseAccelerationEnabled,
                                        mouseAccelerationStrength,
                                        cameraSmoothing
                                    )
                                }
                            ) {
                                Text(
                                    text = if (mouseAccelerationEnabled) {
                                        "ON ${String.format(Locale.US, "%.1fx", mouseAccelerationStrength)}"
                                    } else {
                                        "OFF"
                                    },
                                    fontFamily = JetBrainsMonoFamily,
                                    fontSize = 9.5.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = if (mouseAccelerationEnabled) MintCyan else TextSecondary,
                                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                )
                            }
                        }

                        if (mouseAccelerationEnabled) {
                            com.example.ui.theme.MonoSmoothSlider(
                                value = mouseAccelerationStrength.coerceIn(0.1f, 2f),
                                valueRange = 0.1f..2.0f,
                                compact = true,
                                onLiveChange = { nextStrength ->
                                    onPreviewAcceleration(true, nextStrength, cameraSmoothing)
                                },
                                onValueChangeFinished = { committedStrength ->
                                    onUpdateAcceleration(true, committedStrength, cameraSmoothing)
                                },
                                modifier = Modifier.fillMaxWidth(),
                                colors = mintSliderColors
                            )
                        }

                        // Expandable X/Y Axis + Camera Smoothing live editor
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(6.dp))
                                .clickable { showAxisTuning = !showAxisTuning }
                                .padding(vertical = 3.dp, horizontal = 2.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                text = "X ${String.format(Locale.US, "%.1f", xAxisMultiplier)} · Y ${String.format(Locale.US, "%.1f", yAxisMultiplier)} · Sm ${(cameraSmoothing * 100).roundToInt()}%",
                                fontFamily = JetBrainsMonoFamily,
                                fontSize = 9.sp,
                                color = TacticalAzure
                            )
                            Icon(
                                imageVector = if (showAxisTuning) Icons.Filled.ExpandLess else Icons.Filled.ExpandMore,
                                contentDescription = "Toggle X/Y axis and smoothing",
                                tint = TextSecondary,
                                modifier = Modifier.size(16.dp)
                            )
                        }

                        if (showAxisTuning) {
                            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    Text(
                                        text = "SM",
                                        fontFamily = JetBrainsMonoFamily,
                                        fontSize = 9.5.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = MintCyan
                                    )
                                    com.example.ui.theme.MonoSmoothSlider(
                                        value = cameraSmoothing.coerceIn(0f, 1f),
                                        valueRange = 0f..1f,
                                        compact = true,
                                        onLiveChange = { nextSm ->
                                            onPreviewAcceleration(mouseAccelerationEnabled, mouseAccelerationStrength, nextSm)
                                        },
                                        onValueChangeFinished = { committedSm ->
                                            onUpdateAcceleration(mouseAccelerationEnabled, mouseAccelerationStrength, committedSm)
                                        },
                                        modifier = Modifier.weight(1f),
                                        colors = mintSliderColors
                                    )
                                    Text(
                                        text = "${(cameraSmoothing * 100).roundToInt()}%",
                                        fontFamily = JetBrainsMonoFamily,
                                        fontSize = 9.5.sp,
                                        color = TextPrimary
                                    )
                                }

                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    Text(
                                        text = "X",
                                        fontFamily = JetBrainsMonoFamily,
                                        fontSize = 10.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = TacticalAzure
                                    )
                                    com.example.ui.theme.MonoSmoothSlider(
                                        value = xAxisMultiplier.coerceIn(0.2f, 3.0f),
                                        valueRange = 0.2f..3.0f,
                                        compact = true,
                                        onLiveChange = { nextX ->
                                            onPreviewSensitivity(cursorSensitivity, nextX, yAxisMultiplier)
                                        },
                                        onValueChangeFinished = { committedX ->
                                            onUpdateSensitivity(cursorSensitivity, committedX, yAxisMultiplier)
                                        },
                                        modifier = Modifier.weight(1f),
                                        colors = azureSliderColors
                                    )
                                    Text(
                                        text = String.format(Locale.US, "%.1fx", xAxisMultiplier),
                                        fontFamily = JetBrainsMonoFamily,
                                        fontSize = 9.5.sp,
                                        color = TextPrimary
                                    )
                                }

                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    Text(
                                        text = "Y",
                                        fontFamily = JetBrainsMonoFamily,
                                        fontSize = 10.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = TacticalAzure
                                    )
                                    com.example.ui.theme.MonoSmoothSlider(
                                        value = yAxisMultiplier.coerceIn(0.2f, 3.0f),
                                        valueRange = 0.2f..3.0f,
                                        compact = true,
                                        onLiveChange = { nextY ->
                                            onPreviewSensitivity(cursorSensitivity, xAxisMultiplier, nextY)
                                        },
                                        onValueChangeFinished = { committedY ->
                                            onUpdateSensitivity(cursorSensitivity, xAxisMultiplier, committedY)
                                        },
                                        modifier = Modifier.weight(1f),
                                        colors = azureSliderColors
                                    )
                                    Text(
                                        text = String.format(Locale.US, "%.1fx", yAxisMultiplier),
                                        fontFamily = JetBrainsMonoFamily,
                                        fontSize = 9.5.sp,
                                        color = TextPrimary
                                    )
                                }

                                Surface(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clickable {
                                            onUpdateSensitivity(1.0f, 1.0f, 1.0f)
                                            onUpdateAcceleration(true, 1.0f, 0.45f)
                                        },
                                    shape = RoundedCornerShape(6.dp),
                                    color = EditToolbarBg,
                                    border = BorderStroke(1.dp, ObsidianBorder)
                                ) {
                                    Box(
                                        contentAlignment = Alignment.Center,
                                        modifier = Modifier.padding(vertical = 4.dp)
                                    ) {
                                        Text(
                                            text = "Reset Defaults",
                                            fontFamily = JetBrainsMonoFamily,
                                            fontSize = 9.5.sp,
                                            color = TextSecondary
                                        )
                                    }
                                }
                            }
                        }
                    }
                }

                OverlayMenuAction(
                    icon = Icons.Filled.Edit,
                    label = "Edit Layout",
                    tint = MintCyan,
                    onClick = onToggleEditMode
                )
                OverlayMenuAction(
                    icon = if (isHudVisible) Icons.Filled.VisibilityOff else Icons.Filled.Visibility,
                    label = if (isHudVisible) "Hide HUD" else "Show HUD",
                    tint = TextPrimary,
                    onClick = onToggleHud
                )
            }

            // Always-accessible Mouse CPS Limiter (LMB & RMB) directly inside the Floating Editor Ball menu
            OverlayCpsLimiterPanel(
                lmbCpsUnlimited = lmbCpsUnlimited,
                lmbMaxCps = lmbMaxCps,
                rmbCpsUnlimited = rmbCpsUnlimited,
                rmbMaxCps = rmbMaxCps,
                onPreviewMouseCpsLimits = onPreviewMouseCpsLimits,
                onUpdateMouseCpsLimits = onUpdateMouseCpsLimits
            )

            OverlayMenuAction(
                icon = Icons.Filled.PowerSettingsNew,
                label = if (confirmStopArmed) "Tap again to Stop Overlay" else "Stop Overlay",
                tint = StatusCrimson,
                highlighted = confirmStopArmed,
                onClick = {
                    if (confirmStopArmed) {
                        confirmStopArmed = false
                        onStopOverlay()
                    } else {
                        confirmStopArmed = true
                    }
                }
            )
        }
    }
}

@Composable
private fun OverlayMenuAction(
    icon: ImageVector,
    label: String,
    tint: Color,
    highlighted: Boolean = false,
    onClick: () -> Unit
) {
    val interactionSource = remember { MutableInteractionSource() }
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .springPressScale(interactionSource, pressedScale = 0.96f)
            .clickable(
                interactionSource = interactionSource,
                indication = LocalIndication.current,
                onClick = onClick
            ),
        shape = RoundedCornerShape(8.dp),
        color = if (highlighted) StatusCrimson.copy(alpha = 0.18f) else ObsidianSurfaceElevated,
        border = if (highlighted) BorderStroke(1.dp, StatusCrimson) else null
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 9.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(icon, contentDescription = label, tint = tint, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(8.dp))
            Text(label, style = MaterialTheme.typography.labelLarge, fontSize = 12.sp, color = tint)
        }
    }
}

@Composable
private fun OverlayCpsLimiterPanel(
    lmbCpsUnlimited: Boolean,
    lmbMaxCps: Int,
    rmbCpsUnlimited: Boolean,
    rmbMaxCps: Int,
    onPreviewMouseCpsLimits: (lmbUnlimited: Boolean, lmbMaxCps: Int, rmbUnlimited: Boolean, rmbMaxCps: Int) -> Unit,
    onUpdateMouseCpsLimits: (lmbUnlimited: Boolean, lmbMaxCps: Int, rmbUnlimited: Boolean, rmbMaxCps: Int) -> Unit
) {
    Surface(
        shape = RoundedCornerShape(8.dp),
        color = ObsidianSurfaceElevated,
        border = BorderStroke(1.dp, ObsidianBorder)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 9.dp, vertical = 7.dp),
            verticalArrangement = Arrangement.spacedBy(5.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp)
                ) {
                    Icon(
                        imageVector = Icons.Filled.Speed,
                        contentDescription = "Mouse CPS Limiter",
                        tint = MintCyan,
                        modifier = Modifier.size(13.dp)
                    )
                    Text(
                        text = "CPS LIMITER",
                        fontFamily = JetBrainsMonoFamily,
                        fontSize = 9.5.sp,
                        fontWeight = FontWeight.Bold,
                        color = TextSecondary
                    )
                }
                Text(
                    text = "1–50 / ∞",
                    fontFamily = JetBrainsMonoFamily,
                    fontSize = 8.5.sp,
                    color = TextSecondary
                )
            }

            OverlayCpsChannelRow(
                shortLabel = "LMB",
                unlimited = lmbCpsUnlimited,
                maxCps = lmbMaxCps,
                accentColor = MintCyan,
                toggleTag = "overlay_toggle_lmb_unlimited",
                sliderTag = "overlay_slider_lmb_cps",
                onToggleUnlimited = { nextUnlimited ->
                    onUpdateMouseCpsLimits(nextUnlimited, lmbMaxCps, rmbCpsUnlimited, rmbMaxCps)
                },
                onLiveChange = { nextCps ->
                    onPreviewMouseCpsLimits(false, nextCps, rmbCpsUnlimited, rmbMaxCps)
                },
                onCommitChange = { committedCps ->
                    onUpdateMouseCpsLimits(false, committedCps, rmbCpsUnlimited, rmbMaxCps)
                }
            )

            HorizontalDivider(color = ObsidianBorder.copy(alpha = 0.55f))

            OverlayCpsChannelRow(
                shortLabel = "RMB",
                unlimited = rmbCpsUnlimited,
                maxCps = rmbMaxCps,
                accentColor = TacticalAzure,
                toggleTag = "overlay_toggle_rmb_unlimited",
                sliderTag = "overlay_slider_rmb_cps",
                onToggleUnlimited = { nextUnlimited ->
                    onUpdateMouseCpsLimits(lmbCpsUnlimited, lmbMaxCps, nextUnlimited, rmbMaxCps)
                },
                onLiveChange = { nextCps ->
                    onPreviewMouseCpsLimits(lmbCpsUnlimited, lmbMaxCps, false, nextCps)
                },
                onCommitChange = { committedCps ->
                    onUpdateMouseCpsLimits(lmbCpsUnlimited, lmbMaxCps, false, committedCps)
                }
            )
        }
    }
}

@Composable
private fun OverlayCpsChannelRow(
    shortLabel: String,
    unlimited: Boolean,
    maxCps: Int,
    accentColor: Color,
    toggleTag: String,
    sliderTag: String,
    onToggleUnlimited: (Boolean) -> Unit,
    onLiveChange: (Int) -> Unit,
    onCommitChange: (Int) -> Unit
) {
    val clampedExternal = maxCps.coerceIn(OverlaySettings.MIN_MOUSE_CPS, OverlaySettings.MAX_MOUSE_CPS)
    var isDragging by remember { mutableStateOf(false) }
    var liveCps by remember { mutableIntStateOf(clampedExternal) }

    LaunchedEffect(clampedExternal, isDragging) {
        if (!isDragging) {
            liveCps = clampedExternal
        }
    }

    val effectiveUnlimited = unlimited && !isDragging
    val intervalMs = (1000.0 / liveCps.toDouble()).roundToInt().coerceAtLeast(1)

    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp)
            ) {
                Text(
                    text = shortLabel,
                    fontFamily = JetBrainsMonoFamily,
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Bold,
                    color = accentColor
                )
                Text(
                    text = if (effectiveUnlimited) "UNLIMITED" else "${liveCps} CPS · ${intervalMs}ms",
                    fontFamily = JetBrainsMonoFamily,
                    fontSize = 9.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = if (effectiveUnlimited) TextSecondary else TextPrimary
                )
            }
            Surface(
                modifier = Modifier
                    .clip(RoundedCornerShape(6.dp))
                    .clickable {
                        isDragging = false
                        onToggleUnlimited(!unlimited)
                    }
                    .testTag(toggleTag),
                shape = RoundedCornerShape(6.dp),
                color = if (effectiveUnlimited) accentColor.copy(alpha = 0.2f) else EditToolbarBg,
                border = BorderStroke(1.dp, if (effectiveUnlimited) accentColor else ObsidianBorder)
            ) {
                Text(
                    text = if (effectiveUnlimited) "∞ ON" else "∞ OFF",
                    fontFamily = JetBrainsMonoFamily,
                    fontSize = 8.5.sp,
                    fontWeight = FontWeight.Bold,
                    color = if (effectiveUnlimited) accentColor else TextSecondary,
                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 3.dp)
                )
            }
        }

    val sliderColors = SliderDefaults.colors(
        thumbColor = accentColor,
        activeTrackColor = accentColor,
        inactiveTrackColor = ObsidianBorder
    )

        com.example.ui.theme.MonoSmoothSlider(
            value = liveCps.toFloat(),
            valueRange = OverlaySettings.MIN_MOUSE_CPS.toFloat()..OverlaySettings.MAX_MOUSE_CPS.toFloat(),
            compact = true,
            onLiveChange = { raw ->
                val snapped = raw.roundToInt()
                    .coerceIn(OverlaySettings.MIN_MOUSE_CPS, OverlaySettings.MAX_MOUSE_CPS)
                isDragging = true
                liveCps = snapped
                onLiveChange(snapped)
            },
            onValueChangeFinished = { raw ->
                val committed = raw.roundToInt()
                    .coerceIn(OverlaySettings.MIN_MOUSE_CPS, OverlaySettings.MAX_MOUSE_CPS)
                isDragging = false
                liveCps = committed
                onCommitChange(committed)
            },
            modifier = Modifier
                .fillMaxWidth()
                .alpha(if (effectiveUnlimited) 0.55f else 1f)
                .testTag(sliderTag),
            colors = sliderColors
        )
    }
}
