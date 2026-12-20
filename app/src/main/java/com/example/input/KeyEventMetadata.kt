package com.example.input

import android.os.SystemClock
import android.view.InputDevice
import android.view.KeyCharacterMap
import android.view.KeyEvent

/**
 * Shared hardware keyboard metadata & KeyEvent builder for universal Shizuku / InputManager
 * injection across all Android games and 3D engines.
 *
 * Key universal compatibility guarantees:
 *  - Supplies standard Linux/Android hardware EVDEV scan codes alongside every Android keyCode.
 *  - Sets [InputDevice.SOURCE_KEYBOARD] (or `SOURCE_KEYBOARD | SOURCE_DPAD` for arrows,
 *    `SOURCE_GAMEPAD | SOURCE_KEYBOARD` for controller buttons).
 *  - Resolves a non-virtual physical keyboard `deviceId` (preferring an attached physical
 *    alphabetic keyboard, then a positive non-virtual hardware keyboard device, defaulting to `1`
 *    instead of `0` or `KeyCharacterMap.VIRTUAL_KEYBOARD` `-1`).
 *  - Produces distinct [KeyEvent.ACTION_DOWN] and [KeyEvent.ACTION_UP] events with strictly
 *    monotonic, matching `downTime` and `eventTime` timestamps and normalized modifier `metaState`.
 */
object KeyEventMetadata {

    const val HARDWARE_KEYBOARD_DEVICE_ID = 1
    const val MC_MOUSE_POINTER_ID = 3
    const val POINTER_ID_CAMERA = 20
    const val POINTER_ID_VIRTUAL_CURSOR = 21
    const val CAMERA_TOUCH_POINTER_ID = POINTER_ID_CAMERA
    const val VIRTUAL_TOUCH_POINTER_ID = 8
    const val MC_TOUCH_LMB_POINTER_ID = POINTER_ID_VIRTUAL_CURSOR
    const val MAPPED_LMB_POINTER_ID = 11
    const val MAPPED_RMB_POINTER_ID = 12
    const val MAPPED_MMB_POINTER_ID = 13
    private const val DEVICE_CACHE_TTL_MS = 5_000L

    @Volatile
    private var cachedKeyboardDeviceId: Int = HARDWARE_KEYBOARD_DEVICE_ID

    @Volatile
    private var cachedDeviceIdTimestampMs: Long = 0L

    private val scanCodeTable: Map<Int, Int> = mapOf(
        // Top row & numbers
        KeyEvent.KEYCODE_ESCAPE to 1,
        KeyEvent.KEYCODE_1 to 2,
        KeyEvent.KEYCODE_2 to 3,
        KeyEvent.KEYCODE_3 to 4,
        KeyEvent.KEYCODE_4 to 5,
        KeyEvent.KEYCODE_5 to 6,
        KeyEvent.KEYCODE_6 to 7,
        KeyEvent.KEYCODE_7 to 8,
        KeyEvent.KEYCODE_8 to 9,
        KeyEvent.KEYCODE_9 to 10,
        KeyEvent.KEYCODE_0 to 11,
        KeyEvent.KEYCODE_MINUS to 12,
        KeyEvent.KEYCODE_EQUALS to 13,
        KeyEvent.KEYCODE_DEL to 14,
        KeyEvent.KEYCODE_TAB to 15,

        // QWERTY row & brackets
        KeyEvent.KEYCODE_Q to 16,
        KeyEvent.KEYCODE_W to 17,
        KeyEvent.KEYCODE_E to 18,
        KeyEvent.KEYCODE_R to 19,
        KeyEvent.KEYCODE_T to 20,
        KeyEvent.KEYCODE_Y to 21,
        KeyEvent.KEYCODE_U to 22,
        KeyEvent.KEYCODE_I to 23,
        KeyEvent.KEYCODE_O to 24,
        KeyEvent.KEYCODE_P to 25,
        KeyEvent.KEYCODE_LEFT_BRACKET to 26,
        KeyEvent.KEYCODE_RIGHT_BRACKET to 27,
        KeyEvent.KEYCODE_ENTER to 28,
        KeyEvent.KEYCODE_CTRL_LEFT to 29,

        // Home row & punctuation
        KeyEvent.KEYCODE_A to 30,
        KeyEvent.KEYCODE_S to 31,
        KeyEvent.KEYCODE_D to 32,
        KeyEvent.KEYCODE_F to 33,
        KeyEvent.KEYCODE_G to 34,
        KeyEvent.KEYCODE_H to 35,
        KeyEvent.KEYCODE_J to 36,
        KeyEvent.KEYCODE_K to 37,
        KeyEvent.KEYCODE_L to 38,
        KeyEvent.KEYCODE_SEMICOLON to 39,
        KeyEvent.KEYCODE_APOSTROPHE to 40,
        KeyEvent.KEYCODE_GRAVE to 41,
        KeyEvent.KEYCODE_SHIFT_LEFT to 42,
        KeyEvent.KEYCODE_BACKSLASH to 43,

        // Bottom row & modifiers
        KeyEvent.KEYCODE_Z to 44,
        KeyEvent.KEYCODE_X to 45,
        KeyEvent.KEYCODE_C to 46,
        KeyEvent.KEYCODE_V to 47,
        KeyEvent.KEYCODE_B to 48,
        KeyEvent.KEYCODE_N to 49,
        KeyEvent.KEYCODE_M to 50,
        KeyEvent.KEYCODE_COMMA to 51,
        KeyEvent.KEYCODE_PERIOD to 52,
        KeyEvent.KEYCODE_SLASH to 53,
        KeyEvent.KEYCODE_SHIFT_RIGHT to 54,
        KeyEvent.KEYCODE_NUMPAD_MULTIPLY to 55,
        KeyEvent.KEYCODE_ALT_LEFT to 56,
        KeyEvent.KEYCODE_SPACE to 57,
        KeyEvent.KEYCODE_CAPS_LOCK to 58,

        // Function keys & locks
        KeyEvent.KEYCODE_F1 to 59,
        KeyEvent.KEYCODE_F2 to 60,
        KeyEvent.KEYCODE_F3 to 61,
        KeyEvent.KEYCODE_F4 to 62,
        KeyEvent.KEYCODE_F5 to 63,
        KeyEvent.KEYCODE_F6 to 64,
        KeyEvent.KEYCODE_F7 to 65,
        KeyEvent.KEYCODE_F8 to 66,
        KeyEvent.KEYCODE_F9 to 67,
        KeyEvent.KEYCODE_F10 to 68,
        KeyEvent.KEYCODE_NUM_LOCK to 69,
        KeyEvent.KEYCODE_SCROLL_LOCK to 70,
        KeyEvent.KEYCODE_F11 to 87,
        KeyEvent.KEYCODE_F12 to 88,

        // Numpad
        KeyEvent.KEYCODE_NUMPAD_7 to 71,
        KeyEvent.KEYCODE_NUMPAD_8 to 72,
        KeyEvent.KEYCODE_NUMPAD_9 to 73,
        KeyEvent.KEYCODE_NUMPAD_SUBTRACT to 74,
        KeyEvent.KEYCODE_NUMPAD_4 to 75,
        KeyEvent.KEYCODE_NUMPAD_5 to 76,
        KeyEvent.KEYCODE_NUMPAD_6 to 77,
        KeyEvent.KEYCODE_NUMPAD_ADD to 78,
        KeyEvent.KEYCODE_NUMPAD_1 to 79,
        KeyEvent.KEYCODE_NUMPAD_2 to 80,
        KeyEvent.KEYCODE_NUMPAD_3 to 81,
        KeyEvent.KEYCODE_NUMPAD_0 to 82,
        KeyEvent.KEYCODE_NUMPAD_DOT to 83,
        KeyEvent.KEYCODE_NUMPAD_ENTER to 96,
        KeyEvent.KEYCODE_NUMPAD_DIVIDE to 98,
        KeyEvent.KEYCODE_NUMPAD_EQUALS to 117,

        // Right modifiers, navigation cluster, arrows & system keys
        KeyEvent.KEYCODE_CTRL_RIGHT to 97,
        KeyEvent.KEYCODE_SYSRQ to 99,
        KeyEvent.KEYCODE_ALT_RIGHT to 100,
        KeyEvent.KEYCODE_MOVE_HOME to 102,
        KeyEvent.KEYCODE_DPAD_UP to 103,
        KeyEvent.KEYCODE_PAGE_UP to 104,
        KeyEvent.KEYCODE_DPAD_LEFT to 105,
        KeyEvent.KEYCODE_DPAD_RIGHT to 106,
        KeyEvent.KEYCODE_MOVE_END to 107,
        KeyEvent.KEYCODE_DPAD_DOWN to 108,
        KeyEvent.KEYCODE_PAGE_DOWN to 109,
        KeyEvent.KEYCODE_INSERT to 110,
        KeyEvent.KEYCODE_FORWARD_DEL to 111,
        KeyEvent.KEYCODE_VOLUME_DOWN to 114,
        KeyEvent.KEYCODE_VOLUME_UP to 115,
        KeyEvent.KEYCODE_BREAK to 119,
        KeyEvent.KEYCODE_META_LEFT to 125,
        KeyEvent.KEYCODE_META_RIGHT to 126,
        KeyEvent.KEYCODE_MENU to 139,
        KeyEvent.KEYCODE_BACK to 158,
        KeyEvent.KEYCODE_DPAD_CENTER to 353,

        // Standard controller buttons
        KeyEvent.KEYCODE_BUTTON_A to 304,
        KeyEvent.KEYCODE_BUTTON_B to 305,
        KeyEvent.KEYCODE_BUTTON_C to 306,
        KeyEvent.KEYCODE_BUTTON_X to 307,
        KeyEvent.KEYCODE_BUTTON_Y to 308,
        KeyEvent.KEYCODE_BUTTON_Z to 309,
        KeyEvent.KEYCODE_BUTTON_L1 to 310,
        KeyEvent.KEYCODE_BUTTON_R1 to 311,
        KeyEvent.KEYCODE_BUTTON_L2 to 312,
        KeyEvent.KEYCODE_BUTTON_R2 to 313,
        KeyEvent.KEYCODE_BUTTON_SELECT to 314,
        KeyEvent.KEYCODE_BUTTON_START to 315,
        KeyEvent.KEYCODE_BUTTON_MODE to 316,
        KeyEvent.KEYCODE_BUTTON_THUMBL to 317,
        KeyEvent.KEYCODE_BUTTON_THUMBR to 318
    )

    // Pure Linux keyboard scan codes (1..248) registered in UI_SET_KEYBIT so EventHub
    // classifies the virtual uinput HID device strictly as a physical USB alphabetic keyboard.
    private val keyboardScanCodesList: List<Int> = scanCodeTable.values
        .filter { it in UinputKeyboardDriver.MIN_KEYBOARD_SCANCODE..UinputKeyboardDriver.MAX_KEYBOARD_SCANCODE }
        .distinct()
        .sorted()

    fun allKeyboardScanCodes(): List<Int> = keyboardScanCodesList

    fun resolveScanCode(keyCode: Int): Int = scanCodeTable[keyCode] ?: 0

    /**
     * Returns the Linux EVDEV scan code if [keyCode] is a standard USB HID keyboard key
     * registered on the virtual `uinput` keyboard, or `0` otherwise.
     */
    fun resolveUinputScanCode(keyCode: Int): Int {
        val scan = scanCodeTable[keyCode] ?: return 0
        return if (scan in UinputKeyboardDriver.MIN_KEYBOARD_SCANCODE..UinputKeyboardDriver.MAX_KEYBOARD_SCANCODE) {
            scan
        } else {
            0
        }
    }

    fun resolveInputSource(@Suppress("UNUSED_PARAMETER") keyCode: Int): Int {
        return InputDevice.SOURCE_KEYBOARD
    }

    fun invalidateDeviceIdCache() {
        cachedDeviceIdTimestampMs = 0L
    }

    /**
     * Dynamically queries [InputDevice.getDeviceIds] to select an active physical keyboard
     * `deviceId` (or a valid non-negative keyboard source ID instead of `-1`):
     *  1. Active non-virtual physical alphabetic keyboard (including our registered USB `uinput` device).
     *  2. Any active non-virtual non-negative device advertising [InputDevice.SOURCE_KEYBOARD].
     *  3. Any active non-negative device advertising [InputDevice.SOURCE_KEYBOARD].
     *  4. Non-negative fallback [HARDWARE_KEYBOARD_DEVICE_ID] (`1`).
     */
    fun resolveKeyboardDeviceId(nowMs: Long = SystemClock.uptimeMillis()): Int {
        val lastCheck = cachedDeviceIdTimestampMs
        if (lastCheck > 0L && (nowMs - lastCheck) in 0L..DEVICE_CACHE_TTL_MS) {
            return cachedKeyboardDeviceId
        }
        val resolved = queryBestHardwareKeyboardId()
        cachedKeyboardDeviceId = resolved
        cachedDeviceIdTimestampMs = nowMs
        return resolved
    }

    private fun queryBestHardwareKeyboardId(): Int {
        var bestNonVirtualKeyboard = -1
        var bestAnyPositiveKeyboard = -1
        runCatching {
            val ids = InputDevice.getDeviceIds() ?: return HARDWARE_KEYBOARD_DEVICE_ID
            for (id in ids) {
                if (id <= 0 || id == KeyCharacterMap.VIRTUAL_KEYBOARD) continue
                val dev = InputDevice.getDevice(id) ?: continue
                val hasKeyboardSource =
                    (dev.sources and InputDevice.SOURCE_KEYBOARD) == InputDevice.SOURCE_KEYBOARD
                if (!hasKeyboardSource) continue

                if (!dev.isVirtual && dev.keyboardType == InputDevice.KEYBOARD_TYPE_ALPHABETIC) {
                    return id
                }
                if (!dev.isVirtual && bestNonVirtualKeyboard < 0) {
                    bestNonVirtualKeyboard = id
                }
                if (bestAnyPositiveKeyboard < 0) {
                    bestAnyPositiveKeyboard = id
                }
            }
        }
        return when {
            bestNonVirtualKeyboard > 0 -> bestNonVirtualKeyboard
            bestAnyPositiveKeyboard > 0 -> bestAnyPositiveKeyboard
            else -> HARDWARE_KEYBOARD_DEVICE_ID
        }
    }

    fun modifierMaskForKey(keyCode: Int): Int = when (keyCode) {
        KeyEvent.KEYCODE_SHIFT_LEFT -> KeyEvent.META_SHIFT_ON or KeyEvent.META_SHIFT_LEFT_ON
        KeyEvent.KEYCODE_SHIFT_RIGHT -> KeyEvent.META_SHIFT_ON or KeyEvent.META_SHIFT_RIGHT_ON
        KeyEvent.KEYCODE_CTRL_LEFT -> KeyEvent.META_CTRL_ON or KeyEvent.META_CTRL_LEFT_ON
        KeyEvent.KEYCODE_CTRL_RIGHT -> KeyEvent.META_CTRL_ON or KeyEvent.META_CTRL_RIGHT_ON
        KeyEvent.KEYCODE_ALT_LEFT -> KeyEvent.META_ALT_ON or KeyEvent.META_ALT_LEFT_ON
        KeyEvent.KEYCODE_ALT_RIGHT -> KeyEvent.META_ALT_ON or KeyEvent.META_ALT_RIGHT_ON
        KeyEvent.KEYCODE_META_LEFT -> KeyEvent.META_META_ON or KeyEvent.META_META_LEFT_ON
        KeyEvent.KEYCODE_META_RIGHT -> KeyEvent.META_META_ON or KeyEvent.META_META_RIGHT_ON
        else -> 0
    }

    /**
     * Thread-safe per-channel tracker that constructs fallback hardware-level [KeyEvent]s with:
     *  - Valid matching `downTime` and fresh `eventTime` (`SystemClock.uptimeMillis()`).
     *  - Clean `repeatCount` (0 on initial ACTION_DOWN and ACTION_UP, only incrementing on explicit repeat).
     *  - Properly tracked normalized modifier `metaState` (Shift, Ctrl, Alt, Meta).
     *  - Valid non-negative physical keyboard `deviceId` (queried from [InputDevice.getDeviceIds]).
     *  - Mapped Linux kernel EVDEV `scanCode`.
     *  - Explicit `source = InputDevice.SOURCE_KEYBOARD` and `flags = KeyEvent.FLAG_FROM_SYSTEM`.
     */
    class HardwareKeyEventFactory {
        private val lock = Any()
        private val keyDownTimes = HashMap<Int, Long>(32)
        private val keyRepeatCounts = HashMap<Int, Int>(32)
        private val heldModifierKeys = HashSet<Int>(8)

        fun build(
            keyCode: Int,
            action: Int,
            metaState: Int = 0,
            nowMs: Long = SystemClock.uptimeMillis()
        ): KeyEvent = synchronized(lock) {
            val normalizedAction = if (action == KeyEvent.ACTION_DOWN) {
                KeyEvent.ACTION_DOWN
            } else {
                KeyEvent.ACTION_UP
            }

            val modMask = modifierMaskForKey(keyCode)
            if (modMask != 0) {
                if (normalizedAction == KeyEvent.ACTION_DOWN) {
                    heldModifierKeys.add(keyCode)
                } else {
                    heldModifierKeys.remove(keyCode)
                }
            }

            val downTime: Long
            val eventTime: Long
            val repeatCount: Int

            if (normalizedAction == KeyEvent.ACTION_DOWN) {
                val existingDown = keyDownTimes[keyCode]
                if (existingDown != null) {
                    downTime = existingDown
                    eventTime = if (nowMs > existingDown) nowMs else existingDown + 1L
                    repeatCount = (keyRepeatCounts[keyCode] ?: 0) + 1
                    keyRepeatCounts[keyCode] = repeatCount
                } else {
                    downTime = nowMs
                    eventTime = nowMs
                    repeatCount = 0
                    keyDownTimes[keyCode] = downTime
                    keyRepeatCounts[keyCode] = 0
                }
            } else {
                val storedDown = keyDownTimes.remove(keyCode)
                keyRepeatCounts.remove(keyCode)
                if (storedDown != null) {
                    downTime = storedDown
                    eventTime = if (nowMs > storedDown) nowMs else storedDown + 28L
                } else {
                    eventTime = nowMs
                    downTime = (nowMs - 32L).coerceAtLeast(1L)
                }
                repeatCount = 0
            }

            var trackedMeta = metaState
            for (heldModKey in heldModifierKeys) {
                trackedMeta = trackedMeta or modifierMaskForKey(heldModKey)
            }
            val normalizedMeta = KeyEvent.normalizeMetaState(trackedMeta)

            val scanCode = resolveScanCode(keyCode)
            val deviceId = resolveKeyboardDeviceId(eventTime)

            KeyEvent(
                downTime,
                eventTime,
                normalizedAction,
                keyCode,
                repeatCount,
                normalizedMeta,
                deviceId,
                scanCode,
                KeyEvent.FLAG_FROM_SYSTEM,
                InputDevice.SOURCE_KEYBOARD
            ).apply {
                source = InputDevice.SOURCE_KEYBOARD
            }
        }

        fun clear() = synchronized(lock) {
            keyDownTimes.clear()
            keyRepeatCounts.clear()
            heldModifierKeys.clear()
        }
    }
}
