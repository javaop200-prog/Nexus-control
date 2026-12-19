package com.example.data

import android.view.KeyEvent
import com.example.model.ControlProfile
import com.example.model.ControlType
import com.example.model.DrawerOrientation
import com.example.model.MouseKeyCodes
import com.example.model.OverlayControl

object StarterProfiles {

    fun all(): List<ControlProfile> = listOf(
        defaultProfile(),
        pvpProfile(),
        speedbridgeProfile(),
        survivalProfile()
    )

    private fun hotbarButtons(
        count: Int = 9,
        startXExprPrefix: String = "(\$screen_width - 414) * 0.5",
        buttonSize: Float = 44f,
        gap: Float = 2f
    ): List<OverlayControl> {
        return (1..count).map { slot ->
            val offset = (slot - 1) * (buttonSize + gap)
            val xExpr = if (offset == 0f) startXExprPrefix else "$startXExprPrefix + ${offset.toInt()}"
            OverlayControl(
                id = "hotbar_$slot",
                type = ControlType.BUTTON,
                name = slot.toString(),
                keyCode = KeyEvent.KEYCODE_0 + slot,
                xExpression = xExpr,
                yExpression = "\$screen_height - \$height - 8",
                widthDp = buttonSize,
                heightDp = buttonSize,
                opacity = 85,
                bgArgb = "#4D000000",
                strokeArgb = "#CCFFFFFF",
                swipeable = true,
                cornerRadiusDp = 6f
            )
        }
    }

    fun defaultProfile(): ControlProfile {
        val controls = mutableListOf(
            OverlayControl(
                id = "def_joy",
                type = ControlType.JOYSTICK,
                name = "WASD",
                keyCode = KeyEvent.KEYCODE_W,
                xExpression = "24",
                yExpression = "\$screen_height - \$height - 34",
                widthDp = 128f,
                heightDp = 128f,
                opacity = 85,
                bgArgb = "#5918181A",
                strokeArgb = "#CCB4B4BA",
                autoSprint = true,
                sprintKeyCode = KeyEvent.KEYCODE_CTRL_LEFT,
                deadzone = 0.22f
            ),
            OverlayControl(
                id = "def_shift",
                type = ControlType.BUTTON,
                name = "Shift",
                keyCode = KeyEvent.KEYCODE_SHIFT_LEFT,
                xExpression = "164",
                yExpression = "\$screen_height - \$height - 28",
                widthDp = 56f,
                heightDp = 50f,
                opacity = 85,
                bgArgb = "#4D000000",
                strokeArgb = "#FFFFFFFF",
                isToggle = true
            ),
            OverlayControl(
                id = "def_jump",
                type = ControlType.BUTTON,
                name = "Jump",
                keyCode = KeyEvent.KEYCODE_SPACE,
                xExpression = "\$screen_width - \$width - 26",
                yExpression = "\$screen_height - \$height - 30",
                widthDp = 68f,
                heightDp = 64f,
                opacity = 88,
                bgArgb = "#4D000000",
                strokeArgb = "#FFFFFFFF"
            ),
            OverlayControl(
                id = "def_pri",
                type = ControlType.BUTTON,
                name = "PRI",
                keyCode = MouseKeyCodes.MOUSE_LMB,
                xExpression = "\$screen_width - \$width - 104",
                yExpression = "\$screen_height - \$height - 96",
                widthDp = 62f,
                heightDp = 58f,
                opacity = 90,
                bgArgb = "#59000000",
                strokeArgb = "#FFE5E5EA",
                swipeable = true
            ),
            OverlayControl(
                id = "def_sec",
                type = ControlType.BUTTON,
                name = "SEC",
                keyCode = MouseKeyCodes.MOUSE_RMB,
                xExpression = "\$screen_width - \$width - 26",
                yExpression = "\$screen_height - \$height - 106",
                widthDp = 64f,
                heightDp = 58f,
                opacity = 90,
                bgArgb = "#59000000",
                strokeArgb = "#FFD1D1D6",
                swipeable = true
            ),
            OverlayControl(
                id = "def_inv",
                type = ControlType.BUTTON,
                name = "Inv",
                keyCode = KeyEvent.KEYCODE_E,
                xExpression = "\$screen_width - \$width - 104",
                yExpression = "\$screen_height - \$height - 28",
                widthDp = 56f,
                heightDp = 50f,
                opacity = 85,
                bgArgb = "#4D000000",
                strokeArgb = "#FFFFFFFF"
            ),
            OverlayControl(
                id = "def_drop",
                type = ControlType.BUTTON,
                name = "Q",
                keyCode = KeyEvent.KEYCODE_Q,
                xExpression = "24",
                yExpression = "68",
                widthDp = 46f,
                heightDp = 44f,
                opacity = 80,
                bgArgb = "#4D000000",
                strokeArgb = "#CCFFFFFF"
            ),
            OverlayControl(
                id = "def_chat",
                type = ControlType.BUTTON,
                name = "Chat",
                keyCode = KeyEvent.KEYCODE_T,
                xExpression = "78",
                yExpression = "68",
                widthDp = 54f,
                heightDp = 44f,
                opacity = 80,
                bgArgb = "#4D000000",
                strokeArgb = "#CCFFFFFF"
            ),
            OverlayControl(
                id = "def_drawer_gui",
                type = ControlType.DRAWER,
                name = "GUI",
                keyCode = KeyEvent.KEYCODE_F1,
                xExpression = "\$screen_width - \$width - 24",
                yExpression = "64",
                widthDp = 56f,
                heightDp = 44f,
                opacity = 90,
                bgArgb = "#66000000",
                strokeArgb = "#FFE5E5EA",
                drawerOrientation = DrawerOrientation.VERTICAL,
                children = listOf(
                    OverlayControl(
                        id = "def_gui_f1",
                        type = ControlType.BUTTON,
                        name = "F1",
                        keyCode = KeyEvent.KEYCODE_F1,
                        widthDp = 56f,
                        heightDp = 40f,
                        bgArgb = "#59000000",
                        strokeArgb = "#CCFFFFFF",
                        swipeable = true
                    ),
                    OverlayControl(
                        id = "def_gui_f3",
                        type = ControlType.BUTTON,
                        name = "F3",
                        keyCode = KeyEvent.KEYCODE_F3,
                        widthDp = 56f,
                        heightDp = 40f,
                        bgArgb = "#59000000",
                        strokeArgb = "#CCFFFFFF",
                        swipeable = true
                    ),
                    OverlayControl(
                        id = "def_gui_f5",
                        type = ControlType.BUTTON,
                        name = "F5",
                        keyCode = KeyEvent.KEYCODE_F5,
                        widthDp = 56f,
                        heightDp = 40f,
                        bgArgb = "#59000000",
                        strokeArgb = "#CCFFFFFF",
                        swipeable = true
                    ),
                    OverlayControl(
                        id = "def_gui_tab",
                        type = ControlType.BUTTON,
                        name = "Tab",
                        keyCode = KeyEvent.KEYCODE_TAB,
                        widthDp = 56f,
                        heightDp = 40f,
                        bgArgb = "#59000000",
                        strokeArgb = "#CCFFFFFF",
                        swipeable = true
                    ),
                    OverlayControl(
                        id = "def_gui_esc",
                        type = ControlType.BUTTON,
                        name = "Esc",
                        keyCode = KeyEvent.KEYCODE_ESCAPE,
                        widthDp = 56f,
                        heightDp = 40f,
                        bgArgb = "#59000000",
                        strokeArgb = "#FFB4B4BA"
                    )
                )
            )
        )
        controls.addAll(hotbarButtons(count = 9, buttonSize = 42f, gap = 2f, startXExprPrefix = "(\$screen_width - 394) * 0.5"))
        return ControlProfile(
            id = "default",
            name = "default",
            description = "Balanced Java-style layout with auto-sprint joystick, PRI/SEC triggers, GUI drawer, and swipeable 1–9 hotbar.",
            isBuiltIn = true,
            controls = controls
        )
    }

    fun pvpProfile(): ControlProfile {
        val controls = mutableListOf(
            OverlayControl(
                id = "pvp_joy",
                type = ControlType.JOYSTICK,
                name = "MOVE",
                keyCode = KeyEvent.KEYCODE_W,
                xExpression = "22",
                yExpression = "\$screen_height - \$height - 26",
                widthDp = 124f,
                heightDp = 124f,
                opacity = 85,
                bgArgb = "#5918181A",
                strokeArgb = "#FFD1D1D6",
                autoSprint = true,
                sprintKeyCode = KeyEvent.KEYCODE_CTRL_LEFT
            ),
            OverlayControl(
                id = "pvp_wtap",
                type = ControlType.BUTTON,
                name = "W-Tap",
                keyCode = KeyEvent.KEYCODE_W,
                xExpression = "156",
                yExpression = "\$screen_height - \$height - 96",
                widthDp = 62f,
                heightDp = 50f,
                opacity = 90,
                bgArgb = "#59000000",
                strokeArgb = "#FFE5E5EA"
            ),
            OverlayControl(
                id = "pvp_sprint",
                type = ControlType.BUTTON,
                name = "Sprint",
                keyCode = KeyEvent.KEYCODE_CTRL_LEFT,
                xExpression = "156",
                yExpression = "\$screen_height - \$height - 34",
                widthDp = 62f,
                heightDp = 50f,
                opacity = 85,
                bgArgb = "#4D000000",
                strokeArgb = "#FFFFFFFF",
                isToggle = true
            ),
            OverlayControl(
                id = "pvp_lmb",
                type = ControlType.BUTTON,
                name = "LMB",
                keyCode = MouseKeyCodes.MOUSE_LMB,
                xExpression = "\$screen_width - \$width - 108",
                yExpression = "\$screen_height - \$height - 106",
                widthDp = 76f,
                heightDp = 72f,
                opacity = 92,
                bgArgb = "#66000000",
                strokeArgb = "#FFE5E5EA",
                swipeable = true
            ),
            OverlayControl(
                id = "pvp_rmb",
                type = ControlType.BUTTON,
                name = "RMB",
                keyCode = MouseKeyCodes.MOUSE_RMB,
                xExpression = "\$screen_width - \$width - 22",
                yExpression = "\$screen_height - \$height - 116",
                widthDp = 76f,
                heightDp = 72f,
                opacity = 92,
                bgArgb = "#66000000",
                strokeArgb = "#FFD1D1D6",
                swipeable = true
            ),
            OverlayControl(
                id = "pvp_jump",
                type = ControlType.BUTTON,
                name = "Jump",
                keyCode = KeyEvent.KEYCODE_SPACE,
                xExpression = "\$screen_width - \$width - 22",
                yExpression = "\$screen_height - \$height - 32",
                widthDp = 76f,
                heightDp = 68f,
                opacity = 90,
                bgArgb = "#59000000",
                strokeArgb = "#FFFFFFFF"
            ),
            OverlayControl(
                id = "pvp_shift",
                type = ControlType.BUTTON,
                name = "Shift",
                keyCode = KeyEvent.KEYCODE_SHIFT_LEFT,
                xExpression = "\$screen_width - \$width - 108",
                yExpression = "\$screen_height - \$height - 32",
                widthDp = 64f,
                heightDp = 58f,
                opacity = 85,
                bgArgb = "#4D000000",
                strokeArgb = "#FFFFFFFF"
            ),
            OverlayControl(
                id = "pvp_f5",
                type = ControlType.BUTTON,
                name = "F5",
                keyCode = KeyEvent.KEYCODE_F5,
                xExpression = "\$screen_width - \$width - 22",
                yExpression = "64",
                widthDp = 52f,
                heightDp = 44f,
                opacity = 85,
                bgArgb = "#4D000000",
                strokeArgb = "#FFE5E5EA"
            ),
            OverlayControl(
                id = "pvp_drawer",
                type = ControlType.DRAWER,
                name = "Quick",
                keyCode = KeyEvent.KEYCODE_E,
                xExpression = "22",
                yExpression = "64",
                widthDp = 58f,
                heightDp = 44f,
                opacity = 88,
                bgArgb = "#59000000",
                strokeArgb = "#FFFFFFFF",
                drawerOrientation = DrawerOrientation.HORIZONTAL,
                children = listOf(
                    OverlayControl(id = "pvp_q_e", type = ControlType.BUTTON, name = "Inv", keyCode = KeyEvent.KEYCODE_E, widthDp = 48f, heightDp = 42f, bgArgb = "#59000000", strokeArgb = "#FFFFFFFF"),
                    OverlayControl(id = "pvp_q_f", type = ControlType.BUTTON, name = "Off", keyCode = KeyEvent.KEYCODE_F, widthDp = 48f, heightDp = 42f, bgArgb = "#59000000", strokeArgb = "#FFFFFFFF"),
                    OverlayControl(id = "pvp_q_q", type = ControlType.BUTTON, name = "Drop", keyCode = KeyEvent.KEYCODE_Q, widthDp = 50f, heightDp = 42f, bgArgb = "#59000000", strokeArgb = "#FFFFFFFF")
                )
            )
        )
        controls.addAll(
            hotbarButtons(
                count = 5,
                buttonSize = 48f,
                gap = 4f,
                startXExprPrefix = "(\$screen_width - 256) * 0.5"
            ).map { it.copy(id = "pvp_${it.id}") }
        )
        return ControlProfile(
            id = "pvp",
            name = "PvP",
            description = "Combat-first HUD with oversized LMB/RMB triggers, dedicated W-Tap & Sprint toggle, F5 cam, and rapid swipeable 1–5 combat hotbar.",
            isBuiltIn = true,
            controls = controls
        )
    }

    fun speedbridgeProfile(): ControlProfile {
        val controls = mutableListOf(
            OverlayControl(
                id = "sb_s",
                type = ControlType.BUTTON,
                name = "S",
                keyCode = KeyEvent.KEYCODE_S,
                xExpression = "86",
                yExpression = "\$screen_height - \$height - 30",
                widthDp = 64f,
                heightDp = 64f,
                opacity = 90,
                bgArgb = "#59000000",
                strokeArgb = "#FFE5E5EA",
                swipeable = true
            ),
            OverlayControl(
                id = "sb_a",
                type = ControlType.BUTTON,
                name = "A",
                keyCode = KeyEvent.KEYCODE_A,
                xExpression = "18",
                yExpression = "\$screen_height - \$height - 30",
                widthDp = 62f,
                heightDp = 64f,
                opacity = 90,
                bgArgb = "#59000000",
                strokeArgb = "#FFFFFFFF",
                swipeable = true
            ),
            OverlayControl(
                id = "sb_d",
                type = ControlType.BUTTON,
                name = "D",
                keyCode = KeyEvent.KEYCODE_D,
                xExpression = "156",
                yExpression = "\$screen_height - \$height - 30",
                widthDp = 62f,
                heightDp = 64f,
                opacity = 90,
                bgArgb = "#59000000",
                strokeArgb = "#FFE5E5EA",
                swipeable = true
            ),
            OverlayControl(
                id = "sb_w",
                type = ControlType.BUTTON,
                name = "W",
                keyCode = KeyEvent.KEYCODE_W,
                xExpression = "86",
                yExpression = "\$screen_height - \$height - 102",
                widthDp = 64f,
                heightDp = 60f,
                opacity = 85,
                bgArgb = "#4D000000",
                strokeArgb = "#FFFFFFFF"
            ),
            OverlayControl(
                id = "sb_shift",
                type = ControlType.BUTTON,
                name = "Sneak",
                keyCode = KeyEvent.KEYCODE_SHIFT_LEFT,
                xExpression = "22",
                yExpression = "\$screen_height - \$height - 106",
                widthDp = 58f,
                heightDp = 66f,
                opacity = 94,
                bgArgb = "#661E1E20",
                strokeArgb = "#FFE5E5EA"
            ),
            OverlayControl(
                id = "sb_rmb",
                type = ControlType.BUTTON,
                name = "Place",
                keyCode = MouseKeyCodes.MOUSE_RMB,
                xExpression = "\$screen_width - \$width - 26",
                yExpression = "\$screen_height - \$height - 110",
                widthDp = 82f,
                heightDp = 78f,
                opacity = 94,
                bgArgb = "#66242426",
                strokeArgb = "#FFD1D1D6"
            ),
            OverlayControl(
                id = "sb_jump",
                type = ControlType.BUTTON,
                name = "Jump",
                keyCode = KeyEvent.KEYCODE_SPACE,
                xExpression = "\$screen_width - \$width - 26",
                yExpression = "\$screen_height - \$height - 24",
                widthDp = 82f,
                heightDp = 74f,
                opacity = 90,
                bgArgb = "#59000000",
                strokeArgb = "#FFFFFFFF"
            ),
            OverlayControl(
                id = "sb_lmb",
                type = ControlType.BUTTON,
                name = "Break",
                keyCode = MouseKeyCodes.MOUSE_LMB,
                xExpression = "\$screen_width - \$width - 118",
                yExpression = "\$screen_height - \$height - 36",
                widthDp = 64f,
                heightDp = 56f,
                opacity = 85,
                bgArgb = "#4D000000",
                strokeArgb = "#CCFFFFFF"
            )
        )
        controls.addAll(
            hotbarButtons(
                count = 4,
                buttonSize = 48f,
                gap = 4f,
                startXExprPrefix = "(\$screen_width - 204) * 0.5"
            ).map { it.copy(id = "sb_${it.id}") }
        )
        return ControlProfile(
            id = "speedbridge",
            name = "Speedbridge",
            description = "Discrete swipeable S/D + rhythmic Sneak & oversized RMB Place layout engineered for fast ninja and breezily bridging.",
            isBuiltIn = true,
            controls = controls
        )
    }

    fun survivalProfile(): ControlProfile {
        val controls = mutableListOf(
            OverlayControl(
                id = "surv_joy",
                type = ControlType.JOYSTICK,
                name = "Move",
                keyCode = KeyEvent.KEYCODE_W,
                xExpression = "26",
                yExpression = "\$screen_height - \$height - 32",
                widthDp = 122f,
                heightDp = 122f,
                opacity = 78,
                bgArgb = "#4D18181A",
                strokeArgb = "#AAB4B4BA",
                autoSprint = true,
                sprintKeyCode = KeyEvent.KEYCODE_CTRL_LEFT
            ),
            OverlayControl(
                id = "surv_jump",
                type = ControlType.BUTTON,
                name = "Jump",
                keyCode = KeyEvent.KEYCODE_SPACE,
                xExpression = "\$screen_width - \$width - 24",
                yExpression = "\$screen_height - \$height - 28",
                widthDp = 64f,
                heightDp = 60f,
                opacity = 80,
                bgArgb = "#4D000000",
                strokeArgb = "#CCFFFFFF"
            ),
            OverlayControl(
                id = "surv_shift",
                type = ControlType.BUTTON,
                name = "Shift",
                keyCode = KeyEvent.KEYCODE_SHIFT_LEFT,
                xExpression = "\$screen_width - \$width - 96",
                yExpression = "\$screen_height - \$height - 28",
                widthDp = 56f,
                heightDp = 52f,
                opacity = 80,
                bgArgb = "#4D000000",
                strokeArgb = "#CCFFFFFF",
                isToggle = true
            ),
            OverlayControl(
                id = "surv_pri",
                type = ControlType.BUTTON,
                name = "Mine",
                keyCode = MouseKeyCodes.MOUSE_LMB,
                xExpression = "\$screen_width - \$width - 96",
                yExpression = "\$screen_height - \$height - 94",
                widthDp = 60f,
                heightDp = 54f,
                opacity = 82,
                bgArgb = "#4D000000",
                strokeArgb = "#CCFFFFFF",
                swipeable = true
            ),
            OverlayControl(
                id = "surv_sec",
                type = ControlType.BUTTON,
                name = "Use",
                keyCode = MouseKeyCodes.MOUSE_RMB,
                xExpression = "\$screen_width - \$width - 24",
                yExpression = "\$screen_height - \$height - 98",
                widthDp = 64f,
                heightDp = 54f,
                opacity = 82,
                bgArgb = "#4D000000",
                strokeArgb = "#CCB4B4BA",
                swipeable = true
            ),
            OverlayControl(
                id = "surv_inv",
                type = ControlType.BUTTON,
                name = "E",
                keyCode = KeyEvent.KEYCODE_E,
                xExpression = "24",
                yExpression = "64",
                widthDp = 46f,
                heightDp = 44f,
                opacity = 78,
                bgArgb = "#4D000000",
                strokeArgb = "#CCFFFFFF"
            ),
            OverlayControl(
                id = "surv_offhand",
                type = ControlType.BUTTON,
                name = "F",
                keyCode = KeyEvent.KEYCODE_F,
                xExpression = "78",
                yExpression = "64",
                widthDp = 46f,
                heightDp = 44f,
                opacity = 78,
                bgArgb = "#4D000000",
                strokeArgb = "#CCFFFFFF"
            ),
            OverlayControl(
                id = "surv_chat",
                type = ControlType.BUTTON,
                name = "Chat",
                keyCode = KeyEvent.KEYCODE_T,
                xExpression = "132",
                yExpression = "64",
                widthDp = 54f,
                heightDp = 44f,
                opacity = 78,
                bgArgb = "#4D000000",
                strokeArgb = "#CCFFFFFF"
            ),
            OverlayControl(
                id = "surv_drawer",
                type = ControlType.DRAWER,
                name = "Tools",
                keyCode = KeyEvent.KEYCODE_F3,
                xExpression = "\$screen_width - \$width - 24",
                yExpression = "64",
                widthDp = 60f,
                heightDp = 44f,
                opacity = 85,
                bgArgb = "#59000000",
                strokeArgb = "#FFE5E5EA",
                drawerOrientation = DrawerOrientation.VERTICAL,
                children = listOf(
                    OverlayControl(id = "surv_f3", type = ControlType.BUTTON, name = "F3", keyCode = KeyEvent.KEYCODE_F3, widthDp = 60f, heightDp = 40f, bgArgb = "#59000000", strokeArgb = "#CCFFFFFF"),
                    OverlayControl(id = "surv_f5", type = ControlType.BUTTON, name = "Cam", keyCode = KeyEvent.KEYCODE_F5, widthDp = 60f, heightDp = 40f, bgArgb = "#59000000", strokeArgb = "#CCFFFFFF"),
                    OverlayControl(id = "surv_l", type = ControlType.BUTTON, name = "Adv", keyCode = KeyEvent.KEYCODE_L, widthDp = 60f, heightDp = 40f, bgArgb = "#59000000", strokeArgb = "#CCFFFFFF"),
                    OverlayControl(id = "surv_esc", type = ControlType.BUTTON, name = "Esc", keyCode = KeyEvent.KEYCODE_ESCAPE, widthDp = 60f, heightDp = 40f, bgArgb = "#59000000", strokeArgb = "#FFB4B4BA")
                )
            )
        )
        controls.addAll(
            hotbarButtons(
                count = 9,
                buttonSize = 40f,
                gap = 2f,
                startXExprPrefix = "(\$screen_width - 376) * 0.5"
            ).map { it.copy(id = "surv_${it.id}", opacity = 78) }
        )
        return ControlProfile(
            id = "survival",
            name = "Survival",
            description = "Minimalist unobstructed HUD with soft opacity, Offhand (F), Inventory (E), Chat (T), and collapsible Tools drawer.",
            isBuiltIn = true,
            controls = controls
        )
    }
}
