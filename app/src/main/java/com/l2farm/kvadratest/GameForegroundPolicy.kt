package com.l2farm.kvadratest

internal enum class TouchDestination { GAME, DIAGNOSTIC }

internal enum class ForegroundBlock(val label: String) {
    SERVICE("служба недоступна"), SCREEN("экран выключен или заблокирован"),
    DISPLAY("виден другой экран"), SELECTION("игра не выбрана"),
    NO_WINDOW("Android не сообщил активное окно"), OTHER_APP("активное окно не игры"),
    ERROR("ошибка проверки активного окна")
}

/**
 * No last-known app fallback. A missing root, missing binding or uncertain
 * screen state is a denial, even if a recent frame contained a game HUD.
 */
internal object GameForegroundPolicy {
    private val appId = Regex("[A-Za-z][A-Za-z0-9_]*(?:[.][A-Za-z][A-Za-z0-9_]*)+")

    fun isCandidate(own: String, candidate: String?): Boolean =
        own.isNotBlank() && candidate != null && candidate != own &&
            candidate.length <= 255 && appId.matches(candidate) &&
            !candidate.startsWith("com.android.") && !candidate.startsWith("android.")

    fun allows(
        destination: TouchDestination, own: String, selected: String?,
        interactive: Boolean, keyguardLocked: Boolean, deviceLocked: Boolean,
        singleScreen: Boolean, activePackage: () -> String?
    ): Boolean = block(destination, own, selected, interactive, keyguardLocked,
        deviceLocked, singleScreen, activePackage) == null

    fun block(
        destination: TouchDestination, own: String, selected: String?,
        interactive: Boolean, keyguardLocked: Boolean, deviceLocked: Boolean,
        singleScreen: Boolean, activePackage: () -> String?
    ): ForegroundBlock? {
        if (!interactive || keyguardLocked || deviceLocked) return ForegroundBlock.SCREEN
        if (!singleScreen) return ForegroundBlock.DISPLAY
        if (own.isBlank()) return ForegroundBlock.SERVICE
        val expected = when (destination) {
            TouchDestination.GAME -> selected?.takeIf { isCandidate(own, it) }
                ?: return ForegroundBlock.SELECTION
            TouchDestination.DIAGNOSTIC -> own
        }
        // Never save any package name; log the category only.
        return try {
            when (activePackage()) {
                null -> ForegroundBlock.NO_WINDOW
                expected -> null
                else -> ForegroundBlock.OTHER_APP
            }
        } catch (_: RuntimeException) { ForegroundBlock.ERROR }
    }

    /** The recorder's own virtual display is a mirror, not a second touch target. */
    fun singleScreen(primary: Int, projection: Int?, displays: List<Int>): Boolean =
        primary in displays && displays.all { it == primary || (it > 0 && it == projection) }

    /** Discard a delayed focus check rather than dispatch stale coordinates. */
    fun freshAndAuthorized(destination: TouchDestination, inputEnabled: Boolean, ageMs: Long): Boolean =
        ageMs in 0L..300L && (destination == TouchDestination.DIAGNOSTIC || inputEnabled)

    fun insideScreen(x: Float, y: Float, width: Int, height: Int): Boolean =
        x.isFinite() && y.isFinite() && x >= 0f && y >= 0f && x < width && y < height
}

/** Main-thread only. A timeout/cancellation must not complete a later gesture. */
internal class GestureLatch {
    class Ticket(val done: (Boolean) -> Unit)
    private var pending: Ticket? = null

    fun begin(done: (Boolean) -> Unit): Ticket? {
        if (pending != null) return null
        return Ticket(done).also { pending = it }
    }

    fun finish(ticket: Ticket, success: Boolean) {
        if (pending !== ticket) return
        pending = null
        ticket.done(success)
    }

    fun cancel() { pending?.let { finish(it, false) } }
}
