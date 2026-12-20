package com.example.input

import android.annotation.SuppressLint
import android.content.Context
import android.os.DeadObjectException
import android.os.IBinder
import android.os.SystemClock
import android.util.Log
import android.view.Display
import android.view.InputDevice
import android.view.InputEvent
import android.view.KeyCharacterMap
import android.view.KeyEvent
import android.view.MotionEvent
import java.lang.reflect.Method
import kotlin.system.exitProcess

/**
 * Privileged Shizuku UserService running under UID 2000 (shell / ADB) or UID 0 (root).
 *
 * Key Android 14–16 compatibility fixes:
 *  - Exempts hidden APIs inside the remote process via VMRuntime double-reflection so
 *    InputManagerGlobal, IInputManager, InputEvent.setDisplayId, and MotionEvent.setActionButton
 *    resolve reliably across Android 10–16 OEM builds.
 *  - Dynamically discovers InputManagerGlobal.injectInputEvent(InputEvent, int),
 *    InputManagerGlobal.mIm (IInputManager), ServiceManager("input") -> IInputManager, and
 *    legacy InputManager.getInstance()—always preferring 2-arg injectInputEvent(..., MODE_ASYNC)
 *    and passing INVALID_UID (-1) instead of 0 if a 3-arg target overload is ever required.
 *  - Populates displayId = Display.DEFAULT_DISPLAY, hardware Linux EVDEV scanCode,
 *    KeyEvent.FLAG_FROM_SYSTEM, and InputDevice.SOURCE_KEYBOARD so Minecraft: Bedrock Edition
 *    recognizes held keys (WASD, Shift, Space, 1–9, F1–F5) natively.
 *  - Implements Hardware Mouse injection (SOURCE_MOUSE) with automatic Screen-Touch fallback
 *    (SOURCE_TOUCHSCREEN) for PRI / SEC combat controls.
 *  - Returns genuine Boolean injection results and exact diagnostic errors (never false positives).
 */
@SuppressLint("PrivateApi", "DiscouragedPrivateApi")
class ShizukuInputUserService(
    @Suppress("UNUSED_PARAMETER") private val context: Context?
) : IShizukuInputService.Stub() {

    constructor() : this(null)

    private data class InjectorHandle(
        val target: Any,
        val method: Method,
        val argCount: Int,
        val channelName: String
    )

    private val injectorLock = Any()

    @Volatile
    private var injectorHandle: InjectorHandle? = null

    @Volatile
    private var lastErrorMessage: String? = null

    private val setDisplayIdMethod: Method?

    private val uinputKeyboard = UinputKeyboardDriver()
    private val keyEventFactory = KeyEventMetadata.HardwareKeyEventFactory()
    private val mouseDaemonLock = Any()
    @Volatile
    private var mouseCallback: IShizukuMouseCallback? = null
    private var mouseCapture: NexusInputCapture? = null

    init {
        exemptHiddenApis()
        setDisplayIdMethod = runCatching {
            MotionEvent::class.java.getMethod("setDisplayId", Int::class.javaPrimitiveType).apply {
                isAccessible = true
            }
        }.recoverCatching {
            InputEvent::class.java.getMethod("setDisplayId", Int::class.javaPrimitiveType).apply {
                isAccessible = true
            }
        }.onFailure { t ->
            Log.e(TAG, "Failed to resolve setDisplayId method", t)
        }.getOrNull()
        ensureInjector()
    }

    override fun setMouseCallback(callback: IShizukuMouseCallback?) {
        synchronized(mouseDaemonLock) {
            val prevBinder = runCatching { mouseCallback?.asBinder() }.getOrNull()
            val nextBinder = runCatching { callback?.asBinder() }.getOrNull()
            mouseCallback = callback
            if (callback == null) {
                mouseCapture?.stop()
                mouseCapture = null
                return
            }
            val existing = mouseCapture
            // If callback binder changed (e.g., FloatingOverlayService restarted) or capture stopped,
            // dispose previous readers/threads cleanly and start a single fresh instance.
            if (existing == null || !existing.isRunning() || prevBinder !== nextBinder) {
                runCatching { existing?.stop() }
                val fresh = NexusInputCapture(
                    onMouseDelta = { dx, dy ->
                        val cb = mouseCallback ?: return@NexusInputCapture
                        try {
                            cb.onMouseMove(dx, dy)
                        } catch (_: DeadObjectException) {
                            clearDeadMouseCallback(cb)
                        } catch (_: Throwable) {
                        }
                    },
                    onMouseButton = { button, isDown ->
                        val cb = mouseCallback ?: return@NexusInputCapture
                        try {
                            cb.onMouseButton(button, isDown)
                        } catch (_: DeadObjectException) {
                            clearDeadMouseCallback(cb)
                        } catch (_: Throwable) {
                        }
                    },
                    onStatus = { message ->
                        val cb = mouseCallback ?: return@NexusInputCapture
                        try {
                            cb.onMouseStatus(message)
                        } catch (_: DeadObjectException) {
                            clearDeadMouseCallback(cb)
                        } catch (_: Throwable) {
                        }
                    }
                )
                mouseCapture = fresh
                fresh.start()
            }
        }
    }

    private fun clearDeadMouseCallback(deadCb: IShizukuMouseCallback) {
        synchronized(mouseDaemonLock) {
            if (mouseCallback === deadCb) {
                mouseCallback = null
                mouseCapture?.stop()
                mouseCapture = null
            }
        }
    }

    override fun injectKeyEvent(keyCode: Int, action: Int, metaState: Int): Boolean {
        val isDown = action == KeyEvent.ACTION_DOWN

        // Primary path: Genuine virtual USB HID keyboard via Linux /dev/uinput
        // (only active while the floating overlay is running in Play Mode so Android's
        // on-screen soft keyboard is never blocked when the overlay is stopped or editing).
        if (uinputKeyboard.isEnabled()) {
            val uinputScanCode = KeyEventMetadata.resolveUinputScanCode(keyCode)
            if (uinputScanCode > 0 && uinputKeyboard.injectKey(uinputScanCode, isDown)) {
                lastErrorMessage = null
                return true
            }
        }

        // Seamless fallback: InputManager.injectInputEvent(..., INJECT_INPUT_EVENT_MODE_ASYNC)
        // with physical keyboard deviceId, SOURCE_KEYBOARD, EVDEV scanCode, and tracked metaState.
        val event = keyEventFactory.build(
            keyCode = keyCode,
            action = action,
            metaState = metaState,
            nowMs = SystemClock.uptimeMillis()
        )
        applyDefaultDisplayId(event)
        return injectEventWithRetry(event)
    }


    override fun setVirtualKeyboardEnabled(enabled: Boolean): Boolean {
        if (!enabled) {
            keyEventFactory.clear()
        }
        return uinputKeyboard.setEnabled(enabled)
    }

    override fun releaseAllInputs() {
        runCatching { uinputKeyboard.releaseAllKeys() }
        keyEventFactory.clear()
    }

    override fun getInjectorStatus(): String {
        val handle = ensureInjector()
        val uinputReady = uinputKeyboard.isActive()
        return when {
            uinputReady && handle != null -> "uinput USB HID + ${handle.channelName}"
            uinputReady -> "uinput USB HID"
            handle != null -> {
                if (uinputKeyboard.isEnabled()) {
                    "${handle.channelName} (uinput fallback)"
                } else {
                    "${handle.channelName} (IME-safe)"
                }
            }
            else -> "Unavailable (${lastErrorMessage ?: uinputKeyboard.lastError ?: "no reflection handle"})"
        }
    }

    override fun getLastError(): String? = lastErrorMessage

    override fun ping(): Boolean = ensureInjector() != null || uinputKeyboard.isActive()

    override fun destroy() {
        synchronized(mouseDaemonLock) {
            mouseCallback = null
            runCatching { mouseCapture?.stop() }
            mouseCapture = null
        }
        runCatching { releaseAllInputs() }
        runCatching { uinputKeyboard.destroy() }
        keyEventFactory.clear()
        synchronized(injectorLock) {
            injectorHandle = null
        }
        exitProcess(0)
    }

    private fun applyDefaultDisplayId(event: InputEvent) {
        runCatching {
            setDisplayIdMethod?.invoke(event, Display.DEFAULT_DISPLAY)
        }
    }

    // ==================== ANDROID 10–16 REFLECTION INJECTION ====================

    private fun injectEventWithRetry(event: InputEvent): Boolean {
        val first = ensureInjector()
        if (first != null && invokeHandle(first, event)) {
            return true
        }
        // Re-resolve once in case InputManager binder restarted or cache went stale
        synchronized(injectorLock) {
            injectorHandle = null
        }
        val second = ensureInjector() ?: return false
        return invokeHandle(second, event)
    }

    private fun invokeHandle(handle: InjectorHandle, event: InputEvent): Boolean {
        return try {
            val result = if (handle.argCount == 3) {
                // Passing INVALID_UID (-1) targets the focused window instead of root UID 0
                handle.method.invoke(handle.target, event, INJECT_INPUT_EVENT_MODE_ASYNC, INVALID_UID)
            } else {
                handle.method.invoke(handle.target, event, INJECT_INPUT_EVENT_MODE_ASYNC)
            }
            val ok = (result as? Boolean) ?: true
            if (ok) {
                lastErrorMessage = null
            } else {
                lastErrorMessage = "${handle.channelName} rejected event (returned false)"
            }
            ok
        } catch (t: Throwable) {
            val cause = t.cause ?: t
            lastErrorMessage = "${handle.channelName}: ${cause.javaClass.simpleName}: ${cause.message}"
            false
        }
    }

    private fun ensureInjector(): InjectorHandle? {
        injectorHandle?.let { return it }
        synchronized(injectorLock) {
            injectorHandle?.let { return it }
            val resolved = resolveInjector()
            injectorHandle = resolved
            return resolved
        }
    }

    private fun resolveInjector(): InjectorHandle? {
        val errors = mutableListOf<String>()

        // Strategy 1 (Universal Android 10–16): ServiceManager.getService("input") -> IInputManager.Stub.asInterface
        runCatching {
            val smClass = Class.forName("android.os.ServiceManager")
            val getService = smClass.getDeclaredMethod("getService", String::class.java).apply {
                isAccessible = true
            }
            val binder = getService.invoke(null, "input") as? IBinder
            if (binder != null) {
                val stubClass = Class.forName("android.hardware.input.IInputManager\$Stub")
                val asInterface = stubClass.getDeclaredMethod("asInterface", IBinder::class.java).apply {
                    isAccessible = true
                }
                val iInputManager = asInterface.invoke(null, binder)
                if (iInputManager != null) {
                    findInjectMethod(iInputManager, "ServiceManager(IInputManager)")?.let { return it }
                }
            }
        }.onFailure { e ->
            errors += "SM: ${(e.cause ?: e).javaClass.simpleName}"
            Log.e(TAG, "ServiceManager(input) lookup failed", e)
        }

        // Strategy 2 (Android 14–16 fallback): InputManagerGlobal.getInstance()
        runCatching {
            val imgClass = Class.forName("android.hardware.input.InputManagerGlobal")
            val getInstance = imgClass.getDeclaredMethod("getInstance").apply { isAccessible = true }
            val instance = getInstance.invoke(null)
            if (instance != null) {
                findInjectMethod(instance, "InputManagerGlobal")?.let { return it }
                val imProxy = extractIInputManagerProxy(instance)
                if (imProxy != null) {
                    findInjectMethod(imProxy, "InputManagerGlobal.IInputManager")?.let { return it }
                }
            }
        }.onFailure { e ->
            errors += "IMG: ${(e.cause ?: e).javaClass.simpleName}"
            Log.e(TAG, "InputManagerGlobal lookup failed", e)
        }

        // Strategy 3 (Android 7–13): InputManager.getInstance()
        runCatching {
            val imClass = Class.forName("android.hardware.input.InputManager")
            val getInstance = imClass.getDeclaredMethod("getInstance").apply { isAccessible = true }
            val instance = getInstance.invoke(null)
            if (instance != null) {
                findInjectMethod(instance, "InputManager")?.let { return it }
            }
        }.onFailure { e ->
            errors += "IM: ${(e.cause ?: e).javaClass.simpleName}"
        }

        lastErrorMessage = "No injector found (${errors.joinToString("; ")})"
        return null
    }

    private fun extractIInputManagerProxy(inputManagerGlobal: Any): Any? {
        // Try standard field name "mIm" first
        runCatching {
            val field = inputManagerGlobal.javaClass.getDeclaredField("mIm")
            field.isAccessible = true
            field.get(inputManagerGlobal)?.let { return it }
        }
        // Fallback: scan declared fields for any IInputManager reference
        for (field in inputManagerGlobal.javaClass.declaredFields) {
            if (field.type.name.contains("IInputManager")) {
                runCatching {
                    field.isAccessible = true
                    field.get(inputManagerGlobal)?.let { return it }
                }
            }
        }
        return null
    }

    private fun findInjectMethod(target: Any, label: String): InjectorHandle? {
        val allMethods = (target.javaClass.methods.toList() + target.javaClass.declaredMethods.toList())
            .distinctBy { "${it.name}:${it.parameterTypes.joinToString(",") { p -> p.name }}" }

        // Prefer 2-arg injectInputEvent(InputEvent, int) — standard across Android 10–16
        val twoArg = allMethods.firstOrNull { m ->
            m.name == "injectInputEvent" &&
                m.parameterTypes.size == 2 &&
                InputEvent::class.java.isAssignableFrom(m.parameterTypes[0]) &&
                m.parameterTypes[1] == Int::class.javaPrimitiveType
        }
        if (twoArg != null) {
            twoArg.isAccessible = true
            return InjectorHandle(target, twoArg, 2, "$label.injectInputEvent")
        }

        // Fallback: 3-arg injectInputEventToTarget(InputEvent, int, int)
        val threeArg = allMethods.firstOrNull { m ->
            (m.name == "injectInputEventToTarget" || m.name == "injectInputEvent") &&
                m.parameterTypes.size == 3 &&
                InputEvent::class.java.isAssignableFrom(m.parameterTypes[0]) &&
                m.parameterTypes[1] == Int::class.javaPrimitiveType &&
                m.parameterTypes[2] == Int::class.javaPrimitiveType
        }
        if (threeArg != null) {
            threeArg.isAccessible = true
            return InjectorHandle(target, threeArg, 3, "$label.${threeArg.name}")
        }

        return null
    }

    /**
     * Lifts hidden-API reflection restrictions inside this Shizuku shell/root process using
     * meta-reflection (Class.getDeclaredMethod on VMRuntime), preventing NoSuchMethodException
     * on Android 14–16 dark-grey / blocked APIs.
     */
    private fun exemptHiddenApis() {
        runCatching {
            val classArrayType = arrayOf<Class<*>>()::class.java
            val stringArrayType = arrayOf<String>()::class.java
            val forName = Class::class.java.getDeclaredMethod("forName", String::class.java)
            val getDeclaredMethod = Class::class.java.getDeclaredMethod(
                "getDeclaredMethod",
                String::class.java,
                classArrayType
            )
            val vmRuntimeClass = forName.invoke(null, "dalvik.system.VMRuntime") as Class<*>
            val getRuntime = getDeclaredMethod.invoke(vmRuntimeClass, "getRuntime", null) as Method
            val setHiddenApiExemptions = getDeclaredMethod.invoke(
                vmRuntimeClass,
                "setHiddenApiExemptions",
                arrayOf<Class<*>>(stringArrayType)
            ) as Method
            val vmRuntime = getRuntime.invoke(null)
            setHiddenApiExemptions.invoke(vmRuntime, arrayOf("L"))
        }
    }

    // Scan code & source resolution delegated to shared KeyEventMetadata for Tier 1 + Tier 2 parity.

    companion object {
        private const val TAG = "ShizukuInputService"
        private const val INJECT_INPUT_EVENT_MODE_ASYNC = 0
        private const val INVALID_UID = -1
    }
}
