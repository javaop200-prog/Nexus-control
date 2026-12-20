package com.example

import android.content.Context
import android.view.InputDevice
import android.view.KeyCharacterMap
import android.view.KeyEvent
import android.view.MotionEvent
import androidx.test.core.app.ApplicationProvider
import com.example.input.KeyEventMetadata
import com.example.input.NexusPointerTable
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

    @Test
    fun `unified pointer table rejects invalid ids and composes multi-touch`() {
        val table = NexusPointerTable()
        assertEquals(null, table.down(-1, 100f, 100f, 1_000L))
        assertEquals(null, table.down(17, 200f, 200f, 1_001L))
        assertEquals(0, table.activeCount())

        val camDown = table.down(NexusPointerTable.POINTER_ID_CAMERA, 900f, 360f, 1_000L)!!
        assertEquals(MotionEvent.ACTION_DOWN, camDown.action)
        assertEquals(1, camDown.pointerCount)
        assertEquals(InputDevice.SOURCE_TOUCHSCREEN, camDown.source)
        assertEquals(0, camDown.buttonState)
        assertEquals(1_000L, camDown.downTime)

        val vtDown = table.down(KeyEventMetadata.VIRTUAL_TOUCH_POINTER_ID, 420f, 240f, 1_005L)!!
        assertEquals(MotionEvent.ACTION_POINTER_DOWN, vtDown.action and MotionEvent.ACTION_MASK)
        assertEquals(2, vtDown.pointerCount)
        assertTrue(vtDown.eventTime >= 1_005L)

        val camMove = table.move(NexusPointerTable.POINTER_ID_CAMERA, 920f, 375f, 1_010L)!!
        assertEquals(MotionEvent.ACTION_MOVE, camMove.action)
        assertEquals(2, camMove.pointerCount)

        val camUp = table.up(NexusPointerTable.POINTER_ID_CAMERA, 920f, 375f, 1_015L)!!
        assertEquals(MotionEvent.ACTION_POINTER_UP, camUp.action and MotionEvent.ACTION_MASK)
        assertEquals(1, table.activeCount())

        val vtUp = table.up(KeyEventMetadata.VIRTUAL_TOUCH_POINTER_ID, 420f, 240f, 1_020L)!!
        assertEquals(MotionEvent.ACTION_UP, vtUp.action)
        assertEquals(0, table.activeCount())

        table.down(0, 100f, 100f, 1_030L)
        table.down(NexusPointerTable.POINTER_ID_VIRTUAL_CURSOR, 500f, 300f, 1_035L)
        val flush = table.releaseAll(1_050L)
        assertEquals(2, flush.size)
        assertEquals(MotionEvent.ACTION_UP, flush.last().action)
        assertEquals(0, table.activeCount())
    }

    @Test
    fun `unified pointer table supports concurrent wasd mapped buttons and cursors`() {
        val table = NexusPointerTable()
        val wasdDown = table.down(KeyEventMetadata.VIRTUAL_TOUCH_POINTER_ID, 220f, 600f, 100L)!!
        assertEquals(MotionEvent.ACTION_DOWN, wasdDown.action)
        assertEquals(1, wasdDown.pointerCount)

        val lmbDown = table.down(KeyEventMetadata.MAPPED_LMB_POINTER_ID, 1500f, 700f, 110L)!!
        assertEquals(MotionEvent.ACTION_POINTER_DOWN, lmbDown.action and MotionEvent.ACTION_MASK)
        assertEquals(1, lmbDown.action shr MotionEvent.ACTION_POINTER_INDEX_SHIFT)
        assertEquals(2, lmbDown.pointerCount)

        val rmbDown = table.down(KeyEventMetadata.MAPPED_RMB_POINTER_ID, 1650f, 550f, 120L)!!
        assertEquals(MotionEvent.ACTION_POINTER_DOWN, rmbDown.action and MotionEvent.ACTION_MASK)
        assertEquals(2, rmbDown.action shr MotionEvent.ACTION_POINTER_INDEX_SHIFT)
        assertEquals(3, rmbDown.pointerCount)

        val camDown = table.down(KeyEventMetadata.POINTER_ID_CAMERA, 1300f, 380f, 125L)!!
        assertEquals(MotionEvent.ACTION_POINTER_DOWN, camDown.action and MotionEvent.ACTION_MASK)
        assertEquals(4, camDown.pointerCount)

        val mcDown = table.down(KeyEventMetadata.POINTER_ID_VIRTUAL_CURSOR, 800f, 450f, 130L)!!
        assertEquals(MotionEvent.ACTION_POINTER_DOWN, mcDown.action and MotionEvent.ACTION_MASK)
        assertEquals(5, mcDown.pointerCount)

        val lmbUp = table.up(KeyEventMetadata.MAPPED_LMB_POINTER_ID, 1500f, 700f, 160L)!!
        assertEquals(MotionEvent.ACTION_POINTER_UP, lmbUp.action and MotionEvent.ACTION_MASK)
        assertEquals(1, lmbUp.action shr MotionEvent.ACTION_POINTER_INDEX_SHIFT)
        assertEquals(5, lmbUp.pointerCount)
        assertEquals(4, table.activeCount())

        val flush = table.releaseAll(170L)
        assertEquals(4, flush.size)
        assertEquals(MotionEvent.ACTION_UP, flush.last().action)
        assertEquals(0, table.activeCount())
    }
}
