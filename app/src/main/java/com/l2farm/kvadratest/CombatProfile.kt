package com.l2farm.kvadratest

import java.util.Collections

/** A user-labelled visual slot, not a game object or a guessed coordinate. */
data class CombatSkill(val slot: Int, val cooldownSeconds: Int)

/**
 * Leftmost ready slot wins. Blank = the original single basic attack.
 * Invalid input disables the whole rotation; never guess a partial profile.
 */
class CombatProfile private constructor(rules: List<CombatSkill>) {
    constructor() : this(emptyList())

    val skills: List<CombatSkill> = Collections.unmodifiableList(rules.toList())

    fun encode(): String = skills.joinToString(",") { "${it.slot}:${it.cooldownSeconds}" }

    companion object {
        private val slotRule = Regex("""([1-4])\s*:\s*([1-9][0-9]{0,3})""")

        fun parse(raw: String): CombatProfile = parseOrNull(raw) ?: CombatProfile()

        fun parseOrNull(raw: String): CombatProfile? {
            if (raw.length > 256) return null
            if (raw.isBlank()) return CombatProfile()
            val rules = mutableListOf<CombatSkill>()
            for (token in raw.trim().split(',', ';', '\n')) {
                val match = slotRule.matchEntire(token.trim()) ?: return null
                val slot = match.groupValues[1].toInt()
                val seconds = match.groupValues[2].toInt()
                if (seconds !in 1..3600 || rules.any { it.slot == slot }) return null
                rules += CombatSkill(slot, seconds)
            }
            return CombatProfile(rules)
        }
    }
}

/**
 * Session-local cooldowns start on Android gesture completion, not proposal.
 * A timer alone is never permission: the same button must also be recognized
 * in two successive eligible frames. There is no queue of postponed gestures.
 */
internal class SkillRotation(private val profile: CombatProfile) {
    private val lastUsed = mutableMapOf<Int, Long>()
    private val lastCastHp = mutableMapOf<Int, Int>()
    private var previousSlots = emptySet<Int>()

    fun resetEvidence() {
        previousSlots = emptySet()
    }

    fun resetTarget() {
        lastCastHp.clear()
        resetEvidence()
    }

    fun observe(now: Long, visible: Set<Int>, targetHp: Int): Int? {
        if (profile.skills.isEmpty()) return null
        val candidate = profile.skills.firstOrNull { rule ->
            val last = lastUsed[rule.slot]
            // If one button has no visible effect on a stalled target, skip
            // that slot rather than flooding it or blocking the next priority.
            val lastHp = lastCastHp[rule.slot]
            (lastHp == null || targetHp < lastHp) &&
                rule.slot in visible && rule.slot in previousSlots &&
                (last == null || now - last >= rule.cooldownSeconds * 1000L)
        }
        // Never keep a reference to a caller's mutable set or an old coordinate.
        previousSlots = profile.skills.map { it.slot }.filter { it in visible }.toSet()
        return candidate?.slot
    }

    fun completed(slot: Int, now: Long, targetHp: Int) {
        lastCastHp[slot] = targetHp
        lastUsed[slot] = now
        resetEvidence()
    }
}
