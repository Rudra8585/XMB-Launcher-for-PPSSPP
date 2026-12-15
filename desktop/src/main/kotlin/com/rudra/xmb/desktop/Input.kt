package com.rudra.xmb.desktop

import android.view.KeyEvent
import java.lang.foreign.Arena
import java.lang.foreign.FunctionDescriptor
import java.lang.foreign.Linker
import java.lang.foreign.MemorySegment
import java.lang.foreign.SymbolLookup
import java.lang.foreign.ValueLayout
import java.lang.invoke.MethodHandle

/**
 * Xbox-style controllers through Windows' XInput, called directly (no extra library). Each button is
 * passed on as the Android key code a controller gives on the phone, so the shared menu handles it
 * the same way; held directions repeat. Other controllers work through Steam Input and the like.
 */
class Gamepad(private val press: (keyCode: Int, repeat: Int) -> Unit) {
    private val getState: MethodHandle?
    private val arena = Arena.ofAuto()
    private val state: MemorySegment = arena.allocate(16)
    private var held = HashSet<Int>()
    private val since = HashMap<Int, Long>()
    private val lastRepeat = HashMap<Int, Long>()
    private val repeats = HashMap<Int, Int>()
    private var nextProbe = 0L
    private var pad = -1

    init {
        getState = try {
            val lib = SymbolLookup.libraryLookup("xinput1_4", arena)
            Linker.nativeLinker().downcallHandle(
                lib.find("XInputGetState").get(),
                FunctionDescriptor.of(ValueLayout.JAVA_INT, ValueLayout.JAVA_INT, ValueLayout.ADDRESS),
            )
        } catch (e: Throwable) {
            System.err.println("No XInput: $e")
            null
        }
    }

    fun poll() {
        val h = getState ?: return
        val now = System.nanoTime()
        if (pad < 0) {
            if (now < nextProbe) return
            nextProbe = now + 1_000_000_000L // look for a controller once a second
            for (i in 0 until 4) if ((h.invokeWithArguments(i, state) as Int) == 0) { pad = i; break }
            if (pad < 0) return
        }
        if ((h.invokeWithArguments(pad, state) as Int) != 0) { pad = -1; held.clear(); return }
        val buttons = state.get(ValueLayout.JAVA_SHORT, 4).toInt() and 0xFFFF
        val lx = state.get(ValueLayout.JAVA_SHORT, 8).toInt()
        val ly = state.get(ValueLayout.JAVA_SHORT, 10).toInt()
        val down = HashSet<Int>()
        if (buttons and 0x0001 != 0 || ly > DEAD) down += KeyEvent.KEYCODE_DPAD_UP
        if (buttons and 0x0002 != 0 || ly < -DEAD) down += KeyEvent.KEYCODE_DPAD_DOWN
        if (buttons and 0x0004 != 0 || lx < -DEAD) down += KeyEvent.KEYCODE_DPAD_LEFT
        if (buttons and 0x0008 != 0 || lx > DEAD) down += KeyEvent.KEYCODE_DPAD_RIGHT
        if (buttons and 0x1000 != 0) down += KeyEvent.KEYCODE_BUTTON_A
        if (buttons and 0x2000 != 0) down += KeyEvent.KEYCODE_BUTTON_B
        if (buttons and 0x4000 != 0) down += KeyEvent.KEYCODE_BUTTON_X
        if (buttons and 0x8000 != 0) down += KeyEvent.KEYCODE_BUTTON_Y
        if (buttons and 0x0010 != 0) down += KeyEvent.KEYCODE_BUTTON_START
        if (buttons and 0x0020 != 0) down += KeyEvent.KEYCODE_BUTTON_SELECT
        if (buttons and 0x0080 != 0) down += KeyEvent.KEYCODE_BUTTON_THUMBR
        if (buttons and 0x0100 != 0) down += KeyEvent.KEYCODE_BUTTON_L1
        if (buttons and 0x0200 != 0) down += KeyEvent.KEYCODE_BUTTON_R1
        for (k in down) {
            if (k !in held) {
                press(k, 0); since[k] = now; lastRepeat[k] = now; repeats[k] = 0
            } else if (k in REPEATS && now - since[k]!! > 380_000_000L && now - lastRepeat[k]!! > 90_000_000L) {
                val n = (repeats[k] ?: 0) + 1
                repeats[k] = n
                press(k, n); lastRepeat[k] = now
            }
        }
        held = down
    }

    companion object {
        private const val DEAD = 16000
        private val REPEATS = setOf(KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT)
    }
}
