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
import android.os.HandlerThread
import android.os.IBinder
import android.os.Looper
import android.os.Process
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
import com.example.overlay.mc.McCursorController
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
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.math.abs
import kotlin.math.round
import kotlin.math.roundToInt
import kotlin.math.roundToLong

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

    // Toggleable full-screen touch-to-mouse surface (bottom Z-order, strictly below controls & balls)
    private var virtualCursorBgView: FullScreenVirtualMouseSurfaceView? = null
    private var virtualCursorBgParams: WindowManager.LayoutParams? = null
    @Volatile
    private var isVirtualCursorBgPassThrough: Boolean = true
    private var isVisibleCursorBgShrunk: Boolean = false
    private var cameraTouchPassThroughActive: Boolean = false
    @Volatile
    private var cameraBgPassThroughSetAtMs: Long = 0L
    private val restoreCameraBgTouchableRunnable = Runnable {
        restoreCameraBgAfterTouchDown()
    }

    // Standalone Mode C (MC) authentic mouse cursor controller (pointerId = 3, SOURCE_MOUSE)
    private var mcCursorController: McCursorController? = null

    // Dynamic click-through tracking for overlay buttons & balls directly underneath the visible cursor
    private val cursorHoverPassThroughViews = HashSet<View>()
    private val tempClickPassThroughWindows = ArrayList<Pair<View, WindowManager.LayoutParams>>()
    private var lastCursorPassThroughX: Float = Float.NaN
    private var lastCursorPassThroughY: Float = Float.NaN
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

    // Tracks whether Camera Cursor virtual touch-drag (pointerId = 9) is active
    @Volatile
    private var cameraPointerActiveOnSurface: Boolean = false
    @Volatile
    private var activeCameraTouchAnchorX: Float = 0f
    @Volatile
    private var activeCameraTouchAnchorY: Float = 0f
    private var lastCameraDeltaUptimeMs: Long = 0L
    private val cameraIdleReleaseRunnable = Runnable {
        handleCameraTouchIdleTimeout()
    }
    private val hardwareMouseLock = Any()
    private var hardwareMouseThread: HandlerThread? = null
    private var hardwareMouseHandler: Handler? = null
    private var pendingHardwareMouseDx: Int = 0
    private var pendingHardwareMouseDy: Int = 0
    private var hardwareMouseFlushScheduled: Boolean = false
    private val loggedMouseMoveCount = AtomicInteger(0)
    private val loggedMouseButtonCount = AtomicInteger(0)
    private val flushHardwareMouseCameraRunnable = Runnable {
        flushPendingHardwareMouseCameraMove()
    }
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
    private var lastScreenWidthPx: Int = 0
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
                PermissionGuards.safeAppContainer(this@FloatingOverlayService)?.inputDispatcher?.syncScreenCenter(w, h)
                dismissQuickMenu()
                val rebuilt = rebuildControlWindows()
                reclampToggleBall()
                reclampCursorModeToggle()
                reclampDebugLogButton()
                if (rebuilt) {
                    ensureToggleBallOnTop()
                }
                reclampVirtualMouseWindows()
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
        appContainer.inputDispatcher.syncScreenCenter(w, h)
        syncDisplayRefreshRate()
        appContainer.inputDispatcher.sandboxOnlyMode = false
        appContainer.inputDispatcher.loggingEnabled = false
        mcCursorController = McCursorController(
            context = this,
            windowManager = windowManager,
            shizukuBridge = appContainer.shizukuBridge,
            onRaiseOverlayControlsAboveTouchLayer = {
                // Controls sit above the pre-attached MC touch layer without rebuilding or flickering.
                postSafe {
                    if (!isDestroyed && isMcCursorModeActive()) {
                        runCatching {
                            mcCursorController?.ensureCursorViewOnTop()
                        }.onFailure { t ->
                            android.util.Log.e("FloatingOverlayService", "Failed raising MC cursor overlay", t)
                        }
                    }
                }
            }
        )
        appContainer.inputDispatcher.unobstructedPointResolver = ::resolveUnobstructedGamePoint
        appContainer.inputDispatcher.mappedMouseButtonPointResolver = ::resolveMappedMouseButtonPoint
        appContainer.inputDispatcher.onPrepareMousePassThrough = null
        appContainer.inputDispatcher.onMouseClickPassThroughComplete = null
        appContainer.inputDispatcher.onPrepareCameraTouchDown = null
        appContainer.inputDispatcher.onRestoreCameraTouchPassThrough = ::scheduleRestoreCameraBgAfterTouchDown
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
        ensureHardwareMouseWorkerStarted()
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
        PermissionGuards.safeAppContainer(this)?.inputDispatcher?.syncScreenCenter(w, h)
        dismissQuickMenu()
        val rebuilt = rebuildControlWindows()
        reclampToggleBall()
        reclampCursorModeToggle()
        reclampDebugLogButton()
        if (rebuilt) {
            ensureToggleBallOnTop()
        }
        reclampVirtualMouseWindows()
    }

    private fun syncDisplayRefreshRate() {
        val maxSupportedHz = DisplayRefreshOptimizer.resolveMaxRefreshRateHz(this)
        cachedMaxRefreshRateHz = maxSupportedHz
        val activeHz = runCatching {
            if (::displayManager.isInitialized) {
                displayManager.getDisplay(Display.DEFAULT_DISPLAY)?.refreshRate
            } else null
        }.getOrNull()
            ?: runCatching {
                if (::windowManager.isInitialized) {
                    @Suppress("DEPRECATION")
                    windowManager.defaultDisplay?.refreshRate
                } else null
            }.getOrNull()
            ?: maxSupportedHz
        PermissionGuards.safeAppContainer(this)?.inputDispatcher?.updateDisplayRefreshRate(maxOf(activeHz, maxSupportedHz))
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
        restoreAllCursorHoverPassThroughControls()
        restoreTemporaryClickPassThroughWindows()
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

        // Attach background capture surfaces ONCE strictly below all controls
        // so toggling between M-A and M-C NEVER rebuilds controls or flickers.
        ensureVirtualCursorBgAttached(
            initiallyTouchable = shouldShowVirtualCursor() &&
                !isCameraCursorModeActive() &&
                !isMcCursorModeActive()
        )
        mcCursorController?.preAttachTouchSurfaceHidden()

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

        // Pre-attach the non-touchable MC cursor overlay on top of everything once, then toggle visibility in place
        val (sw, sh) = cachedScreenDimensionsPx()
        mcCursorController?.preAttachCursorOverlayHidden(sw, sh)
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

    /**
     * Ensures virtual mouse LB/RB click, hover, and scroll coordinates never land on top of one of
     * our own floating control windows or the Camera-Only Cursor Lock surface, so pure SOURCE_MOUSE
     * events ALWAYS hit Minecraft PE directly without ever toggling FLAG_NOT_TOUCHABLE.
     */
    private fun resolveUnobstructedGamePoint(rawX: Float, rawY: Float): Pair<Float, Float> {
        val (sw, sh) = cachedScreenDimensionsPx()
        val maxX = (sw - 4).coerceAtLeast(1).toFloat()
        val maxY = (sh - 4).coerceAtLeast(1).toFloat()
        val startX = rawX.coerceIn(4f, maxX)
        val startY = rawY.coerceIn(4f, maxY)

        // In Mode A (Native Mouse Camera Mode), route clicks through the permanent 4px
        // unobstructed top strip (y = 2f) with ZERO WindowManager relayouts and ZERO touch leakage.
        if (isNativeMouseCameraModeActive()) {
            return resolveUnobstructedTopStripPoint(startX, sw, maxX)
        }

        if (!isPointOccludedByOverlay(startX, startY)) {
            return Pair(startX, startY)
        }

        // Spiral outward in 8 directions until we find an unobstructed pixel over Minecraft
        val radii = floatArrayOf(28f, 64f, 112f, 168f, 232f)
        val dirX = floatArrayOf(0f, 1f, -1f, 0f, 0.707f, -0.707f, 0.707f, -0.707f)
        val dirY = floatArrayOf(-1f, 0f, 0f, 1f, -0.707f, -0.707f, 0.707f, 0.707f)
        for (r in radii) {
            for (d in dirX.indices) {
                val cx = (startX + dirX[d] * r).coerceIn(4f, maxX)
                val cy = (startY + dirY[d] * r).coerceIn(4f, maxY)
                if (!isPointOccludedByOverlay(cx, cy)) {
                    return Pair(cx, cy)
                }
            }
        }
        // Fallback: upper-center sky/crosshair area
        return Pair(sw * 0.5f, (sh * 0.25f).coerceIn(4f, maxY))
    }

    private fun resolveUnobstructedTopStripPoint(preferredX: Float, sw: Int, maxX: Float): Pair<Float, Float> {
        val stripY = (UNOBSTRUCTED_MOUSE_STRIP_PX * 0.5f).coerceIn(1f, 3f)
        if (!isPointOccludedByOverlay(preferredX, stripY)) {
            return Pair(preferredX, stripY)
        }
        val preferredXs = floatArrayOf(
            sw * 0.5f,
            sw * 0.35f,
            sw * 0.65f,
            sw * 0.22f,
            sw * 0.78f,
            sw * 0.12f,
            sw * 0.88f
        )
        for (cx in preferredXs) {
            val clampedX = cx.coerceIn(4f, maxX)
            if (!isPointOccludedByOverlay(clampedX, stripY)) {
                return Pair(clampedX, stripY)
            }
        }
        var scanX = 24f
        while (scanX < maxX) {
            if (!isPointOccludedByOverlay(scanX, stripY)) {
                return Pair(scanX, stripY)
            }
            scanX += 48f
        }
        return Pair(sw * 0.5f, stripY)
    }

    /**
     * Picks an unobstructed anchor on the right half of the screen (default 72% X, 50% Y)
     * inside the 10%-inset drag zone for Virtual Touch-Drag Camera injection so injected
     * SOURCE_TOUCHSCREEN drags never hit overlay buttons or interfere with left-hand joysticks.
     */
    private fun resolveUnobstructedCameraTouchAnchor(
        sw: Int,
        sh: Int,
        bounds: CameraDragZoneBounds = computeCameraDragBounds(sw, sh)
    ): Pair<Float, Float> {
        val candidates = arrayOf(
            0.75f to 0.50f,
            0.78f to 0.46f,
            0.70f to 0.54f,
            0.76f to 0.38f,
            0.66f to 0.40f,
            0.75f to 0.62f,
            0.82f to 0.50f,
            0.62f to 0.50f,
            0.75f to 0.30f,
            0.75f to 0.70f
        )
        for ((fx, fy) in candidates) {
            val cx = (sw * fx).coerceIn(bounds.minX, bounds.maxX)
            val cy = (sh * fy).coerceIn(bounds.minY, bounds.maxY)
            if (!isPointOccludedByOverlay(cx, cy)) {
                return Pair(cx, cy)
            }
        }
        return Pair(bounds.anchorX, bounds.anchorY)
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
            syncRawMouseConsumptionFlags()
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
                ).apply {
                    onPhysicalMouseGenericMotion = ::forwardPhysicalMouseGenericMotion
                }
                ControlType.JOYSTICK -> PlayJoystickView(
                    context = this,
                    control = ctrl,
                    targetWidthPx = widthPx,
                    targetHeightPx = heightPx,
                    isEditMode = isEditMode,
                    inputDispatcher = appContainer.inputDispatcher,
                    editCallbacks = editCallbacks
                ).apply {
                    onPhysicalMouseGenericMotion = ::forwardPhysicalMouseGenericMotion
                }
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
                    ).apply {
                        onPhysicalMouseGenericMotion = ::forwardPhysicalMouseGenericMotion
                    }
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
        syncRawMouseConsumptionFlags()
        if (shouldEnableCursorTipPassThrough()) {
            val dispatcher = appContainer.inputDispatcher
            updateControlPassThroughForCursorTip(dispatcher.cursorScreenX, dispatcher.cursorScreenY, force = true)
        }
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
            ).apply {
                onPhysicalMouseGenericMotion = ::forwardPhysicalMouseGenericMotion
            }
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
                    cursorHoverPassThroughViews.remove(item.view)
                    tempClickPassThroughWindows.removeAll { it.first === item.view }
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
        if (shouldEnableCursorTipPassThrough()) {
            val dispatcher = PojavControlApp.from(this).container.inputDispatcher
            updateControlPassThroughForCursorTip(dispatcher.cursorScreenX, dispatcher.cursorScreenY, force = true)
        }
        ensureToggleBallOnTop()
        mcCursorController?.ensureCursorViewOnTop()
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
        cursorHoverPassThroughViews.clear()
        tempClickPassThroughWindows.clear()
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
            onPhysicalMouseGenericMotion = ::forwardPhysicalMouseGenericMotion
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
            onPhysicalMouseGenericMotion = ::forwardPhysicalMouseGenericMotion
            onMouseBackKey = { pressed ->
                handlePhysicalMouseButton(MotionEvent.BUTTON_SECONDARY, pressed)
            }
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
        restoreAllCursorHoverPassThroughControls()
        restoreTemporaryClickPassThroughWindows()
        PojavControlApp.from(this).container.inputDispatcher.releaseAll()
    }

    private fun cycleOverlayInputModeFromButton() {
        val currentMode = settingsFlowState.value.resolveOverlayInputMode()
        val nextMode = currentMode.next()
        applyOverlayInputModeImmediate(mode = nextMode, showToast = true)
    }

    private fun applyOverlayInputModeImmediate(
        mode: OverlayInputMode,
        showToast: Boolean
    ) {
        val appContainer = PojavControlApp.from(this).container
        val (sw, sh) = cachedScreenDimensionsPx()
        val maxX = (sw - 4).coerceAtLeast(4).toFloat()
        resetAllActiveInputsForModeSwitch()

        when (mode) {
            OverlayInputMode.MODE_C_VIRTUAL_MOUSE -> {
                if (appContainer.inputDispatcher.cursorScreenY <= (UNOBSTRUCTED_MOUSE_STRIP_PX + 6).toFloat()) {
                    appContainer.inputDispatcher.cursorScreenX = sw * 0.5f
                    appContainer.inputDispatcher.cursorScreenY = sh * 0.5f
                }
            }
            OverlayInputMode.MODE_A_NATIVE_MOUSE -> {
                val (stripX, stripY) = resolveUnobstructedTopStripPoint(
                    preferredX = appContainer.inputDispatcher.cursorScreenX,
                    sw = sw,
                    maxX = maxX
                )
                appContainer.inputDispatcher.cursorScreenX = stripX
                appContainer.inputDispatcher.cursorScreenY = stripY
            }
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
        // Update toggle button label & styling strictly in place (no removeView/addView flicker)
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
        val maxX = (sw - 4).coerceAtLeast(4).toFloat()
        resetAllActiveInputsForModeSwitch()

        if (enabled && mode == CursorMode.VISIBLE) {
            // Ensure visible arrow starts comfortably on screen (center if it was sitting in the 4px top strip)
            if (appContainer.inputDispatcher.cursorScreenY <= (UNOBSTRUCTED_MOUSE_STRIP_PX + 6).toFloat()) {
                appContainer.inputDispatcher.cursorScreenX = sw * 0.5f
                appContainer.inputDispatcher.cursorScreenY = sh * 0.5f
            }
        } else if (enabled && mode == CursorMode.CAMERA &&
            settingsFlowState.value.cameraLookMode == CameraLookMode.NATIVE_MOUSE
        ) {
            val (stripX, stripY) = resolveUnobstructedTopStripPoint(
                preferredX = appContainer.inputDispatcher.cursorScreenX,
                sw = sw,
                maxX = maxX
            )
            appContainer.inputDispatcher.cursorScreenX = stripX
            appContainer.inputDispatcher.cursorScreenY = stripY
        }
        // Apply instantaneously in-memory for 0ms switching latency while persisting to DataStore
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
        val (sw, _) = cachedScreenDimensionsPx()
        val maxX = (sw - 4).coerceAtLeast(4).toFloat()
        if (mode == CameraLookMode.NATIVE_MOUSE && isCameraCursorModeActive()) {
            val (stripX, stripY) = resolveUnobstructedTopStripPoint(
                preferredX = appContainer.inputDispatcher.cursorScreenX,
                sw = sw,
                maxX = maxX
            )
            appContainer.inputDispatcher.cursorScreenX = stripX
            appContainer.inputDispatcher.cursorScreenY = stripY
        }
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

    // ==================== CAMERA & VISIBLE CURSOR PIPELINE (VSYNC-SYNCED) ====================

    private fun shouldShowVirtualCursor(): Boolean {
        return !isEditMode && isHudVisible && settingsFlowState.value.virtualCursorEnabled
    }

    private fun isMcCursorModeActive(): Boolean {
        return shouldShowVirtualCursor() && settingsFlowState.value.cursorMode == CursorMode.VISIBLE
    }

    private fun isCameraCursorModeActive(): Boolean {
        return shouldShowVirtualCursor() && settingsFlowState.value.cursorMode == CursorMode.CAMERA
    }

    private fun isNativeMouseCameraModeActive(): Boolean {
        return isCameraCursorModeActive() &&
            settingsFlowState.value.cameraLookMode == CameraLookMode.NATIVE_MOUSE
    }

    private fun shouldEnableCursorTipPassThrough(): Boolean = false

    private fun syncRawMouseConsumptionFlags() {
        val consumeRaw = !isEditMode && isHudVisible
        virtualCursorBgView?.consumeAllRawMouseEvents = consumeRaw
        toggleBallView?.consumeAllRawMouseEvents = consumeRaw
        cursorModeToggleView?.consumeAllRawMouseEvents = consumeRaw
        for (i in controlWindows.indices) {
            when (val v = controlWindows[i].view) {
                is PlayControlButtonView -> v.consumeAllRawMouseEvents = consumeRaw
                is PlayJoystickView -> v.consumeAllRawMouseEvents = consumeRaw
                is PlayDrawerHeaderView -> v.consumeAllRawMouseEvents = consumeRaw
            }
        }
    }

    private fun createFullScreenCursorBgParams(
        @Suppress("UNUSED_PARAMETER") initiallyTouchable: Boolean
    ): WindowManager.LayoutParams {
        val (_, sh) = cachedScreenDimensionsPx()
        val flags = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
            WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
            WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
            WindowManager.LayoutParams.FLAG_SPLIT_TOUCH or
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
        return WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            (sh - UNOBSTRUCTED_MOUSE_STRIP_PX).coerceAtLeast(1),
            overlayWindowType(),
            flags,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = 0
            y = UNOBSTRUCTED_MOUSE_STRIP_PX
            alpha = resolveSafeTouchAlpha()
            applyCutoutMode(this)
            DisplayRefreshOptimizer.applyHighRefreshRateToOverlayParams(this, cachedMaxRefreshRateHz)
        }
    }

    /**
     * Attaches the full-screen transparent VSYNC-synced touch-to-mouse surface ONCE strictly below
     * all control windows, the floating toggle ball, and the cursor mode toggle button.
     */
    private fun ensureVirtualCursorBgAttached(initiallyTouchable: Boolean): Boolean {
        if (virtualCursorBgView != null && virtualCursorBgParams != null) {
            return false
        }
        val bgParams = createFullScreenCursorBgParams(initiallyTouchable)
        val bgView = FullScreenVirtualMouseSurfaceView(
            context = this,
            onMoveCursorDelta = { smoothedDx, smoothedDy ->
                moveVirtualCursorBy(smoothedDx, smoothedDy)
            },
            onDragFinished = { wasMoved ->
                handleVirtualCursorDragFinished(wasMoved)
            },
            onDragStarted = {
                handleVirtualCursorDragStarted()
            },
            onSingleTapClick = {},
            onRightClickTap = {},
            onRightClickHoldChanged = {},
            onRightClickDragDelta = { _, _ -> },
            onLeftClickHoldChanged = {},
            onPhysicalMouseScroll = { vScroll ->
                handlePhysicalMouseScroll(vScroll)
            },
            onPhysicalMouseButton = { buttonMask, pressed ->
                handlePhysicalMouseButton(buttonMask, pressed)
            },
            onHoverCursorDelta = { _, _ -> }
        )
        applySurfaceMotionConfig(bgView, settingsFlowState.value)
        isVirtualCursorBgPassThrough = true
        if (!initiallyTouchable && isCameraCursorModeActive()) {
            cameraTouchPassThroughActive = true
            cameraBgPassThroughSetAtMs = SystemClock.uptimeMillis()
        }
        isVisibleCursorBgShrunk = false
        virtualCursorBgView = bgView
        virtualCursorBgParams = bgParams
        safeAddView(bgView, bgParams)
        return true
    }

    private fun applyBgCaptureAndTouchFlags(
        bgView: FullScreenVirtualMouseSurfaceView,
        bgParams: WindowManager.LayoutParams
    ) {
        val newFlags = bgParams.flags or
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
            WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
            WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL
        isVirtualCursorBgPassThrough = true
        if (newFlags != bgParams.flags) {
            bgParams.flags = newFlags
            safeUpdateViewLayout(bgView, bgParams)
        }
    }

    private fun forwardPhysicalMouseGenericMotion(event: MotionEvent): Boolean {
        if (isDestroyed || !shouldShowVirtualCursor()) return false
        if (isMcCursorModeActive()) {
            return mcCursorController?.handlePhysicalMouseEvent(event) == true
        }
        return virtualCursorBgView?.handlePhysicalMouseEvent(event) == true
    }

    private fun handlePhysicalMouseScroll(vScroll: Float) {
        if (isDestroyed || !shouldShowVirtualCursor()) return
        val code = if (vScroll > 0f) MouseKeyCodes.MOUSE_SCROLL_UP else MouseKeyCodes.MOUSE_SCROLL_DOWN
        PojavControlApp.from(this).container.inputDispatcher.sendControlAction(
            code = code,
            pressed = true,
            sourceTag = "PhysicalMouse"
        )
    }

    private fun handlePhysicalMouseButton(buttonMask: Int, pressed: Boolean) {
        if (isDestroyed || isEditMode || !isHudVisible) return
        if (isMcCursorModeActive()) {
            if (mcCursorController?.handleExternalMouseButton(buttonMask, pressed) == true) {
                return
            }
        }
        val code = when (buttonMask) {
            MotionEvent.BUTTON_PRIMARY -> MouseKeyCodes.MOUSE_LMB
            MotionEvent.BUTTON_SECONDARY -> MouseKeyCodes.MOUSE_RMB
            MotionEvent.BUTTON_TERTIARY -> MouseKeyCodes.MOUSE_MMB
            else -> return
        }
        PojavControlApp.from(this).container.inputDispatcher.sendControlAction(
            code = code,
            pressed = pressed,
            sourceTag = "PhysicalMouse"
        )
    }

    private fun applySurfaceMotionConfig(view: FullScreenVirtualMouseSurfaceView, settings: OverlaySettings) {
        view.consumeAllRawMouseEvents = !isEditMode && isHudVisible
        view.accelerationEnabled = settings.mouseAccelerationEnabled
        view.accelerationStrength = settings.mouseAccelerationStrength.coerceIn(0f, 2f)
        view.cameraSmoothing = settings.cameraSmoothing.coerceIn(0f, 1f)
    }

    private fun applyMcMotionConfig(settings: OverlaySettings) {
        val controller = mcCursorController ?: return
        val effectiveSens = (settings.cameraSensitivity.coerceIn(0.1f, 5.0f) *
            settings.virtualCursorSpeed.coerceIn(0.1f, 5.0f)).coerceIn(0.1f, 5.0f)
        val frameIntervalMs = (1000f / cachedMaxRefreshRateHz.coerceIn(60f, 120f)).roundToLong().coerceIn(8L, 17L)
        controller.updateSettings(
            cursorSizeDp = settings.virtualCursorSizeDp,
            sensitivity = effectiveSens,
            accelerationEnabled = settings.mouseAccelerationEnabled,
            accelerationStrength = settings.mouseAccelerationStrength.coerceIn(0f, 2f),
            smoothingAmount = settings.cameraSmoothing.coerceIn(0f, 1f),
            frameIntervalMs = frameIntervalMs
        )
    }

    private fun wireMcInputInterceptors(dispatcher: com.example.input.InputDispatcher, active: Boolean) {
        if (active) {
            val controller = mcCursorController
            dispatcher.mcMouseButtonInterceptor = if (controller != null) {
                { button, pressed -> controller.handleExternalMouseButton(button, pressed) }
            } else null
            dispatcher.mcMouseClickInterceptor = if (controller != null) {
                { button -> controller.handleExternalMouseClick(button) }
            } else null
            dispatcher.mcMouseScrollInterceptor = if (controller != null) {
                { vScroll -> controller.handleExternalMouseScroll(vScroll) }
            } else null
        } else {
            dispatcher.mcMouseButtonInterceptor = null
            dispatcher.mcMouseClickInterceptor = null
            dispatcher.mcMouseScrollInterceptor = null
        }
    }

    /**
     * Seamlessly syncs touchability, motion settings, Visible Pointer arrow, and floating Cursor Mode
     * button without rebuilding control windows.
     */
    private fun syncVirtualMouseWindows() {
        if (isDestroyed) return
        val settings = settingsFlowState.value
        val routingPolicy = settings.resolveInputRoutingPolicy(
            isEditMode = isEditMode,
            isHudVisible = isHudVisible
        )
        val shouldEnable = shouldShowVirtualCursor()
        val isMcActive = isMcCursorModeActive()

        val appContainer = PojavControlApp.from(this).container
        appContainer.inputDispatcher.cameraLookMode = settings.cameraLookMode
        appContainer.inputDispatcher.suppressMouseEventsForTouchCamera = routingPolicy.suppressMouseEventsForTouchCamera
        wireMcInputInterceptors(appContainer.inputDispatcher, isMcActive)

        cursorModeToggleView?.updateState(
            settings.virtualCursorEnabled,
            settings.resolveOverlayInputMode()
        )
        syncRawMouseConsumptionFlags()

        if (isMcActive) {
            mainHandler.removeCallbacks(cameraIdleReleaseRunnable)
            deactivateCameraTouchDragSession()
            mainHandler.removeCallbacks(restoreCameraBgTouchableRunnable)
            cameraTouchPassThroughActive = false
            virtualCursorBgView?.let { bg ->
                bg.resetGesture()
                virtualCursorBgParams?.let { bp ->
                    restoreBgFullScreenBoundsIfShrunk(bg, bp)
                    applyBgCaptureAndTouchFlags(bgView = bg, bgParams = bp)
                }
            }
            restoreAllCursorHoverPassThroughControls()
            restoreTemporaryClickPassThroughWindows()
            val (sw, sh) = cachedScreenDimensionsPx()
            val effectiveSens = (settings.cameraSensitivity.coerceIn(0.1f, 5.0f) *
                settings.virtualCursorSpeed.coerceIn(0.1f, 5.0f)).coerceIn(0.1f, 5.0f)
            val frameIntervalMs = (1000f / cachedMaxRefreshRateHz.coerceIn(60f, 120f)).roundToLong().coerceIn(8L, 17L)
            mcCursorController?.activate(
                screenWidth = sw,
                screenHeight = sh,
                cursorSizeDp = settings.virtualCursorSizeDp,
                sensitivity = effectiveSens,
                accelerationEnabled = settings.mouseAccelerationEnabled,
                accelerationStrength = settings.mouseAccelerationStrength.coerceIn(0f, 2f),
                smoothingAmount = settings.cameraSmoothing.coerceIn(0f, 1f),
                frameIntervalMs = frameIntervalMs,
                initialX = appContainer.inputDispatcher.cursorScreenX,
                initialY = appContainer.inputDispatcher.cursorScreenY
            )
            return
        } else {
            mcCursorController?.deactivate()
        }

        if (virtualCursorBgView == null || virtualCursorBgParams == null) {
            ensureVirtualCursorBgAttached(initiallyTouchable = shouldEnable)
            syncRawMouseConsumptionFlags()
            if (cameraPointerActiveOnSurface ||
                appContainer.inputDispatcher.isCameraTouchActive ||
                appContainer.shizukuBridge.isCameraTouchActive
            ) {
                deactivateCameraTouchDragSession()
            }
            return
        }

        val bgView = virtualCursorBgView ?: return
        val bgParams = virtualCursorBgParams ?: return
        applySurfaceMotionConfig(bgView, settings)

        if (!shouldEnable) {
            mainHandler.removeCallbacks(cameraIdleReleaseRunnable)
            deactivateCameraTouchDragSession()
            mainHandler.removeCallbacks(restoreCameraBgTouchableRunnable)
            cameraTouchPassThroughActive = false
            bgView.resetGesture()
            restoreBgFullScreenBoundsIfShrunk(bgView, bgParams)
            applyBgCaptureAndTouchFlags(bgView = bgView, bgParams = bgParams)
        } else {
            mainHandler.removeCallbacks(cameraIdleReleaseRunnable)
            deactivateCameraTouchDragSession()
            mainHandler.removeCallbacks(restoreCameraBgTouchableRunnable)
            cameraTouchPassThroughActive = false
            if (!bgView.isFingerDown) {
                restoreBgFullScreenBoundsIfShrunk(bgView, bgParams)
            }
            applyBgCaptureAndTouchFlags(bgView = bgView, bgParams = bgParams)
        }

        restoreAllCursorHoverPassThroughControls()
        restoreTemporaryClickPassThroughWindows()
    }

    private fun handleCameraTouchIdleTimeout() {
        deactivateCameraTouchDragSession()
    }

    private fun resetCameraLookStateForModeTransition() {
        mainHandler.removeCallbacks(cameraIdleReleaseRunnable)
        mainHandler.removeCallbacks(restoreCameraBgTouchableRunnable)
        cameraTouchPassThroughActive = false
        virtualCursorBgView?.resetGesture()
        mcCursorController?.reset()
        val dispatcher = PojavControlApp.from(this).container.inputDispatcher
        deactivateCameraTouchDragSession()
        dispatcher.resetAllCameraStreams()
    }

    private fun deactivateCameraTouchDragSession() {
        mainHandler.removeCallbacks(cameraIdleReleaseRunnable)
        mainHandler.removeCallbacks(restoreCameraBgTouchableRunnable)
        cameraTouchPassThroughActive = false
        val appContainer = PojavControlApp.from(this).container
        if (cameraPointerActiveOnSurface ||
            appContainer.inputDispatcher.isCameraTouchActive ||
            appContainer.shizukuBridge.isCameraTouchActive
        ) {
            cameraPointerActiveOnSurface = false
            appContainer.shizukuBridge.setCameraTouchDragActive(
                active = false,
                anchorX = activeCameraTouchAnchorX,
                anchorY = activeCameraTouchAnchorY
            )
            ControlAccessibilityService.instance?.stopCameraTouchDrag()
        }
    }

    private fun shrinkBgSurfaceForActiveDrag() {
        val bgView = virtualCursorBgView ?: return
        val bgParams = virtualCursorBgParams ?: return
        if (!isVisibleCursorBgShrunk) {
            isVisibleCursorBgShrunk = true
            bgParams.width = 1
            bgParams.height = 1
            bgParams.x = 0
            bgParams.y = 0
            safeUpdateViewLayout(bgView, bgParams)
        }
    }

    private fun handleVirtualCursorDragStarted() {
        val appContainer = PojavControlApp.from(this).container
        if (isNativeMouseCameraModeActive()) {
            // Mode A (Classic Native Mouse): UNTOUCHED
            shrinkBgSurfaceForActiveDrag()
            val (sw, _) = cachedScreenDimensionsPx()
            val maxX = (sw - 4).coerceAtLeast(4).toFloat()
            val (stripX, stripY) = resolveUnobstructedTopStripPoint(
                preferredX = appContainer.inputDispatcher.cursorScreenX,
                sw = sw,
                maxX = maxX
            )
            appContainer.inputDispatcher.setCameraPointerActive(true, stripX, stripY)
            return
        }
    }

    private fun restoreBgFullScreenBoundsIfShrunk(
        bgView: FullScreenVirtualMouseSurfaceView,
        bgParams: WindowManager.LayoutParams
    ) {
        if (!isVisibleCursorBgShrunk) return
        val (_, sh) = cachedScreenDimensionsPx()
        isVisibleCursorBgShrunk = false
        bgParams.width = WindowManager.LayoutParams.MATCH_PARENT
        bgParams.height = (sh - UNOBSTRUCTED_MOUSE_STRIP_PX).coerceAtLeast(1)
        bgParams.x = 0
        bgParams.y = UNOBSTRUCTED_MOUSE_STRIP_PX
        safeUpdateViewLayout(bgView, bgParams)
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
            val isMc = isMcCursorModeActive()
            if (loggedMouseMoveCount.getAndIncrement() < 3) {
                LogBuffer.log("MouseMove: dx=$dx dy=$dy mode=${if (isMc) "M-C" else "M-A"}")
            }
            handleRawHardwareMouseMove(dx, dy)
        }

        override fun onMouseButton(button: Int, isDown: Boolean) {
            if (isDestroyed || isEditMode || !isHudVisible) return
            val isMc = isMcCursorModeActive()
            if (isDown &&
                (button == MotionEvent.BUTTON_PRIMARY || button == MotionEvent.BUTTON_SECONDARY) &&
                loggedMouseButtonCount.getAndIncrement() < 5
            ) {
                LogBuffer.log("MouseBtn: btn=$button down=$isDown mode=${if (isMc) "M-C" else "M-A"}")
            }
            handlePhysicalMouseButton(button, isDown)
        }
    }

    private fun ensureHardwareMouseWorkerStarted(): Handler {
        synchronized(hardwareMouseLock) {
            val existing = hardwareMouseHandler
            if (existing != null && hardwareMouseThread?.isAlive == true) {
                return existing
            }
            val thread = HandlerThread("pc-hw-mouse", Process.THREAD_PRIORITY_URGENT_DISPLAY).apply {
                start()
            }
            val handler = Handler(thread.looper)
            hardwareMouseThread = thread
            hardwareMouseHandler = handler
            return handler
        }
    }

    private fun stopHardwareMouseWorker() {
        val threadToQuit: HandlerThread?
        synchronized(hardwareMouseLock) {
            hardwareMouseHandler?.removeCallbacksAndMessages(null)
            hardwareMouseHandler = null
            threadToQuit = hardwareMouseThread
            hardwareMouseThread = null
            pendingHardwareMouseDx = 0
            pendingHardwareMouseDy = 0
            hardwareMouseFlushScheduled = false
        }
        runCatching { threadToQuit?.quitSafely() }
    }

    private fun handleRawHardwareMouseMove(dx: Int, dy: Int) {
        if (isDestroyed || isEditMode || !isHudVisible) return
        if (dx == 0 && dy == 0) return

        val settings = settingsFlowState.value
        if (isMcCursorModeActive()) {
            val sensX = settings.sensitivityXMultiplier.coerceIn(0.2f, 3.0f)
            val sensY = settings.sensitivityYMultiplier.coerceIn(0.2f, 3.0f)
            mainHandler.post {
                if (isDestroyed || isEditMode || !isHudVisible || !isMcCursorModeActive()) return@post
                mcCursorController?.handleExternalMouseMove(dx * sensX, dy * sensY)
            }
            return
        }

        var shouldPost = false
        val worker = synchronized(hardwareMouseLock) {
            pendingHardwareMouseDx += dx
            pendingHardwareMouseDy += dy
            if (!hardwareMouseFlushScheduled) {
                hardwareMouseFlushScheduled = true
                shouldPost = true
            }
            hardwareMouseHandler
        } ?: ensureHardwareMouseWorkerStarted()

        if (shouldPost) {
            worker.post(flushHardwareMouseCameraRunnable)
        }
    }

    private fun flushPendingHardwareMouseCameraMove() {
        val dx: Int
        val dy: Int
        synchronized(hardwareMouseLock) {
            hardwareMouseFlushScheduled = false
            dx = pendingHardwareMouseDx
            dy = pendingHardwareMouseDy
            pendingHardwareMouseDx = 0
            pendingHardwareMouseDy = 0
        }
        if (isDestroyed || isEditMode || !isHudVisible || isMcCursorModeActive()) return
        if (dx == 0 && dy == 0) return

        val appContainer = PermissionGuards.safeAppContainer(this) ?: return
        val settings = settingsFlowState.value
        val (scaledDx, scaledDy) = scaleCursorDelta(dx.toFloat(), dy.toFloat(), settings)
        if (scaledDx == 0f && scaledDy == 0f) return

        val (sw, sh) = cachedScreenDimensionsPx()
        val w = sw.coerceAtLeast(200).toFloat()
        val h = sh.coerceAtLeast(200).toFloat()
        val minX = minOf(80f, w * 0.25f)
        val maxX = (w - 80f).coerceAtLeast(minX + 1f)
        val minY = minOf(80f, h * 0.25f)
        val maxY = (h - 80f).coerceAtLeast(minY + 1f)
        val preferredAnchorX = (w * 0.68f).coerceIn(minX, maxX)
        val preferredAnchorY = (h * 0.35f).coerceIn(minY, maxY)
        val (anchorX, anchorY) = resolveUnobstructedCameraZonePoint(
            preferredX = preferredAnchorX,
            preferredY = preferredAnchorY,
            minX = minX,
            maxX = maxX,
            minY = minY,
            maxY = maxY
        )

        activeCameraTouchAnchorX = anchorX
        activeCameraTouchAnchorY = anchorY
        val injected = appContainer.shizukuBridge.injectCameraTouchDragDelta(
            dx = scaledDx,
            dy = scaledDy,
            anchorX = anchorX,
            anchorY = anchorY,
            minX = minX,
            maxX = maxX,
            minY = minY,
            maxY = maxY
        )
        if (injected) {
            cameraPointerActiveOnSurface = true
            mainHandler.removeCallbacks(cameraIdleReleaseRunnable)
            mainHandler.postDelayed(cameraIdleReleaseRunnable, CAMERA_TOUCH_IDLE_RELEASE_MS)
        }
    }

    private fun moveVirtualCursorBy(smoothedDx: Float, smoothedDy: Float) {
        if (isDestroyed || !shouldShowVirtualCursor()) return
        val settings = settingsFlowState.value
        val appContainer = PojavControlApp.from(this).container
        val (sw, _) = cachedScreenDimensionsPx()
        val maxX = (sw - 4).coerceAtLeast(4).toFloat()
        val (scaledDx, scaledDy) = scaleCursorDelta(smoothedDx, smoothedDy, settings)

        if (settings.cameraLookMode == CameraLookMode.NATIVE_MOUSE) {
            // Mode A (Classic Native Mouse / Minecraft): UNTOUCHED
            val nextX = (appContainer.inputDispatcher.cursorScreenX + scaledDx).coerceIn(4f, maxX)
            val (stripX, stripY) = resolveUnobstructedTopStripPoint(nextX, sw, maxX)
            appContainer.inputDispatcher.sendCursorMove(
                screenX = stripX,
                screenY = stripY,
                dx = scaledDx,
                dy = scaledDy,
                sendRelative = true,
                immediate = true
            )
        }
    }

    private fun handleVirtualCursorDragFinished(wasMoved: Boolean) {
        val bgView = virtualCursorBgView
        val bgParams = virtualCursorBgParams
        if (bgView != null && bgParams != null && isVisibleCursorBgShrunk) {
            restoreBgFullScreenBoundsIfShrunk(bgView, bgParams)
        }
        val appContainer = PojavControlApp.from(this).container
        if (isNativeMouseCameraModeActive()) {
            appContainer.inputDispatcher.setCameraPointerActive(
                active = false,
                screenX = appContainer.inputDispatcher.cursorScreenX,
                screenY = appContainer.inputDispatcher.cursorScreenY
            )
            return
        }
        if (cameraPointerActiveOnSurface) {
            deactivateCameraTouchDragSession()
        }
    }

    private fun isViewHoldingFinger(view: View): Boolean = when (view) {
        is PlayControlButtonView -> view.hasActiveTouch()
        is PlayJoystickView -> view.hasActiveTouch()
        is PlayDrawerHeaderView -> view.hasActiveTouch()
        else -> false
    }

    private fun updateControlPassThroughForCursorTip(
        cursorX: Float,
        cursorY: Float,
        force: Boolean = false
    ) {
        if (isDestroyed || !shouldEnableCursorTipPassThrough()) {
            restoreAllCursorHoverPassThroughControls()
            return
        }
        if (!force &&
            lastCursorPassThroughX.isFinite() &&
            lastCursorPassThroughY.isFinite() &&
            abs(cursorX - lastCursorPassThroughX) < 1f &&
            abs(cursorY - lastCursorPassThroughY) < 1f
        ) {
            return
        }
        lastCursorPassThroughX = cursorX
        lastCursorPassThroughY = cursorY

        val pad = CURSOR_PASS_THROUGH_PAD_PX
        for (i in controlWindows.indices) {
            val win = controlWindows[i]
            val r = win.rectPx
            val overlaps = cursorX >= r.left - pad &&
                cursorX <= r.right + pad &&
                cursorY >= r.top - pad &&
                cursorY <= r.bottom + pad
            val shouldPassThrough = overlaps && !isViewHoldingFinger(win.view)
            if (shouldPassThrough) {
                if ((win.params.flags and WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE) == 0) {
                    win.params.flags = win.params.flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                    safeUpdateViewLayout(win.view, win.params)
                }
                cursorHoverPassThroughViews.add(win.view)
                if (win.view.alpha != CURSOR_OCCLUDED_CONTROL_ALPHA) {
                    win.view.alpha = CURSOR_OCCLUDED_CONTROL_ALPHA
                }
            } else if (cursorHoverPassThroughViews.remove(win.view)) {
                if (!isMappedMouseButtonPassThroughControl(win.control) &&
                    (win.params.flags and WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE) != 0
                ) {
                    win.params.flags = win.params.flags and WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE.inv()
                    safeUpdateViewLayout(win.view, win.params)
                }
                if (win.view.alpha != 1f) {
                    win.view.alpha = 1f
                }
            }
        }
    }

    private fun restoreAllCursorHoverPassThroughControls() {
        lastCursorPassThroughX = Float.NaN
        lastCursorPassThroughY = Float.NaN
        if (cursorHoverPassThroughViews.isEmpty() && controlWindows.isEmpty()) return
        for (i in controlWindows.indices) {
            val win = controlWindows[i]
            val wasTracked = cursorHoverPassThroughViews.contains(win.view)
            val hasFlag = (win.params.flags and WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE) != 0
            if (!isMappedMouseButtonPassThroughControl(win.control) && (wasTracked || hasFlag)) {
                win.params.flags = win.params.flags and WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE.inv()
                safeUpdateViewLayout(win.view, win.params)
            }
            if (win.view.alpha != 1f) {
                win.view.alpha = 1f
            }
        }
        cursorHoverPassThroughViews.clear()
    }

    private fun enableTemporaryClickPassThroughAt(
        cursorX: Float,
        cursorY: Float,
        includeHoldingControls: Boolean
    ): Boolean {
        var changedAny = false
        val bgView = virtualCursorBgView
        val bgParams = virtualCursorBgParams
        if (bgView != null && bgParams != null && !isVisibleCursorBgShrunk) {
            if ((bgParams.flags and WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE) == 0) {
                isVirtualCursorBgPassThrough = true
                bgParams.flags = bgParams.flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                safeUpdateViewLayout(bgView, bgParams)
                changedAny = true
            }
        }

        val pad = CURSOR_PASS_THROUGH_PAD_PX
        for (i in controlWindows.indices) {
            val win = controlWindows[i]
            val r = win.rectPx
            val overlaps = cursorX >= r.left - pad &&
                cursorX <= r.right + pad &&
                cursorY >= r.top - pad &&
                cursorY <= r.bottom + pad
            if (!overlaps) continue
            if (!includeHoldingControls && isViewHoldingFinger(win.view)) continue
            if ((win.params.flags and WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE) == 0) {
                win.params.flags = win.params.flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                safeUpdateViewLayout(win.view, win.params)
                tempClickPassThroughWindows.add(Pair(win.view, win.params))
                changedAny = true
            }
        }

        val ballView = toggleBallView
        val ballParams = toggleBallParams
        if (ballView != null && ballParams != null) {
            val bw = if (ballView.width > 0) ballView.width else (48f * resources.displayMetrics.density).roundToInt()
            val bh = if (ballView.height > 0) ballView.height else bw
            val overlaps = cursorX >= ballParams.x - pad &&
                cursorX <= ballParams.x + bw + pad &&
                cursorY >= ballParams.y - pad &&
                cursorY <= ballParams.y + bh + pad
            if (overlaps && (ballParams.flags and WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE) == 0) {
                ballParams.flags = ballParams.flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                safeUpdateViewLayout(ballView, ballParams)
                tempClickPassThroughWindows.add(Pair(ballView, ballParams))
                changedAny = true
            }
        }

        val modeView = cursorModeToggleView
        val modeParams = cursorModeToggleParams
        if (modeView != null && modeParams != null) {
            val mw = if (modeView.width > 0) modeView.width else (48f * resources.displayMetrics.density).roundToInt()
            val mh = if (modeView.height > 0) modeView.height else mw
            val overlaps = cursorX >= modeParams.x - pad &&
                cursorX <= modeParams.x + mw + pad &&
                cursorY >= modeParams.y - pad &&
                cursorY <= modeParams.y + mh + pad
            if (overlaps && (modeParams.flags and WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE) == 0) {
                modeParams.flags = modeParams.flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                safeUpdateViewLayout(modeView, modeParams)
                tempClickPassThroughWindows.add(Pair(modeView, modeParams))
                changedAny = true
            }
        }

        return changedAny
    }

    private fun restoreTemporaryClickPassThroughWindows() {
        if (tempClickPassThroughWindows.isEmpty()) return
        for (i in tempClickPassThroughWindows.indices) {
            val (view, params) = tempClickPassThroughWindows[i]
            if (shouldEnableCursorTipPassThrough() && view in cursorHoverPassThroughViews) {
                continue
            }
            val isMappedMousePassThrough = controlWindows.any {
                it.view === view && isMappedMouseButtonPassThroughControl(it.control)
            }
            if (!isMappedMousePassThrough && (params.flags and WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE) != 0) {
                params.flags = params.flags and WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE.inv()
                safeUpdateViewLayout(view, params)
            }
        }
        tempClickPassThroughWindows.clear()
    }

    private fun computePassThroughCommitDelayMs(): Long {
        val frameMs = (1000f / cachedMaxRefreshRateHz.coerceIn(60f, 120f)).roundToLong().coerceIn(8L, 17L)
        return maxOf(24L, frameMs + 8L)
    }

    private fun scheduleRestoreCameraBgAfterTouchDown(delayMs: Long) {
        mainHandler.post {
            mainHandler.removeCallbacks(restoreCameraBgTouchableRunnable)
            if (delayMs <= 0L) {
                restoreCameraBgAfterTouchDown()
            } else {
                mainHandler.postDelayed(restoreCameraBgTouchableRunnable, delayMs.coerceAtMost(100L))
            }
        }
    }

    private fun restoreCameraBgAfterTouchDown() {
        cameraTouchPassThroughActive = false
        if (isDestroyed || !shouldShowVirtualCursor() || isMcCursorModeActive() || (!isEditMode && isHudVisible)) return
        val bgView = virtualCursorBgView ?: return
        val bgParams = virtualCursorBgParams ?: return
        if (isVirtualCursorBgPassThrough ||
            (bgParams.flags and WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE) != 0
        ) {
            isVirtualCursorBgPassThrough = false
            bgParams.flags = bgParams.flags and WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE.inv()
            if (bgView.isAttachedToWindow) {
                runCatching { windowManager.updateViewLayout(bgView, bgParams) }
            }
        }
    }

    private fun reclampVirtualMouseWindows() {
        val (sw, sh) = getScreenDimensionsPx()
        val appContainer = PojavControlApp.from(this).container
        val clampedX = appContainer.inputDispatcher.cursorScreenX.coerceIn(4f, (sw - 4).coerceAtLeast(4).toFloat())
        val clampedY = appContainer.inputDispatcher.cursorScreenY.coerceIn(1f, (sh - 4).coerceAtLeast(4).toFloat())
        appContainer.inputDispatcher.cursorScreenX = clampedX
        appContainer.inputDispatcher.cursorScreenY = clampedY

        val bgView = virtualCursorBgView
        val bgParams = virtualCursorBgParams
        val targetH = (sh - UNOBSTRUCTED_MOUSE_STRIP_PX).coerceAtLeast(1)
        if (bgView != null && bgParams != null && !isVisibleCursorBgShrunk && bgParams.height != targetH) {
            bgParams.height = targetH
            bgParams.y = UNOBSTRUCTED_MOUSE_STRIP_PX
            if (bgView.isAttachedToWindow) {
                runCatching { windowManager.updateViewLayout(bgView, bgParams) }
            }
        }
        mcCursorController?.onScreenDimensionsChanged(sw, sh)
    }

    private fun detachVirtualMouseWindows() {
        deactivateCameraTouchDragSession()
        mainHandler.removeCallbacks(restoreCameraBgTouchableRunnable)
        isVirtualCursorBgPassThrough = true
        isVisibleCursorBgShrunk = false
        cameraTouchPassThroughActive = false
        mcCursorController?.deactivate()

        virtualCursorBgView?.let { bg ->
            bg.resetGesture()
            virtualCursorBgParams?.let { bp ->
                bp.flags = bp.flags or
                    WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                safeUpdateViewLayout(bg, bp)
            }
            safeRemoveView(bg)
        }
        virtualCursorBgView = null
        virtualCursorBgParams = null
    }

    // ==================== FLOATING BALL QUICK MENU (ISOLATED COMPOSE WINDOW) ====================

    @SuppressLint("ClickableViewAccessibility")
    private fun toggleQuickMenu() {
        if (quickMenuWindow != null) {
            dismissQuickMenu()
            return
        }
        if (!ensureOverlayPermissionOrShutdown()) return
        mainHandler.removeCallbacks(cameraIdleReleaseRunnable)
        deactivateCameraTouchDragSession()
        PojavControlApp.from(this).container.inputDispatcher.setCameraPointerActive(false)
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
                        virtualCursorBgView?.let { applySurfaceMotionConfig(it, updated) }
                        applyMcMotionConfig(updated)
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
                        virtualCursorBgView?.let { applySurfaceMotionConfig(it, updated) }
                        applyMcMotionConfig(updated)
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
        mainHandler.removeCallbacks(cameraIdleReleaseRunnable)
        deactivateCameraTouchDragSession()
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
            dispatcher.unobstructedPointResolver = null
            dispatcher.mappedMouseButtonPointResolver = null
            dispatcher.onPrepareMousePassThrough = null
            dispatcher.onMouseClickPassThroughComplete = null
            dispatcher.onPrepareCameraTouchDown = null
            dispatcher.onRestoreCameraTouchPassThrough = null
            dispatcher.onToggleVirtualCursor = null
            dispatcher.onKeyboardRequiresShizukuWarning = null
            wireMcInputInterceptors(dispatcher, active = false)
            dispatcher.suppressMouseEventsForTouchCamera = false
            dispatcher.releaseAllAndAwait(timeoutMs = 180L)

            // Disconnect virtual USB HID keyboard & tear down Shizuku UserService session
            appContainer.shizukuBridge.setMouseInputListener(null)
            appContainer.shizukuBridge.disconnectOverlaySession(awaitTeardownMs = 250L)
        }
        stopHardwareMouseWorker()

        restoreAllCursorHoverPassThroughControls()
        restoreTemporaryClickPassThroughWindows()
        dismissQuickMenu()
        dismissActiveModal()
        detachToolbarWindow()
        detachVirtualMouseWindows()
        mcCursorController?.destroy()
        mcCursorController = null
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
        private const val UNOBSTRUCTED_MOUSE_STRIP_PX = 4
        private const val CAMERA_TOUCH_IDLE_RELEASE_MS = 200L
        private const val CURSOR_PASS_THROUGH_PAD_PX = 8f
        private const val CURSOR_OCCLUDED_CONTROL_ALPHA = 0.38f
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
