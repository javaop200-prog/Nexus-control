package com.example

import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import androidx.compose.ui.graphics.Color
import com.example.data.ProfileJsonSerializer
import com.example.input.InputDispatcher
import com.example.input.KeyEventMetadata
import com.example.input.MouseButtonProtocol
import com.example.input.MouseButtonStateTracker
import com.example.input.ShizukuMouseReader
import com.example.input.VirtualPointerTable
import com.example.input.executeMacroSequence
import com.example.model.AppTheme
import com.example.model.CameraLookMode
import com.example.model.ControlProfile
import com.example.model.ControlType
import com.example.model.CursorMode
import com.example.model.MacroExecutionMode
import com.example.model.MacroSlot
import com.example.model.MouseKeyCodes
import com.example.model.OverlayControl
import com.example.model.OverlayInputMode
import com.example.model.OverlaySettings
import com.example.overlay.computePhysicalMouseStepDelta
import com.example.overlay.mc.McCursorProtocol
import com.example.overlay.mc.McGestureClassifier
import com.example.overlay.mc.McMouseStateMachine
import com.example.ui.theme.paletteForTheme
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.atomic.AtomicBoolean

class ExampleUnitTest {

    @Test
    fun simultaneousModeLocksEffectiveDelayToZero() {
        val control = OverlayControl(
            type = ControlType.MACRO,
            name = "Burst",
            simultaneousMode = true,
            macroExecutionMode = MacroExecutionMode.SEQUENTIAL,
            macroDelayMs = 240,
            macroSlots = listOf(
                MacroSlot(keyCode = KeyEvent.KEYCODE_Q, delayMs = 0),
                MacroSlot(keyCode = KeyEvent.KEYCODE_1, delayMs = 180, useCustomDelay = true),
                MacroSlot(keyCode = KeyEvent.KEYCODE_E, delayMs = 95, useCustomDelay = false)
            )
        )

        assertTrue(control.isSimultaneousMode())
        assertEquals(MacroExecutionMode.SIMULTANEOUS, control.effectiveMacroExecutionMode())
        assertEquals(0, control.effectiveMacroDelayMs())
        val effectiveSlots = control.effectiveMacroSlots()
        assertEquals(3, effectiveSlots.size)
        assertTrue(effectiveSlots.all { it.delayMs == 0 })
    }

    @Test
    fun sequentialModeAppliesGlobalDelayAndRespectsCustomOverrides() {
        val control = OverlayControl(
            type = ControlType.MACRO,
            name = "Combo",
            simultaneousMode = false,
            macroExecutionMode = MacroExecutionMode.SEQUENTIAL,
            macroDelayMs = 137,
            macroSlots = listOf(
                MacroSlot(keyCode = KeyEvent.KEYCODE_W, delayMs = 50, useCustomDelay = true),
                MacroSlot(keyCode = KeyEvent.KEYCODE_SPACE, delayMs = 0, useCustomDelay = false),
                MacroSlot(keyCode = KeyEvent.KEYCODE_Q, delayMs = 42, useCustomDelay = true),
                MacroSlot(keyCode = KeyEvent.KEYCODE_E, delayMs = 25, useCustomDelay = false)
            )
        )

        assertFalse(control.isSimultaneousMode())
        assertEquals(MacroExecutionMode.SEQUENTIAL, control.effectiveMacroExecutionMode())
        assertEquals(137, control.effectiveMacroDelayMs())

        val effectiveSlots = control.effectiveMacroSlots()
        assertEquals(listOf(0, 137, 42, 137), effectiveSlots.map { it.delayMs })
    }

    @Test
    fun serializerPersistsMacroFieldsAndMigratesLegacySequentialProfiles() {
        val legacyJson = """
            {
              "id": "legacy-1",
              "name": "Legacy Macro",
              "controls": [
                {
                  "id": "c-1",
                  "type": "MACRO",
                  "name": "OldCombo",
                  "keyCode": 45,
                  "macroExecutionMode": "SEQUENTIAL",
                  "macroSlots": [
                    { "keyCode": 45, "delayMs": 0 },
                    { "keyCode": 33, "delayMs": 85 }
                  ]
                }
              ]
            }
        """.trimIndent()

        val parsed = ProfileJsonSerializer.fromJson(legacyJson).getOrThrow()
        val migrated = parsed.controls.single()
        assertEquals(false, migrated.simultaneousMode)
        assertEquals(0, migrated.macroDelayMs)
        assertEquals(MacroExecutionMode.SEQUENTIAL, migrated.effectiveMacroExecutionMode())
        assertTrue(migrated.macroSlots[1].useCustomDelay)
        assertEquals(listOf(0, 85), migrated.effectiveMacroSlots().map { it.delayMs })

        val modernProfile = ControlProfile(
            id = "modern-1",
            name = "Modern Macro",
            controls = listOf(
                OverlayControl(
                    id = "c-2",
                    type = ControlType.MACRO,
                    name = "FastMacro",
                    simultaneousMode = false,
                    macroExecutionMode = MacroExecutionMode.SEQUENTIAL,
                    macroDelayMs = 19,
                    macroSlots = listOf(
                        MacroSlot(keyCode = KeyEvent.KEYCODE_1, delayMs = 0),
                        MacroSlot(keyCode = KeyEvent.KEYCODE_2, delayMs = 19, useCustomDelay = false),
                        MacroSlot(keyCode = KeyEvent.KEYCODE_3, delayMs = 310, useCustomDelay = true)
                    )
                )
            )
        )

        val encoded = ProfileJsonSerializer.toJson(modernProfile)
        assertTrue(encoded.contains("\"simultaneousMode\": false"))
        assertTrue(encoded.contains("\"macroDelayMs\": 19"))

        val roundTripped = ProfileJsonSerializer.fromJson(encoded).getOrThrow().controls.single()
        assertEquals(false, roundTripped.simultaneousMode)
        assertEquals(19, roundTripped.macroDelayMs)
        assertEquals(listOf(0, 19, 310), roundTripped.effectiveMacroSlots().map { it.delayMs })
    }

    @Test
    fun appThemesDefaultToMonochromeAndProvideFiveDistinctGlowingPalettes() {
        assertEquals(5, AppTheme.entries.size)
        assertEquals(AppTheme.MONOCHROME, OverlaySettings().appTheme)

        val monoPalette = paletteForTheme(AppTheme.MONOCHROME)
        assertTrue(monoPalette.isMonochrome)

        val colorThemes = listOf(
            AppTheme.NEON_GREEN,
            AppTheme.CRIMSON_ORANGE,
            AppTheme.CYBER_PURPLE,
            AppTheme.ARCTIC_CYAN
        )
        val colorPalettes = colorThemes.map { paletteForTheme(it) }

        colorPalettes.forEach { palette ->
            assertFalse(palette.isMonochrome)
            assertNotEquals(Color.Transparent, palette.heroGlowColor)
            assertNotEquals(Color.Transparent, palette.primaryButtonGlow)
        }

        assertEquals(5, AppTheme.entries.map { paletteForTheme(it).accent }.toSet().size)
        assertEquals(5, AppTheme.entries.map { paletteForTheme(it).backgroundTop }.toSet().size)
        assertEquals(5, AppTheme.entries.map { paletteForTheme(it).primaryButtonGlow }.toSet().size)
    }

    @Test
    fun cameraCursorUsesDedicatedNonConflictingPointerId() {
        assertEquals(20, KeyEventMetadata.POINTER_ID_CAMERA)
        assertEquals(21, KeyEventMetadata.POINTER_ID_VIRTUAL_CURSOR)
        assertEquals(20, KeyEventMetadata.CAMERA_TOUCH_POINTER_ID)
        assertEquals(21, KeyEventMetadata.MC_TOUCH_LMB_POINTER_ID)
        assertNotEquals(0, KeyEventMetadata.CAMERA_TOUCH_POINTER_ID)
        assertNotEquals(1, KeyEventMetadata.CAMERA_TOUCH_POINTER_ID)
        assertNotEquals(
            KeyEventMetadata.VIRTUAL_TOUCH_POINTER_ID,
            KeyEventMetadata.CAMERA_TOUCH_POINTER_ID
        )
        assertNotEquals(
            KeyEventMetadata.CAMERA_TOUCH_POINTER_ID,
            KeyEventMetadata.MC_TOUCH_LMB_POINTER_ID
        )
    }

    @Test
    fun cameraDragBoundsUseRightHalfWithTenPercentEdgeMargins() {
        val bounds = com.example.overlay.computeCameraDragBounds(screenWidthPx = 2000, screenHeightPx = 1000)
        assertEquals(1500f, bounds.anchorX, 1f)
        assertEquals(500f, bounds.anchorY, 1f)
        assertTrue(bounds.minX > 1000f && bounds.minX < bounds.anchorX)
        assertTrue(bounds.maxX > bounds.anchorX && bounds.maxX < 1960f)
        assertTrue(bounds.minY > 50f && bounds.minY < bounds.anchorY)
        assertTrue(bounds.maxY > bounds.anchorY && bounds.maxY < 950f)
    }

    @Test
    fun cameraLookModeContainsOnlyNativeMouseAndFallsBackForLegacyMbValues() {
        assertEquals(CameraLookMode.NATIVE_MOUSE, OverlaySettings().cameraLookMode)
        assertEquals(listOf(CameraLookMode.NATIVE_MOUSE), CameraLookMode.entries)
        assertEquals(CameraLookMode.NATIVE_MOUSE, CameraLookMode.fromStorageValue("TOUCH_DRAG"))
        assertEquals(CameraLookMode.NATIVE_MOUSE, CameraLookMode.fromStorageValue("M-B"))
        assertEquals(CameraLookMode.NATIVE_MOUSE, CameraLookMode.fromStorageValue("MB"))
        assertEquals(CameraLookMode.NATIVE_MOUSE, CameraLookMode.fromStorageValue(null))
        assertEquals(CameraLookMode.NATIVE_MOUSE, CameraLookMode.fromStorageValue("UNKNOWN"))
    }

    @Test
    fun overlayInputModeTogglesBetweenACAndFallsBackForLegacyMbValues() {
        assertEquals(
            listOf(OverlayInputMode.MODE_A_NATIVE_MOUSE, OverlayInputMode.MODE_C_VIRTUAL_MOUSE),
            OverlayInputMode.entries
        )

        val modeA = OverlayInputMode.MODE_A_NATIVE_MOUSE
        val modeC = modeA.next()
        val wrappedA = modeC.next()

        assertEquals(OverlayInputMode.MODE_C_VIRTUAL_MOUSE, modeC)
        assertEquals(OverlayInputMode.MODE_A_NATIVE_MOUSE, wrappedA)

        assertEquals("M-A", modeA.badgeLabel)
        assertEquals("M-C", modeC.badgeLabel)
        assertEquals("Virtual Cursor", modeC.displayName)

        assertEquals(OverlayInputMode.MODE_A_NATIVE_MOUSE, OverlayInputMode.fromStorageValue("MODE_B_TOUCH_DRAG"))
        assertEquals(OverlayInputMode.MODE_A_NATIVE_MOUSE, OverlayInputMode.fromStorageValue("M-B"))
        assertEquals(OverlayInputMode.MODE_A_NATIVE_MOUSE, OverlayInputMode.fromStorageValue("MB"))
        assertEquals(OverlayInputMode.MODE_C_VIRTUAL_MOUSE, OverlayInputMode.fromStorageValue("MODE_C_VIRTUAL_MOUSE"))
        assertEquals(OverlayInputMode.MODE_C_VIRTUAL_MOUSE, OverlayInputMode.fromStorageValue("M-C"))

        assertEquals(
            modeA,
            OverlaySettings(
                cursorMode = CursorMode.CAMERA,
                cameraLookMode = CameraLookMode.NATIVE_MOUSE
            ).resolveOverlayInputMode()
        )
        assertEquals(
            modeC,
            OverlaySettings(
                cursorMode = CursorMode.VISIBLE,
                cameraLookMode = CameraLookMode.NATIVE_MOUSE
            ).resolveOverlayInputMode()
        )
    }

    @Test
    fun physicalMouseDeltaReaderPrefersRelativeAxesAndFallsBackCleanly() {
        val out = FloatArray(2)

        // 1. Non-zero AXIS_RELATIVE_X/Y wins even when absolute coordinates are clamped/identical
        assertTrue(
            computePhysicalMouseStepDelta(
                relX = 14.5f,
                relY = -6.25f,
                curX = 1920f,
                curY = 540f,
                lastX = 1920f,
                lastY = 540f,
                hasLastPosition = true,
                out = out
            )
        )
        assertEquals(14.5f, out[0], 0.001f)
        assertEquals(-6.25f, out[1], 0.001f)

        // 2. When relative axes return 0f, fall back to (curX - lastX, curY - lastY)
        assertTrue(
            computePhysicalMouseStepDelta(
                relX = 0f,
                relY = 0f,
                curX = 612f,
                curY = 390f,
                lastX = 600f,
                lastY = 405f,
                hasLastPosition = true,
                out = out
            )
        )
        assertEquals(12f, out[0], 0.001f)
        assertEquals(-15f, out[1], 0.001f)

        // 3. Initial sample with 0f relative axes and no prior baseline does not teleport-jump
        assertFalse(
            computePhysicalMouseStepDelta(
                relX = 0f,
                relY = 0f,
                curX = 960f,
                curY = 540f,
                lastX = 0f,
                lastY = 0f,
                hasLastPosition = false,
                out = out
            )
        )
        assertEquals(0f, out[0], 0.001f)
        assertEquals(0f, out[1], 0.001f)

        // 4. Non-finite relative inputs sanitize safely to fallback
        assertTrue(
            computePhysicalMouseStepDelta(
                relX = Float.NaN,
                relY = Float.POSITIVE_INFINITY,
                curX = 505f,
                curY = 302f,
                lastX = 500f,
                lastY = 300f,
                hasLastPosition = true,
                out = out
            )
        )
        assertEquals(5f, out[0], 0.001f)
        assertEquals(2f, out[1], 0.001f)
    }

    @Test
    fun sequentialMacroExecutesAllNonEmptySlotsWithDownUpAndIndividualDelays() = runBlocking {
        val isRunning = AtomicBoolean(false)
        val events = mutableListOf<Triple<Int, Boolean, Long>>()
        val startNs = System.nanoTime()

        val slots = listOf(
            MacroSlot(keyCode = KeyEvent.KEYCODE_Q, delayMs = 0),
            MacroSlot(keyCode = MouseKeyCodes.KEY_NONE, delayMs = 50),
            MacroSlot(keyCode = KeyEvent.KEYCODE_E, delayMs = 18),
            MacroSlot(keyCode = MouseKeyCodes.MOUSE_LMB, delayMs = 12)
        )

        val ran = executeMacroSequence(
            slots = slots,
            mode = MacroExecutionMode.SEQUENTIAL,
            isRunning = isRunning,
            tapHoldMs = 12L,
            onAction = { keyCode, pressed, _, _ ->
                val elapsedMs = (System.nanoTime() - startNs) / 1_000_000L
                events.add(Triple(keyCode, pressed, elapsedMs))
            }
        )

        assertTrue(ran)
        assertFalse(isRunning.get())

        // All 3 non-empty slots fired DOWN then UP automatically from a single call
        assertEquals(
            listOf(
                KeyEvent.KEYCODE_Q to true,
                KeyEvent.KEYCODE_Q to false,
                KeyEvent.KEYCODE_E to true,
                KeyEvent.KEYCODE_E to false,
                MouseKeyCodes.MOUSE_LMB to true,
                MouseKeyCodes.MOUSE_LMB to false
            ),
            events.map { it.first to it.second }
        )

        // Verify per-slot delay happened between slot 1 UP and slot 2 DOWN, and tap hold gap happened between DOWN and UP
        val qUpMs = events[1].third
        val eDownMs = events[2].third
        val eUpMs = events[3].third
        val lmbDownMs = events[4].third
        assertTrue("Expected >= 14ms delay before KEYCODE_E, was ${eDownMs - qUpMs}ms", (eDownMs - qUpMs) >= 14L)
        assertTrue("Expected >= 8ms hold on KEYCODE_E, was ${eUpMs - eDownMs}ms", (eUpMs - eDownMs) >= 8L)
        assertTrue("Expected >= 8ms delay before MOUSE_LMB, was ${lmbDownMs - eUpMs}ms", (lmbDownMs - eUpMs) >= 8L)
    }

    @Test
    fun simultaneousMacroTriggersAllNonEmptyKeysTogetherAndReleasesCleanly() = runBlocking {
        val isRunning = AtomicBoolean(false)
        val events = mutableListOf<Pair<Int, Boolean>>()
        val slots = listOf(
            MacroSlot(keyCode = MouseKeyCodes.MOUSE_RMB, delayMs = 200),
            MacroSlot(keyCode = KeyEvent.KEYCODE_SHIFT_LEFT, delayMs = 300),
            MacroSlot(keyCode = KeyEvent.KEYCODE_SPACE, delayMs = 150)
        )

        val ran = executeMacroSequence(
            slots = slots,
            mode = MacroExecutionMode.SIMULTANEOUS,
            isRunning = isRunning,
            tapHoldMs = 10L,
            onAction = { keyCode, pressed, _, _ ->
                events.add(keyCode to pressed)
            }
        )

        assertTrue(ran)
        assertFalse(isRunning.get())
        assertEquals(
            listOf(
                MouseKeyCodes.MOUSE_RMB to true,
                KeyEvent.KEYCODE_SHIFT_LEFT to true,
                KeyEvent.KEYCODE_SPACE to true,
                KeyEvent.KEYCODE_SPACE to false,
                KeyEvent.KEYCODE_SHIFT_LEFT to false,
                MouseKeyCodes.MOUSE_RMB to false
            ),
            events
        )
    }

    @Test
    fun macroIsRunningGuardPreventsOverlappingDoubleTapsAndResetsInFinally() = runBlocking {
        val isRunning = AtomicBoolean(false)
        val firstStarted = CompletableDeferred<Unit>()
        val allowFinish = CompletableDeferred<Unit>()
        val firedKeys = mutableListOf<Int>()

        val slots = listOf(
            MacroSlot(keyCode = KeyEvent.KEYCODE_1, delayMs = 0),
            MacroSlot(keyCode = KeyEvent.KEYCODE_2, delayMs = 10)
        )

        val job1 = launch(Dispatchers.IO) {
            executeMacroSequence(
                slots = slots,
                mode = MacroExecutionMode.SEQUENTIAL,
                isRunning = isRunning,
                tapHoldMs = 5L,
                onAction = { keyCode, pressed, _, _ ->
                    if (pressed) {
                        synchronized(firedKeys) { firedKeys.add(keyCode) }
                        if (keyCode == KeyEvent.KEYCODE_1) {
                            firstStarted.complete(Unit)
                            allowFinish.await()
                        }
                    }
                }
            )
        }

        firstStarted.await()
        assertTrue(isRunning.get())

        // Rapid accidental second tap while first sequence is still active must be ignored
        val overlappingRun = executeMacroSequence(
            slots = slots,
            mode = MacroExecutionMode.SEQUENTIAL,
            isRunning = isRunning,
            tapHoldMs = 5L,
            onAction = { keyCode, pressed, _, _ ->
                if (pressed) synchronized(firedKeys) { firedKeys.add(keyCode) }
            }
        )
        assertFalse(overlappingRun)

        allowFinish.complete(Unit)
        job1.join()

        assertFalse(isRunning.get())
        assertEquals(listOf(KeyEvent.KEYCODE_1, KeyEvent.KEYCODE_2), firedKeys)

        // Verify finally resets isRunning even if an action throws
        val throwGuard = AtomicBoolean(false)
        runCatching {
            executeMacroSequence(
                slots = slots,
                mode = MacroExecutionMode.SEQUENTIAL,
                isRunning = throwGuard,
                tapHoldMs = 5L,
                onAction = { _, _, _, _ -> error("boom") }
            )
        }
        assertFalse(throwGuard.get())
    }

    @Test
    fun minecraftNativeMousePipelineRemainsIsolatedAndUsesMouseSource() {
        val minecraftSettings = OverlaySettings(
            virtualCursorEnabled = true,
            cursorMode = CursorMode.CAMERA,
            cameraLookMode = CameraLookMode.NATIVE_MOUSE
        )
        val policy = minecraftSettings.resolveInputRoutingPolicy(isEditMode = false, isHudVisible = true)

        assertTrue(policy.isMinecraftNativeMouseActive)
        assertTrue(policy.suppressBackgroundTouchDrag)
        assertFalse(policy.suppressMouseEventsForTouchCamera)
        assertTrue(policy.useSourceMousePointers)
    }

    @Test
    fun virtualPointerTableRejectsReservedMaAndMcIdsAndComposesMultiTouch() {
        val table = VirtualPointerTable()
        assertTrue(table.isSlotForbidden(0))
        assertTrue(table.isSlotForbidden(1))
        assertTrue(table.isSlotForbidden(KeyEventMetadata.MC_MOUSE_POINTER_ID))
        assertEquals(null, table.down(0, 100f, 100f, 1_000L))
        assertEquals(null, table.down(1, 200f, 200f, 1_001L))
        assertEquals(null, table.down(3, 300f, 300f, 1_002L))
        assertEquals(0, table.activeCount())

        val camDown = table.down(KeyEventMetadata.CAMERA_TOUCH_POINTER_ID, 900f, 360f, 1_000L)!!
        assertEquals(MotionEvent.ACTION_DOWN, camDown.action)
        assertEquals(1, camDown.pointerCount)
        assertEquals(1_000L, camDown.downTime)

        val vtDown = table.down(KeyEventMetadata.VIRTUAL_TOUCH_POINTER_ID, 420f, 240f, 1_005L)!!
        assertEquals(MotionEvent.ACTION_POINTER_DOWN, vtDown.action and MotionEvent.ACTION_MASK)
        assertEquals(2, vtDown.pointerCount)
        assertTrue(vtDown.eventTime >= 1_005L)

        val flush = table.flushAll(1_050L)
        assertEquals(2, flush.size)
        assertEquals(MotionEvent.ACTION_UP, flush.last().action)
        assertEquals(0, table.activeCount())
    }

    @Test
    fun clickPulseHoldMeetsMinimumRegistrationThreshold() {
        assertTrue(InputDispatcher.MIN_CLICK_PULSE_HOLD_MS in 40L..55L)
        assertEquals(45L, InputDispatcher.MIN_CLICK_PULSE_HOLD_MS)
        assertEquals(40L, InputDispatcher.MACRO_TAP_HOLD_MS)
    }

    @Test
    fun mcMouseStateMachineUsesDedicatedPointerIdAndAuthenticMouseLifecycle() {
        val sm = McMouseStateMachine(initialX = 500f, initialY = 300f)

        // Ensure MC pointerId is strictly isolated from MA (0, 1) and virtual touch (8, 9)
        assertEquals(3, McCursorProtocol.MC_POINTER_ID)
        assertEquals(KeyEventMetadata.MC_MOUSE_POINTER_ID, McCursorProtocol.MC_POINTER_ID)
        assertNotEquals(KeyEventMetadata.VIRTUAL_TOUCH_POINTER_ID, McCursorProtocol.MC_POINTER_ID)
        assertNotEquals(KeyEventMetadata.CAMERA_TOUCH_POINTER_ID, McCursorProtocol.MC_POINTER_ID)

        // 1. Initial hover move emits HOVER_ENTER then HOVER_MOVE on SOURCE_MOUSE / TOOL_TYPE_MOUSE
        val hover = sm.planMove(520f, 310f, 20f, 10f, nowMs = 100L)
        assertEquals(listOf(MotionEvent.ACTION_HOVER_ENTER, MotionEvent.ACTION_HOVER_MOVE), hover.map { it.action })
        assertTrue(hover.all { it.pointerId == McCursorProtocol.MC_POINTER_ID })
        assertTrue(hover.all { it.source == InputDevice.SOURCE_MOUSE && it.toolType == MotionEvent.TOOL_TYPE_MOUSE })

        // 2. Left-click press -> drag move -> release emits authentic full lifecycle with preserved downTime
        val down = sm.planButton(MotionEvent.BUTTON_PRIMARY, pressed = true, x = 520f, y = 310f, nowMs = 120L)
        assertEquals(
            listOf(MotionEvent.ACTION_HOVER_MOVE, MotionEvent.ACTION_DOWN, MotionEvent.ACTION_BUTTON_PRESS),
            down.map { it.action }
        )
        assertEquals(MotionEvent.BUTTON_PRIMARY, down.last().buttonState)
        assertEquals(MotionEvent.BUTTON_PRIMARY, down.last().actionButton)
        val dt = down[1].downTime
        assertEquals(dt, down[2].downTime)

        val drag = sm.planMove(580f, 340f, 60f, 30f, nowMs = 140L)
        assertEquals(listOf(MotionEvent.ACTION_MOVE), drag.map { it.action })
        assertEquals(dt, drag[0].downTime)
        assertEquals(MotionEvent.BUTTON_PRIMARY, drag[0].buttonState)
        assertEquals(McCursorProtocol.MC_POINTER_ID, drag[0].pointerId)

        val up = sm.planButton(MotionEvent.BUTTON_PRIMARY, pressed = false, x = 580f, y = 340f, nowMs = 170L)
        assertEquals(
            listOf(MotionEvent.ACTION_BUTTON_RELEASE, MotionEvent.ACTION_UP, MotionEvent.ACTION_HOVER_MOVE),
            up.map { it.action }
        )
        assertEquals(MotionEvent.BUTTON_PRIMARY, up[0].actionButton)
        assertEquals(0, up[0].buttonState)
        assertEquals(dt, up[0].downTime)
        assertEquals(dt, up[1].downTime)
        assertEquals(0, sm.activeButtons)

        // 3. Right-click (BUTTON_SECONDARY) + chord with primary keeps stream alive until both release
        val rmbDown = sm.planButton(MotionEvent.BUTTON_SECONDARY, pressed = true, x = 580f, y = 340f, nowMs = 200L)
        assertEquals(MotionEvent.BUTTON_SECONDARY, rmbDown.last().actionButton)
        assertEquals(MotionEvent.BUTTON_SECONDARY, rmbDown.last().buttonState)

        val chordDown = sm.planButton(MotionEvent.BUTTON_PRIMARY, pressed = true, x = 580f, y = 340f, nowMs = 210L)
        assertEquals(listOf(MotionEvent.ACTION_BUTTON_PRESS), chordDown.map { it.action })
        assertEquals(MotionEvent.BUTTON_PRIMARY or MotionEvent.BUTTON_SECONDARY, chordDown[0].buttonState)

        val chordUp = sm.planButton(MotionEvent.BUTTON_PRIMARY, pressed = false, x = 580f, y = 340f, nowMs = 220L)
        assertEquals(listOf(MotionEvent.ACTION_BUTTON_RELEASE), chordUp.map { it.action })
        assertEquals(MotionEvent.BUTTON_SECONDARY, chordUp[0].buttonState)

        // 4. Scroll stays on dedicated pointerId = 3 and preserves active buttonState
        val scroll = sm.planScroll(580f, 340f, 1f, nowMs = 230L)
        assertEquals(MotionEvent.ACTION_SCROLL, scroll?.action)
        assertEquals(McCursorProtocol.MC_POINTER_ID, scroll?.pointerId)
        assertEquals(MotionEvent.BUTTON_SECONDARY, scroll?.buttonState)

        // 5. Reset releases held buttons cleanly and emits HOVER_EXIT
        val reset = sm.planReset(nowMs = 250L)
        assertTrue(reset.any { it.action == MotionEvent.ACTION_BUTTON_RELEASE && it.actionButton == MotionEvent.BUTTON_SECONDARY })
        assertTrue(reset.any { it.action == MotionEvent.ACTION_UP })
        assertEquals(MotionEvent.ACTION_HOVER_EXIT, reset.last().action)
        assertEquals(0, sm.activeButtons)
        assertFalse(sm.hoverEntered)

        // Verify strictly monotonic timestamps across all emitted events
        val allEvents = hover + down + drag + up + rmbDown + chordDown + chordUp + listOfNotNull(scroll) + reset
        assertTrue(allEvents.all { it.pointerId == McCursorProtocol.MC_POINTER_ID })
        assertTrue(allEvents.all { it.source == InputDevice.SOURCE_MOUSE && it.toolType == MotionEvent.TOOL_TYPE_MOUSE })
        for (i in 1 until allEvents.size) {
            assertTrue("Non-monotonic eventTime at $i", allEvents[i].eventTime > allEvents[i - 1].eventTime)
        }
    }

    @Test
    fun mcGestureClassifierSupportsTapLeftTwoFingerRightAndLongPressDrag() {
        val gc = McGestureClassifier()

        // 1-finger quick tap -> LEFT_CLICK_TAP (BUTTON_PRIMARY)
        gc.onFirstFingerDown()
        assertEquals(
            McGestureClassifier.UpOutcome.LEFT_CLICK_TAP,
            gc.onFinalUpOrCancel(isCleanUp = true, elapsedMs = 45L)
        )

        // 2-finger tap within window -> RIGHT_CLICK_TAP (BUTTON_SECONDARY)
        gc.onFirstFingerDown()
        assertTrue(gc.onPointerDown(pointerCount = 2))
        assertTrue(gc.shouldIgnorePointerUp())
        assertEquals(
            McGestureClassifier.UpOutcome.RIGHT_CLICK_TAP,
            gc.onFinalUpOrCancel(isCleanUp = true, elapsedMs = 110L)
        )

        // 1-finger drag past slop -> hover move, zero click on lift
        gc.onFirstFingerDown()
        assertTrue(gc.onExceededTapSlop())
        assertTrue(gc.isHoverDragging)
        assertFalse(gc.onLongPressTimeout())
        assertEquals(
            McGestureClassifier.UpOutcome.NONE,
            gc.onFinalUpOrCancel(isCleanUp = true, elapsedMs = 200L)
        )

        // 1-finger long-press hold -> Left-Click drag hold, released on lift
        gc.onFirstFingerDown()
        assertTrue(gc.onLongPressTimeout())
        assertTrue(gc.isLeftDragHolding)
        assertEquals(
            McGestureClassifier.UpOutcome.RELEASE_LEFT_DRAG,
            gc.onFinalUpOrCancel(isCleanUp = true, elapsedMs = 600L)
        )

        // ACTION_CANCEL never fires a click
        gc.onFirstFingerDown()
        assertEquals(
            McGestureClassifier.UpOutcome.NONE,
            gc.onFinalUpOrCancel(isCleanUp = false, elapsedMs = 20L)
        )
    }

    @Test
    fun singleTapSequentialMacroRunsAllSlotsAndHonorsCancellation() = runBlocking {
        val isRunning = AtomicBoolean(false)
        val events = mutableListOf<Pair<Int, Boolean>>()
        val slots = listOf(
            MacroSlot(keyCode = KeyEvent.KEYCODE_1, delayMs = 0),
            MacroSlot(keyCode = KeyEvent.KEYCODE_E, delayMs = 5),
            MacroSlot(keyCode = KeyEvent.KEYCODE_SPACE, delayMs = 5)
        )
        val ran = executeMacroSequence(
            slots = slots,
            mode = MacroExecutionMode.SEQUENTIAL,
            isRunning = isRunning,
            tapHoldMs = InputDispatcher.MACRO_TAP_HOLD_MS,
            onAction = { code, pressed, _, _ ->
                events.add(code to pressed)
            }
        )
        assertTrue(ran)
        assertFalse(isRunning.get())
        assertEquals(
            listOf(
                KeyEvent.KEYCODE_1 to true,
                KeyEvent.KEYCODE_1 to false,
                KeyEvent.KEYCODE_E to true,
                KeyEvent.KEYCODE_E to false,
                KeyEvent.KEYCODE_SPACE to true,
                KeyEvent.KEYCODE_SPACE to false
            ),
            events
        )

        // Cancellation mid-sequence stops remaining slots and resets running flag
        var cancelled = false
        val cancelEvents = mutableListOf<Pair<Int, Boolean>>()
        val ranCancelled = executeMacroSequence(
            slots = slots,
            mode = MacroExecutionMode.SEQUENTIAL,
            isRunning = isRunning,
            tapHoldMs = 1L,
            isForceCancelled = { cancelled },
            onAction = { code, pressed, _, _ ->
                cancelEvents.add(code to pressed)
                if (!pressed) cancelled = true
            }
        )
        assertTrue(ranCancelled)
        assertFalse(isRunning.get())
        assertEquals(
            listOf(
                KeyEvent.KEYCODE_1 to true,
                KeyEvent.KEYCODE_1 to false
            ),
            cancelEvents
        )
    }

    @Test
    fun tenSlotMacroExecutesFullSequenceFromOneTapAndPreservesJsonCompatibility() = runBlocking {
        assertEquals(10, OverlayControl.MAX_MACRO_SLOTS)

        // 1. Backward compatibility: legacy 4-slot JSON loads cleanly
        val legacyFourSlotJson = """
            {
              "id": "legacy-4",
              "name": "Legacy Four",
              "controls": [
                {
                  "id": "m-4",
                  "type": "MACRO",
                  "name": "OldFour",
                  "keyCode": 45,
                  "macroExecutionMode": "SEQUENTIAL",
                  "simultaneousMode": false,
                  "macroDelayMs": 25,
                  "macroSlots": [
                    { "keyCode": 45, "delayMs": 0 },
                    { "keyCode": 33, "delayMs": 25 },
                    { "keyCode": 62, "delayMs": 40, "useCustomDelay": true },
                    { "keyCode": 34, "delayMs": 25 }
                  ]
                }
              ]
            }
        """.trimIndent()
        val parsedFour = ProfileJsonSerializer.fromJson(legacyFourSlotJson).getOrThrow().controls.single()
        assertEquals(4, parsedFour.effectiveMacroSlots().size)
        assertEquals(listOf(0, 25, 40, 25), parsedFour.effectiveMacroSlots().map { it.delayMs })

        // 2. Full 10-slot JSON round-trip (plus capping > 10 slots)
        val tenKeyCodes = listOf(
            KeyEvent.KEYCODE_1,
            KeyEvent.KEYCODE_2,
            KeyEvent.KEYCODE_3,
            KeyEvent.KEYCODE_4,
            KeyEvent.KEYCODE_5,
            KeyEvent.KEYCODE_6,
            KeyEvent.KEYCODE_7,
            KeyEvent.KEYCODE_8,
            KeyEvent.KEYCODE_9,
            KeyEvent.KEYCODE_0
        )
        val tenSlots = tenKeyCodes.mapIndexed { idx, code ->
            MacroSlot(
                keyCode = code,
                delayMs = if (idx == 0) 0 else idx * 5,
                useCustomDelay = idx > 0
            )
        }
        val tenProfile = ControlProfile(
            id = "ten-slot-profile",
            name = "Ten Slot Combo",
            controls = listOf(
                OverlayControl(
                    id = "m-10",
                    type = ControlType.MACRO,
                    name = "Combo10",
                    simultaneousMode = false,
                    macroExecutionMode = MacroExecutionMode.SEQUENTIAL,
                    macroDelayMs = 10,
                    macroSlots = tenSlots + MacroSlot(keyCode = KeyEvent.KEYCODE_Z, delayMs = 50)
                )
            )
        )
        val roundTrippedTen = ProfileJsonSerializer.fromJson(ProfileJsonSerializer.toJson(tenProfile))
            .getOrThrow()
            .controls
            .single()
        assertEquals(10, roundTrippedTen.macroSlots.size)
        assertEquals(tenKeyCodes, roundTrippedTen.effectiveMacroSlots().map { it.keyCode })

        // 3. Single call executes ALL 10 slots strictly in order (DOWN -> hold -> UP per slot)
        val isRunning = AtomicBoolean(false)
        val events = mutableListOf<Pair<Int, Boolean>>()
        val ran = executeMacroSequence(
            slots = roundTrippedTen.effectiveMacroSlots(),
            mode = MacroExecutionMode.SEQUENTIAL,
            isRunning = isRunning,
            tapHoldMs = 2L,
            onAction = { code, pressed, _, _ ->
                events.add(code to pressed)
            }
        )
        assertTrue(ran)
        assertFalse(isRunning.get())
        val expectedPairs = tenKeyCodes.flatMap { listOf(it to true, it to false) }
        assertEquals(expectedPairs, events)
    }

    @Test
    fun macroHandlesDuplicateSequentialKeysAndIsolatesConcurrentMacros() = runBlocking {
        // Duplicate keyCode across consecutive slots emits clean DOWN/UP pairs for every slot
        val dupGuard = AtomicBoolean(false)
        val dupEvents = mutableListOf<Pair<Int, Boolean>>()
        val dupSlots = listOf(
            MacroSlot(keyCode = KeyEvent.KEYCODE_E, delayMs = 0),
            MacroSlot(keyCode = KeyEvent.KEYCODE_E, delayMs = 2),
            MacroSlot(keyCode = KeyEvent.KEYCODE_E, delayMs = 2)
        )
        val dupRan = executeMacroSequence(
            slots = dupSlots,
            mode = MacroExecutionMode.SEQUENTIAL,
            isRunning = dupGuard,
            tapHoldMs = 2L,
            onAction = { code, pressed, _, _ -> dupEvents.add(code to pressed) }
        )
        assertTrue(dupRan)
        assertFalse(dupGuard.get())
        assertEquals(
            listOf(
                KeyEvent.KEYCODE_E to true,
                KeyEvent.KEYCODE_E to false,
                KeyEvent.KEYCODE_E to true,
                KeyEvent.KEYCODE_E to false,
                KeyEvent.KEYCODE_E to true,
                KeyEvent.KEYCODE_E to false
            ),
            dupEvents
        )

        // Two distinct macros run concurrently without blocking or colliding
        val guardA = AtomicBoolean(false)
        val guardB = AtomicBoolean(false)
        val eventsA = mutableListOf<Int>()
        val eventsB = mutableListOf<Int>()
        val jobA = launch(Dispatchers.Default) {
            executeMacroSequence(
                slots = listOf(
                    MacroSlot(KeyEvent.KEYCODE_Q, 0),
                    MacroSlot(KeyEvent.KEYCODE_W, 5),
                    MacroSlot(KeyEvent.KEYCODE_E, 5)
                ),
                mode = MacroExecutionMode.SEQUENTIAL,
                isRunning = guardA,
                tapHoldMs = 5L,
                onAction = { code, pressed, _, _ ->
                    if (pressed) synchronized(eventsA) { eventsA.add(code) }
                }
            )
        }
        val jobB = launch(Dispatchers.Default) {
            executeMacroSequence(
                slots = listOf(
                    MacroSlot(KeyEvent.KEYCODE_1, 0),
                    MacroSlot(KeyEvent.KEYCODE_2, 5),
                    MacroSlot(KeyEvent.KEYCODE_3, 5)
                ),
                mode = MacroExecutionMode.SEQUENTIAL,
                isRunning = guardB,
                tapHoldMs = 5L,
                onAction = { code, pressed, _, _ ->
                    if (pressed) synchronized(eventsB) { eventsB.add(code) }
                }
            )
        }
        jobA.join()
        jobB.join()
        assertFalse(guardA.get())
        assertFalse(guardB.get())
        assertEquals(listOf(KeyEvent.KEYCODE_Q, KeyEvent.KEYCODE_W, KeyEvent.KEYCODE_E), eventsA)
        assertEquals(listOf(KeyEvent.KEYCODE_1, KeyEvent.KEYCODE_2, KeyEvent.KEYCODE_3), eventsB)
    }

    @Test
    fun mouseButtonStateTrackerDetectsBitmaskChangesDuringMovesAndBackKey() {
        val tracker = MouseButtonStateTracker()
        val changes = mutableListOf<Pair<Int, Boolean>>()

        // Press LMB reported solely via buttonState bitmask on ACTION_MOVE/HOVER_MOVE
        assertTrue(tracker.update(MotionEvent.BUTTON_PRIMARY) { btn, down -> changes.add(btn to down) })
        assertTrue(tracker.isPressed(MotionEvent.BUTTON_PRIMARY))
        assertFalse(tracker.isPressed(MotionEvent.BUTTON_SECONDARY))

        // Holding LMB while pressing RMB emits ONLY RMB press
        assertTrue(
            tracker.update(MotionEvent.BUTTON_PRIMARY or MotionEvent.BUTTON_SECONDARY) { btn, down ->
                changes.add(btn to down)
            }
        )
        // Releasing LMB while keeping RMB held emits ONLY LMB release
        assertTrue(tracker.update(MotionEvent.BUTTON_SECONDARY) { btn, down -> changes.add(btn to down) })
        assertFalse(tracker.isPressed(MotionEvent.BUTTON_PRIMARY))
        assertTrue(tracker.isPressed(MotionEvent.BUTTON_SECONDARY))

        // Releasing all clears remaining RMB
        tracker.releaseAll { btn, down -> changes.add(btn to down) }
        assertEquals(0, tracker.currentMask())

        assertEquals(
            listOf(
                MotionEvent.BUTTON_PRIMARY to true,
                MotionEvent.BUTTON_SECONDARY to true,
                MotionEvent.BUTTON_PRIMARY to false,
                MotionEvent.BUTTON_SECONDARY to false
            ),
            changes
        )

        // Mouse KEYCODE_BACK interception matches SOURCE_MOUSE and SOURCE_MOUSE_RELATIVE only
        assertTrue(MouseButtonProtocol.isMouseBackKey(KeyEvent.KEYCODE_BACK, InputDevice.SOURCE_MOUSE))
        assertTrue(MouseButtonProtocol.isMouseBackKey(KeyEvent.KEYCODE_BACK, InputDevice.SOURCE_MOUSE_RELATIVE))
        assertFalse(MouseButtonProtocol.isMouseBackKey(KeyEvent.KEYCODE_BACK, InputDevice.SOURCE_KEYBOARD))
        assertFalse(MouseButtonProtocol.isMouseBackKey(KeyEvent.KEYCODE_SPACE, InputDevice.SOURCE_MOUSE))

        // Minimum 40ms hold calculation
        assertEquals(40L, MouseButtonProtocol.MIN_MAPPED_MOUSE_HOLD_MS)
        assertEquals(25L, MouseButtonProtocol.computeRemainingHoldDelayMs(1000L, 1015L))
        assertEquals(0L, MouseButtonProtocol.computeRemainingHoldDelayMs(1000L, 1040L))
        assertEquals(0L, MouseButtonProtocol.computeRemainingHoldDelayMs(1000L, 1100L))
    }

    @Test
    fun virtualPointerTableSupportsConcurrentWasdAndMappedLmbRmbWithRobloxSize() {
        assertEquals(0.1f, VirtualPointerTable.ACTIVE_TOUCH_SIZE, 0.0001f)
        assertEquals(1.0f, VirtualPointerTable.ACTIVE_TOUCH_PRESSURE, 0.0001f)

        val table = VirtualPointerTable()
        val wasdDown = table.down(KeyEventMetadata.VIRTUAL_TOUCH_POINTER_ID, 220f, 600f, 100L)!!
        assertEquals(MotionEvent.ACTION_DOWN, wasdDown.action)
        assertEquals(1, wasdDown.pointerCount)

        // Mapped LMB pressed while WASD is held -> ACTION_POINTER_DOWN at index 1
        val lmbDown = table.down(KeyEventMetadata.MAPPED_LMB_POINTER_ID, 1500f, 700f, 110L)!!
        assertEquals(MotionEvent.ACTION_POINTER_DOWN, lmbDown.action and MotionEvent.ACTION_MASK)
        assertEquals(1, lmbDown.action shr MotionEvent.ACTION_POINTER_INDEX_SHIFT)
        assertEquals(2, lmbDown.pointerCount)

        // Mapped RMB pressed while WASD + LMB are held -> ACTION_POINTER_DOWN at index 2
        val rmbDown = table.down(KeyEventMetadata.MAPPED_RMB_POINTER_ID, 1650f, 550f, 120L)!!
        assertEquals(MotionEvent.ACTION_POINTER_DOWN, rmbDown.action and MotionEvent.ACTION_MASK)
        assertEquals(2, rmbDown.action shr MotionEvent.ACTION_POINTER_INDEX_SHIFT)
        assertEquals(3, rmbDown.pointerCount)

        // Camera Cursor (20) + Virtual Cursor (21) compose cleanly while WASD + LMB are active
        val camDown = table.down(KeyEventMetadata.POINTER_ID_CAMERA, 1300f, 380f, 125L)!!
        assertEquals(MotionEvent.ACTION_POINTER_DOWN, camDown.action and MotionEvent.ACTION_MASK)
        assertEquals(4, camDown.pointerCount)

        val mcDown = table.down(KeyEventMetadata.POINTER_ID_VIRTUAL_CURSOR, 800f, 450f, 130L)!!
        assertEquals(MotionEvent.ACTION_POINTER_DOWN, mcDown.action and MotionEvent.ACTION_MASK)
        assertEquals(5, mcDown.pointerCount)

        // Releasing LMB lifts ONLY pointer index 1 via ACTION_POINTER_UP
        val lmbUp = table.up(KeyEventMetadata.MAPPED_LMB_POINTER_ID, 1500f, 700f, 160L)!!
        assertEquals(MotionEvent.ACTION_POINTER_UP, lmbUp.action and MotionEvent.ACTION_MASK)
        assertEquals(1, lmbUp.action shr MotionEvent.ACTION_POINTER_INDEX_SHIFT)
        assertEquals(5, lmbUp.pointerCount)
        assertEquals(4, table.activeCount())

        // Flush all releases remaining pointers including 20 & 21 cleanly down to ACTION_UP
        val flush = table.flushAll(170L)
        assertEquals(4, flush.size)
        assertEquals(MotionEvent.ACTION_UP, flush.last().action)
        assertEquals(0, table.activeCount())
    }

    @Test
    fun shizukuMouseReaderParsesGeteventRelativeAndButtonLines() {
        assertEquals(-1, ShizukuMouseReader.parseSignedHexInt32("ffffffff"))
        assertEquals(-5, ShizukuMouseReader.parseSignedHexInt32("fffffffb"))
        assertEquals(12, ShizukuMouseReader.parseSignedHexInt32("0000000c"))

        val parser = ShizukuMouseReader.GeteventLineParser()
        val moves = mutableListOf<Pair<Int, Int>>()
        val buttons = mutableListOf<Pair<Int, Boolean>>()
        var firstEventCalls = 0

        val sampleLines = listOf(
            "/dev/input/event4: EV_REL       REL_X                fffffffd            ",
            "/dev/input/event4: EV_REL       REL_X                ffffffff            ",
            "/dev/input/event4: EV_REL       REL_Y                00000007            ",
            "/dev/input/event4: EV_SYN       SYN_REPORT           00000000            ",
            "/dev/input/event4: EV_KEY       BTN_LEFT             DOWN                ",
            "/dev/input/event4: EV_SYN       SYN_REPORT           00000000            ",
            "/dev/input/event4: EV_KEY       BTN_LEFT             UP                  ",
            "/dev/input/event4: EV_KEY       BTN_RIGHT            00000001            ",
            "/dev/input/event4: EV_KEY       BTN_RIGHT            00000000            "
        )

        for (line in sampleLines) {
            parser.feedLine(
                line = line,
                onFirstEvent = { firstEventCalls++ },
                onMove = { dx, dy -> moves.add(dx to dy) },
                onButton = { btn, down -> buttons.add(btn to down) }
            )
        }

        assertEquals(1, firstEventCalls)
        assertEquals(listOf(-4 to 7), moves)
        assertEquals(
            listOf(
                MotionEvent.BUTTON_PRIMARY to true,
                MotionEvent.BUTTON_PRIMARY to false,
                MotionEvent.BUTTON_SECONDARY to true,
                MotionEvent.BUTTON_SECONDARY to false
            ),
            buttons
        )
    }
}
