package com.l2farm.kvadratest

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.app.KeyguardManager
import android.content.Intent
import android.graphics.Path
import android.graphics.Point
import android.hardware.display.DisplayManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.view.Display
import android.view.accessibility.AccessibilityEvent

class TestAccessibilityService : AccessibilityService() {
    companion object {
        // Set/cleared by CaptureService for its own MediaProjection mirror only.
        @Volatile internal var projectionDisplayId: Int? = null
        @Volatile var instance: TestAccessibilityService? = null
            private set
    }

    private val main = Handler(Looper.getMainLooper())
    private val latch = GestureLatch()
    private var nextDiagnosticAt = 0L

    override fun onServiceConnected() {
        super.onServiceConnected()
        if (Build.VERSION.SDK_INT >= 33) {
            try { setCacheEnabled(false) } catch (_: RuntimeException) { return }
        }
        instance = this
    }

    // Never use event contents or a cached package as proof of focus.
    override fun onAccessibilityEvent(event: AccessibilityEvent?) = Unit
    override fun onInterrupt() = latch.cancel()

    private fun disconnect() {
        if (instance === this) instance = null
        latch.cancel()
        main.removeCallbacksAndMessages(null)
    }

    override fun onUnbind(intent: Intent?): Boolean {
        disconnect()
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        disconnect()
        super.onDestroy()
    }

    @Suppress("DEPRECATION")
    private fun activePackage(): String? {
        val root = (if (Build.VERSION.SDK_INT >= 33) getRootInActiveWindow(0)
            else rootInActiveWindow) ?: return null
        return try {
            // Package only. Never traverse the tree, inspect text, retain or log the root.
            root.packageName?.toString()
        } finally {
            if (Build.VERSION.SDK_INT < 33) root.recycle()
        }
    }

    private fun permitted(destination: TouchDestination): Boolean = foregroundBlock(destination) == null

    private fun foregroundBlock(destination: TouchDestination): ForegroundBlock? {
        if (instance !== this) return ForegroundBlock.SERVICE
        return try {
            val power = getSystemService(PowerManager::class.java) ?: return ForegroundBlock.SERVICE
            val keyguard = getSystemService(KeyguardManager::class.java) ?: return ForegroundBlock.SERVICE
            val displays = getSystemService(DisplayManager::class.java) ?: return ForegroundBlock.SERVICE
            val screen = displays.getDisplay(Display.DEFAULT_DISPLAY) ?: return ForegroundBlock.DISPLAY
            GameForegroundPolicy.block(
                destination, packageName,
                if (destination == TouchDestination.GAME) GameAppSelector.selected(this) else null,
                interactive = power.isInteractive && screen.state == Display.STATE_ON,
                keyguardLocked = keyguard.isKeyguardLocked, deviceLocked = keyguard.isDeviceLocked,
                singleScreen = GameForegroundPolicy.singleScreen(
                    Display.DEFAULT_DISPLAY, projectionDisplayId, displays.displays.map { it.displayId }
                ),
                activePackage = ::activePackage
            )
        } catch (_: RuntimeException) { ForegroundBlock.ERROR }
    }

    internal fun gameForegroundBlock(): ForegroundBlock? = foregroundBlock(TouchDestination.GAME)

    fun isGameForeground(): Boolean = permitted(TouchDestination.GAME)

    /** For frames already validated by CaptureService, including one-shot game tests. */
    fun tapGame(x: Float, y: Float, done: (Boolean) -> Unit) =
        send(TouchDestination.GAME, x, y, done)

    /** Diagnostic only. Can never be used to tap the game or another application. */
    fun tap(x: Float, y: Float, done: (Boolean) -> Unit) =
        send(TouchDestination.DIAGNOSTIC, x, y, done)

    @Suppress("DEPRECATION")
    private fun withinScreen(x: Float, y: Float): Boolean = try {
        val size = Point()
        getSystemService(DisplayManager::class.java)?.getDisplay(Display.DEFAULT_DISPLAY)?.getRealSize(size)
        GameForegroundPolicy.insideScreen(x, y, size.x, size.y)
    } catch (_: RuntimeException) { false }

    private fun send(destination: TouchDestination, x: Float, y: Float, done: (Boolean) -> Unit) {
        // Never enqueue a gesture for later: STOP or a screen switch could intervene.
        if (Looper.myLooper() != Looper.getMainLooper() || !withinScreen(x, y)) return done(false)
        val now = SystemClock.elapsedRealtime()
        if (destination == TouchDestination.DIAGNOSTIC && now < nextDiagnosticAt) return done(false)
        val ticket = latch.begin(done) ?: return done(false)
        if (destination == TouchDestination.DIAGNOSTIC) nextDiagnosticAt = now + 1000L
        val timeout = Runnable { latch.finish(ticket, false) }
        val callback = object : GestureResultCallback() {
            override fun onCompleted(gestureDescription: GestureDescription?) {
                main.removeCallbacks(timeout)
                latch.finish(ticket, true)
            }
            override fun onCancelled(gestureDescription: GestureDescription?) {
                main.removeCallbacks(timeout)
                latch.finish(ticket, false)
            }
        }
        val accepted = try {
            val path = Path().apply { moveTo(x, y) }
            val gesture = GestureDescription.Builder()
                .addStroke(GestureDescription.StrokeDescription(path, 0L, 80L)).build()
            permitted(destination) && GameForegroundPolicy.freshAndAuthorized(
                destination, destination == TouchDestination.GAME && GameAppSelector.gameInputEnabled(this),
                SystemClock.elapsedRealtime() - now
            ) && dispatchGesture(gesture, callback, main)
        } catch (_: RuntimeException) { false }
        if (!accepted || !main.postDelayed(timeout, 2000L)) latch.finish(ticket, false)
    }
}
