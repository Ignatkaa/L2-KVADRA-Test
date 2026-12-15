package com.l2farm.kvadratest

/**
 * One-shot, observation-driven recovery planner. No Android APIs or gestures.
 *
 * The route consists of verified, unique landmark IDs, from one known respawn
 * point to the selected farm. No pressing, walking or resuming combat occurs
 * here. The caller must suspend combat on suspected death and check the same
 * foreground, manual authorization, geometry and session gates at dispatch.
 *
 * All times are elapsed milliseconds in the same monotonic time base.
 */
class FarmRecovery(
    route: List<String>,
    private val expiresAfterMs: Long = 120_000L,
    private val townTimeoutMs: Long = 45_000L,
    private val segmentTimeoutMs: Long = 30_000L
) {
    enum class Phase { WATCHING, WAIT_TOWN, RETURNING, ARRIVED, PAUSED }
    enum class PauseReason {
        STOP, LOST_FOREGROUND, CLOCK, STALE_STREAM, TIMEOUT, TOWN_TIMEOUT,
        SEGMENT_TIMEOUT, AMBIGUOUS_SCENE, UNEXPECTED_LANDMARK, DIED_AGAIN,
        REQUEST_FAILED
    }

    /**
     * deathDialog and townButton mean positive identification of the player's
     * death dialog and its unique, free “В город” choice, never merely HP=0.
     * alive is explicit evidence about the player, not an enemy or the absence
     * of the dialog. A checkpoint is a positively matched unique location ID.
     * Ambiguous UI, unexpected confirmations and payment screens must set
     * blockedScene, not be interpreted as a valid button or landmark.
     */
    data class Evidence(
        val capturedAt: Long, val now: Long, val authorizedForeground: Boolean,
        val deathDialog: Boolean = false, val townButton: Boolean = false,
        val alive: Boolean = false, val checkpoint: String? = null,
        val blockedScene: Boolean = false
    )

    sealed interface Intent {
        data object ToTown : Intent
        data class FollowSegment(val from: String, val to: String) : Intent
    }

    private val checkpoints = route.toList()

    init {
        require(checkpoints.size in 2..30)
        require(checkpoints.all { it.isNotBlank() && it.trim() == it })
        require(checkpoints.map(String::lowercase).distinct().size == checkpoints.size)
        require(expiresAfterMs in 1_000L..600_000L)
        require(townTimeoutMs in 1_000L..600_000L)
        require(segmentTimeoutMs in 1_000L..600_000L)
    }

    var phase: Phase = Phase.WATCHING
        private set
    var pauseReason: PauseReason? = null
        private set
    private var lastCapturedAt = -1L
    private var lastClock = -1L
    private var started = -1L
    private var requestedAt = -1L
    private var firstMatchAt = -1L
    private var leg = 0

    /** For diagnostics, not a request queue. Only observe() can emit an intent. */
    val expectedCheckpoint: String?
        get() = when (phase) {
            Phase.WAIT_TOWN, Phase.RETURNING -> checkpoints[leg]
            else -> null
        }

    private val terminal get() = phase == Phase.ARRIVED || phase == Phase.PAUSED

    fun stop() = pause(PauseReason.STOP)

    /** No implicit retries. An old callback cannot cancel a later segment. */
    fun reject(request: Intent) {
        val current = when (phase) {
            Phase.WAIT_TOWN -> Intent.ToTown
            Phase.RETURNING -> Intent.FollowSegment(checkpoints[leg - 1], checkpoints[leg])
            else -> null
        }
        if (request == current) pause(PauseReason.REQUEST_FAILED)
    }

    private fun pause(reason: PauseReason) {
        if (terminal) return
        phase = Phase.PAUSED
        pauseReason = reason
        firstMatchAt = -1L
    }

    /** Must also run on an independent timer when screen frames stop arriving. */
    fun timeCheck(now: Long) {
        if (terminal) return
        if (now < 0L || now < lastClock) return pause(PauseReason.CLOCK)
        lastClock = now
        if (phase == Phase.WATCHING) return
        when {
            now - started >= expiresAfterMs -> pause(PauseReason.TIMEOUT)
            phase == Phase.WAIT_TOWN && now - requestedAt >= townTimeoutMs ->
                pause(PauseReason.TOWN_TIMEOUT)
            phase == Phase.RETURNING && now - requestedAt >= segmentTimeoutMs ->
                pause(PauseReason.SEGMENT_TIMEOUT)
            now - lastCapturedAt > 2_500L -> pause(PauseReason.STALE_STREAM)
        }
    }

    private fun confirmed(matches: Boolean, capturedAt: Long): Boolean {
        if (!matches) {
            firstMatchAt = -1L
            return false
        }
        if (firstMatchAt < 0L) firstMatchAt = capturedAt
        // Adjacent copies of one video frame should not establish a location.
        return capturedAt - firstMatchAt >= 80L
    }

    /** Return a proposal only at a positive transition, never on a timer. */
    fun observe(e: Evidence): Intent? {
        if (terminal) return null
        if (!e.authorizedForeground) { pause(PauseReason.LOST_FOREGROUND); return null }
        timeCheck(e.now)
        if (terminal) return null
        if (e.blockedScene) { pause(PauseReason.AMBIGUOUS_SCENE); return null }
        if (e.capturedAt < 0L || e.capturedAt > e.now ||
            e.now - e.capturedAt > 400L || e.capturedAt <= lastCapturedAt ||
            e.capturedAt <= requestedAt) {
            firstMatchAt = -1L
            return null
        }
        if (lastCapturedAt >= 0L && e.capturedAt - lastCapturedAt > 2_500L)
            firstMatchAt = -1L
        lastCapturedAt = e.capturedAt

        if (phase == Phase.WATCHING) {
            if (!confirmed(e.deathDialog && e.townButton && !e.alive, e.capturedAt))
                return null
            started = e.now
            requestedAt = e.now
            phase = Phase.WAIT_TOWN
            firstMatchAt = -1L
            return Intent.ToTown
        }

        // A lingering death dialog while loading is not a request to retry.
        if (e.deathDialog || e.townButton) {
            firstMatchAt = -1L
            if (e.alive) pause(PauseReason.AMBIGUOUS_SCENE)
            else if (phase == Phase.RETURNING) pause(PauseReason.DIED_AGAIN)
            return null
        }
        val expected = checkpoints[leg]
        if (e.alive && e.checkpoint != null && e.checkpoint != expected &&
            (leg == 0 || e.checkpoint != checkpoints[leg - 1])) {
            pause(PauseReason.UNEXPECTED_LANDMARK)
            return null
        }
        if (!confirmed(e.alive && e.checkpoint == expected, e.capturedAt)) return null

        firstMatchAt = -1L
        if (leg == checkpoints.lastIndex) {
            phase = Phase.ARRIVED
            return null
        }
        phase = Phase.RETURNING
        requestedAt = e.now
        leg++
        return Intent.FollowSegment(expected, checkpoints[leg])
    }
}
