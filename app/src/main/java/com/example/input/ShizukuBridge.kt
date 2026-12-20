package com.example.input

import android.annotation.SuppressLint
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.os.DeadObjectException
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import android.view.Display
import android.view.InputDevice
import android.view.InputEvent
import android.view.KeyEvent
import android.widget.Toast
import com.example.BuildConfig
import com.example.util.LogBuffer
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

    interface MouseInputListener {
        fun onMouseMove(dx: Int, dy: Int)
        fun onMouseButton(button: Int, isDown: Boolean)
    }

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
    private var mouseInputListener: MouseInputListener? = null

    @Volatile
    var onConnectionLost: (() -> Unit)? = null

    @Volatile
    var onTierCFallbackChanged: ((needed: Boolean) -> Unit)? = null

    @Volatile
    var activeMouseSource: String = "none"
        private set

    private val remoteMouseCallback = object : IShizukuMouseCallback.Stub() {
        override fun onMouseMove(dx: Int, dy: Int) {
            mouseInputListener?.onMouseMove(dx, dy)
        }

        override fun onMouseButton(button: Int, isDown: Boolean) {
            mouseInputListener?.onMouseButton(button, isDown)
        }

        override fun onMouseStatus(message: String?) {
            if (!message.isNullOrBlank()) {
                when {
                    message.startsWith("CORE_INIT: tier=A") -> {
                        activeMouseSource = "tierA_evdev"
                        runCatching { onTierCFallbackChanged?.invoke(false) }
                    }
                    message.startsWith("CORE_INIT: tier=B") -> {
                        activeMouseSource = "tierB_monitor"
                        runCatching { onTierCFallbackChanged?.invoke(false) }
                    }
                    message.startsWith("CORE_INIT: tier=C_NEEDED") -> {
                        activeMouseSource = "tierC_overlay"
                        runCatching { onTierCFallbackChanged?.invoke(true) }
                    }
                }
                LogBuffer.log(message)
            }
        }
    }

    @Volatile
    private var remoteService: IShizukuInputService? = null

    @Volatile
    private var remoteChannelLabel: String = "UserService (IInputManager)"

    @Volatile
    private var isBindingInFlight: Boolean = false

    @Volatile
    private var directBinderInjector: BinderInjector? = null

    @Volatile
    var lastInjectError: String? = null
        private set

    @Volatile
    var lastInjectStatus: String = "IDLE"
        private set

    @Volatile
    private var lastInjectStatusToastMs: Long = 0L

    private val mainUiHandler = Handler(Looper.getMainLooper())

    @Volatile
    private var reconnectJob: Job? = null

    @Volatile
    private var lastBinderProbeMs: Long = 0L

    @Volatile
    private var overlaySessionActive: Boolean = false

    @Volatile
    private var virtualKeyboardRequested: Boolean = false

    private val bindLock = Any()
    private val keyEventFactory = KeyEventMetadata.HardwareKeyEventFactory()

    private val setDisplayIdMethod: Method? by lazy {
        runCatching {
            InputEvent::class.java.getMethod("setDisplayId", Int::class.javaPrimitiveType).apply {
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

    @Volatile
    private var linkedRemoteBinder: IBinder? = null

    private val remoteDeathRecipient = IBinder.DeathRecipient {
        synchronized(bindLock) {
            unlinkRemoteBinderLocked()
            remoteService = null
            isBindingInFlight = false
        }
        runCatching { onConnectionLost?.invoke() }
        _diagnostics.update {
            it.copy(
                activeChannel = "UserService binder died",
                lastError = "Shizuku UserService exited unexpectedly"
            )
        }
        bridgeScope.launch {
            updateConnectionState()
            if (overlaySessionActive) {
                scheduleAutoReconnect("UserService binder died")
            }
        }
    }

    private fun linkRemoteBinder(binder: IBinder) {
        synchronized(bindLock) {
            if (linkedRemoteBinder === binder) return
            unlinkRemoteBinderLocked()
            runCatching {
                binder.linkToDeath(remoteDeathRecipient, 0)
                linkedRemoteBinder = binder
            }
        }
    }

    private fun unlinkRemoteBinderLocked() {
        val prev = linkedRemoteBinder ?: return
        linkedRemoteBinder = null
        runCatching { prev.unlinkToDeath(remoteDeathRecipient, 0) }
    }

    private val serviceConnection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, service: IBinder?) {
            isBindingInFlight = false
            if (service == null) {
                synchronized(bindLock) { unlinkRemoteBinderLocked() }
                remoteService = null
                _diagnostics.update { it.copy(lastError = "UserService returned null binder") }
                bridgeScope.launch {
                    updateConnectionState()
                    if (overlaySessionActive) {
                        scheduleAutoReconnect("Null UserService binder")
                    }
                }
                return
            }

            // Perform binder ping, linkToDeath, and initial AIDL probes off the Main thread
            // so a stalling UserService process can never freeze or ANR the UI.
            bridgeScope.launch {
                val alive = runCatching { service.pingBinder() }.getOrDefault(false)
                if (!alive) {
                    synchronized(bindLock) { unlinkRemoteBinderLocked() }
                    remoteService = null
                    _diagnostics.update { it.copy(lastError = "UserService returned dead binder") }
                    updateConnectionState()
                    if (overlaySessionActive) {
                        scheduleAutoReconnect("Dead UserService binder")
                    }
                    return@launch
                }

                linkRemoteBinder(service)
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
                    runCatching { proxy.setVirtualKeyboardEnabled(shouldEnableVk) }
                    if (overlaySessionActive && mouseInputListener != null) {
                        runCatching { proxy.setMouseCallback(remoteMouseCallback) }
                    }
                    if (shouldEnableVk) {
                        delay(250L)
                    }
                    val refreshed = runCatching { proxy.injectorStatus }.getOrNull()
                    if (!refreshed.isNullOrBlank() && remoteService === proxy) {
                        remoteChannelLabel = "UserService ($refreshed)"
                        updateConnectionState()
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
            }
        }

        override fun onServiceDisconnected(name: ComponentName?) {
            synchronized(bindLock) { unlinkRemoteBinderLocked() }
            isBindingInFlight = false
            remoteService = null
            bridgeScope.launch {
                updateConnectionState()
                if (overlaySessionActive) {
                    scheduleAutoReconnect("UserService disconnected")
                }
            }
        }

        override fun onBindingDied(name: ComponentName?) {
            synchronized(bindLock) { unlinkRemoteBinderLocked() }
            isBindingInFlight = false
            remoteService = null
            bridgeScope.launch {
                updateConnectionState()
                if (overlaySessionActive) {
                    scheduleAutoReconnect("UserService binding died")
                }
            }
        }

        override fun onNullBinding(name: ComponentName?) {
            synchronized(bindLock) { unlinkRemoteBinderLocked() }
            isBindingInFlight = false
            remoteService = null
            _diagnostics.update { it.copy(lastError = "Shizuku returned null UserService binding") }
            bridgeScope.launch {
                updateConnectionState()
                if (overlaySessionActive) {
                    scheduleAutoReconnect("Null UserService binding")
                }
            }
        }
    }

    private val binderReceivedListener = Shizuku.OnBinderReceivedListener {
        bridgeScope.launch { refreshStatus() }
    }

    private val binderDeadListener = Shizuku.OnBinderDeadListener {
        clearConnections(unbindRemote = false)
        runCatching { onConnectionLost?.invoke() }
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

    private fun safePingBinder(): Boolean {
        return try {
            Shizuku.pingBinder()
        } catch (e: SecurityException) {
            Log.w(TAG, "Shizuku.pingBinder denied: ${e.message}")
            false
        } catch (e: IllegalStateException) {
            Log.w(TAG, "Shizuku.pingBinder invalid state: ${e.message}")
            false
        } catch (e: NullPointerException) {
            Log.w(TAG, "Shizuku.pingBinder hit null state: ${e.message}")
            false
        } catch (t: Throwable) {
            Log.w(TAG, "Shizuku.pingBinder failed: ${t.message}")
            false
        }
    }

    private fun safeHasPermission(): Boolean {
        return try {
            Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
        } catch (e: SecurityException) {
            Log.w(TAG, "Shizuku.checkSelfPermission denied: ${e.message}")
            false
        } catch (e: IllegalStateException) {
            Log.w(TAG, "Shizuku.checkSelfPermission invalid state: ${e.message}")
            false
        } catch (e: NullPointerException) {
            Log.w(TAG, "Shizuku.checkSelfPermission hit null state: ${e.message}")
            false
        } catch (t: Throwable) {
            Log.w(TAG, "Shizuku.checkSelfPermission failed: ${t.message}")
            false
        }
    }

    fun register() {
        try {
            Shizuku.addBinderReceivedListenerSticky(binderReceivedListener)
            Shizuku.addBinderDeadListener(binderDeadListener)
            Shizuku.addRequestPermissionResultListener(permissionResultListener)
            bridgeScope.launch { refreshStatus() }
        } catch (e: SecurityException) {
            _status.value = ShizukuStatus.PERMISSION_REQUIRED
            _diagnostics.update {
                it.copy(
                    status = ShizukuStatus.PERMISSION_REQUIRED,
                    activeChannel = "Shizuku access denied",
                    lastError = "Shizuku permission denied after update: ${e.message}"
                )
            }
        } catch (e: IllegalStateException) {
            _status.value = ShizukuStatus.UNAVAILABLE
            _diagnostics.update {
                it.copy(
                    status = ShizukuStatus.UNAVAILABLE,
                    activeChannel = "Shizuku unavailable",
                    lastError = "Shizuku binder not ready: ${e.message}"
                )
            }
        } catch (e: NullPointerException) {
            _status.value = ShizukuStatus.UNAVAILABLE
            _diagnostics.update {
                it.copy(
                    status = ShizukuStatus.UNAVAILABLE,
                    activeChannel = "Shizuku unavailable",
                    lastError = "Shizuku binder returned null state"
                )
            }
        } catch (err: Throwable) {
            _diagnostics.update {
                it.copy(lastError = "Failed to register Shizuku listeners: ${err.message}")
            }
        }
    }

    fun unregister() {
        cancelAutoReconnect()
        try {
            Shizuku.removeBinderReceivedListener(binderReceivedListener)
            Shizuku.removeBinderDeadListener(binderDeadListener)
            Shizuku.removeRequestPermissionResultListener(permissionResultListener)
            clearConnections(unbindRemote = true)
        } catch (e: IllegalStateException) {
            Log.w(TAG, "Shizuku unregister ignored: ${e.message}")
        } catch (e: NullPointerException) {
            Log.w(TAG, "Shizuku unregister hit null state: ${e.message}")
        } catch (t: Throwable) {
            Log.w(TAG, "Shizuku unregister error: ${t.message}")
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
        val binderAlive = safePingBinder()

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

        val granted = safeHasPermission()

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
        val binderAlive = safePingBinder()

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

        return try {
            if (Shizuku.isPreV11()) {
                _diagnostics.update { it.copy(lastError = "Shizuku v11+ required") }
                return ShizukuActivationResult.ERROR
            }
            if (safeHasPermission()) {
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
        } catch (e: SecurityException) {
            _status.value = ShizukuStatus.PERMISSION_REQUIRED
            _diagnostics.update { it.copy(status = ShizukuStatus.PERMISSION_REQUIRED, lastError = "Shizuku permission denied: ${e.message}") }
            ShizukuActivationResult.ERROR
        } catch (e: IllegalStateException) {
            _status.value = ShizukuStatus.UNAVAILABLE
            _diagnostics.update { it.copy(status = ShizukuStatus.UNAVAILABLE, lastError = "Shizuku binder disconnected: ${e.message}") }
            ShizukuActivationResult.ERROR
        } catch (e: NullPointerException) {
            _status.value = ShizukuStatus.UNAVAILABLE
            _diagnostics.update { it.copy(status = ShizukuStatus.UNAVAILABLE, lastError = "Shizuku binder returned null state") }
            ShizukuActivationResult.ERROR
        } catch (err: Throwable) {
            _diagnostics.update {
                it.copy(lastError = "Shizuku request failed: ${err.message}")
            }
            ShizukuActivationResult.ERROR
        }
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
            // Guarantee AIDL mouse callback is registered whenever FloatingOverlayService starts/restarts.
            if (mouseInputListener != null) {
                val svc = remoteService
                if (svc != null) {
                    bridgeScope.launch {
                        runCatching { svc.setMouseCallback(remoteMouseCallback) }
                    }
                }
            }
        } else {
            bridgeScope.launch { refreshStatus() }
        }
    }

    /**
     * Enables or disables the `/dev/uinput` virtual USB HID keyboard on the active UserService.
     * Passing `false` (e.g., when entering Edit Mode or stopping the overlay) immediately tears down
     * the virtual USB keyboard so Android restores the system on-screen soft keyboard (IME).
     */
    fun setMouseInputListener(listener: MouseInputListener?) {
        mouseInputListener = listener
        val svc = remoteService ?: return
        bridgeScope.launch {
            runCatching {
                svc.setMouseCallback(if (listener != null) remoteMouseCallback else null)
            }
        }
    }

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

        val (svcToTearDown, _) = synchronized(bindLock) {
            unlinkRemoteBinderLocked()
            isBindingInFlight = false
            val currentSvc = remoteService
            remoteService = null
            directBinderInjector = null
            currentSvc to null
        }

        keyEventFactory.clear()
        KeyEventMetadata.invalidateDeviceIdCache()

        // Use a dedicated non-cancellable teardown thread so Service.onDestroy() or scope
        // cancellation can NEVER interrupt closing `/dev/uinput` and unbinding UserService.
        val teardownThread = Thread({
            if (svcToTearDown != null) {
                runCatching { svcToTearDown.setMouseCallback(null) }
                runCatching { svcToTearDown.releaseAllInputs() }
                runCatching { svcToTearDown.setVirtualKeyboardEnabled(false) }
            }
            runCatching { Shizuku.unbindUserService(userServiceArgs, serviceConnection, true) }
            KeyEventMetadata.invalidateDeviceIdCache()
        }, "pc-shizuku-teardown").apply {
            isDaemon = true
            start()
        }
        // Never block the Main UI thread waiting on remote binder teardown.
        if (awaitTeardownMs > 0L && Looper.myLooper() != Looper.getMainLooper()) {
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
            val binderAlive = safePingBinder()
            val granted = binderAlive && safeHasPermission()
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
        val binderAlive = safePingBinder()
        val granted = binderAlive && safeHasPermission()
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
                val stillReady = safePingBinder() && safeHasPermission()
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
        val binderAlive = safePingBinder()
        val granted = binderAlive && safeHasPermission()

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
        val aliveAndGranted = safePingBinder() && safeHasPermission()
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
        val alive = safePingBinder() && safeHasPermission()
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

    /**
     * Injects a unified [InputEvent] directly via [ShizukuBinderWrapper] -> `IInputManager`
     * using [invokeBinderInject]. Used by [NexusTouchEngine] for multi-touch touchscreen
     * and isolated `POINTER_ID_VIRTUAL_CURSOR (21)` cursor hover injection.
     */
    fun injectBinderInputEvent(event: InputEvent): Boolean {
        if (!isReadyOrConnecting()) return false
        val binderInj = directBinderInjector ?: createDirectBinderInjector()?.also {
            directBinderInjector = it
        } ?: return false
        return invokeBinderInject(binderInj, event)
    }

    // ==================== DIRECT BINDER FALLBACK HELPERS ====================

    private fun buildBinderInjector(target: Any): BinderInjector? {
        val allMethods = (target.javaClass.methods.toList() + target.javaClass.declaredMethods.toList())
            .distinctBy { "${it.name}:${it.parameterTypes.joinToString(",") { p -> p.name }}" }

        val twoArg = allMethods.firstOrNull { m ->
            m.name == "injectInputEvent" &&
                m.parameterTypes.size == 2 &&
                InputEvent::class.java.isAssignableFrom(m.parameterTypes[0]) &&
                m.parameterTypes[1] == Int::class.javaPrimitiveType
        }
        if (twoArg != null) {
            twoArg.isAccessible = true
            return BinderInjector(target, twoArg, 2)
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
            return BinderInjector(target, threeArg, 3)
        }
        return null
    }

    private fun reportInjectStatusThrottled(statusText: String, isError: Boolean) {
        lastInjectStatus = statusText
        val now = SystemClock.uptimeMillis()
        if (now - lastInjectStatusToastMs < INJECT_STATUS_THROTTLE_MS) return
        lastInjectStatusToastMs = now
        if (isError) {
            _diagnostics.update { it.copy(lastError = statusText) }
        }
        mainUiHandler.post {
            runCatching {
                Toast.makeText(context, "Shizuku: $statusText", Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun createDirectBinderInjector(): BinderInjector? {
        return try {
            val rawBinder = SystemServiceHelper.getSystemService("input")
                ?: throw IllegalStateException("SystemServiceHelper('input') null")
            val wrapped = ShizukuBinderWrapper(rawBinder)
            val stubClass = Class.forName("android.hardware.input.IInputManager\$Stub")
            val asInterface = stubClass.getMethod("asInterface", IBinder::class.java)
            val iInputManager = asInterface.invoke(null, wrapped)
                ?: throw IllegalStateException("IInputManager.Stub.asInterface null")
            buildBinderInjector(iInputManager)
                ?: throw NoSuchMethodException("IInputManager.injectInputEvent missing")
        } catch (err: Throwable) {
            val root = err.cause ?: err
            val msg = "${root.javaClass.simpleName}: ${root.message}"
            lastInjectError = msg
            Log.e("ShizukuInject", "createDirectBinderInjector failed: $msg", root)
            LogBuffer.log("createDirectBinderInjector failed: $msg")
            reportInjectStatusThrottled(root.javaClass.simpleName, isError = true)
            null
        }
    }

    private fun invokeBinderInject(injector: BinderInjector, event: InputEvent): Boolean {
        try {
            setDisplayIdMethod?.invoke(event, Display.DEFAULT_DISPLAY)
        } catch (_: Throwable) {
            // Isolated so a missing or hidden setDisplayId(0) method never aborts injection.
        }
        return try {
            val res = if (injector.argCount == 3) {
                injector.method.invoke(injector.iInputManager, event, INJECT_INPUT_EVENT_MODE_ASYNC, INVALID_UID)
            } else {
                injector.method.invoke(injector.iInputManager, event, INJECT_INPUT_EVENT_MODE_ASYNC)
            }
            val ok = (res as? Boolean) ?: true
            if (ok) {
                lastInjectError = null
                lastInjectStatus = "OK"
            } else {
                val msg = "injectInputEvent returned false (${event.javaClass.simpleName})"
                lastInjectError = msg
                Log.e("ShizukuInject", msg)
                reportInjectStatusThrottled("injectInputEvent=false", isError = true)
            }
            ok
        } catch (err: Throwable) {
            val root = err.cause ?: err
            val msg = "${root.javaClass.simpleName}: ${root.message}"
            lastInjectError = msg
            Log.e("ShizukuInject", "injectInputEvent failed: $msg", root)
            LogBuffer.log(root)
            reportInjectStatusThrottled(root.javaClass.simpleName, isError = true)
            val fatal = root is DeadObjectException ||
                root is SecurityException ||
                root is IllegalArgumentException ||
                root is NoSuchMethodException ||
                root is NullPointerException
            if (fatal) {
                directBinderInjector = null
            }
            false
        }
    }



    private fun applyDefaultDisplayId(event: InputEvent) {
        runCatching {
            setDisplayIdMethod?.invoke(event, Display.DEFAULT_DISPLAY)
        }
    }

    private fun clearConnections(unbindRemote: Boolean) {
        val svc = synchronized(bindLock) {
            unlinkRemoteBinderLocked()
            val prevSvc = remoteService
            remoteService = null
            directBinderInjector = null
            isBindingInFlight = false
            prevSvc
        }
        if (svc != null) {
            runCatching { svc.releaseAllInputs() }
            runCatching { svc.setVirtualKeyboardEnabled(false) }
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
        private const val TAG = "ShizukuBridge"
        const val SHIZUKU_PACKAGE = "moe.shizuku.privileged.api"
        private const val SHIZUKU_PERMISSION_REQUEST_CODE = 4201
        private const val INJECT_INPUT_EVENT_MODE_ASYNC = 0
        private const val INJECT_STATUS_THROTTLE_MS = 3000L
        private const val INVALID_UID = -1
    }
}
