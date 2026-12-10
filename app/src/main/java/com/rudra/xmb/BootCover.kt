package com.rudra.xmb

import android.accessibilityservice.AccessibilityService
import android.content.Context
import android.graphics.Color
import android.graphics.PixelFormat
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import android.view.View
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent

/**
 * Holds the screen black at power-on, over the status bar, until the menu is up. Never over the lock
 * screen, which the player has to see: on a locked device the cover goes up the moment it is unlocked,
 * when Android would otherwise show its placeholder home and status bar until the menu comes.
 *
 * Between the boot animation and the unlock Android shows its own placeholder home with the status bar,
 * and this app's home screen can't run before the unlock (Android would then forget the user's choice of
 * home app). An accessibility service that runs before the unlock is started by Android itself, early,
 * and only an accessibility overlay can sit above the status bar. It reads nothing: it asks for no
 * events and no window content. It has to be turned on in Settings › Accessibility.
 *
 * Everything here is wrapped so that it can never take the app down with it.
 */
class BootCover : AccessibilityService() {
    private val handler = Handler(Looper.getMainLooper())
    private var view: View? = null

    override fun onServiceConnected() {
        current = this
        try {
            // Only at power-on: Android also connects the service when it is turned on, or after a crash.
            if (SystemClock.elapsedRealtime() > BOOT_WINDOW_MS || menuUp || !wanted(this)) return
            // Never over the lock screen: wait for the unlock, then cover what comes before the menu.
            if (locked()) waitForUnlock() else cover()
        } catch (e: Exception) {
            Log.w(TAG, "Boot cover not shown", e)
        }
    }

    private fun locked() = (getSystemService(KEYGUARD_SERVICE) as? android.app.KeyguardManager)?.isKeyguardLocked == true

    private fun cover() {
        if (view != null || menuUp) return
        view = addBlack()
        Log.i(TAG, "Boot cover up")
        handler.postDelayed({ remove() }, MAX_MS) // in case the menu never comes
    }

    private var unlockReceiver: android.content.BroadcastReceiver? = null

    /**
     * Covers the screen as soon as the lock screen goes: told by Android (USER_PRESENT), and checked
     * often as well, as that message can come late. Gives up if the menu is already up, or after a while.
     */
    private fun waitForUnlock() {
        val since = SystemClock.elapsedRealtime()
        fun done() {
            handler.removeCallbacks(poll)
            unlockReceiver?.let { r -> try { unregisterReceiver(r) } catch (e: Exception) {} }
            unlockReceiver = null
        }
        fun unlocked() {
            done()
            try { cover() } catch (e: Exception) { Log.w(TAG, "Boot cover not shown", e) }
        }
        poll = Runnable {
            when {
                menuUp || SystemClock.elapsedRealtime() - since > UNLOCK_WAIT_MS -> done()
                !locked() -> unlocked()
                else -> handler.postDelayed(poll, POLL_MS)
            }
        }
        unlockReceiver = object : android.content.BroadcastReceiver() {
            override fun onReceive(c: Context?, i: android.content.Intent?) { if (!menuUp) unlocked() else done() }
        }.also { r ->
            try { registerReceiver(r, android.content.IntentFilter(android.content.Intent.ACTION_USER_PRESENT)) } catch (e: Exception) {}
        }
        handler.postDelayed(poll, POLL_MS)
        Log.i(TAG, "Boot cover waiting for the unlock")
    }

    private var poll = Runnable {}

    /** A black window above everything, the status bar included. */
    private fun addBlack(): View {
        val v = View(this).apply { setBackgroundColor(Color.BLACK) }
        val lp = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT, // so it can fade
        )
        if (Build.VERSION.SDK_INT >= 28) {
            lp.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
        }
        if (Build.VERSION.SDK_INT >= 30) lp.fitInsetsTypes = 0
        getSystemService(WindowManager::class.java).addView(v, lp)
        return v
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {}
    override fun onInterrupt() {}

    override fun onDestroy() {
        handler.removeCallbacks(poll)
        unlockReceiver?.let { r -> try { unregisterReceiver(r) } catch (e: Exception) {} }
        unlockReceiver = null
        remove()
        if (current === this) current = null
        super.onDestroy()
    }

    private fun remove() {
        handler.removeCallbacksAndMessages(null)
        try {
            view?.let {
                getSystemService(WindowManager::class.java).removeView(it)
                Log.i(TAG, "Boot cover down")
            }
        } catch (e: Exception) {
            Log.w(TAG, "Boot cover not removed", e)
        }
        view = null
    }

    companion object {
        private const val TAG = "BootCover"
        private const val KEY = "coverAtBoot"
        /** The cover only goes up this soon after the device started. */
        private const val BOOT_WINDOW_MS = 90_000L
        private const val MAX_MS = 15_000L
        /** How long a locked device is waited for: past this the cover isn't wanted any more. */
        private const val UNLOCK_WAIT_MS = 30 * 60_000L
        private const val POLL_MS = 100L
        /** Lets the menu's first frame reach the screen before the cover goes. */
        private const val HANDOVER_MS = 250L

        private var current: BootCover? = null
        private var menuUp = false

        /**
         * While the service is on, other black screens (see [LaunchCurtain]) use it too, so they also
         * cover the status bar. Null when it is off or the window can't be added.
         */
        fun blackWindow(): View? = try {
            current?.addBlack()
        } catch (e: Exception) {
            null
        }

        fun removeWindow(v: View) {
            try { current?.getSystemService(WindowManager::class.java)?.removeView(v) } catch (e: Exception) {}
        }

        /** The menu is on screen: the cover goes. */
        fun dismiss() {
            menuUp = true
            current?.let { s -> s.handler.postDelayed({ s.remove() }, HANDOVER_MS) }
        }

        /**
         * Remembers, where it can be read before the unlock, whether the next power-on should be covered:
         * only when this app is the home screen, or the cover would sit there with no menu to follow.
         */
        fun setWanted(context: Context, on: Boolean) {
            try {
                val sp = context.createDeviceProtectedStorageContext().getSharedPreferences("boot", Context.MODE_PRIVATE)
                if (sp.getBoolean(KEY, false) != on) sp.edit().putBoolean(KEY, on).apply()
            } catch (e: Exception) {}
        }

        private fun wanted(context: Context) = context.createDeviceProtectedStorageContext()
            .getSharedPreferences("boot", Context.MODE_PRIVATE).getBoolean(KEY, false)
    }
}
