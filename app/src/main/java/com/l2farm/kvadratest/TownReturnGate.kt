package com.l2farm.kvadratest

import kotlin.math.abs

/** One-shot intent; does not dispatch, queue, retry or imply town arrival. */
class TownReturnGate {
    data class Frame(val at: Long, val deathVerified: Boolean, val townButton: GameControlPoint?,
                     val width: Int, val height: Int)
    data class ToTown(val sessionId: Long, val frameAt: Long, val point: GameControlPoint,
                      val width: Int, val height: Int)
    private var latestSessionId = 0L
    private var active = false
    private var startedAt = 0L
    private var expiresAt = 0L
    private var lastNow = 0L
    private var lastFrameAt = -1L
    private var first: Frame? = null

    fun start(sessionId: Long, now: Long, expiresAt: Long, optedIn: Boolean): Boolean {
        if (sessionId <= latestSessionId) return false
        latestSessionId = sessionId
        active = optedIn && now >= 0L && expiresAt > now
        startedAt = now
        lastNow = now
        this.expiresAt = expiresAt
        lastFrameAt = -1L
        first = null
        return active
    }

    /** Loss of focus, STOP, lock, projection or permission revocation ends this opt-in. */
    fun interrupt(sessionId: Long) {
        if (sessionId == latestSessionId) { active = false; first = null }
    }

    /** Time values must share one monotonic clock. Coordinates are capture pixels. */
    fun observe(sessionId: Long, now: Long, frame: Frame): ToTown? {
        if (!active || sessionId != latestSessionId) return null
        if (now < lastNow || now >= expiresAt) { interrupt(sessionId); return null }
        lastNow = now
        if (frame.at < startedAt || frame.at <= lastFrameAt || frame.at > now || now-frame.at > 400L) {
            first = null
            return null
        }
        lastFrameAt = frame.at
        val point = frame.townButton
        if (!frame.deathVerified || point == null || frame.width != 2000 ||
            frame.height !in setOf(1110,1200) ||
            point.x !in 8 until frame.width-8 || point.y !in 8 until frame.height-8) {
            first = null
            return null
        }
        val prior = first
        val priorPoint = prior?.townButton
        if (prior == null || priorPoint == null || frame.at-prior.at > 1500L ||
            frame.width != prior.width || frame.height != prior.height ||
            abs(point.x-priorPoint.x)>8 || abs(point.y-priorPoint.y)>8) {
            first = frame
            return null
        }
        if (frame.at-prior.at < 100L) return null
        interrupt(sessionId)
        return ToTown(sessionId,frame.at,point,frame.width,frame.height)
    }
}
