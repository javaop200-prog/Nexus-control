package com.example

import android.content.Context
import android.view.InputDevice
import android.view.KeyCharacterMap
import android.view.KeyEvent
import androidx.test.core.app.ApplicationProvider
import com.example.input.KeyEventMetadata
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ExampleRobolectricTest {

    @Test
    fun `read string from context`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val appName = context.getString(R.string.app_name)
        assertEquals("Nexus Control", appName)
    }

    @Test
    fun `hardware key events include scan codes non-virtual deviceId sources and monotonic timestamps`() {
        val factory = KeyEventMetadata.HardwareKeyEventFactory()

        val wDown = factory.build(KeyEvent.KEYCODE_W, KeyEvent.ACTION_DOWN, 0, nowMs = 1000L)
        val wUp = factory.build(KeyEvent.KEYCODE_W, KeyEvent.ACTION_UP, 0, nowMs = 1000L)

        assertEquals(KeyEvent.ACTION_DOWN, wDown.action)
        assertEquals(KeyEvent.ACTION_UP, wUp.action)
        assertEquals(17, wDown.scanCode)
        assertEquals(17, wUp.scanCode)
        assertEquals(InputDevice.SOURCE_KEYBOARD, wDown.source)
        assertTrue(wDown.deviceId > 0)
        assertNotEquals(0, wDown.deviceId)
        assertNotEquals(KeyCharacterMap.VIRTUAL_KEYBOARD, wDown.deviceId)
        assertEquals(1000L, wDown.downTime)
        assertEquals(1000L, wDown.eventTime)
        assertEquals(wDown.downTime, wUp.downTime)
        assertTrue(wUp.eventTime > wUp.downTime)

        val arrowDown = factory.build(KeyEvent.KEYCODE_DPAD_UP, KeyEvent.ACTION_DOWN, 0, nowMs = 2000L)
        assertEquals(103, arrowDown.scanCode)
        assertEquals(InputDevice.SOURCE_KEYBOARD or InputDevice.SOURCE_DPAD, arrowDown.source)

        val shiftDown = factory.build(KeyEvent.KEYCODE_SHIFT_LEFT, KeyEvent.ACTION_DOWN, 0, nowMs = 2100L)
        assertEquals(42, shiftDown.scanCode)
        assertTrue((shiftDown.metaState and KeyEvent.META_SHIFT_ON) != 0)
        assertTrue((shiftDown.metaState and KeyEvent.META_SHIFT_LEFT_ON) != 0)

        assertEquals(30, KeyEventMetadata.resolveScanCode(KeyEvent.KEYCODE_A))
        assertEquals(31, KeyEventMetadata.resolveScanCode(KeyEvent.KEYCODE_S))
        assertEquals(32, KeyEventMetadata.resolveScanCode(KeyEvent.KEYCODE_D))
        assertEquals(57, KeyEventMetadata.resolveScanCode(KeyEvent.KEYCODE_SPACE))
    }

    @Test
    fun `joystick square axial clamping outputs full corner axes while round clamps radially`() {
        val defaultJoystick = com.example.model.OverlayControl(type = com.example.model.ControlType.JOYSTICK)
        assertEquals(com.example.model.JoystickShape.SQUARE, defaultJoystick.joystickShape)

        val squareCorner = com.example.model.JoystickShape.SQUARE.computeAxes(100f, -100f, 100f)
        assertEquals(1f, squareCorner.normX, 0.0001f)
        assertEquals(-1f, squareCorner.normY, 0.0001f)
        assertEquals(1f, squareCorner.magnitude, 0.0001f)

        val roundCorner = com.example.model.JoystickShape.ROUND.computeAxes(100f, -100f, 100f)
        assertEquals(0.7071f, roundCorner.normX, 0.001f)
        assertEquals(-0.7071f, roundCorner.normY, 0.001f)
        assertEquals(1f, roundCorner.magnitude, 0.001f)

        val profile = com.example.model.ControlProfile(
            name = "JoystickShapeTest",
            controls = listOf(
                defaultJoystick.copy(id = "sq", joystickShape = com.example.model.JoystickShape.SQUARE),
                defaultJoystick.copy(id = "rd", joystickShape = com.example.model.JoystickShape.ROUND)
            )
        )
        val json = com.example.data.ProfileJsonSerializer.toJson(profile)
        val parsed = com.example.data.ProfileJsonSerializer.fromJson(json).getOrThrow()
        assertEquals(com.example.model.JoystickShape.SQUARE, parsed.controls.first { it.id == "sq" }.joystickShape)
        assertEquals(com.example.model.JoystickShape.ROUND, parsed.controls.first { it.id == "rd" }.joystickShape)
    }
}
