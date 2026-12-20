package com.example

import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import androidx.compose.ui.graphics.Color
import com.example.data.ProfileJsonSerializer
import com.example.input.InputDispatcher
import com.example.input.KeyEventMetadata
import com.example.input.MonitorMotionTracker
import com.example.input.NexusInputCapture
import com.example.input.NexusPointerTable
import com.example.input.NexusTouchEngine
import com.example.input.executeMacroSequence
import java.nio.ByteBuffer
import java.nio.ByteOrder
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
    fun cameraAndCursorUseDedicatedNonConflictingPointerIds() {
        assertEquals(20, KeyEventMetadata.POINTER_ID_CAMERA)
        assertEquals(21, KeyEventMetadata.POINTER_ID_VIRTUAL_CURSOR)
        assertEquals(21, KeyEventMetadata.POINTER_ID_CURSOR)
        assertEquals(8, KeyEventMetadata.VIRTUAL_TOUCH_POINTER_ID)
        assertEquals(11, KeyEventMetadata.MAPPED_LMB_POINTER_ID)
        assertEquals(12, KeyEventMetadata.MAPPED_RMB_POINTER_ID)
        assertEquals(13, KeyEventMetadata.MAPPED_MMB_POINTER_ID)

        val ids = setOf(
            0,
            1,
            KeyEventMetadata.VIRTUAL_TOUCH_POINTER_ID,
            KeyEventMetadata.MAPPED_LMB_POINTER_ID,
            KeyEventMetadata.MAPPED_RMB_POINTER_ID,
            KeyEventMetadata.MAPPED_MMB_POINTER_ID,
            KeyEventMetadata.POINTER_ID_CAMERA,
            KeyEventMetadata.POINTER_ID_CURSOR
        )
        assertEquals(8, ids.size)
    }

    @Test
    fun cameraBoundsUse80PxEdgeMarginsAndRightHalfAnchor() {
        val bounds = NexusTouchEngine.computeCameraBounds(screenWidthPx = 2000, screenHeightPx = 1000)
        assertEquals(1360f, bounds.anchorX, 1f)
        assertEquals(350f, bounds.anchorY, 1f)
        assertEquals(80f, bounds.minX, 0.5f)
        assertEquals(1920f, bounds.maxX, 0.5f)
        assertEquals(80f, bounds.minY, 0.5f)
        assertEquals(920f, bounds.maxY, 0.5f)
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

    private fun encodeInputEvent(is64Bit: Boolean, type: Int, code: Int, value: Int): ByteBuffer {
        val size = if (is64Bit) NexusInputCapture.PACKET_SIZE_64 else NexusInputCapture.PACKET_SIZE_32
        val typeOff = if (is64Bit) 16 else 8
        val codeOff = if (is64Bit) 18 else 10
        val valOff = if (is64Bit) 20 else 12
        return ByteBuffer.allocate(size).order(ByteOrder.LITTLE_ENDIAN).apply {
            putShort(typeOff, type.toShort())
            putShort(codeOff, code.toShort())
            putInt(valOff, value)
        }
    }

    @Test
    fun parseMouseEventNodesFiltersProcBusInputDevicesCorrectly() {
        val proc = """
            I: Bus=0018 Vendor=0001 Product=0002 Version=0001
            N: Name="goodix_ts"
            H: Handlers=event1

            I: Bus=0003 Vendor=046d Product=c077 Version=0111
            N: Name="Logitech USB Optical Mouse"
            H: Handlers=mouse0 event4

            I: Bus=0003 Vendor=0001 Product=0001 Version=0100
            N: Name="AT Translated Set 2 keyboard"
            H: Handlers=sysrq kbd event0

            I: Bus=0005 Vendor=1234 Product=5678 Version=0100
            N: Name="Bluetooth Mouse"
            H: Handlers=mouse1 event7
        """.trimIndent()
        assertEquals(listOf("event4", "event7"), NexusInputCapture.parseMouseEventNodes(proc))
    }

    @Test
    fun binaryInputEventParser64BitIgnoresEvAbsAndAccumulatesMouseDeltas() {
        val parser = NexusInputCapture.BinaryInputEventParser(is64Bit = true)
        assertEquals(24, parser.packetSize)
        val rawLogs = mutableListOf<String>()
        val moves = mutableListOf<Pair<Int, Int>>()
        val buttons = mutableListOf<Pair<Int, Boolean>>()

        val packets = listOf(
            encodeInputEvent(true, NexusInputCapture.EV_ABS, 53, 1024),
            encodeInputEvent(true, NexusInputCapture.EV_ABS, 54, 512),
            encodeInputEvent(true, NexusInputCapture.EV_REL, NexusInputCapture.REL_X, -3),
            encodeInputEvent(true, NexusInputCapture.EV_REL, NexusInputCapture.REL_X, -1),
            encodeInputEvent(true, NexusInputCapture.EV_REL, NexusInputCapture.REL_Y, 7),
            encodeInputEvent(true, NexusInputCapture.EV_SYN, NexusInputCapture.SYN_REPORT, 0),
            encodeInputEvent(true, NexusInputCapture.EV_KEY, NexusInputCapture.BTN_LEFT, 1),
            encodeInputEvent(true, NexusInputCapture.EV_KEY, NexusInputCapture.BTN_LEFT, 2), // autorepeat ignored
            encodeInputEvent(true, NexusInputCapture.EV_KEY, NexusInputCapture.BTN_LEFT, 0),
            encodeInputEvent(true, NexusInputCapture.EV_KEY, NexusInputCapture.BTN_RIGHT, 1),
            encodeInputEvent(true, NexusInputCapture.EV_KEY, NexusInputCapture.BTN_RIGHT, 0)
        )

        for (pkt in packets) {
            parser.feedPacket(
                buffer = pkt,
                onRawMouse = { t, c, v -> rawLogs.add("t=$t c=$c v=$v") },
                onMove = { dx, dy -> moves.add(dx to dy) },
                onButton = { btn, down -> buttons.add(btn to down) }
            )
        }

        assertEquals(7, rawLogs.size)
        assertTrue(rawLogs.none { it.startsWith("t=3 ") })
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
    fun nexusPointerTableValidatesIdsAndConstantsOnJvm() {
        assertFalse(NexusPointerTable.isValidPointerId(-1))
        assertFalse(NexusPointerTable.isValidPointerId(16))
        assertFalse(NexusPointerTable.isValidPointerId(19))
        assertFalse(NexusPointerTable.isValidPointerId(22))
        assertTrue(NexusPointerTable.isValidPointerId(0))
        assertTrue(NexusPointerTable.isValidPointerId(15))
        assertTrue(NexusPointerTable.isValidPointerId(NexusPointerTable.POINTER_ID_CAMERA))
        assertTrue(NexusPointerTable.isValidPointerId(NexusPointerTable.POINTER_ID_VIRTUAL_CURSOR))
        assertEquals(20, NexusPointerTable.POINTER_ID_CAMERA)
        assertEquals(21, NexusPointerTable.POINTER_ID_VIRTUAL_CURSOR)
        assertEquals(0.1f, NexusPointerTable.ACTIVE_TOUCH_SIZE, 0.0001f)
        assertEquals(1.0f, NexusPointerTable.ACTIVE_TOUCH_PRESSURE, 0.0001f)
        assertEquals(40L, NexusPointerTable.MIN_CLICK_HOLD_MS)
        assertTrue(MonitorMotionTracker.isInjectedNexusPointerId(20))
        assertTrue(MonitorMotionTracker.isInjectedNexusPointerId(21))
        assertFalse(MonitorMotionTracker.isInjectedNexusPointerId(0))
    }

    @Test
    fun clickPulseHoldMeetsMinimumRegistrationThreshold() {
        assertTrue(InputDispatcher.MIN_CLICK_PULSE_HOLD_MS in 40L..55L)
        assertEquals(45L, InputDispatcher.MIN_CLICK_PULSE_HOLD_MS)
        assertEquals(40L, InputDispatcher.MACRO_TAP_HOLD_MS)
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
    fun binaryInputEventParser32BitAndMonitorMotionTrackerWorkAccurately() {
        val parser32 = NexusInputCapture.BinaryInputEventParser(is64Bit = false)
        assertEquals(16, parser32.packetSize)
        val moves32 = mutableListOf<Pair<Int, Int>>()
        val buttons32 = mutableListOf<Pair<Int, Boolean>>()

        val packets32 = listOf(
            encodeInputEvent(false, NexusInputCapture.EV_REL, NexusInputCapture.REL_X, 10),
            encodeInputEvent(false, NexusInputCapture.EV_REL, NexusInputCapture.REL_Y, -10),
            encodeInputEvent(false, NexusInputCapture.EV_SYN, NexusInputCapture.SYN_REPORT, 0),
            encodeInputEvent(false, NexusInputCapture.EV_KEY, NexusInputCapture.BTN_LEFT, 1),
            encodeInputEvent(false, NexusInputCapture.EV_KEY, NexusInputCapture.BTN_LEFT, 0)
        )
        for (pkt in packets32) {
            parser32.feedPacket(
                buffer = pkt,
                onRawMouse = { _, _, _ -> },
                onMove = { dx, dy -> moves32.add(dx to dy) },
                onButton = { btn, down -> buttons32.add(btn to down) }
            )
        }
        assertEquals(listOf(10 to -10), moves32)
        assertEquals(
            listOf(
                MotionEvent.BUTTON_PRIMARY to true,
                MotionEvent.BUTTON_PRIMARY to false
            ),
            buttons32
        )

        val tracker = MonitorMotionTracker()
        val rawLogs = mutableListOf<String>()
        val monMoves = mutableListOf<Pair<Int, Int>>()
        val monButtons = mutableListOf<Pair<Int, Boolean>>()

        // Initial position sample seeds lastX/lastY
        tracker.feed(MotionEvent.ACTION_HOVER_MOVE, 100f, 200f, 0f, 0f, 0, rawLogs::add, { dx, dy -> monMoves.add(dx to dy) }, { b, d -> monButtons.add(b to d) })
        // Fallback delta from x/y with sub-pixel accumulation
        tracker.feed(MotionEvent.ACTION_HOVER_MOVE, 100.6f, 200f, 0f, 0f, 0, rawLogs::add, { dx, dy -> monMoves.add(dx to dy) }, { b, d -> monButtons.add(b to d) })
        tracker.feed(MotionEvent.ACTION_HOVER_MOVE, 101.2f, 201f, 0f, 0f, 0, rawLogs::add, { dx, dy -> monMoves.add(dx to dy) }, { b, d -> monButtons.add(b to d) })
        // Relative axis takes precedence when non-zero, plus LMB press/release
        tracker.feed(MotionEvent.ACTION_MOVE, 105f, 205f, 5f, -4f, MotionEvent.BUTTON_PRIMARY, rawLogs::add, { dx, dy -> monMoves.add(dx to dy) }, { b, d -> monButtons.add(b to d) })
        tracker.feed(MotionEvent.ACTION_UP, 105f, 205f, 0f, 0f, 0, rawLogs::add, { dx, dy -> monMoves.add(dx to dy) }, { b, d -> monButtons.add(b to d) })

        assertEquals(3, rawLogs.size)
        assertTrue(rawLogs.all { it.startsWith("CORE_RAW: mon ") })
        assertEquals(listOf(1 to 1, 5 to -4), monMoves)
        assertEquals(
            listOf(
                MotionEvent.BUTTON_PRIMARY to true,
                MotionEvent.BUTTON_PRIMARY to false
            ),
            monButtons
        )
    }
}
