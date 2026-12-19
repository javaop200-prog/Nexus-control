package com.example.model

import android.view.KeyEvent

enum class KeyCategory(val displayName: String) {
    ALPHANUMERIC("Alphanumeric"),
    FUNCTION("Function"),
    MODIFIERS_SYSTEM("Modifiers & System"),
    NAVIGATION("Navigation"),
    SYMBOLS("Symbols"),
    NUMPAD("Numpad"),
    MOUSE("Mouse")
}

data class KeyMappingEntry(
    val code: Int,
    val label: String,
    val shortLabel: String,
    val category: KeyCategory,
    val detail: String
)

object KeyMappingCatalog {

    val allKeys: List<KeyMappingEntry> = buildList {
        // Alphanumeric A-Z
        for (i in 0 until 26) {
            val ch = ('A' + i).toString()
            val code = KeyEvent.KEYCODE_A + i
            add(KeyMappingEntry(code, ch, ch, KeyCategory.ALPHANUMERIC, "KEYCODE_$ch ($code)"))
        }
        // Alphanumeric 0-9
        for (i in 0..9) {
            val ch = i.toString()
            val code = KeyEvent.KEYCODE_0 + i
            add(KeyMappingEntry(code, ch, ch, KeyCategory.ALPHANUMERIC, "KEYCODE_$ch ($code)"))
        }

        // Function Keys F1-F12
        for (i in 1..12) {
            val code = KeyEvent.KEYCODE_F1 + (i - 1)
            add(KeyMappingEntry(code, "F$i", "F$i", KeyCategory.FUNCTION, "KEYCODE_F$i ($code)"))
        }

        // Modifiers & System
        add(KeyMappingEntry(KeyEvent.KEYCODE_SHIFT_LEFT, "Left Shift", "LShift", KeyCategory.MODIFIERS_SYSTEM, "KEYCODE_SHIFT_LEFT (${KeyEvent.KEYCODE_SHIFT_LEFT})"))
        add(KeyMappingEntry(KeyEvent.KEYCODE_SHIFT_RIGHT, "Right Shift", "RShift", KeyCategory.MODIFIERS_SYSTEM, "KEYCODE_SHIFT_RIGHT (${KeyEvent.KEYCODE_SHIFT_RIGHT})"))
        add(KeyMappingEntry(KeyEvent.KEYCODE_CTRL_LEFT, "Left Ctrl", "LCtrl", KeyCategory.MODIFIERS_SYSTEM, "KEYCODE_CTRL_LEFT (${KeyEvent.KEYCODE_CTRL_LEFT})"))
        add(KeyMappingEntry(KeyEvent.KEYCODE_CTRL_RIGHT, "Right Ctrl", "RCtrl", KeyCategory.MODIFIERS_SYSTEM, "KEYCODE_CTRL_RIGHT (${KeyEvent.KEYCODE_CTRL_RIGHT})"))
        add(KeyMappingEntry(KeyEvent.KEYCODE_ALT_LEFT, "Left Alt", "LAlt", KeyCategory.MODIFIERS_SYSTEM, "KEYCODE_ALT_LEFT (${KeyEvent.KEYCODE_ALT_LEFT})"))
        add(KeyMappingEntry(KeyEvent.KEYCODE_ALT_RIGHT, "Right Alt", "RAlt", KeyCategory.MODIFIERS_SYSTEM, "KEYCODE_ALT_RIGHT (${KeyEvent.KEYCODE_ALT_RIGHT})"))
        add(KeyMappingEntry(KeyEvent.KEYCODE_TAB, "Tab", "Tab", KeyCategory.MODIFIERS_SYSTEM, "KEYCODE_TAB (${KeyEvent.KEYCODE_TAB})"))
        add(KeyMappingEntry(KeyEvent.KEYCODE_CAPS_LOCK, "Caps Lock", "Caps", KeyCategory.MODIFIERS_SYSTEM, "KEYCODE_CAPS_LOCK (${KeyEvent.KEYCODE_CAPS_LOCK})"))
        add(KeyMappingEntry(KeyEvent.KEYCODE_ESCAPE, "Esc", "Esc", KeyCategory.MODIFIERS_SYSTEM, "KEYCODE_ESCAPE (${KeyEvent.KEYCODE_ESCAPE})"))
        add(KeyMappingEntry(KeyEvent.KEYCODE_ENTER, "Enter", "Enter", KeyCategory.MODIFIERS_SYSTEM, "KEYCODE_ENTER (${KeyEvent.KEYCODE_ENTER})"))
        add(KeyMappingEntry(KeyEvent.KEYCODE_DEL, "Backspace", "Bksp", KeyCategory.MODIFIERS_SYSTEM, "KEYCODE_DEL (${KeyEvent.KEYCODE_DEL})"))
        add(KeyMappingEntry(KeyEvent.KEYCODE_SPACE, "Space", "Space", KeyCategory.MODIFIERS_SYSTEM, "KEYCODE_SPACE (${KeyEvent.KEYCODE_SPACE})"))
        add(KeyMappingEntry(KeyEvent.KEYCODE_FORWARD_DEL, "Delete", "Del", KeyCategory.MODIFIERS_SYSTEM, "KEYCODE_FORWARD_DEL (${KeyEvent.KEYCODE_FORWARD_DEL})"))
        add(KeyMappingEntry(KeyEvent.KEYCODE_INSERT, "Insert", "Ins", KeyCategory.MODIFIERS_SYSTEM, "KEYCODE_INSERT (${KeyEvent.KEYCODE_INSERT})"))

        // Navigation
        add(KeyMappingEntry(KeyEvent.KEYCODE_DPAD_UP, "Up Arrow", "Up", KeyCategory.NAVIGATION, "KEYCODE_DPAD_UP (${KeyEvent.KEYCODE_DPAD_UP})"))
        add(KeyMappingEntry(KeyEvent.KEYCODE_DPAD_DOWN, "Down Arrow", "Down", KeyCategory.NAVIGATION, "KEYCODE_DPAD_DOWN (${KeyEvent.KEYCODE_DPAD_DOWN})"))
        add(KeyMappingEntry(KeyEvent.KEYCODE_DPAD_LEFT, "Left Arrow", "Left", KeyCategory.NAVIGATION, "KEYCODE_DPAD_LEFT (${KeyEvent.KEYCODE_DPAD_LEFT})"))
        add(KeyMappingEntry(KeyEvent.KEYCODE_DPAD_RIGHT, "Right Arrow", "Right", KeyCategory.NAVIGATION, "KEYCODE_DPAD_RIGHT (${KeyEvent.KEYCODE_DPAD_RIGHT})"))
        add(KeyMappingEntry(KeyEvent.KEYCODE_MOVE_HOME, "Home", "Home", KeyCategory.NAVIGATION, "KEYCODE_MOVE_HOME (${KeyEvent.KEYCODE_MOVE_HOME})"))
        add(KeyMappingEntry(KeyEvent.KEYCODE_MOVE_END, "End", "End", KeyCategory.NAVIGATION, "KEYCODE_MOVE_END (${KeyEvent.KEYCODE_MOVE_END})"))
        add(KeyMappingEntry(KeyEvent.KEYCODE_PAGE_UP, "Page Up", "PgUp", KeyCategory.NAVIGATION, "KEYCODE_PAGE_UP (${KeyEvent.KEYCODE_PAGE_UP})"))
        add(KeyMappingEntry(KeyEvent.KEYCODE_PAGE_DOWN, "Page Down", "PgDn", KeyCategory.NAVIGATION, "KEYCODE_PAGE_DOWN (${KeyEvent.KEYCODE_PAGE_DOWN})"))

        // Symbols & Punctuation
        add(KeyMappingEntry(KeyEvent.KEYCODE_MINUS, "Minus (-)", "-", KeyCategory.SYMBOLS, "KEYCODE_MINUS (${KeyEvent.KEYCODE_MINUS})"))
        add(KeyMappingEntry(KeyEvent.KEYCODE_EQUALS, "Equals (=)", "=", KeyCategory.SYMBOLS, "KEYCODE_EQUALS (${KeyEvent.KEYCODE_EQUALS})"))
        add(KeyMappingEntry(KeyEvent.KEYCODE_LEFT_BRACKET, "Left Bracket ([)", "[", KeyCategory.SYMBOLS, "KEYCODE_LEFT_BRACKET (${KeyEvent.KEYCODE_LEFT_BRACKET})"))
        add(KeyMappingEntry(KeyEvent.KEYCODE_RIGHT_BRACKET, "Right Bracket (])", "]", KeyCategory.SYMBOLS, "KEYCODE_RIGHT_BRACKET (${KeyEvent.KEYCODE_RIGHT_BRACKET})"))
        add(KeyMappingEntry(KeyEvent.KEYCODE_BACKSLASH, "Backslash (\\)", "\\", KeyCategory.SYMBOLS, "KEYCODE_BACKSLASH (${KeyEvent.KEYCODE_BACKSLASH})"))
        add(KeyMappingEntry(KeyEvent.KEYCODE_SEMICOLON, "Semicolon (;)", ";", KeyCategory.SYMBOLS, "KEYCODE_SEMICOLON (${KeyEvent.KEYCODE_SEMICOLON})"))
        add(KeyMappingEntry(KeyEvent.KEYCODE_APOSTROPHE, "Apostrophe (')", "'", KeyCategory.SYMBOLS, "KEYCODE_APOSTROPHE (${KeyEvent.KEYCODE_APOSTROPHE})"))
        add(KeyMappingEntry(KeyEvent.KEYCODE_COMMA, "Comma (,)", ",", KeyCategory.SYMBOLS, "KEYCODE_COMMA (${KeyEvent.KEYCODE_COMMA})"))
        add(KeyMappingEntry(KeyEvent.KEYCODE_PERIOD, "Period (.)", ".", KeyCategory.SYMBOLS, "KEYCODE_PERIOD (${KeyEvent.KEYCODE_PERIOD})"))
        add(KeyMappingEntry(KeyEvent.KEYCODE_SLASH, "Slash (/)", "/", KeyCategory.SYMBOLS, "KEYCODE_SLASH (${KeyEvent.KEYCODE_SLASH})"))
        add(KeyMappingEntry(KeyEvent.KEYCODE_GRAVE, "Grave / Backtick (`)", "`", KeyCategory.SYMBOLS, "KEYCODE_GRAVE (${KeyEvent.KEYCODE_GRAVE})"))

        // Numpad Keys
        for (i in 0..9) {
            val code = KeyEvent.KEYCODE_NUMPAD_0 + i
            add(KeyMappingEntry(code, "Numpad $i", "Num$i", KeyCategory.NUMPAD, "KEYCODE_NUMPAD_$i ($code)"))
        }
        add(KeyMappingEntry(KeyEvent.KEYCODE_NUM_LOCK, "Num Lock", "NumLk", KeyCategory.NUMPAD, "KEYCODE_NUM_LOCK (${KeyEvent.KEYCODE_NUM_LOCK})"))
        add(KeyMappingEntry(KeyEvent.KEYCODE_NUMPAD_ADD, "Numpad +", "Num+", KeyCategory.NUMPAD, "KEYCODE_NUMPAD_ADD (${KeyEvent.KEYCODE_NUMPAD_ADD})"))
        add(KeyMappingEntry(KeyEvent.KEYCODE_NUMPAD_SUBTRACT, "Numpad -", "Num-", KeyCategory.NUMPAD, "KEYCODE_NUMPAD_SUBTRACT (${KeyEvent.KEYCODE_NUMPAD_SUBTRACT})"))
        add(KeyMappingEntry(KeyEvent.KEYCODE_NUMPAD_MULTIPLY, "Numpad *", "Num*", KeyCategory.NUMPAD, "KEYCODE_NUMPAD_MULTIPLY (${KeyEvent.KEYCODE_NUMPAD_MULTIPLY})"))
        add(KeyMappingEntry(KeyEvent.KEYCODE_NUMPAD_DIVIDE, "Numpad /", "Num/", KeyCategory.NUMPAD, "KEYCODE_NUMPAD_DIVIDE (${KeyEvent.KEYCODE_NUMPAD_DIVIDE})"))
        add(KeyMappingEntry(KeyEvent.KEYCODE_NUMPAD_ENTER, "Numpad Enter", "NumEnt", KeyCategory.NUMPAD, "KEYCODE_NUMPAD_ENTER (${KeyEvent.KEYCODE_NUMPAD_ENTER})"))

        // Mouse Controls
        add(KeyMappingEntry(MouseKeyCodes.MOUSE_LMB, "LMB (Primary Click)", "LMB", KeyCategory.MOUSE, "MotionEvent.BUTTON_PRIMARY"))
        add(KeyMappingEntry(MouseKeyCodes.MOUSE_RMB, "RMB (Secondary Click)", "RMB", KeyCategory.MOUSE, "MotionEvent.BUTTON_SECONDARY"))
        add(KeyMappingEntry(MouseKeyCodes.MOUSE_MMB, "MMB (Middle Click)", "MMB", KeyCategory.MOUSE, "MotionEvent.BUTTON_TERTIARY"))
        add(KeyMappingEntry(MouseKeyCodes.MOUSE_SCROLL_UP, "Scroll Up", "Scr+", KeyCategory.MOUSE, "MotionEvent.AXIS_VSCROLL (+1)"))
        add(KeyMappingEntry(MouseKeyCodes.MOUSE_SCROLL_DOWN, "Scroll Down", "Scr-", KeyCategory.MOUSE, "MotionEvent.AXIS_VSCROLL (-1)"))
        add(KeyMappingEntry(MouseKeyCodes.TOGGLE_VIRTUAL_CURSOR, "Toggle Mouse Cursor", "Mouse", KeyCategory.MOUSE, "Show/Hide Virtual Mouse Cursor"))
    }

    private val byCode: Map<Int, KeyMappingEntry> = allKeys.associateBy { it.code }

    fun findByCode(code: Int): KeyMappingEntry? = byCode[code]

    fun resolveLabel(code: Int): String {
        if (code == MouseKeyCodes.KEY_NONE) return "Unbound"
        byCode[code]?.let { return "${it.label} [${it.shortLabel}]" }
        val raw = runCatching { KeyEvent.keyCodeToString(code) }.getOrDefault("KEYCODE_$code")
        return "$raw ($code)"
    }

    fun resolveShortLabel(code: Int): String {
        if (code == MouseKeyCodes.KEY_NONE) return "NONE"
        byCode[code]?.let { return it.shortLabel }
        return runCatching {
            KeyEvent.keyCodeToString(code).removePrefix("KEYCODE_")
        }.getOrDefault("K$code")
    }
}
