package com.l2farm.kvadratest

import java.util.Locale

enum class TargetNameGate { UNRESTRICTED, WAIT, ALLOWED, REJECTED }

/** Exact normalized names only. Never accept an uncertain substring match. */
object TargetNamePolicy {
    fun normalize(text: String): String =
        text.trim().replace(Regex("\\s+")," ").lowercase(Locale.ROOT)

    fun parse(text: String): Set<String> =
        text.split(',', ';', '\n').map(::normalize).filter { it.isNotBlank() }.toSet()

    /** Both lists contain normalized names from parse(). A denial always wins. */
    fun decide(
        allowed: Set<String>,
        currentName: String?,
        denied: Set<String> = emptySet()
    ): TargetNameGate {
        if (allowed.isEmpty() && denied.isEmpty()) return TargetNameGate.UNRESTRICTED
        val name = currentName?.let(::normalize)?.takeIf { it.isNotBlank() }
            ?: return TargetNameGate.WAIT
        if (name in denied) return TargetNameGate.REJECTED
        return if (allowed.isEmpty() || name in allowed) TargetNameGate.ALLOWED
            else TargetNameGate.REJECTED
    }
}
