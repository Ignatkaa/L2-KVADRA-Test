package com.l2farm.kvadratest

import org.junit.Assert.*
import org.junit.Test

class GameForegroundPolicyTest {
    private val own = "com.l2farm.kvadratest"
    private val game = "org.example.L2Meta"

    private fun allows(
        destination: TouchDestination = TouchDestination.GAME, selected: String? = game,
        interactive: Boolean = true, keyguard: Boolean = false, device: Boolean = false,
        onlyScreen: Boolean = true, root: () -> String? = { game }
    ): Boolean = GameForegroundPolicy.allows(
        destination, own, selected, interactive, keyguard, device, onlyScreen, root
    )

    @Test fun onlyExactPackageAllowed() {
        assertTrue(allows())
        for (other in listOf(null, "", " ", own, "com.android.systemui", "org.not.game",
            game.lowercase(), "$game.tmp", "$game:game", "$game ", " $game")) {
            assertFalse("active=$other", allows { other })
        }
    }

    @Test fun invalidMissingSelfAndSystemBindingsFailWithoutInspectingWindow() {
        for (invalid in listOf(null, "", " ", own, "android", "android.settings",
            "com.android.settings", "a..b", "org.game\n", "*.game", "org. Game", "org.2x")) {
            assertFalse("selected=$invalid", allows(selected = invalid) { errorOnRead() })
        }
    }

    private fun errorOnRead(): Nothing = throw AssertionError("Unexpected root access")

    @Test fun diagnosticStaysInsideOwnAppEvenWithoutSelectedGame() {
        assertTrue(allows(TouchDestination.DIAGNOSTIC, selected = null) { own })
        assertFalse(allows(TouchDestination.DIAGNOSTIC) { game })
        assertFalse(allows(TouchDestination.DIAGNOSTIC) { null })
        assertFalse(allows { own })
    }

    @Test fun lockScreenDozeAndSecondScreenNeverInspectWindow() {
        for (target in TouchDestination.values()) {
            assertFalse(allows(target, interactive = false) { errorOnRead() })
            assertFalse(allows(target, keyguard = true) { errorOnRead() })
            assertFalse(allows(target, device = true) { errorOnRead() })
            assertFalse(allows(target, onlyScreen = false) { errorOnRead() })
        }
    }

    @Test fun allowOnlyPrimaryAndOurRecorderNotAnotherDisplay() {
        assertTrue(GameForegroundPolicy.singleScreen(0, null, listOf(0)))
        assertTrue(GameForegroundPolicy.singleScreen(0, 7, listOf(7, 0)))
        assertTrue(GameForegroundPolicy.singleScreen(0, 7, listOf(0)))
        assertFalse(GameForegroundPolicy.singleScreen(0, null, listOf(0, 7)))
        assertFalse(GameForegroundPolicy.singleScreen(0, 7, listOf(0, 7, 8)))
        assertFalse(GameForegroundPolicy.singleScreen(0, 7, listOf(7)))
        assertFalse(GameForegroundPolicy.singleScreen(0, null, emptyList()))
    }

    @Test fun noCachedPermissionAfterFocusChangeOrRootFailure() {
        var active: String? = game
        val read = { active }
        assertTrue(allows(root = read))
        active = "org.example.other"
        assertFalse(allows(root = read))
        active = null
        assertFalse(allows(root = read))
        assertFalse(allows { throw SecurityException() })
        assertFalse(allows { throw IllegalStateException() })
    }

    @Test fun observationCannotDispatchAndSlowPermissionChecksExpire() {
        val gameTap = TouchDestination.GAME
        val diagnostic = TouchDestination.DIAGNOSTIC
        assertTrue(GameForegroundPolicy.freshAndAuthorized(gameTap, true, 300))
        assertFalse(GameForegroundPolicy.freshAndAuthorized(gameTap, false, 1))
        assertTrue(GameForegroundPolicy.freshAndAuthorized(diagnostic, false, 1))
        for (destination in TouchDestination.values()) {
            assertFalse(GameForegroundPolicy.freshAndAuthorized(destination, true, 301))
            assertFalse(GameForegroundPolicy.freshAndAuthorized(destination, true, -1))
        }
    }

    @Test fun invalidScreenCoordinatesRejected() {
        fun inside(x: Float, y: Float) = GameForegroundPolicy.insideScreen(x, y, 2000, 1200)
        assertTrue(inside(1762f,1144f))
        for (x in listOf(-1f, 2000f, Float.NaN, Float.POSITIVE_INFINITY, Float.NEGATIVE_INFINITY)) {
            assertFalse(inside(x, 1000f))
            assertFalse(inside(1000f, x))
        }
        assertFalse(inside(100f, 1200f))
        assertFalse(GameForegroundPolicy.insideScreen(0f,0f,0,0))
    }

    @Test fun onlyOneGestureAtATimeAndNoLateDoubleCallback() {
        val gate = GestureLatch()
        val results = mutableListOf<Boolean>()
        val done: (Boolean) -> Unit = { results.add(it) }
        val first = gate.begin(done)!!
        assertNull(gate.begin(done))
        gate.finish(first, false) // rejection / timeout
        val second = gate.begin(done)!!
        gate.finish(first, true) // late callback for same function, old ticket
        assertNull(gate.begin(done))
        gate.finish(second, true)
        gate.finish(second, false)
        assertEquals(listOf(false, true), results)
    }

    @Test fun disconnectCancelsOnlyPendingSubmission() {
        val gate = GestureLatch()
        val results = mutableListOf<Boolean>()
        val pending = gate.begin { results.add(it) }!!
        gate.cancel()
        gate.cancel()
        gate.finish(pending, true)
        assertEquals(listOf(false), results)
        assertNotNull(gate.begin { results.add(it) })
    }
}
