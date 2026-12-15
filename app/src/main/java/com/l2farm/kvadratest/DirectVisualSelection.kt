package com.l2farm.kvadratest

import kotlin.math.abs

/**
 * One attempt at acquiring an on-screen mob. Pure policy: never taps, operates
 * an Android service, invokes next-target, or infers a body from text geometry.
 * Construct a new instance for a new attempt; never cache an issued decision.
 * Feed complete, strictly chronological observations in capture pixels, on one
 * monotonic clock. The caller must independently verify game focus, permission,
 * current gesture safety and unchanged scene at dispatch.
 */
class DirectVisualSelection(
    allowed: Set<String>,
    denied: Set<String>,
    private val calibration: Calibration
) {
    data class Point(val x: Int, val y: Int)
    /** Inclusive pixel bounds. */
    data class Box(val left: Int, val top: Int, val right: Int, val bottom: Int) {
        fun valid() = left >= 0 && top >= 0 && left < right && top < bottom
        fun inside(other: Box) = left >= other.left && top >= other.top &&
            right <= other.right && bottom <= other.bottom
        fun overlaps(other: Box) = left <= other.right && right >= other.left &&
            top <= other.bottom && bottom >= other.top
        fun interior(p: Point) = p.x > left && p.x < right && p.y > top && p.y < bottom
    }
    /** Positive unique version bound to game package, HUD, size and orientation. */
    data class Calibration(val version: Long, val width: Int, val height: Int, val playArea: Box)
    /** Supplied only by a separate verifier matching a visible hostile body
     * against a user-calibrated sample. A fixed offset under a label is invalid. */
    data class Body(val box: Box, val point: Point, val calibrationVersion: Long, val frameAt: Long)
    /** Both the title and its body association must be from this exact frame.
     * Retain unlabeled / unverified objects for collision checks. */
    data class Candidate(val label: Box, val name: String?, val ocrAt: Long?, val body: Body?)
    data class Panel(val name: String?, val ocrAt: Long?, val hp: Int?)
    data class Frame(
        val at: Long, val geometry: Calibration, val gameplayConfirmed: Boolean,
        val completeScan: Boolean, val ui: List<Box>, val candidates: List<Candidate>,
        /** Null only on confirmed absence. An unreadable panel is Panel(null,null,null). */
        val panel: Panel?
    )
    sealed class Decision {
        object Wait : Decision()
        object Stopped : Decision()
        data class Select(val point: Point, val name: String, val frameAt: Long) : Decision()
        /** A one-frame permit, not a command. Still require the combat guard. */
        data class Verified(val name: String, val frameAt: Long) : Decision()
    }
    private data class Hit(val name: String, val point: Point, val label: Box)
    private val allow = allowed.map(TargetNamePolicy::normalize).filter(String::isNotEmpty).toSet()
    private val deny = denied.map(TargetNamePolicy::normalize).toSet()
    private var lastAt = -1L
    private var hit: Hit? = null
    private var evidence = 0
    private var requestedAt: Long? = null
    private var confirmedAt: Long? = null
    private var panelCount = 0
    private var done = false
    private fun stop(): Decision { done = true; return Decision.Stopped }
    private fun waitForCandidate(): Decision { hit = null; evidence = 0; return Decision.Wait }
    private fun exact(value: String?) = value?.let(TargetNamePolicy::normalize)
        ?.takeIf { it in allow && it !in deny }

    /** A caller that did not actually select must cancel, never simulate success. */
    fun acknowledge(request: Decision.Select, success: Boolean, at: Long) {
        if (done || requestedAt != request.frameAt || confirmedAt != null ||
            request.name != hit?.name || request.point != hit?.point || !success ||
            at < request.frameAt || at - request.frameAt > 400L || at < lastAt) {
            stop()
        } else confirmedAt = at
    }

    fun observe(frame: Frame, now: Long): Decision {
        if (done || !frame.gameplayConfirmed || !frame.completeScan ||
            frame.geometry != calibration || calibration.version <= 0 ||
            frame.at < 0 || frame.at <= lastAt || now < frame.at || now - frame.at > 400L ||
            allow.isEmpty() || frame.candidates.size > 64) return stop()
        val bounds = Box(0,0,calibration.width-1,calibration.height-1)
        if(calibration.width !in 2..16384 || calibration.height !in 2..16384 ||
            !calibration.playArea.valid() || !calibration.playArea.inside(bounds) ||
            frame.ui.any { !it.valid() || !it.inside(bounds) } ||
            frame.candidates.any { c -> !c.label.valid() || !c.label.inside(bounds) ||
                c.body?.let { !it.box.valid() || !it.box.inside(bounds) } == true }) return stop()
        if (lastAt >= 0 && frame.at - lastAt > 1_000L) {
            if (requestedAt != null) return stop()
            waitForCandidate()
        }
        lastAt = frame.at
        val requestAt = requestedAt
        if (requestAt != null) {
            val ack = confirmedAt
            if (now - requestAt > 2_500L) return stop()
            if (ack == null) return if (now-requestAt <= 400L) Decision.Wait else stop()
            if (frame.at <= ack) return Decision.Wait
            val panel = frame.panel ?: return if (panelCount == 0) Decision.Wait else stop()
            val expected = hit?.name ?: return stop()
            if (panel.ocrAt != frame.at || exact(panel.name) != expected ||
                panel.hp == null || panel.hp !in 1..100 ||
                frame.candidates.count { exact(it.name) == expected } > 1) return stop()
            if (++panelCount < 2) return Decision.Wait
            done = true
            return Decision.Verified(expected, frame.at)
        }
        // Never replace an already selected or unknown panel.
        if (frame.panel != null) return stop()
        val valid = frame.candidates.mapNotNull { c ->
            val name = exact(c.name) ?: return@mapNotNull null
            val body = c.body ?: return@mapNotNull null
            if (c.ocrAt != frame.at || body.frameAt != frame.at ||
                body.calibrationVersion != calibration.version ||
                !c.label.inside(calibration.playArea) || !body.box.inside(calibration.playArea) ||
                !body.box.interior(body.point) || body.box.top <= c.label.bottom ||
                body.point.x !in c.label.left..c.label.right ||
                frame.ui.any { it.overlaps(c.label) || it.overlaps(body.box) } ||
                frame.candidates.any { other -> other !== c &&
                    (exact(other.name) == name || other.label.overlaps(c.label) ||
                        other.label.overlaps(body.box) ||
                        other.body?.box?.let { it.overlaps(body.box) || it.overlaps(c.label) } == true)
                }) return@mapNotNull null
            Hit(name,body.point,c.label)
        }
        // An ambiguous scene is not a request to cycle the game's button.
        val current = valid.singleOrNull() ?: return waitForCandidate()
        val prior = hit
        if (prior == null || prior.name != current.name || !current.label.overlaps(prior.label) ||
            abs(current.point.x-prior.point.x)>6 || abs(current.point.y-prior.point.y)>6) {
            hit = current
            evidence = 1
            return Decision.Wait
        }
        if (++evidence < 3) return Decision.Wait
        hit = current
        requestedAt = frame.at
        return Decision.Select(current.point,current.name,frame.at)
    }
}
