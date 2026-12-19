package com.example.input

import android.annotation.SuppressLint
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.os.IBinder
import android.os.SystemClock
import android.view.Display
import android.view.InputDevice
import android.view.InputEvent
import android.view.KeyCharacterMap
import android.view.KeyEvent
import android.view.MotionEvent
import com.example.BuildConfig
import com.example.overlay.mc.McCursorProtocol
import com.example.overlay.mc.McMouseEventSpec
import com.example.overlay.mc.McMouseStateMachine
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import rikka.shizuku.Shizuku
import rikka.shizuku.ShizukuBinderWrapper
import rikka.shizuku.SystemServiceHelper
import java.lang.reflect.Method
import java.util.concurrent.ConcurrentHashMap

enum class ShizukuStatus {
    UNAVAILABLE,
    PERMISSION_REQUIRED,
    CONNECTING,
    CONNECTED
}

enum class ShizukuActivationResult {
    ALREADY_CONNECTED,
    BINDING_STARTED,
    PERMISSION_REQUESTED,
    SHIZUKU_NOT_RUNNING,
    SHIZUKU_NOT_INSTALLED,
    ERROR
}

data class ShizukuDiagnostics(
    val status: ShizukuStatus = ShizukuStatus.UNAVAILABLE,
    val shizukuAppInstalled: Boolean = false,
    val isReconnecting: Boolean = false,
    val activeChannel: String = "Not connected",
    val injectedCount: Long = 0L,
    val failedCount: Long = 0L,
    val lastEventSummary: String = "None yet",
    val lastError: String? = null
)

/**
 * Production Shizuku input bridge for Android 10–16:
 *  - Tier 1 (Primary): Privileged Shizuku UserService (IShizukuInputService AIDL) running in UID 2000
 *    shell/root process with InputManagerGlobal / IInputManager reflection and genuine Boolean results.
 *  - Tier 2 (Instant Fallback): Direct ShizukuBinderWrapper(SystemServiceHelper.getSystemService("input"))
 *    with default displayId, EVDEV scanCode, and hardware mouse + touchscreen fallback.
 *  - Bounded background auto-reconnect loop on service disconnect, binding death, or remote errors.
 *  - Explicit Shizuku app detection & launch helper when Shizuku service is stopped.
 */
@SuppressLint("PrivateApi", "DiscouragedPrivateApi")
class ShizukuBridge(private val context: Context) {

    private data class BinderInjector(
        val iInputManager: Any,
        val method: Method,
        val argCount: Int
    )

    private val bridgeScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val _status = MutableStateFlow(ShizukuStatus.UNAVAILABLE)
    val status: StateFlow<ShizukuStatus> = _status.asStateFlow()

    private val _diagnostics = MutableStateFlow(ShizukuDiagnostics())
    val diagnostics: StateFlow<ShizukuDiagnostics> = _diagnostics.asStateFlow()

    @Volatile
    private var remoteService: IShizukuInputService? = null

    @Volatile
    private var remoteChannelLabel: String = "UserService (IInputManager)"

    @Volatile
    private var isBindingInFlight: Boolean = false

    @Volatile
    private var directBinderInjector: BinderInjector? = null

    @Volatile
    private var reconnectJob: Job? = null

    @Volatile
    private var lastBinderProbeMs: Long = 0L

    @Volatile
    private var overlaySessionActive: Boolean = false

    @Volatile
    private var virtualKeyboardRequested: Boolean = false

    private val bindLock = Any()
    private val mouseLock = Any()
    private val mbCameraMouseLock = Any()
    private val mcMouseLock = Any()
    private val mcStateMachine = McMouseStateMachine()
    private val mcPointerProps = arrayOf(
        MotionEvent.PointerProperties().apply {
            id = McCursorProtocol.MC_POINTER_ID
            toolType = MotionEvent.TOOL_TYPE_MOUSE
        }
    )
    private val mcPointerCoords = arrayOf(
        MotionEvent.PointerCoords().apply {
            size = 0f
        }
    )
    private val cameraTouchLock = Any()
    private val keyEventFactory = KeyEventMetadata.HardwareKeyEventFactory()
    private var cameraPointerActive: Boolean = false
    private var activeMouseButtons: Int = 0
    private var streamDownTime: Long = 0L
    private var lastMouseEventTime: Long = 0L
    private var camX: Float = 640f
    private var camY: Float = 360f
    private var clickX: Float = 640f
    private var clickY: Float = 360f
    private var hasBinderHoveredOnce: Boolean = false

    private fun nextMouseEventTime(floorTime: Long = 0L): Long {
        val now = SystemClock.uptimeMillis()
        val next = maxOf(now, floorTime, lastMouseEventTime + 1L)
        lastMouseEventTime = next
        return next
    }
    @Volatile
    var isMbMouseCameraDragActive: Boolean = false
        private set
    private var mbCameraMouseDownTime: Long = 0L
    private var lastMbCameraMouseEventTime: Long = 0L
    private var mbCameraMouseX: Float = 900f
    private var mbCameraMouseY: Float = 360f
    @Volatile
    var isCameraTouchActive: Boolean = false
        private set
    private var cameraTouchDownTime: Long = 0L
    private var lastCameraTouchEventTime: Long = 0L
    private var cameraTouchX: Float = 900f
    private var cameraTouchY: Float = 360f

    private val singlePointerProps = arrayOf(
        MotionEvent.PointerProperties().apply {
            id = CAMERA_POINTER_ID
            toolType = MotionEvent.TOOL_TYPE_MOUSE
        }
    )
    private val singlePointerCoords = arrayOf(
        MotionEvent.PointerCoords().apply {
            size = 0f
        }
    )
    private val mbCameraPointerProps = arrayOf(
        MotionEvent.PointerProperties().apply {
            id = MB_CAMERA_MOUSE_POINTER_ID
            toolType = MotionEvent.TOOL_TYPE_MOUSE
        }
    )
    private val mbCameraPointerCoords = arrayOf(
        MotionEvent.PointerCoords().apply {
            size = 0f
        }
    )
    private val dualPointerProps = arrayOf(
        MotionEvent.PointerProperties().apply {
            id = CAMERA_POINTER_ID
            toolType = MotionEvent.TOOL_TYPE_MOUSE
        },
        MotionEvent.PointerProperties().apply {
            id = CLICK_POINTER_ID
            toolType = MotionEvent.TOOL_TYPE_MOUSE
        }
    )
    private val dualPointerCoords = arrayOf(
        MotionEvent.PointerCoords().apply {
            size = 0f
        },
        MotionEvent.PointerCoords().apply {
            size = 0f
        }
    )

    private val setDisplayIdMethod: Method? by lazy {
        runCatching {
            InputEvent::class.java.getMethod("setDisplayId", Int::class.javaPrimitiveType).apply {
                isAccessible = true
            }
        }.getOrNull()
    }

    private val virtualTouchDispatcher: VirtualTouchMotionDispatcher by lazy {
        VirtualTouchMotionDispatcher(setDisplayIdMethod)
    }

    private val setActionButtonMethod: Method? by lazy {
        runCatching {
            MotionEvent::class.java.getMethod("setActionButton", Int::class.javaPrimitiveType).apply {
                isAccessible = true
            }
        }.recoverCatching {
            MotionEvent::class.java.getDeclaredMethod("setActionButton", Int::class.javaPrimitiveType).apply {
                isAccessible = true
            }
        }.getOrNull()
    }

    private val userServiceArgs: Shizuku.UserServiceArgs by lazy {
        Shizuku.UserServiceArgs(
            ComponentName(BuildConfig.APPLICATION_ID, ShizukuInputUserService::class.java.name)
        )
            .daemon(false)
            .processNameSuffix("input_injector")
            .debuggable(BuildConfig.DEBUG)
            .version(BuildConfig.VERSION_CODE)
    }

    private val serviceConnection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, service: IBinder?) {
            isBindingInFlight = false
            if (service != null && service.pingBinder()) {
                val proxy = IShizukuInputService.Stub.asInterface(service)
                val injectorReady = runCatching { proxy.ping() }.getOrDefault(false)
                val channelDesc = runCatching { proxy.injectorStatus }.getOrNull()
                    ?: "UserService (IInputManager)"
                val initErr = runCatching { proxy.lastError }.getOrNull()

                if (injectorReady) {
                    remoteService = proxy
                    remoteChannelLabel = "UserService ($channelDesc)"
                    cancelAutoReconnect()
                    _diagnostics.update {
                        it.copy(
                            isReconnecting = false,
                            lastError = null
                        )
                    }
                    updateConnectionState()
                    // Enable virtual USB HID keyboard ONLY when overlay Play Mode is actively running;
                    // otherwise explicitly ensure it stays disabled so system IME soft keyboard works.
                    val shouldEnableVk = overlaySessionActive && virtualKeyboardRequested
                    bridgeScope.launch {
                        runCatching { proxy.setVirtualKeyboardEnabled(shouldEnableVk) }
                        if (shouldEnableVk) {
                            delay(250L)
                        }
                        val refreshed = runCatching { proxy.injectorStatus }.getOrNull()
                        if (!refreshed.isNullOrBlank() && remoteService === proxy) {
                            remoteChannelLabel = "UserService ($refreshed)"
                            updateConnectionState()
                        }
                    }
                } else {
                    remoteService = proxy
                    remoteChannelLabel = "UserService ($channelDesc)"
                    _diagnostics.update {
                        it.copy(
                            lastError = initErr ?: "UserService bound but InputManager reflection failed"
                        )
                    }
                    updateConnectionState()
                }
            } else {
                remoteService = null
                _diagnostics.update { it.copy(lastError = "UserService returned dead binder") }
                updateConnectionState()
                if (overlaySessionActive) {
                    scheduleAutoReconnect("Dead UserService binder")
                }
            }
        }

        override fun onServiceDisconnected(name: ComponentName?) {
            isBindingInFlight = false
            remoteService = null
            updateConnectionState()
            if (overlaySessionActive) {
                scheduleAutoReconnect("UserService disconnected")
            }
        }

        override fun onBindingDied(name: ComponentName?) {
            isBindingInFlight = false
            remoteService = null
            updateConnectionState()
            if (overlaySessionActive) {
                scheduleAutoReconnect("UserService binding died")
            }
        }

        override fun onNullBinding(name: ComponentName?) {
            isBindingInFlight = false
            remoteService = null
            _diagnostics.update { it.copy(lastError = "Shizuku returned null UserService binding") }
            updateConnectionState()
            if (overlaySessionActive) {
                scheduleAutoReconnect("Null UserService binding")
            }
        }
    }

    private val binderReceivedListener = Shizuku.OnBinderReceivedListener {
        bridgeScope.launch { refreshStatus() }
    }

    private val binderDeadListener = Shizuku.OnBinderDeadListener {
        clearConnections(unbindRemote = false)
        val installed = isShizukuAppInstalled()
        _status.value = ShizukuStatus.UNAVAILABLE
        _diagnostics.update {
            it.copy(
                status = ShizukuStatus.UNAVAILABLE,
                shizukuAppInstalled = installed,
                isReconnecting = false,
                activeChannel = "Shizuku binder disconnected",
                lastError = "Shizuku service stopped — reopen Shizuku to resume"
            )
        }
    }

    private val permissionResultListener = Shizuku.OnRequestPermissionResultListener { requestCode, grantResult ->
        if (requestCode == SHIZUKU_PERMISSION_REQUEST_CODE) {
            if (grantResult == PackageManager.PERMISSION_GRANTED) {
                initializeChannels(forceRebind = true)
            } else {
                _status.value = ShizukuStatus.PERMISSION_REQUIRED
                _diagnostics.update {
                    it.copy(
                        status = ShizukuStatus.PERMISSION_REQUIRED,
                        isReconnecting = false,
                        activeChannel = "Permission denied",
                        lastError = "Shizuku permission was denied by user"
                    )
                }
            }
        }
    }

    fun register() {
        runCatching {
            Shizuku.addBinderReceivedListenerSticky(binderReceivedListener)
            Shizuku.addBinderDeadListener(binderDeadListener)
            Shizuku.addRequestPermissionResultListener(permissionResultListener)
            bridgeScope.launch { refreshStatus() }
        }.onFailure { err ->
            _diagnostics.update {
                it.copy(lastError = "Failed to register Shizuku listeners: ${err.message}")
            }
        }
    }

    fun unregister() {
        cancelAutoReconnect()
        runCatching {
            Shizuku.removeBinderReceivedListener(binderReceivedListener)
            Shizuku.removeBinderDeadListener(binderDeadListener)
            Shizuku.removeRequestPermissionResultListener(permissionResultListener)
            clearConnections(unbindRemote = true)
        }
    }

    fun isShizukuAppInstalled(): Boolean {
        return runCatching {
            context.packageManager.getLaunchIntentForPackage(SHIZUKU_PACKAGE) != null
        }.getOrDefault(false)
    }

    fun openShizukuApp(launchContext: Context = context): Boolean {
        return runCatching {
            val intent = launchContext.packageManager.getLaunchIntentForPackage(SHIZUKU_PACKAGE)
                ?: return false
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            launchContext.startActivity(intent)
            true
        }.getOrDefault(false)
    }

    fun refreshStatus() {
        val installed = isShizukuAppInstalled()
        val binderAlive = runCatching { Shizuku.pingBinder() }.getOrDefault(false)

        if (!binderAlive) {
            clearConnections(unbindRemote = false)
            _status.value = ShizukuStatus.UNAVAILABLE
            _diagnostics.update {
                it.copy(
                    status = ShizukuStatus.UNAVAILABLE,
                    shizukuAppInstalled = installed,
                    isReconnecting = false,
                    activeChannel = if (installed) "Shizuku stopped" else "Shizuku app not installed",
                    lastError = if (installed) null else "Install and start Shizuku for zero-root injection"
                )
            }
            return
        }

        val preV11 = runCatching { Shizuku.isPreV11() }.getOrDefault(false)
        if (preV11) {
            _status.value = ShizukuStatus.UNAVAILABLE
            _diagnostics.update {
                it.copy(
                    status = ShizukuStatus.UNAVAILABLE,
                    shizukuAppInstalled = installed,
                    isReconnecting = false,
                    activeChannel = "Shizuku version too old",
                    lastError = "Update Shizuku to v11+ (v13+ recommended)"
                )
            }
            return
        }

        val granted = runCatching {
            Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
        }.getOrDefault(false)

        if (!granted) {
            _status.value = ShizukuStatus.PERMISSION_REQUIRED
            _diagnostics.update {
                it.copy(
                    status = ShizukuStatus.PERMISSION_REQUIRED,
                    shizukuAppInstalled = installed,
                    isReconnecting = false,
                    activeChannel = "Authorization required",
                    lastError = null
                )
            }
            return
        }

        _diagnostics.update { it.copy(shizukuAppInstalled = installed) }
        initializeChannels(forceRebind = false)
    }

    /**
     * Triggered when the user taps the Shizuku card or selects the Shizuku backend chip:
     * - If already connected -> confirms active state.
     * - If Shizuku is running and permission granted -> binds UserService immediately.
     * - If Shizuku is running without permission -> launches Shizuku permission prompt.
     * - If Shizuku is stopped -> signals caller to open Shizuku app.
     */
    fun requestPermissionOrActivate(): ShizukuActivationResult {
        val installed = isShizukuAppInstalled()
        val binderAlive = runCatching { Shizuku.pingBinder() }.getOrDefault(false)

        if (!binderAlive) {
            _status.value = ShizukuStatus.UNAVAILABLE
            _diagnostics.update {
                it.copy(
                    status = ShizukuStatus.UNAVAILABLE,
                    shizukuAppInstalled = installed,
                    isReconnecting = false,
                    activeChannel = if (installed) "Shizuku stopped" else "Shizuku app not installed",
                    lastError = if (installed) "Start Shizuku via Wireless Debugging or ADB first" else "Shizuku app is not installed"
                )
            }
            return if (installed) ShizukuActivationResult.SHIZUKU_NOT_RUNNING else ShizukuActivationResult.SHIZUKU_NOT_INSTALLED
        }

        return runCatching {
            if (Shizuku.isPreV11()) {
                _diagnostics.update { it.copy(lastError = "Shizuku v11+ required") }
                return ShizukuActivationResult.ERROR
            }
            if (Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED) {
                val alreadyConnected = isUserServiceAlive()
                initializeChannels(forceRebind = !alreadyConnected)
                if (alreadyConnected) ShizukuActivationResult.ALREADY_CONNECTED
                else ShizukuActivationResult.BINDING_STARTED
            } else {
                _status.value = ShizukuStatus.PERMISSION_REQUIRED
                _diagnostics.update {
                    it.copy(
                        status = ShizukuStatus.PERMISSION_REQUIRED,
                        shizukuAppInstalled = installed,
                        activeChannel = "Waiting for permission...",
                        lastError = null
                    )
                }
                Shizuku.requestPermission(SHIZUKU_PERMISSION_REQUEST_CODE)
                ShizukuActivationResult.PERMISSION_REQUESTED
            }
        }.onFailure { err ->
            _diagnostics.update {
                it.copy(lastError = "Shizuku request failed: ${err.message}")
            }
        }.getOrDefault(ShizukuActivationResult.ERROR)
    }

    /**
     * Activates the Shizuku input session when the floating overlay starts.
     * Only attaches the `/dev/uinput` virtual USB HID keyboard when [enableVirtualKeyboard] is true
     * (Play Mode), keeping Android's soft keyboard (IME) unobstructed in Edit Mode or when stopped.
     */
    fun activateOverlaySession(enableVirtualKeyboard: Boolean) {
        overlaySessionActive = true
        virtualKeyboardRequested = enableVirtualKeyboard
        val alive = isUserServiceAlive()
        if (alive) {
            setVirtualKeyboardEnabled(enableVirtualKeyboard)
        } else {
            bridgeScope.launch { refreshStatus() }
        }
    }

    /**
     * Enables or disables the `/dev/uinput` virtual USB HID keyboard on the active UserService.
     * Passing `false` (e.g., when entering Edit Mode or stopping the overlay) immediately tears down
     * the virtual USB keyboard so Android restores the system on-screen soft keyboard (IME).
     */
    fun setVirtualKeyboardEnabled(enabled: Boolean) {
        virtualKeyboardRequested = enabled
        val svc = remoteService ?: return
        bridgeScope.launch {
            runCatching { svc.setVirtualKeyboardEnabled(enabled) }
            val refreshed = runCatching { svc.injectorStatus }.getOrNull()
            if (!refreshed.isNullOrBlank() && remoteService === svc) {
                remoteChannelLabel = "UserService ($refreshed)"
                updateConnectionState()
            }
        }
    }

    /**
     * Complete overlay teardown: immediately releases all held inputs, closes and destroys the
     * `/dev/uinput` virtual USB keyboard device, clears `IInputManager` bindings, cancels any
     * background reconnect loops, and unbinds/destroys the Shizuku UserService so Android
     * immediately recognizes no hardware keyboard is attached and restores the soft keyboard (IME).
     */
    fun disconnectOverlaySession(awaitTeardownMs: Long = 0L) {
        virtualKeyboardRequested = false
        overlaySessionActive = false
        cancelAutoReconnect()

        val (svcToTearDown, binderInjToRelease) = synchronized(bindLock) {
            isBindingInFlight = false
            val currentSvc = remoteService
            val currentBinder = directBinderInjector
            remoteService = null
            directBinderInjector = null
            currentSvc to currentBinder
        }

        if (binderInjToRelease != null && svcToTearDown == null) {
            releaseDirectBinderPointers(binderInjToRelease)
        } else {
            keyEventFactory.clear()
            synchronized(mouseLock) {
                activeMouseButtons = 0
                cameraPointerActive = false
                streamDownTime = 0L
            }
            synchronized(cameraTouchLock) {
                isCameraTouchActive = false
                cameraTouchDownTime = 0L
            }
        }
        KeyEventMetadata.invalidateDeviceIdCache()

        // Use a dedicated non-cancellable teardown thread so Service.onDestroy() or scope
        // cancellation can NEVER interrupt closing `/dev/uinput` and unbinding UserService.
        val teardownThread = Thread({
            if (svcToTearDown != null) {
                runCatching { svcToTearDown.releaseAllInputs() }
                runCatching { svcToTearDown.setVirtualKeyboardEnabled(false) }
            }
            runCatching { Shizuku.unbindUserService(userServiceArgs, serviceConnection, true) }
            KeyEventMetadata.invalidateDeviceIdCache()
        }, "pc-shizuku-teardown").apply {
            isDaemon = true
            start()
        }
        if (awaitTeardownMs > 0L) {
            runCatching { teardownThread.join(awaitTeardownMs) }
        }

        updateConnectionState()
    }

    /**
     * Manual or overlay quick-menu reconnect: tears down stale UserService and rebinds cleanly.
     */
    fun reconnectNow(): ShizukuActivationResult {
        cancelAutoReconnect()
        clearConnections(unbindRemote = true)
        return requestPermissionOrActivate()
    }

    private fun initializeChannels(forceRebind: Boolean) {
        // When the overlay is stopped (not active) and not explicitly forced, avoid binding the
        // remote UserService or opening `/dev/uinput` so system IME remains completely unaffected.
        if (!overlaySessionActive && !forceRebind) {
            updateConnectionState()
            return
        }

        // Attempt direct binder injector as fast secondary backup (may be restricted by hidden APIs on some API 34-36 builds)
        if (directBinderInjector == null) {
            directBinderInjector = createDirectBinderInjector()
        }

        val svcAlive = isUserServiceAlive()
        if (!svcAlive || forceRebind) {
            bindUserServiceInternal(forceRebind)
        }

        updateConnectionState()
    }

    private fun bindUserServiceInternal(forceRebind: Boolean) {
        synchronized(bindLock) {
            if (isBindingInFlight && !forceRebind) return
            val binderAlive = runCatching { Shizuku.pingBinder() }.getOrDefault(false)
            val granted = binderAlive && runCatching {
                Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
            }.getOrDefault(false)
            if (!granted) return

            if (forceRebind) {
                runCatching { Shizuku.unbindUserService(userServiceArgs, serviceConnection, true) }
                remoteService = null
            }

            isBindingInFlight = true
            _status.value = ShizukuStatus.CONNECTING
            _diagnostics.update {
                it.copy(
                    status = ShizukuStatus.CONNECTING,
                    activeChannel = "Binding Shizuku UserService..."
                )
            }

            runCatching {
                Shizuku.bindUserService(userServiceArgs, serviceConnection)
            }.onFailure { err ->
                isBindingInFlight = false
                _diagnostics.update {
                    it.copy(
                        lastError = "bindUserService failed: ${err.javaClass.simpleName}: ${err.message}"
                    )
                }
                scheduleAutoReconnect("bindUserService threw ${err.javaClass.simpleName}")
            }
        }
    }

    private fun scheduleAutoReconnect(reason: String) {
        val binderAlive = runCatching { Shizuku.pingBinder() }.getOrDefault(false)
        val granted = binderAlive && runCatching {
            Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
        }.getOrDefault(false)
        if (!granted) return

        if (reconnectJob?.isActive == true) return
        _diagnostics.update {
            it.copy(
                isReconnecting = true,
                activeChannel = "Reconnecting UserService...",
                lastError = reason
            )
        }
        reconnectJob = bridgeScope.launch {
            val delaysMs = longArrayOf(1200L, 2000L, 3000L, 4500L, 5000L, 5000L)
            for (waitMs in delaysMs) {
                if (!isActive) break
                delay(waitMs)
                if (isUserServiceAlive()) {
                    _diagnostics.update { it.copy(isReconnecting = false) }
                    updateConnectionState()
                    return@launch
                }
                val stillReady = runCatching {
                    Shizuku.pingBinder() && Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
                }.getOrDefault(false)
                if (!stillReady) {
                    _diagnostics.update { it.copy(isReconnecting = false) }
                    refreshStatus()
                    return@launch
                }
                bindUserServiceInternal(forceRebind = true)
            }
            if (!isUserServiceAlive()) {
                _diagnostics.update {
                    it.copy(
                        isReconnecting = false,
                        lastError = "Auto-reconnect timed out — tap Reconnect"
                    )
                }
                updateConnectionState()
            }
        }
    }

    private fun cancelAutoReconnect() {
        reconnectJob?.cancel()
        reconnectJob = null
    }

    private fun isUserServiceAlive(): Boolean {
        val svc = remoteService ?: return false
        return runCatching {
            svc.asBinder().isBinderAlive && svc.ping()
        }.getOrDefault(false)
    }

    private fun updateConnectionState() {
        val installed = isShizukuAppInstalled()
        val binderAlive = runCatching { Shizuku.pingBinder() }.getOrDefault(false)
        val granted = binderAlive && runCatching {
            Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
        }.getOrDefault(false)

        if (!binderAlive) {
            _status.value = ShizukuStatus.UNAVAILABLE
            _diagnostics.update {
                it.copy(
                    status = ShizukuStatus.UNAVAILABLE,
                    shizukuAppInstalled = installed,
                    isReconnecting = false,
                    activeChannel = if (installed) "Shizuku stopped" else "Shizuku not installed"
                )
            }
            return
        }
        if (!granted) {
            _status.value = ShizukuStatus.PERMISSION_REQUIRED
            _diagnostics.update {
                it.copy(
                    status = ShizukuStatus.PERMISSION_REQUIRED,
                    shizukuAppInstalled = installed,
                    isReconnecting = false,
                    activeChannel = "Authorization required"
                )
            }
            return
        }

        val hasUserService = isUserServiceAlive()
        val hasDirectBinder = directBinderInjector != null

        val channelLabel = when {
            hasUserService -> remoteChannelLabel
            hasDirectBinder -> "ShizukuBinderWrapper (IInputManager)"
            !overlaySessionActive -> "Ready (Standby · IME restored)"
            isBindingInFlight || reconnectJob?.isActive == true -> "Binding UserService..."
            else -> "UserService offline"
        }
        val newStatus = when {
            hasUserService || hasDirectBinder || !overlaySessionActive -> ShizukuStatus.CONNECTED
            isBindingInFlight || reconnectJob?.isActive == true -> ShizukuStatus.CONNECTING
            else -> ShizukuStatus.CONNECTING
        }
        _status.value = newStatus
        _diagnostics.update {
            it.copy(
                status = newStatus,
                shizukuAppInstalled = installed,
                activeChannel = channelLabel,
                lastError = if (hasUserService || !overlaySessionActive) null else it.lastError
            )
        }
    }

    /**
     * Returns true if Shizuku is authorized and ready to inject (or actively binding so
     * injection can attempt UserService / direct binder instead of dropping to LOCAL).
     * Throttles Binder pings when disconnected so 60–120Hz cursor drags never stall on IPC.
     */
    fun isReadyOrConnecting(): Boolean {
        if (_status.value == ShizukuStatus.CONNECTED && (remoteService != null || directBinderInjector != null)) {
            return true
        }
        val now = SystemClock.uptimeMillis()
        if (now - lastBinderProbeMs < 1000L) {
            return _status.value == ShizukuStatus.CONNECTED || _status.value == ShizukuStatus.CONNECTING
        }
        lastBinderProbeMs = now
        val aliveAndGranted = runCatching {
            Shizuku.pingBinder() && Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
        }.getOrDefault(false)
        if (aliveAndGranted) {
            if (!isUserServiceAlive() && !isBindingInFlight) {
                initializeChannels(forceRebind = false)
            }
            return true
        }
        return false
    }

    fun isConnected(): Boolean {
        if (_status.value == ShizukuStatus.CONNECTED && (isUserServiceAlive() || directBinderInjector != null)) {
            return true
        }
        val alive = runCatching {
            Shizuku.pingBinder() && Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
        }.getOrDefault(false)
        if (alive) {
            initializeChannels(forceRebind = false)
            return isUserServiceAlive() || directBinderInjector != null
        }
        return false
    }

    // ==================== INPUT INJECTION API ====================

    fun injectKeyEvent(keyCode: Int, action: Int, metaState: Int = 0): Boolean {
        if (!isReadyOrConnecting()) {
            recordFailure("Shizuku not connected or authorized")
            return false
        }

        val actionName = if (action == KeyEvent.ACTION_DOWN) "DOWN" else "UP"
        var lastErr: String? = null

        // Tier 1 (Primary): Privileged UserService (UID 2000 / 0) with genuine Boolean result
        remoteService?.let { svc ->
            try {
                val ok = svc.injectKeyEvent(keyCode, action, metaState)
                if (ok) {
                    recordSuccess("KEY $actionName #$keyCode", remoteChannelLabel)
                    return true
                } else {
                    lastErr = runCatching { svc.lastError }.getOrNull()
                        ?: "UserService.injectKeyEvent returned false"
                }
            } catch (t: Throwable) {
                lastErr = "UserService IPC error: ${t.javaClass.simpleName}: ${t.message}"
                remoteService = null
                scheduleAutoReconnect("UserService lost during key injection")
            }
        } ?: run {
            if (!isBindingInFlight) {
                bindUserServiceInternal(forceRebind = false)
            }
        }

        // Tier 2 (Fallback): Direct IInputManager via ShizukuBinderWrapper
        val binderInj = directBinderInjector ?: createDirectBinderInjector().also { directBinderInjector = it }
        if (binderInj != null) {
            val event = keyEventFactory.build(
                keyCode = keyCode,
                action = action,
                metaState = metaState,
                nowMs = SystemClock.uptimeMillis()
            )
            applyDefaultDisplayId(event)
            val ok = invokeBinderInject(binderInj, event)
            if (ok) {
                recordSuccess("KEY $actionName #$keyCode", "ShizukuBinderWrapper (IInputManager)")
                return true
            } else {
                lastErr = lastErr ?: "ShizukuBinderWrapper injectInputEvent returned false"
            }
        }

        recordFailure(lastErr ?: "UserService still binding — retry in a moment")
        return false
    }

    fun setCameraPointerActive(active: Boolean, x: Float, y: Float): Boolean {
        val svc = remoteService
        if (svc != null) {
            try {
                if (svc.setCameraPointerActive(active, x, y)) return true
            } catch (_: Throwable) {
                remoteService = null
                scheduleAutoReconnect("UserService lost during camera pointer state change")
            }
        } else if (!isReadyOrConnecting()) {
            return false
        }

        val binderInj = directBinderInjector ?: return false
        val now = SystemClock.uptimeMillis()
        return synchronized(mouseLock) {
            val safeX = if (x.isFinite()) x else camX
            val safeY = if (y.isFinite()) y else camY
            if (active) {
                camX = safeX
                camY = safeY
                hasBinderHoveredOnce = true
                if (cameraPointerActive) return@synchronized true
                cameraPointerActive = true
                if (activeMouseButtons == 0) {
                    streamDownTime = now
                    val ok = dispatchBinderSinglePointerLocked(
                        injector = binderInj,
                        pointerId = CAMERA_POINTER_ID,
                        action = MotionEvent.ACTION_DOWN,
                        buttonState = 0,
                        actionButton = 0,
                        x = camX,
                        y = camY,
                        downTime = streamDownTime,
                        eventTime = now,
                        vScroll = 0f,
                        pressure = 1f
                    )
                    if (!ok) {
                        cameraPointerActive = false
                        streamDownTime = 0L
                    }
                    ok
                } else {
                    val dt = if (streamDownTime > 0L) streamDownTime else now.also { streamDownTime = it }
                    val pointerDownAction = MotionEvent.ACTION_POINTER_DOWN or
                        (CAMERA_POINTER_INDEX shl MotionEvent.ACTION_POINTER_INDEX_SHIFT)
                    val ok = dispatchBinderDualPointerLocked(
                        injector = binderInj,
                        action = pointerDownAction,
                        buttonState = activeMouseButtons,
                        actionButton = 0,
                        downTime = dt,
                        eventTime = now
                    )
                    if (!ok) cameraPointerActive = false
                    ok
                }
            } else {
                if (!cameraPointerActive) return@synchronized true
                camX = safeX
                camY = safeY
                val dt = if (streamDownTime > 0L) streamDownTime else now
                if (activeMouseButtons != 0) {
                    val pointerUpAction = MotionEvent.ACTION_POINTER_UP or
                        (CAMERA_POINTER_INDEX shl MotionEvent.ACTION_POINTER_INDEX_SHIFT)
                    val ok = dispatchBinderDualPointerLocked(
                        injector = binderInj,
                        action = pointerUpAction,
                        buttonState = activeMouseButtons,
                        actionButton = 0,
                        downTime = dt,
                        eventTime = now
                    )
                    cameraPointerActive = false
                    ok
                } else {
                    val ok = dispatchBinderSinglePointerLocked(
                        injector = binderInj,
                        pointerId = CAMERA_POINTER_ID,
                        action = MotionEvent.ACTION_UP,
                        buttonState = 0,
                        actionButton = 0,
                        x = camX,
                        y = camY,
                        downTime = dt,
                        eventTime = now,
                        vScroll = 0f,
                        pressure = 0f
                    )
                    cameraPointerActive = false
                    streamDownTime = 0L
                    ok
                }
            }
        }
    }

    /**
     * M-B PC-mode right-click camera orbit drag strictly using `SOURCE_MOUSE` + `TOOL_TYPE_MOUSE`
     * + `BUTTON_SECONDARY` on isolated `MB_CAMERA_MOUSE_POINTER_ID = 2` so universal PC/3D games
     * never flip to Mobile Touch Mode. Never shares state with M-A (`cameraPointerActive`).
     */
    fun setMbMouseCameraDragActive(active: Boolean, anchorX: Float, anchorY: Float): Boolean {
        val svc = remoteService
        if (svc != null) {
            try {
                if (svc.setMbMouseCameraDragActive(active, anchorX, anchorY)) {
                    isMbMouseCameraDragActive = active
                    return true
                }
            } catch (_: Throwable) {
                remoteService = null
                if (overlaySessionActive) {
                    scheduleAutoReconnect("UserService lost during MB mouse camera drag state change")
                }
            }
        } else if (!isReadyOrConnecting()) {
            if (!active) isMbMouseCameraDragActive = false
            return false
        }

        val binderInj = directBinderInjector ?: run {
            if (!active) isMbMouseCameraDragActive = false
            return false
        }
        val now = SystemClock.uptimeMillis()
        return synchronized(mbCameraMouseLock) {
            val safeAnchorX = if (anchorX.isFinite()) anchorX else mbCameraMouseX
            val safeAnchorY = if (anchorY.isFinite()) anchorY else mbCameraMouseY
            if (active) {
                if (isMbMouseCameraDragActive) return@synchronized true
                val dt = maxOf(now, lastMbCameraMouseEventTime)
                lastMbCameraMouseEventTime = dt
                mbCameraMouseX = safeAnchorX
                mbCameraMouseY = safeAnchorY
                mbCameraMouseDownTime = dt
                isMbMouseCameraDragActive = true
                val downOk = dispatchBinderMbCameraMouseLocked(
                    injector = binderInj,
                    action = MotionEvent.ACTION_DOWN,
                    buttonState = MotionEvent.BUTTON_SECONDARY,
                    actionButton = 0,
                    x = mbCameraMouseX,
                    y = mbCameraMouseY,
                    downTime = mbCameraMouseDownTime,
                    eventTime = dt,
                    pressure = 1f
                )
                val pressOk = if (downOk) {
                    dispatchBinderMbCameraMouseLocked(
                        injector = binderInj,
                        action = MotionEvent.ACTION_BUTTON_PRESS,
                        buttonState = MotionEvent.BUTTON_SECONDARY,
                        actionButton = MotionEvent.BUTTON_SECONDARY,
                        x = mbCameraMouseX,
                        y = mbCameraMouseY,
                        downTime = mbCameraMouseDownTime,
                        eventTime = dt,
                        pressure = 1f
                    )
                } else {
                    false
                }
                if (!downOk || !pressOk) {
                    if (downOk) {
                        dispatchBinderMbCameraMouseLocked(
                            injector = binderInj,
                            action = MotionEvent.ACTION_UP,
                            buttonState = 0,
                            actionButton = 0,
                            x = mbCameraMouseX,
                            y = mbCameraMouseY,
                            downTime = mbCameraMouseDownTime,
                            eventTime = maxOf(dt + 1L, SystemClock.uptimeMillis()),
                            pressure = 0f
                        )
                    }
                    isMbMouseCameraDragActive = false
                    mbCameraMouseDownTime = 0L
                    false
                } else {
                    true
                }
            } else {
                if (!isMbMouseCameraDragActive) return@synchronized true
                val dt = if (mbCameraMouseDownTime > 0L) mbCameraMouseDownTime else now
                val upTime = maxOf(now, dt + 1L, lastMbCameraMouseEventTime)
                lastMbCameraMouseEventTime = upTime
                val relOk = dispatchBinderMbCameraMouseLocked(
                    injector = binderInj,
                    action = MotionEvent.ACTION_BUTTON_RELEASE,
                    buttonState = 0,
                    actionButton = MotionEvent.BUTTON_SECONDARY,
                    x = mbCameraMouseX,
                    y = mbCameraMouseY,
                    downTime = dt,
                    eventTime = upTime,
                    pressure = 0f
                )
                val upOk = dispatchBinderMbCameraMouseLocked(
                    injector = binderInj,
                    action = MotionEvent.ACTION_UP,
                    buttonState = 0,
                    actionButton = 0,
                    x = mbCameraMouseX,
                    y = mbCameraMouseY,
                    downTime = dt,
                    eventTime = upTime,
                    pressure = 0f
                )
                isMbMouseCameraDragActive = false
                mbCameraMouseDownTime = 0L
                relOk || upOk
            }
        }
    }

    fun injectMbMouseCameraDragDelta(
        dx: Float,
        dy: Float,
        anchorX: Float,
        anchorY: Float,
        minX: Float,
        maxX: Float,
        minY: Float,
        maxY: Float
    ): Boolean {
        val svc = remoteService
        if (svc != null) {
            try {
                if (svc.injectMbMouseCameraDragDelta(dx, dy, anchorX, anchorY, minX, maxX, minY, maxY)) {
                    isMbMouseCameraDragActive = true
                    return true
                }
            } catch (_: Throwable) {
                remoteService = null
                if (overlaySessionActive) {
                    scheduleAutoReconnect("UserService lost during MB mouse camera drag")
                }
            }
        } else if (!isReadyOrConnecting()) {
            return false
        }

        val binderInj = directBinderInjector ?: return false
        if (!dx.isFinite() || !dy.isFinite()) return false
        if (dx == 0f && dy == 0f) return true
        val now = SystemClock.uptimeMillis()
        return synchronized(mbCameraMouseLock) {
            val safeMinX = minOf(minX, maxX)
            val safeMaxX = maxOf(minX, maxX)
            val safeMinY = minOf(minY, maxY)
            val safeMaxY = maxOf(minY, maxY)
            val safeAnchorX = anchorX.coerceIn(safeMinX, safeMaxX)
            val safeAnchorY = anchorY.coerceIn(safeMinY, safeMaxY)

            if (!isMbMouseCameraDragActive) {
                val dt = maxOf(now, lastMbCameraMouseEventTime)
                lastMbCameraMouseEventTime = dt
                mbCameraMouseX = safeAnchorX
                mbCameraMouseY = safeAnchorY
                mbCameraMouseDownTime = dt
                isMbMouseCameraDragActive = true
                val downOk = dispatchBinderMbCameraMouseLocked(
                    injector = binderInj,
                    action = MotionEvent.ACTION_DOWN,
                    buttonState = MotionEvent.BUTTON_SECONDARY,
                    actionButton = 0,
                    x = mbCameraMouseX,
                    y = mbCameraMouseY,
                    downTime = mbCameraMouseDownTime,
                    eventTime = dt,
                    pressure = 1f
                )
                val pressOk = if (downOk) {
                    dispatchBinderMbCameraMouseLocked(
                        injector = binderInj,
                        action = MotionEvent.ACTION_BUTTON_PRESS,
                        buttonState = MotionEvent.BUTTON_SECONDARY,
                        actionButton = MotionEvent.BUTTON_SECONDARY,
                        x = mbCameraMouseX,
                        y = mbCameraMouseY,
                        downTime = mbCameraMouseDownTime,
                        eventTime = dt,
                        pressure = 1f
                    )
                } else {
                    false
                }
                if (!downOk || !pressOk) {
                    if (downOk) {
                        dispatchBinderMbCameraMouseLocked(
                            injector = binderInj,
                            action = MotionEvent.ACTION_UP,
                            buttonState = 0,
                            actionButton = 0,
                            x = mbCameraMouseX,
                            y = mbCameraMouseY,
                            downTime = mbCameraMouseDownTime,
                            eventTime = maxOf(dt + 1L, SystemClock.uptimeMillis()),
                            pressure = 0f
                        )
                    }
                    isMbMouseCameraDragActive = false
                    mbCameraMouseDownTime = 0L
                    return@synchronized false
                }
            }

            val candidateX = mbCameraMouseX + dx
            val candidateY = mbCameraMouseY + dy
            val atAnchor = kotlin.math.abs(mbCameraMouseX - safeAnchorX) < 0.5f &&
                kotlin.math.abs(mbCameraMouseY - safeAnchorY) < 0.5f
            val hitBoundary = !atAnchor && (
                candidateX < safeMinX || candidateX > safeMaxX ||
                    candidateY < safeMinY || candidateY > safeMaxY
                )

            if (hitBoundary) {
                val prevDt = if (mbCameraMouseDownTime > 0L) mbCameraMouseDownTime else now
                val upTime = maxOf(now, prevDt + 1L, lastMbCameraMouseEventTime)
                dispatchBinderMbCameraMouseLocked(
                    injector = binderInj,
                    action = MotionEvent.ACTION_BUTTON_RELEASE,
                    buttonState = 0,
                    actionButton = MotionEvent.BUTTON_SECONDARY,
                    x = mbCameraMouseX,
                    y = mbCameraMouseY,
                    downTime = prevDt,
                    eventTime = upTime,
                    pressure = 0f
                )
                dispatchBinderMbCameraMouseLocked(
                    injector = binderInj,
                    action = MotionEvent.ACTION_UP,
                    buttonState = 0,
                    actionButton = 0,
                    x = mbCameraMouseX,
                    y = mbCameraMouseY,
                    downTime = prevDt,
                    eventTime = upTime,
                    pressure = 0f
                )

                SystemClock.sleep(MB_EDGE_RECENTER_PAUSE_MS)

                val reDownTime = maxOf(SystemClock.uptimeMillis(), upTime + MB_EDGE_RECENTER_PAUSE_MS)
                mbCameraMouseDownTime = reDownTime
                mbCameraMouseX = safeAnchorX
                mbCameraMouseY = safeAnchorY
                val reDownOk = dispatchBinderMbCameraMouseLocked(
                    injector = binderInj,
                    action = MotionEvent.ACTION_DOWN,
                    buttonState = MotionEvent.BUTTON_SECONDARY,
                    actionButton = 0,
                    x = mbCameraMouseX,
                    y = mbCameraMouseY,
                    downTime = reDownTime,
                    eventTime = reDownTime,
                    pressure = 1f
                )
                val rePressOk = if (reDownOk) {
                    dispatchBinderMbCameraMouseLocked(
                        injector = binderInj,
                        action = MotionEvent.ACTION_BUTTON_PRESS,
                        buttonState = MotionEvent.BUTTON_SECONDARY,
                        actionButton = MotionEvent.BUTTON_SECONDARY,
                        x = mbCameraMouseX,
                        y = mbCameraMouseY,
                        downTime = reDownTime,
                        eventTime = reDownTime,
                        pressure = 1f
                    )
                } else {
                    false
                }
                if (!reDownOk || !rePressOk) {
                    if (reDownOk) {
                        dispatchBinderMbCameraMouseLocked(
                            injector = binderInj,
                            action = MotionEvent.ACTION_UP,
                            buttonState = 0,
                            actionButton = 0,
                            x = mbCameraMouseX,
                            y = mbCameraMouseY,
                            downTime = reDownTime,
                            eventTime = maxOf(reDownTime + 1L, SystemClock.uptimeMillis()),
                            pressure = 0f
                        )
                    }
                    lastMbCameraMouseEventTime = reDownTime
                    isMbMouseCameraDragActive = false
                    mbCameraMouseDownTime = 0L
                    return@synchronized false
                }

                val moveTime = maxOf(SystemClock.uptimeMillis(), reDownTime + 1L)
                lastMbCameraMouseEventTime = moveTime
                mbCameraMouseX = (safeAnchorX + dx).coerceIn(safeMinX, safeMaxX)
                mbCameraMouseY = (safeAnchorY + dy).coerceIn(safeMinY, safeMaxY)
                dispatchBinderMbCameraMouseLocked(
                    injector = binderInj,
                    action = MotionEvent.ACTION_MOVE,
                    buttonState = MotionEvent.BUTTON_SECONDARY,
                    actionButton = 0,
                    x = mbCameraMouseX,
                    y = mbCameraMouseY,
                    downTime = reDownTime,
                    eventTime = moveTime,
                    relX = dx,
                    relY = dy,
                    pressure = 1f
                )
            } else {
                mbCameraMouseX = candidateX.coerceIn(safeMinX, safeMaxX)
                mbCameraMouseY = candidateY.coerceIn(safeMinY, safeMaxY)
                val dt = if (mbCameraMouseDownTime > 0L) mbCameraMouseDownTime else now
                val evTime = maxOf(now, dt + 1L, lastMbCameraMouseEventTime)
                lastMbCameraMouseEventTime = evTime
                dispatchBinderMbCameraMouseLocked(
                    injector = binderInj,
                    action = MotionEvent.ACTION_MOVE,
                    buttonState = MotionEvent.BUTTON_SECONDARY,
                    actionButton = 0,
                    x = mbCameraMouseX,
                    y = mbCameraMouseY,
                    downTime = dt,
                    eventTime = evTime,
                    relX = dx,
                    relY = dy,
                    pressure = 1f
                )
            }
        }
    }

    fun setCameraTouchDragActive(active: Boolean, anchorX: Float, anchorY: Float): Boolean {
        val svc = remoteService
        if (svc != null) {
            try {
                if (svc.setCameraTouchDragActive(active, anchorX, anchorY)) {
                    isCameraTouchActive = active
                    return true
                }
            } catch (_: Throwable) {
                remoteService = null
                if (overlaySessionActive) {
                    scheduleAutoReconnect("UserService lost during camera touch drag state change")
                }
            }
        } else if (!isReadyOrConnecting()) {
            if (!active) isCameraTouchActive = false
            return false
        }

        val binderInj = directBinderInjector ?: run {
            if (!active) isCameraTouchActive = false
            return false
        }
        val now = SystemClock.uptimeMillis()
        return synchronized(cameraTouchLock) {
            val safeAnchorX = if (anchorX.isFinite()) anchorX else cameraTouchX
            val safeAnchorY = if (anchorY.isFinite()) anchorY else cameraTouchY
            if (active) {
                if (isCameraTouchActive) return@synchronized true
                val dt = maxOf(now, lastCameraTouchEventTime)
                lastCameraTouchEventTime = dt
                cameraTouchX = safeAnchorX
                cameraTouchY = safeAnchorY
                cameraTouchDownTime = dt
                isCameraTouchActive = true
                val ok = dispatchBinderCameraTouchLocked(
                    injector = binderInj,
                    action = MotionEvent.ACTION_DOWN,
                    x = cameraTouchX,
                    y = cameraTouchY,
                    downTime = cameraTouchDownTime,
                    eventTime = dt,
                    pressure = 1f
                )
                if (!ok) {
                    isCameraTouchActive = false
                    cameraTouchDownTime = 0L
                }
                ok
            } else {
                if (!isCameraTouchActive) return@synchronized true
                val dt = if (cameraTouchDownTime > 0L) cameraTouchDownTime else now
                val evTime = maxOf(now, dt, lastCameraTouchEventTime)
                lastCameraTouchEventTime = evTime
                val ok = dispatchBinderCameraTouchLocked(
                    injector = binderInj,
                    action = MotionEvent.ACTION_UP,
                    x = cameraTouchX,
                    y = cameraTouchY,
                    downTime = dt,
                    eventTime = evTime,
                    pressure = 0f
                )
                isCameraTouchActive = false
                cameraTouchDownTime = 0L
                ok
            }
        }
    }

    fun injectCameraTouchDragDelta(
        dx: Float,
        dy: Float,
        anchorX: Float,
        anchorY: Float,
        minX: Float,
        maxX: Float,
        minY: Float,
        maxY: Float
    ): Boolean {
        val svc = remoteService
        if (svc != null) {
            try {
                if (svc.injectCameraTouchDragDelta(dx, dy, anchorX, anchorY, minX, maxX, minY, maxY)) {
                    isCameraTouchActive = true
                    return true
                }
            } catch (_: Throwable) {
                remoteService = null
                if (overlaySessionActive) {
                    scheduleAutoReconnect("UserService lost during camera touch drag")
                }
            }
        } else if (!isReadyOrConnecting()) {
            return false
        }

        val binderInj = directBinderInjector ?: return false
        if (!dx.isFinite() || !dy.isFinite()) return false
        if (dx == 0f && dy == 0f) return true
        val now = SystemClock.uptimeMillis()
        return synchronized(cameraTouchLock) {
            val safeMinX = minOf(minX, maxX)
            val safeMaxX = maxOf(minX, maxX)
            val safeMinY = minOf(minY, maxY)
            val safeMaxY = maxOf(minY, maxY)
            val safeAnchorX = anchorX.coerceIn(safeMinX, safeMaxX)
            val safeAnchorY = anchorY.coerceIn(safeMinY, safeMaxY)

            if (!isCameraTouchActive) {
                val dt = maxOf(now, lastCameraTouchEventTime)
                lastCameraTouchEventTime = dt
                cameraTouchX = safeAnchorX
                cameraTouchY = safeAnchorY
                cameraTouchDownTime = dt
                isCameraTouchActive = true
                val downOk = dispatchBinderCameraTouchLocked(
                    injector = binderInj,
                    action = MotionEvent.ACTION_DOWN,
                    x = cameraTouchX,
                    y = cameraTouchY,
                    downTime = cameraTouchDownTime,
                    eventTime = dt,
                    pressure = 1f
                )
                if (!downOk) {
                    isCameraTouchActive = false
                    cameraTouchDownTime = 0L
                    return@synchronized false
                }
            }

            val candidateX = cameraTouchX + dx
            val candidateY = cameraTouchY + dy
            val atAnchor = kotlin.math.abs(cameraTouchX - safeAnchorX) < 0.5f &&
                kotlin.math.abs(cameraTouchY - safeAnchorY) < 0.5f
            val hitBoundary = !atAnchor && (
                candidateX < safeMinX || candidateX > safeMaxX ||
                    candidateY < safeMinY || candidateY > safeMaxY
                )

            if (hitBoundary) {
                val prevDt = if (cameraTouchDownTime > 0L) cameraTouchDownTime else now
                val upTime = maxOf(now, prevDt, lastCameraTouchEventTime)
                dispatchBinderCameraTouchLocked(
                    injector = binderInj,
                    action = MotionEvent.ACTION_UP,
                    x = cameraTouchX,
                    y = cameraTouchY,
                    downTime = prevDt,
                    eventTime = upTime,
                    pressure = 0f
                )
                SystemClock.sleep(EDGE_RECENTER_PAUSE_MS)
                val reDownTime = maxOf(SystemClock.uptimeMillis(), upTime + EDGE_RECENTER_PAUSE_MS)
                cameraTouchDownTime = reDownTime
                cameraTouchX = safeAnchorX
                cameraTouchY = safeAnchorY
                val reDownOk = dispatchBinderCameraTouchLocked(
                    injector = binderInj,
                    action = MotionEvent.ACTION_DOWN,
                    x = cameraTouchX,
                    y = cameraTouchY,
                    downTime = reDownTime,
                    eventTime = reDownTime,
                    pressure = 1f
                )
                if (!reDownOk) {
                    lastCameraTouchEventTime = reDownTime
                    isCameraTouchActive = false
                    cameraTouchDownTime = 0L
                    return@synchronized false
                }
                val moveTime = maxOf(SystemClock.uptimeMillis(), reDownTime + 1L)
                lastCameraTouchEventTime = moveTime
                cameraTouchX = (safeAnchorX + dx).coerceIn(safeMinX, safeMaxX)
                cameraTouchY = (safeAnchorY + dy).coerceIn(safeMinY, safeMaxY)
                dispatchBinderCameraTouchLocked(
                    injector = binderInj,
                    action = MotionEvent.ACTION_MOVE,
                    x = cameraTouchX,
                    y = cameraTouchY,
                    downTime = reDownTime,
                    eventTime = moveTime,
                    pressure = 1f
                )
            } else {
                cameraTouchX = candidateX.coerceIn(safeMinX, safeMaxX)
                cameraTouchY = candidateY.coerceIn(safeMinY, safeMaxY)
                val dt = if (cameraTouchDownTime > 0L) cameraTouchDownTime else now
                val evTime = maxOf(now, dt + 1L, lastCameraTouchEventTime)
                lastCameraTouchEventTime = evTime
                dispatchBinderCameraTouchLocked(
                    injector = binderInj,
                    action = MotionEvent.ACTION_MOVE,
                    x = cameraTouchX,
                    y = cameraTouchY,
                    downTime = dt,
                    eventTime = evTime,
                    pressure = 1f
                )
            }
        }
    }

    fun injectMouseButton(button: Int, action: Int, x: Float, y: Float): Boolean {
        if (!isReadyOrConnecting()) {
            recordFailure("Shizuku not connected for mouse button")
            return false
        }

        var lastErr: String? = null

        // Tier 1: UserService (2-pointer pure SOURCE_MOUSE stream inside UID 2000)
        remoteService?.let { svc ->
            try {
                val ok = svc.injectMouseButton(button, action, x, y)
                if (ok) {
                    recordSuccess("MOUSE btn=$button", remoteChannelLabel)
                    return true
                } else {
                    lastErr = runCatching { svc.lastError }.getOrNull()
                        ?: "UserService.injectMouseButton returned false"
                }
            } catch (t: Throwable) {
                lastErr = "UserService IPC error: ${t.javaClass.simpleName}"
                remoteService = null
                scheduleAutoReconnect("UserService lost during mouse button")
            }
        }

        // Tier 2: Direct IInputManager via ShizukuBinderWrapper (2-pointer pure SOURCE_MOUSE)
        val binderInj = directBinderInjector ?: createDirectBinderInjector().also { directBinderInjector = it }
        if (binderInj != null) {
            val now = SystemClock.uptimeMillis()
            val mouseOk = synchronized(mouseLock) {
                val safeX = if (x.isFinite()) x else clickX
                val safeY = if (y.isFinite()) y else clickY
                if (action == MotionEvent.ACTION_DOWN) {
                    val prev = activeMouseButtons
                    if ((prev and button) != 0 && streamDownTime > 0L) {
                        return@synchronized true
                    }
                    val next = prev or button
                    activeMouseButtons = next
                    if (prev == 0) {
                        clickX = safeX
                        clickY = safeY
                        if (cameraPointerActive) {
                            val dt = if (streamDownTime > 0L) streamDownTime else now.also { streamDownTime = it }
                            val pointerDownAction = MotionEvent.ACTION_POINTER_DOWN or
                                (CLICK_POINTER_INDEX shl MotionEvent.ACTION_POINTER_INDEX_SHIFT)
                            val d = dispatchBinderDualPointerLocked(binderInj, pointerDownAction, next, 0, dt, now)
                            val p = if (d) {
                                dispatchBinderDualPointerLocked(binderInj, MotionEvent.ACTION_BUTTON_PRESS, next, button, dt, now)
                            } else {
                                false
                            }
                            if (!d || !p) {
                                if (d) {
                                    val pointerUpAction = MotionEvent.ACTION_POINTER_UP or
                                        (CLICK_POINTER_INDEX shl MotionEvent.ACTION_POINTER_INDEX_SHIFT)
                                    dispatchBinderDualPointerLocked(binderInj, pointerUpAction, 0, 0, dt, now)
                                }
                                activeMouseButtons = 0
                                false
                            } else {
                                true
                            }
                        } else {
                            val hoverTime = nextMouseEventTime(now)
                            dispatchBinderSinglePointerLocked(
                                binderInj, CLICK_POINTER_ID, MotionEvent.ACTION_HOVER_MOVE, 0, 0,
                                clickX, clickY, hoverTime, hoverTime, 0f, pressure = 0f
                            )
                            camX = clickX
                            camY = clickY
                            hasBinderHoveredOnce = true

                            val downTime = nextMouseEventTime(hoverTime + 1L)
                            streamDownTime = downTime
                            val d = dispatchBinderSinglePointerLocked(
                                binderInj, CLICK_POINTER_ID, MotionEvent.ACTION_DOWN, next, 0,
                                clickX, clickY, streamDownTime, downTime, 0f, pressure = 1f
                            )
                            val pressTime = nextMouseEventTime(downTime + 1L)
                            val p = if (d) {
                                dispatchBinderSinglePointerLocked(
                                    binderInj, CLICK_POINTER_ID, MotionEvent.ACTION_BUTTON_PRESS, next, button,
                                    clickX, clickY, streamDownTime, pressTime, 0f, pressure = 1f
                                )
                            } else {
                                false
                            }
                            if (!d || !p) {
                                if (d) {
                                    val abortTime = nextMouseEventTime(pressTime + 1L)
                                    dispatchBinderSinglePointerLocked(
                                        binderInj, CLICK_POINTER_ID, MotionEvent.ACTION_UP, 0, 0,
                                        clickX, clickY, streamDownTime, abortTime, 0f, pressure = 0f
                                    )
                                }
                                activeMouseButtons = 0
                                streamDownTime = 0L
                                false
                            } else {
                                true
                            }
                        }
                    } else {
                        val dt = if (streamDownTime > 0L) streamDownTime else now
                        if (cameraPointerActive) {
                            dispatchBinderDualPointerLocked(binderInj, MotionEvent.ACTION_BUTTON_PRESS, next, button, dt, now)
                        } else {
                            dispatchBinderSinglePointerLocked(
                                binderInj, CLICK_POINTER_ID, MotionEvent.ACTION_BUTTON_PRESS, next, button,
                                clickX, clickY, dt, now, 0f, pressure = 1f
                            )
                        }
                    }
                } else {
                    val buttonWasHeld = (activeMouseButtons and button) != 0
                    val next = activeMouseButtons and button.inv()
                    activeMouseButtons = next
                    val dt = if (streamDownTime > 0L) streamDownTime else now
                    if (!buttonWasHeld) {
                        if (next == 0 && !cameraPointerActive) streamDownTime = 0L
                        return@synchronized true
                    }
                    if (cameraPointerActive) {
                        val r = dispatchBinderDualPointerLocked(binderInj, MotionEvent.ACTION_BUTTON_RELEASE, next, button, dt, now)
                        if (next == 0) {
                            val pointerUpAction = MotionEvent.ACTION_POINTER_UP or
                                (CLICK_POINTER_INDEX shl MotionEvent.ACTION_POINTER_INDEX_SHIFT)
                            val u = dispatchBinderDualPointerLocked(binderInj, pointerUpAction, 0, 0, dt, now)
                            r || u
                        } else {
                            r
                        }
                    } else {
                        val relEvTime = nextMouseEventTime(dt + 1L)
                        val r = dispatchBinderSinglePointerLocked(
                            binderInj, CLICK_POINTER_ID, MotionEvent.ACTION_BUTTON_RELEASE, next, button,
                            clickX, clickY, dt, relEvTime, 0f, pressure = if (next != 0) 1f else 0f
                        )
                        if (next == 0) {
                            val upEvTime = nextMouseEventTime(relEvTime + 1L)
                            val u = dispatchBinderSinglePointerLocked(
                                binderInj, CLICK_POINTER_ID, MotionEvent.ACTION_UP, 0, 0,
                                clickX, clickY, dt, upEvTime, 0f, pressure = 0f
                            )
                            val hoverEvTime = nextMouseEventTime(upEvTime + 1L)
                            dispatchBinderSinglePointerLocked(
                                binderInj, CLICK_POINTER_ID, MotionEvent.ACTION_HOVER_MOVE, 0, 0,
                                clickX, clickY, hoverEvTime, hoverEvTime, 0f, pressure = 0f
                            )
                            camX = clickX
                            camY = clickY
                            streamDownTime = 0L
                            hasBinderHoveredOnce = true
                            r || u
                        } else {
                            r
                        }
                    }
                }
            }
            if (mouseOk) {
                recordSuccess("MOUSE btn=$button", "ShizukuBinderWrapper (Mouse)")
                return true
            }
        }

        recordFailure(lastErr ?: "Mouse injection failed")
        return false
    }

    fun injectMouseMove(
        x: Float,
        y: Float,
        dx: Float = 0f,
        dy: Float = 0f,
        buttonState: Int = 0,
        sendRelative: Boolean = false
    ): Boolean {
        // Fast-path: use persistent remoteService or directBinderInjector without repeated Binder pings
        val svc = remoteService
        if (svc != null) {
            try {
                if (svc.injectMouseMove(x, y, dx, dy, buttonState, sendRelative)) return true
            } catch (_: Throwable) {
                remoteService = null
                scheduleAutoReconnect("UserService lost during mouse move")
            }
        } else if (!isReadyOrConnecting()) {
            return false
        }

        val binderInj = directBinderInjector ?: return false
        val now = SystemClock.uptimeMillis()
        return synchronized(mouseLock) {
            val safeX = if (x.isFinite()) x else camX
            val safeY = if (y.isFinite()) y else camY
            val hasButtonHeld = activeMouseButtons != 0
            val dt = if (streamDownTime > 0L) streamDownTime else now
            if (!hasBinderHoveredOnce) {
                dispatchBinderSinglePointerLocked(
                    binderInj, CAMERA_POINTER_ID, MotionEvent.ACTION_HOVER_ENTER, 0, 0,
                    safeX, safeY, now, now, 0f, pressure = 0f
                )
            }
            hasBinderHoveredOnce = true

            val moveOk = when {
                cameraPointerActive && hasButtonHeld -> {
                    camX = safeX
                    camY = safeY
                    dispatchBinderDualPointerLocked(
                        injector = binderInj,
                        action = MotionEvent.ACTION_MOVE,
                        buttonState = activeMouseButtons,
                        actionButton = 0,
                        downTime = dt,
                        eventTime = now,
                        camRelX = dx,
                        camRelY = dy
                    )
                }
                cameraPointerActive -> {
                    camX = safeX
                    camY = safeY
                    dispatchBinderSinglePointerLocked(
                        injector = binderInj,
                        pointerId = CAMERA_POINTER_ID,
                        action = MotionEvent.ACTION_MOVE,
                        buttonState = 0,
                        actionButton = 0,
                        x = camX,
                        y = camY,
                        downTime = dt,
                        eventTime = now,
                        vScroll = 0f,
                        relX = dx,
                        relY = dy,
                        pressure = 1f
                    )
                }
                hasButtonHeld -> {
                    clickX = safeX.coerceAtLeast(0f)
                    clickY = safeY.coerceAtLeast(0f)
                    camX = clickX
                    camY = clickY
                    val moveEvTime = nextMouseEventTime(dt + 1L)
                    dispatchBinderSinglePointerLocked(
                        injector = binderInj,
                        pointerId = CLICK_POINTER_ID,
                        action = MotionEvent.ACTION_MOVE,
                        buttonState = activeMouseButtons,
                        actionButton = 0,
                        x = clickX,
                        y = clickY,
                        downTime = dt,
                        eventTime = moveEvTime,
                        vScroll = 0f,
                        relX = dx,
                        relY = dy,
                        pressure = 1f
                    )
                }
                else -> {
                    camX = safeX
                    camY = safeY
                    clickX = safeX
                    clickY = safeY
                    dispatchBinderSinglePointerLocked(
                        injector = binderInj,
                        pointerId = CAMERA_POINTER_ID,
                        action = MotionEvent.ACTION_HOVER_MOVE,
                        buttonState = 0,
                        actionButton = 0,
                        x = safeX,
                        y = safeY,
                        downTime = now,
                        eventTime = now,
                        vScroll = 0f,
                        relX = dx,
                        relY = dy,
                        pressure = 0f
                    )
                }
            }
            val relOk = if (sendRelative && (dx != 0f || dy != 0f)) {
                dispatchBinderRelativeMouseMotionLocked(
                    injector = binderInj,
                    buttonState = activeMouseButtons,
                    dx = dx,
                    dy = dy,
                    downTime = dt,
                    eventTime = now
                )
            } else {
                false
            }
            moveOk || relOk
        }
    }

    fun injectMouseScroll(x: Float, y: Float, vScroll: Float): Boolean {
        if (!isReadyOrConnecting()) return false

        remoteService?.let { svc ->
            try {
                if (svc.injectMouseScroll(x, y, vScroll)) {
                    recordSuccess("SCROLL ${if (vScroll > 0) "UP" else "DOWN"}", remoteChannelLabel)
                    return true
                }
            } catch (_: Throwable) {
                remoteService = null
                scheduleAutoReconnect("UserService lost during scroll")
            }
        }

        val binderInj = directBinderInjector ?: return false
        val now = SystemClock.uptimeMillis()
        val ok = synchronized(mouseLock) {
            dispatchBinderSinglePointerLocked(
                injector = binderInj,
                pointerId = CAMERA_POINTER_ID,
                action = MotionEvent.ACTION_SCROLL,
                buttonState = activeMouseButtons,
                actionButton = 0,
                x = x,
                y = y,
                downTime = now,
                eventTime = now,
                vScroll = vScroll,
                pressure = if (activeMouseButtons != 0) 1f else 0f
            )
        }
        if (ok) {
            recordSuccess("SCROLL ${if (vScroll > 0) "UP" else "DOWN"}", "ShizukuBinderWrapper (IInputManager)")
        }
        return ok
    }

    fun injectMbTouchDown(pointerId: Int, x: Float, y: Float): Boolean {
        if (!isReadyOrConnecting()) return false
        val safeSlot = if (pointerId in KeyEventMetadata.MB_PRIMARY_POINTER_ID..KeyEventMetadata.MB_POOL_MAX_POINTER_ID) {
            pointerId
        } else {
            KeyEventMetadata.MB_PRIMARY_POINTER_ID
        }
        remoteService?.let { svc ->
            try {
                if (svc.injectMbTouchDown(safeSlot, x, y)) {
                    recordSuccess("MB_DOWN #$safeSlot", remoteChannelLabel)
                    return true
                }
            } catch (_: Throwable) {
                remoteService = null
                scheduleAutoReconnect("UserService lost during MB touch down")
            }
        }
        val binderInj = directBinderInjector ?: createDirectBinderInjector().also { directBinderInjector = it }
            ?: return false
        val ok = virtualTouchDispatcher.down(safeSlot, x, y, SystemClock.uptimeMillis()) {
            invokeBinderInject(binderInj, it)
        }
        if (ok) {
            recordSuccess("MB_DOWN #$safeSlot", "ShizukuBinderWrapper (MB Touch)")
        }
        return ok
    }

    fun injectMbTouchMove(pointerId: Int, x: Float, y: Float): Boolean {
        if (!isReadyOrConnecting()) return false
        val safeSlot = if (pointerId in KeyEventMetadata.MB_PRIMARY_POINTER_ID..KeyEventMetadata.MB_POOL_MAX_POINTER_ID) {
            pointerId
        } else {
            KeyEventMetadata.MB_PRIMARY_POINTER_ID
        }
        remoteService?.let { svc ->
            try {
                if (svc.injectMbTouchMove(safeSlot, x, y)) return true
            } catch (_: Throwable) {
                remoteService = null
                scheduleAutoReconnect("UserService lost during MB touch move")
            }
        }
        val binderInj = directBinderInjector ?: return false
        return virtualTouchDispatcher.move(safeSlot, x, y, SystemClock.uptimeMillis()) {
            invokeBinderInject(binderInj, it)
        }
    }

    fun injectMbTouchUp(pointerId: Int, x: Float, y: Float): Boolean {
        if (!isReadyOrConnecting()) return false
        val safeSlot = if (pointerId in KeyEventMetadata.MB_PRIMARY_POINTER_ID..KeyEventMetadata.MB_POOL_MAX_POINTER_ID) {
            pointerId
        } else {
            KeyEventMetadata.MB_PRIMARY_POINTER_ID
        }
        remoteService?.let { svc ->
            try {
                if (svc.injectMbTouchUp(safeSlot, x, y)) {
                    recordSuccess("MB_UP #$safeSlot", remoteChannelLabel)
                    return true
                }
            } catch (_: Throwable) {
                remoteService = null
                scheduleAutoReconnect("UserService lost during MB touch up")
            }
        }
        val binderInj = directBinderInjector ?: return false
        val ok = virtualTouchDispatcher.up(safeSlot, x, y, SystemClock.uptimeMillis()) {
            invokeBinderInject(binderInj, it)
        }
        if (ok) {
            recordSuccess("MB_UP #$safeSlot", "ShizukuBinderWrapper (MB Touch)")
        }
        return ok
    }

    fun releaseMbPointers(): Boolean {
        val svc = remoteService
        if (svc != null) {
            val ok = runCatching { svc.releaseMbPointers() }.getOrDefault(false)
            virtualTouchDispatcher.clearLocalState()
            if (ok) return true
        }
        val binderInj = directBinderInjector ?: run {
            virtualTouchDispatcher.clearLocalState()
            return false
        }
        return virtualTouchDispatcher.releaseMbPointers(SystemClock.uptimeMillis()) {
            invokeBinderInject(binderInj, it)
        }
    }

    // ==================== DIRECT BINDER FALLBACK HELPERS ====================

    private fun createDirectBinderInjector(): BinderInjector? {
        return runCatching {
            val rawBinder = SystemServiceHelper.getSystemService("input") ?: return null
            val wrapped = ShizukuBinderWrapper(rawBinder)
            val stubClass = Class.forName("android.hardware.input.IInputManager\$Stub")
            val asInterface = stubClass.getMethod("asInterface", IBinder::class.java)
            val iInputManager = asInterface.invoke(null, wrapped) ?: return null

            val allMethods = (iInputManager.javaClass.methods.toList() + iInputManager.javaClass.declaredMethods.toList())
                .distinctBy { "${it.name}:${it.parameterTypes.joinToString(",") { p -> p.name }}" }

            val twoArg = allMethods.firstOrNull { m ->
                m.name == "injectInputEvent" &&
                    m.parameterTypes.size == 2 &&
                    InputEvent::class.java.isAssignableFrom(m.parameterTypes[0]) &&
                    m.parameterTypes[1] == Int::class.javaPrimitiveType
            }
            if (twoArg != null) {
                twoArg.isAccessible = true
                return BinderInjector(iInputManager, twoArg, 2)
            }

            val threeArg = allMethods.firstOrNull { m ->
                (m.name == "injectInputEventToTarget" || m.name == "injectInputEvent") &&
                    m.parameterTypes.size == 3 &&
                    InputEvent::class.java.isAssignableFrom(m.parameterTypes[0]) &&
                    m.parameterTypes[1] == Int::class.javaPrimitiveType &&
                    m.parameterTypes[2] == Int::class.javaPrimitiveType
            }
            if (threeArg != null) {
                threeArg.isAccessible = true
                return BinderInjector(iInputManager, threeArg, 3)
            }
            null
        }.getOrNull()
    }

    private fun invokeBinderInject(injector: BinderInjector, event: InputEvent): Boolean {
        return runCatching {
            val res = if (injector.argCount == 3) {
                injector.method.invoke(injector.iInputManager, event, INJECT_INPUT_EVENT_MODE_ASYNC, INVALID_UID)
            } else {
                injector.method.invoke(injector.iInputManager, event, INJECT_INPUT_EVENT_MODE_ASYNC)
            }
            (res as? Boolean) ?: true
        }.onFailure {
            directBinderInjector = null
        }.getOrDefault(false)
    }

    private fun dispatchBinderSinglePointerLocked(
        injector: BinderInjector,
        pointerId: Int,
        action: Int,
        buttonState: Int,
        actionButton: Int,
        x: Float,
        y: Float,
        downTime: Long,
        eventTime: Long,
        vScroll: Float,
        relX: Float = 0f,
        relY: Float = 0f,
        pressure: Float = if (buttonState != 0) 1f else 0f
    ): Boolean {
        val prop = singlePointerProps[0]
        prop.id = pointerId
        prop.toolType = MotionEvent.TOOL_TYPE_MOUSE

        val coords = singlePointerCoords[0]
        coords.clear()
        coords.x = x
        coords.y = y
        coords.pressure = pressure
        coords.size = 0f
        if (relX != 0f) coords.setAxisValue(MotionEvent.AXIS_RELATIVE_X, relX)
        if (relY != 0f) coords.setAxisValue(MotionEvent.AXIS_RELATIVE_Y, relY)
        if (vScroll != 0f) coords.setAxisValue(MotionEvent.AXIS_VSCROLL, vScroll)

        val event = MotionEvent.obtain(
            downTime,
            eventTime,
            action,
            1,
            singlePointerProps,
            singlePointerCoords,
            0,
            buttonState,
            1f,
            1f,
            MOUSE_DEVICE_ID,
            0,
            InputDevice.SOURCE_MOUSE,
            0
        )
        applyDefaultDisplayId(event)
        if (actionButton != 0) {
            runCatching { setActionButtonMethod?.invoke(event, actionButton) }
        }
        return try {
            invokeBinderInject(injector, event)
        } finally {
            event.recycle()
        }
    }

    private fun dispatchBinderDualPointerLocked(
        injector: BinderInjector,
        action: Int,
        buttonState: Int,
        actionButton: Int,
        downTime: Long,
        eventTime: Long,
        camRelX: Float = 0f,
        camRelY: Float = 0f
    ): Boolean {
        dualPointerProps[CAMERA_POINTER_INDEX].id = CAMERA_POINTER_ID
        dualPointerProps[CAMERA_POINTER_INDEX].toolType = MotionEvent.TOOL_TYPE_MOUSE
        val c0 = dualPointerCoords[CAMERA_POINTER_INDEX]
        c0.clear()
        c0.x = camX
        c0.y = camY
        c0.pressure = 1f
        c0.size = 0f
        if (camRelX != 0f) c0.setAxisValue(MotionEvent.AXIS_RELATIVE_X, camRelX)
        if (camRelY != 0f) c0.setAxisValue(MotionEvent.AXIS_RELATIVE_Y, camRelY)

        dualPointerProps[CLICK_POINTER_INDEX].id = CLICK_POINTER_ID
        dualPointerProps[CLICK_POINTER_INDEX].toolType = MotionEvent.TOOL_TYPE_MOUSE
        val c1 = dualPointerCoords[CLICK_POINTER_INDEX]
        c1.clear()
        c1.x = clickX
        c1.y = clickY
        c1.pressure = if (buttonState != 0) 1f else 0f
        c1.size = 0f

        val event = MotionEvent.obtain(
            downTime,
            eventTime,
            action,
            2,
            dualPointerProps,
            dualPointerCoords,
            0,
            buttonState,
            1f,
            1f,
            MOUSE_DEVICE_ID,
            0,
            InputDevice.SOURCE_MOUSE,
            0
        )
        applyDefaultDisplayId(event)
        if (actionButton != 0) {
            runCatching { setActionButtonMethod?.invoke(event, actionButton) }
        }
        return try {
            invokeBinderInject(injector, event)
        } finally {
            event.recycle()
        }
    }

    private fun dispatchBinderRelativeMouseMotionLocked(
        injector: BinderInjector,
        buttonState: Int,
        dx: Float,
        dy: Float,
        downTime: Long,
        eventTime: Long
    ): Boolean {
        val prop = singlePointerProps[0]
        prop.id = CAMERA_POINTER_ID
        prop.toolType = MotionEvent.TOOL_TYPE_MOUSE

        val coords = singlePointerCoords[0]
        coords.clear()
        coords.x = dx
        coords.y = dy
        coords.pressure = if (buttonState != 0 || cameraPointerActive) 1f else 0f
        coords.size = 0f
        coords.setAxisValue(MotionEvent.AXIS_RELATIVE_X, dx)
        coords.setAxisValue(MotionEvent.AXIS_RELATIVE_Y, dy)

        val event = MotionEvent.obtain(
            downTime,
            eventTime,
            MotionEvent.ACTION_MOVE,
            1,
            singlePointerProps,
            singlePointerCoords,
            0,
            buttonState,
            1f,
            1f,
            MOUSE_DEVICE_ID,
            0,
            InputDevice.SOURCE_MOUSE_RELATIVE,
            0
        )
        applyDefaultDisplayId(event)
        return try {
            invokeBinderInject(injector, event)
        } finally {
            event.recycle()
        }
    }

    private fun dispatchBinderMbCameraMouseLocked(
        injector: BinderInjector,
        action: Int,
        buttonState: Int,
        actionButton: Int,
        x: Float,
        y: Float,
        downTime: Long,
        eventTime: Long,
        relX: Float = 0f,
        relY: Float = 0f,
        pressure: Float = if (buttonState != 0) 1f else 0f
    ): Boolean {
        val prop = mbCameraPointerProps[0]
        prop.id = MB_CAMERA_MOUSE_POINTER_ID
        prop.toolType = MotionEvent.TOOL_TYPE_MOUSE

        val coords = mbCameraPointerCoords[0]
        coords.clear()
        coords.x = x
        coords.y = y
        coords.pressure = pressure
        coords.size = 0f
        if (relX != 0f) coords.setAxisValue(MotionEvent.AXIS_RELATIVE_X, relX)
        if (relY != 0f) coords.setAxisValue(MotionEvent.AXIS_RELATIVE_Y, relY)

        val event = MotionEvent.obtain(
            downTime,
            eventTime,
            action,
            1,
            mbCameraPointerProps,
            mbCameraPointerCoords,
            0,
            buttonState,
            1f,
            1f,
            MOUSE_DEVICE_ID,
            0,
            InputDevice.SOURCE_MOUSE,
            0
        )
        applyDefaultDisplayId(event)
        if (actionButton != 0) {
            runCatching { setActionButtonMethod?.invoke(event, actionButton) }
        }
        return try {
            invokeBinderInject(injector, event)
        } finally {
            event.recycle()
        }
    }

    private fun dispatchBinderCameraTouchLocked(
        injector: BinderInjector,
        action: Int,
        x: Float,
        y: Float,
        downTime: Long,
        eventTime: Long,
        @Suppress("UNUSED_PARAMETER") pressure: Float
    ): Boolean {
        return when (action) {
            MotionEvent.ACTION_DOWN -> virtualTouchDispatcher.down(CAMERA_TOUCH_POINTER_ID, x, y, eventTime) {
                invokeBinderInject(injector, it)
            }
            MotionEvent.ACTION_MOVE -> virtualTouchDispatcher.move(CAMERA_TOUCH_POINTER_ID, x, y, eventTime) {
                invokeBinderInject(injector, it)
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> virtualTouchDispatcher.up(
                CAMERA_TOUCH_POINTER_ID,
                x,
                y,
                maxOf(eventTime, downTime + 1L)
            ) {
                invokeBinderInject(injector, it)
            }
            else -> false
        }
    }

    private fun applyDefaultDisplayId(event: InputEvent) {
        runCatching {
            setDisplayIdMethod?.invoke(event, Display.DEFAULT_DISPLAY)
        }
    }

    private fun releaseDirectBinderPointers(binderInj: BinderInjector) {
        val now = SystemClock.uptimeMillis()
        synchronized(mouseLock) {
            val heldButtons = activeMouseButtons
            val dt = if (streamDownTime > 0L) streamDownTime else now
            if (heldButtons != 0) {
                for (btn in MOUSE_BUTTON_MASKS) {
                    if ((heldButtons and btn) != 0) {
                        val nextState = activeMouseButtons and btn.inv()
                        activeMouseButtons = nextState
                        runCatching {
                            if (cameraPointerActive) {
                                dispatchBinderDualPointerLocked(binderInj, MotionEvent.ACTION_BUTTON_RELEASE, nextState, btn, dt, now)
                            } else {
                                dispatchBinderSinglePointerLocked(
                                    binderInj, CLICK_POINTER_ID, MotionEvent.ACTION_BUTTON_RELEASE, nextState, btn,
                                    clickX, clickY, dt, now, 0f, pressure = if (nextState != 0) 1f else 0f
                                )
                            }
                        }
                    }
                }
                runCatching {
                    if (cameraPointerActive) {
                        val pointerUpAction = MotionEvent.ACTION_POINTER_UP or
                            (CLICK_POINTER_INDEX shl MotionEvent.ACTION_POINTER_INDEX_SHIFT)
                        dispatchBinderDualPointerLocked(binderInj, pointerUpAction, 0, 0, dt, now)
                    } else {
                        dispatchBinderSinglePointerLocked(
                            binderInj, CLICK_POINTER_ID, MotionEvent.ACTION_UP, 0, 0,
                            clickX, clickY, dt, maxOf(now, dt + 1L), 0f, pressure = 0f
                        )
                    }
                }
            }
            if (cameraPointerActive) {
                runCatching {
                    dispatchBinderSinglePointerLocked(
                        binderInj, CAMERA_POINTER_ID, MotionEvent.ACTION_UP, 0, 0,
                        camX, camY, dt, now, 0f, pressure = 0f
                    )
                }
            }
            activeMouseButtons = 0
            cameraPointerActive = false
            streamDownTime = 0L
        }
        synchronized(mbCameraMouseLock) {
            if (isMbMouseCameraDragActive) {
                val dt = if (mbCameraMouseDownTime > 0L) mbCameraMouseDownTime else now
                val upTime = maxOf(now, dt + 1L, lastMbCameraMouseEventTime)
                runCatching {
                    dispatchBinderMbCameraMouseLocked(
                        injector = binderInj,
                        action = MotionEvent.ACTION_BUTTON_RELEASE,
                        buttonState = 0,
                        actionButton = MotionEvent.BUTTON_SECONDARY,
                        x = mbCameraMouseX,
                        y = mbCameraMouseY,
                        downTime = dt,
                        eventTime = upTime,
                        pressure = 0f
                    )
                    dispatchBinderMbCameraMouseLocked(
                        injector = binderInj,
                        action = MotionEvent.ACTION_UP,
                        buttonState = 0,
                        actionButton = 0,
                        x = mbCameraMouseX,
                        y = mbCameraMouseY,
                        downTime = dt,
                        eventTime = upTime,
                        pressure = 0f
                    )
                }
            }
            isMbMouseCameraDragActive = false
            mbCameraMouseDownTime = 0L
        }
        synchronized(cameraTouchLock) {
            isCameraTouchActive = false
            cameraTouchDownTime = 0L
        }
        runCatching {
            virtualTouchDispatcher.releaseAllPointers(now) { invokeBinderInject(binderInj, it) }
        }
        synchronized(mcMouseLock) {
            val specs = mcStateMachine.planReset(now)
            for (spec in specs) {
                runCatching { dispatchBinderMcSpecLocked(binderInj, spec) }
            }
        }
    }

    // ==================== ISOLATED M-C AUTHENTIC MOUSE CURSOR (pointerId = 3) ====================

    fun mcMouseMove(x: Float, y: Float, dx: Float, dy: Float): Boolean {
        val svc = remoteService
        if (svc != null) {
            val ok = try {
                svc.mcMouseMove(x, y, dx, dy)
            } catch (_: Throwable) {
                remoteService = null
                scheduleAutoReconnect("UserService lost during mcMouseMove")
                false
            }
            if (ok) return true
        }
        val binder = directBinderInjector ?: createDirectBinderInjector()?.also { directBinderInjector = it } ?: return false
        return synchronized(mcMouseLock) {
            val specs = mcStateMachine.planMove(x, y, dx, dy, SystemClock.uptimeMillis())
            var allOk = specs.isNotEmpty()
            for (spec in specs) {
                if (!dispatchBinderMcSpecLocked(binder, spec)) {
                    allOk = false
                }
            }
            allOk
        }
    }

    fun mcMouseButton(button: Int, pressed: Boolean, x: Float, y: Float): Boolean {
        val svc = remoteService
        if (svc != null) {
            val ok = try {
                svc.mcMouseButton(button, pressed, x, y)
            } catch (_: Throwable) {
                remoteService = null
                scheduleAutoReconnect("UserService lost during mcMouseButton")
                false
            }
            if (ok) return true
        }
        val binder = directBinderInjector ?: createDirectBinderInjector()?.also { directBinderInjector = it } ?: return false
        return synchronized(mcMouseLock) {
            val specs = mcStateMachine.planButton(button, pressed, x, y, SystemClock.uptimeMillis())
            if (specs.isEmpty()) return true
            var allOk = true
            for (spec in specs) {
                val ok = dispatchBinderMcSpecLocked(binder, spec)
                if (!ok) {
                    allOk = false
                    if (pressed && (spec.action == MotionEvent.ACTION_DOWN || spec.action == MotionEvent.ACTION_BUTTON_PRESS)) {
                        mcStateMachine.rollbackLastFailedDown()
                        break
                    }
                }
            }
            allOk
        }
    }

    fun mcMouseScroll(x: Float, y: Float, vScroll: Float): Boolean {
        val svc = remoteService
        if (svc != null) {
            val ok = try {
                svc.mcMouseScroll(x, y, vScroll)
            } catch (_: Throwable) {
                remoteService = null
                scheduleAutoReconnect("UserService lost during mcMouseScroll")
                false
            }
            if (ok) return true
        }
        val binder = directBinderInjector ?: createDirectBinderInjector()?.also { directBinderInjector = it } ?: return false
        return synchronized(mcMouseLock) {
            val spec = mcStateMachine.planScroll(x, y, vScroll, SystemClock.uptimeMillis()) ?: return false
            dispatchBinderMcSpecLocked(binder, spec)
        }
    }

    fun mcMouseReset() {
        val svc = remoteService
        if (svc != null) {
            runCatching { svc.mcMouseReset() }
        }
        val binder = directBinderInjector
        synchronized(mcMouseLock) {
            val specs = mcStateMachine.planReset(SystemClock.uptimeMillis())
            if (binder != null) {
                for (spec in specs) {
                    runCatching { dispatchBinderMcSpecLocked(binder, spec) }
                }
            }
        }
    }

    private fun dispatchBinderMcSpecLocked(injector: BinderInjector, spec: McMouseEventSpec): Boolean {
        val prop = mcPointerProps[0]
        prop.id = spec.pointerId
        prop.toolType = spec.toolType

        val coords = mcPointerCoords[0]
        coords.clear()
        coords.x = spec.x
        coords.y = spec.y
        coords.pressure = spec.pressure
        coords.size = 0f
        if (spec.relX != 0f) coords.setAxisValue(MotionEvent.AXIS_RELATIVE_X, spec.relX)
        if (spec.relY != 0f) coords.setAxisValue(MotionEvent.AXIS_RELATIVE_Y, spec.relY)
        if (spec.vScroll != 0f) coords.setAxisValue(MotionEvent.AXIS_VSCROLL, spec.vScroll)

        val event = MotionEvent.obtain(
            spec.downTime,
            spec.eventTime,
            spec.action,
            1,
            mcPointerProps,
            mcPointerCoords,
            0,
            spec.buttonState,
            1f,
            1f,
            McCursorProtocol.MC_DEVICE_ID,
            0,
            spec.source,
            0
        )
        applyDefaultDisplayId(event)
        if (spec.actionButton != 0) {
            runCatching { setActionButtonMethod?.invoke(event, spec.actionButton) }
        }
        return try {
            invokeBinderInject(injector, event)
        } finally {
            event.recycle()
        }
    }

    private fun clearConnections(unbindRemote: Boolean) {
        val svc = remoteService
        val binderInj = directBinderInjector
        remoteService = null
        directBinderInjector = null
        isBindingInFlight = false
        if (svc != null) {
            runCatching { svc.releaseAllInputs() }
            runCatching { svc.setVirtualKeyboardEnabled(false) }
        } else if (binderInj != null) {
            releaseDirectBinderPointers(binderInj)
        }
        if (unbindRemote) {
            runCatching { Shizuku.unbindUserService(userServiceArgs, serviceConnection, true) }
        }
        keyEventFactory.clear()
        KeyEventMetadata.invalidateDeviceIdCache()
    }

    private fun recordSuccess(summary: String, channel: String) {
        _diagnostics.update {
            it.copy(
                status = ShizukuStatus.CONNECTED,
                isReconnecting = false,
                activeChannel = channel,
                injectedCount = it.injectedCount + 1,
                lastEventSummary = summary,
                lastError = null
            )
        }
    }

    private fun recordFailure(error: String) {
        _diagnostics.update {
            it.copy(
                failedCount = it.failedCount + 1,
                lastError = error
            )
        }
    }

    companion object {
        const val SHIZUKU_PACKAGE = "moe.shizuku.privileged.api"
        private const val SHIZUKU_PERMISSION_REQUEST_CODE = 4201
        private const val INJECT_INPUT_EVENT_MODE_ASYNC = 0
        private const val INVALID_UID = -1
        private const val MOUSE_DEVICE_ID = 0
        private const val CAMERA_POINTER_ID = 0
        private const val CLICK_POINTER_ID = 1
        private const val CAMERA_POINTER_INDEX = 0
        private const val CLICK_POINTER_INDEX = 1
        private const val CAMERA_TOUCH_POINTER_ID = KeyEventMetadata.CAMERA_TOUCH_POINTER_ID
        private const val VIRTUAL_TOUCH_POINTER_ID = KeyEventMetadata.VIRTUAL_TOUCH_POINTER_ID
        private const val MB_CAMERA_MOUSE_POINTER_ID = KeyEventMetadata.MB_CAMERA_MOUSE_POINTER_ID
        private const val EDGE_RECENTER_PAUSE_MS = 10L
        private const val MB_EDGE_RECENTER_PAUSE_MS = 8L
        private val MOUSE_BUTTON_MASKS = intArrayOf(
            MotionEvent.BUTTON_PRIMARY,
            MotionEvent.BUTTON_SECONDARY,
            MotionEvent.BUTTON_TERTIARY
        )
    }
}
