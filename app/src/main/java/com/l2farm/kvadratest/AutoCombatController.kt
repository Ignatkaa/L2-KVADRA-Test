package com.l2farm.kvadratest

/** Deliberately bounded autonomous gestures; only enabled by an explicit user start. */
enum class CombatMode { OFF, SEARCH, WAIT_TARGET, READY_ATTACK, WATCH_ATTACK, PAUSED }
enum class CombatTap { TARGET, ATTACK, SKILL, LOOT }
data class CombatStep(
    val tap: CombatTap?,
    val status: String,
    val mode: CombatMode,
    val skillSlot: Int? = null,
    val requestId: Long = 0L
)

/**
 * Closed-loop proposals on the service's main thread. All times are elapsed
 * milliseconds from the same monotonic clock, never wall time. The service
 * must recheck the foreground app, STOP state, fresh visual coordinates and
 * physical display mapping at dispatch, including for every skill button.
 */
class AutoCombatController {
    var mode: CombatMode = CombatMode.OFF
        private set
    var status: String = "Автобой выключен"
        private set
    var sentGestures = 0
        private set
    var targetsLost = 0
        private set
    private var startedAt = -1L
    private var lastObservedAt = 0L
    private var lastFrameAt = -1L
    private var finishedAt: Long? = null
    private var settings = CombatSettings()
    private var rotation = SkillRotation(CombatProfile())
    private var successfulTargetTaps = 0
    private var successfulAttackTaps = 0
    private var successfulSkillTaps = 0
    private var successfulLootTaps = 0
    private var zeroHpObservations = 0
    private var canCreditZero = false
    private var zeroFrames = 0
    private var zeroName: String? = null
    private var lootVisibleThroughout = false
    private var lootEligible = false
    private var confirmedSelections = 0
    private var damageObservations = 0
    private var lastGestureAt = 0L
    private var phaseSince = 0L
    private var hudMissing = 0
    private var controlsStable = 0
    private var controlsMissingSince: Long? = null
    private var targetMissing = 0
    private var targetValid = 0
    private var pending: CombatStep? = null
    private var nextRequestId = 0L // Never reset on STOP → START.
    private var beforeHp: Int? = null
    private var lastSeenHp: Int? = null
    private var lowerHpFrames = 0
    private var damageObserved = false
    private var unknownHpSince: Long? = null
    private var uiSince: Long? = null
    private var unknownNameSince: Long? = null
    private var previousGate: TargetNameGate? = null
    private var trackedName: String? = null

    val running get() = mode != CombatMode.OFF && mode != CombatMode.PAUSED

    fun start(
        now: Long, requestedSettings: CombatSettings = CombatSettings(),
        profile: CombatProfile = CombatProfile()
    ) {
        settings = CombatSettings.safe(requestedSettings.durationMinutes, requestedSettings.tapIntervalMs)
        rotation = SkillRotation(profile)
        mode = CombatMode.SEARCH
        status = "Автобой запущен вручную; ожидаю игровой HUD"
        startedAt = now
        lastObservedAt = now
        lastFrameAt = -1L
        finishedAt = null
        phaseSince = now
        lastGestureAt = now - settings.tapIntervalMs
        successfulTargetTaps = 0
        successfulAttackTaps = 0
        successfulSkillTaps = 0
        successfulLootTaps = 0
        zeroHpObservations = 0
        confirmedSelections = 0
        damageObservations = 0
        sentGestures = 0
        targetsLost = 0
        hudMissing = 0
        controlsMissingSince = null
        uiSince = null
        pending = null
        clearEvidence()
        clearTarget()
        if (now < 0L) pause("некорректное время запуска")
    }

    /** Evidence must be consecutive, never assembled across unrelated screens. */
    private fun clearEvidence() {
        controlsStable = 0
        targetMissing = 0
        targetValid = 0
        lowerHpFrames = 0
        canCreditZero = false
        clearZeroEvidence()
        previousGate = null
        rotation.resetEvidence()
    }

    private fun clearZeroEvidence() {
        zeroFrames = 0
        zeroName = null
        lootVisibleThroughout = false
        lootEligible = false
    }

    /** The two frames proving panel loss still count for the next search. */
    private fun clearTarget() {
        trackedName = null
        canCreditZero = false
        beforeHp = null
        lastSeenHp = null
        damageObserved = false
        unknownNameSince = null
        unknownHpSince = null
        rotation.resetTarget()
    }

    fun stop(reason: String = "Автобой остановлен вручную") {
        if (running && finishedAt == null) finishedAt = lastObservedAt
        mode = CombatMode.OFF
        status = reason
        pending = null
    }

    fun pause(reason: String) {
        if (!running) return
        finishedAt = lastObservedAt
        mode = CombatMode.PAUSED
        status = "ПАУЗА: $reason. Для продолжения необходим ручной запуск."
        pending = null
    }

    fun timeCheck(now: Long) {
        if (!running) return
        if (now < lastObservedAt) return pause("нарушен порядок показаний часов")
        lastObservedAt = now
        if (now - startedAt >= settings.durationMs)
            pause("достигнут предел ${settings.durationMinutes} мин")
        else if (pending != null && now - lastGestureAt >= 4_000L)
            pause("Android не подтвердил жест за 4 секунды")
    }

    fun onOwnUi(now: Long) {
        timeCheck(now)
        if (!running) return
        clearEvidence()
        lastFrameAt = now
        controlsMissingSince = null
        if (uiSince == null) uiSince = now
        if (now - (uiSince ?: now) >= 12_000L)
            pause("приложение Hawkeye было открыто более 12 секунд")
    }

    private fun idle() = CombatStep(null, status, mode)

    /**
     * [frameAt] is elapsedRealtime at image acquisition, before vision processing.
     * [readySkillSlots] contains only slots matched on this very image.
     * An absent slot never blocks normal targeting or the first basic attack.
     */
    fun onFrame(
        now: Long,
        hud: Boolean,
        controlsVisible: Boolean,
        panel: Boolean,
        targetHp: Int?,
        targetDecision: TargetAction,
        nameGate: TargetNameGate = TargetNameGate.UNRESTRICTED,
        readySkillSlots: Set<Int> = emptySet(),
        frameAt: Long = now,
        targetName: String? = null,
        lootReady: Boolean = false
    ): CombatStep {
        timeCheck(now)
        if (!running) return idle()
        if (frameAt < startedAt || frameAt > now || frameAt <= lastFrameAt ||
            now - frameAt > 400L) {
            clearEvidence()
            status = "Кадр устарел или повторился; ожидаю новый"
            return idle()
        }
        // A stalled main thread can delay the service watchdog. Do not mix
        // a pre-stall observation with a current one even if both were fresh.
        if (lastFrameAt >= 0L && frameAt - lastFrameAt > 2_500L) clearEvidence()
        lastFrameAt = frameAt
        uiSince = null
        if (!hud || targetDecision == TargetAction.HUD_UNAVAILABLE) {
            clearEvidence()
            controlsMissingSince = null
            hudMissing++
            if (hudMissing >= 4) pause("не распознан HUD на 4 кадрах")
            return idle()
        }
        hudMissing = 0
        if (!controlsVisible) {
            clearEvidence()
            if (controlsMissingSince == null) controlsMissingSince = now
            if (now - (controlsMissingSince ?: now) >= 15_000L)
                pause("кнопки управления не распознаны 15 секунд")
            return idle()
        }
        controlsMissingSince = null
        if (pending != null) return idle()
        controlsStable = (controlsStable + 1).coerceAtMost(2)

        val hp = targetHp?.takeIf { it in 1..100 }
        val name = targetName?.let(TargetNamePolicy::normalize)?.takeIf { it.isNotBlank() }
        // Zero is a separate detector verdict (both glyphs and an empty bar).
        // A missing percentage, unreadable panel or missing red pixels is null.
        val zero = panel && targetHp == 0 && targetDecision == TargetAction.VERIFY_TARGET
        if (!zero || nameGate == TargetNameGate.WAIT) clearZeroEvidence()
        if ((!zero && (!panel || hp == null)) || nameGate == TargetNameGate.WAIT)
            canCreditZero = false
        if (panel && hp != null) {
            if (mode == CombatMode.WATCH_ATTACK) {
                if (name != null && trackedName != null && name != trackedName)
                    pause("имя выбранной цели изменилось")
                // A 9 → 99 jump also matters if the original baseline was 99.
                val previous = lastSeenHp
                if (previous != null && hp >= previous + 30)
                    pause("HP цели резко выросло: возможна смена противника")
                if (!running) return idle()
                lastSeenHp = hp
                if (trackedName == null) trackedName = name
            } else if (name != null) {
                // In unrestricted mode OCR may still be pending. Two named
                // but different targets cannot share the same confirmation.
                if (trackedName != null && trackedName != name) targetValid = 0
                trackedName = name
            }
            if (previousGate != nameGate) targetValid = 0
            previousGate = nameGate
            targetValid = if (targetDecision == TargetAction.ATTACK ||
                targetDecision == TargetAction.ACQUIRING)
                (targetValid + 1).coerceAtMost(2) else 0
            unknownHpSince = null
            targetMissing = 0
        } else if (zero) {
            targetValid = 0
            targetMissing = 0
            unknownHpSince = null
        } else if (panel) {
            targetValid = 0
            targetMissing = 0
            if (unknownHpSince == null) unknownHpSince = now
            if (now - (unknownHpSince ?: now) >= 9_000L)
                pause("панель цели есть, но HP не читается 9 секунд")
        } else {
            targetValid = 0
            unknownHpSince = null
            targetMissing = if (targetHp == null &&
                targetDecision != TargetAction.ATTACK && targetDecision != TargetAction.ACQUIRING)
                (targetMissing + 1).coerceAtMost(2) else 0
        }
        if (!running) return idle()

        val allowed = nameGate == TargetNameGate.ALLOWED ||
            nameGate == TargetNameGate.UNRESTRICTED
        val confirmed = panel && hp != null && targetDecision == TargetAction.ATTACK
        if (!confirmed || !allowed) {
            lowerHpFrames = 0
            rotation.resetEvidence()
        }
        if (panel && nameGate == TargetNameGate.WAIT) {
            if (unknownNameSince == null) unknownNameSince = now
            if (now - (unknownNameSince ?: now) >= 12_000L)
                pause("не удалось подтвердить имя цели для фильтра")
            return idle()
        }
        unknownNameSince = null

        val enoughFrames = targetValid >= 2 && controlsStable >= 2
        val due = now - lastGestureAt >= settings.tapIntervalMs
        if (panel && nameGate == TargetNameGate.REJECTED) {
            if (mode == CombatMode.WATCH_ATTACK) {
                pause("имя выбранной цели изменилось или не входит в фильтр")
                return idle()
            }
            if (mode == CombatMode.READY_ATTACK) {
                mode = CombatMode.SEARCH
                phaseSince = now
            }
            if (mode == CombatMode.SEARCH && enoughFrames && confirmed && due)
                return send(CombatTap.TARGET, now, "Цель вне фильтра — выбираю другую")
        }

        if (zero) return onZero(now, name, nameGate, lootReady, due)

        when (mode) {
            CombatMode.SEARCH -> {
                if (panel) {
                    if (allowed && enoughFrames && confirmed) {
                        mode = CombatMode.READY_ATTACK
                        phaseSince = now
                        confirmedSelections++
                        status = "Выбрана живая цель; готовлю одиночную атаку"
                    }
                    return idle()
                }
                if (targetMissing >= 2 && controlsStable >= 2 && due &&
                    (targetDecision == TargetAction.SEARCH ||
                        targetDecision == TargetAction.TARGET_LOST))
                    return send(CombatTap.TARGET, now, "Нажимаю «Следующая цель»")
            }
            CombatMode.WAIT_TARGET -> {
                if (allowed && enoughFrames && confirmed) {
                    mode = CombatMode.READY_ATTACK
                    phaseSince = now
                    confirmedSelections++
                    status = "Цель выбрана после нажатия; ожидаю возможность атаки"
                } else if (now - phaseSince >= settings.tapIntervalMs) {
                    mode = CombatMode.SEARCH
                    phaseSince = now
                    status = "Панель цели не подтверждена; продолжаю поиск"
                }
            }
            CombatMode.READY_ATTACK -> {
                if (!panel) {
                    mode = CombatMode.SEARCH
                    phaseSince = now
                    status = "Цель пропала перед атакой; ищу следующую"
                    return idle()
                }
                if (allowed && enoughFrames && confirmed && due &&
                    now - phaseSince >= minOf(750L, settings.tapIntervalMs))
                    return send(CombatTap.ATTACK, now,
                        "Нажимаю «Атака» один раз; затем наблюдаю HP")
            }
            CombatMode.WATCH_ATTACK -> {
                if (!panel && targetMissing >= 2) {
                    targetsLost++
                    mode = CombatMode.SEARCH
                    phaseSince = now
                    clearTarget()
                    status = "Панель цели исчезла; ищу следующую (гибель не доказана)"
                    return idle()
                }
                val baseline = beforeHp
                if (confirmed && allowed && hp != null && baseline != null) {
                    lowerHpFrames = if (hp <= baseline - 2)
                        (lowerHpFrames + 1).coerceAtMost(2) else 0
                    if (lowerHpFrames >= 2 && !damageObserved) {
                        damageObserved = true
                        damageObservations++
                        status = "После касания HP снизилось с $baseline% до $hp%; наблюдаю бой"
                    }
                }
                if (!damageObserved && now - phaseSince >= 12_000L)
                    pause("за 12 секунд снижение HP после атаки не подтверждено")
                if (now - phaseSince >= 90_000L)
                    pause("цель не исчезла за 90 секунд")
                if (running && confirmed && allowed && hp != null) {
                    val slot = rotation.observe(now, readySkillSlots, hp)
                    if (slot != null && lowerHpFrames >= 2 && enoughFrames && due)
                        return send(CombatTap.SKILL, now, "Нажимаю умение №$slot", slot)
                }
            }
            else -> Unit
        }
        return idle()
    }

    /**
     * A confirmed zero is an observation, not proof of a kill or a drop.
     * Only the uninterrupted target of our completed basic attack may allow
     * one optional pickup gesture. Unrelated zeros can only be cycled past.
     */
    private fun onZero(
        now: Long, name: String?, gate: TargetNameGate, lootReady: Boolean, due: Boolean
    ): CombatStep {
        if (mode == CombatMode.WATCH_ATTACK && trackedName != null && trackedName != name) {
            if (name != null) {
                pause("имя цели при нулевом HP не совпало")
                return idle()
            }
            // Optional OCR disappeared. Keep searching in unrestricted mode,
            // but do not attribute this zero or authorize a pickup.
            canCreditZero = false
        }
        if (zeroName != name || previousGate != gate) clearZeroEvidence()
        zeroName = name
        previousGate = gate
        lootVisibleThroughout = lootReady && (zeroFrames == 0 || lootVisibleThroughout)
        zeroFrames = (zeroFrames + 1).coerceAtMost(2)
        if (zeroFrames < 2 || controlsStable < 2) {
            status = "На панели 0%; проверяю второй кадр"
            return idle()
        }
        if (mode != CombatMode.SEARCH) {
            if (mode == CombatMode.WATCH_ATTACK && canCreditZero) {
                zeroHpObservations++
                lootEligible = lootVisibleThroughout
            }
            mode = CombatMode.SEARCH
            phaseSince = now
            clearTarget()
        }
        status = "Дважды прочитано 0%; ожидаю интервал до следующего касания"
        if (!due) return idle()
        if (lootEligible && lootVisibleThroughout) {
            lootEligible = false
            return send(CombatTap.LOOT, now, "Одно касание «Подобрать» после 0%")
        }
        return send(CombatTap.TARGET, now, "Дважды прочитано 0%; выбираю следующую цель")
    }

    private fun send(tap: CombatTap, now: Long, message: String, slot: Int? = null): CombatStep {
        if (sentGestures >= settings.maxGestures) {
            pause("достигнут предел ${settings.maxGestures} касаний")
            return idle()
        }
        sentGestures++
        lastGestureAt = now
        status = "$message (${sentGestures}/${settings.maxGestures})"
        return CombatStep(tap, status, mode, slot, ++nextRequestId).also { pending = it }
    }

    fun statistics(now: Long): CombatStatistics = CombatStatistics(
        elapsedSeconds = (if (startedAt < 0L) 0L
            else ((finishedAt ?: now) - startedAt).coerceIn(0L, settings.durationMs) / 1000L),
        targetTaps = successfulTargetTaps,
        attackTaps = successfulAttackTaps,
        confirmedSelections = confirmedSelections,
        damageObservations = damageObservations,
        lostPanels = targetsLost,
        attemptedGestures = sentGestures,
        gestureLimit = settings.maxGestures,
        skillTaps = successfulSkillTaps,
        zeroHpObservations = zeroHpObservations,
        lootTaps = successfulLootTaps
    )

    /** Count the last town gesture against the same session and anti-repeat
     * budgets. It does not create an attack or queue a second gesture. */
    fun terminalGestureDue(now: Long): Boolean =
        running && pending == null && sentGestures < settings.maxGestures &&
            now >= lastObservedAt && now - lastGestureAt >= settings.tapIntervalMs &&
            now - startedAt < settings.durationMs

    fun reserveTerminalGesture(now: Long): Boolean {
        timeCheck(now)
        if (!terminalGestureDue(now)) return false
        sentGestures++
        lastGestureAt = now
        return true
    }

    fun configuredSettings(): CombatSettings = settings

    /** Production callers pass the requestId captured when the gesture was proposed. */
    fun onGestureResult(
        now: Long, tap: CombatTap, ok: Boolean, observedHp: Int?,
        requestId: Long = pending?.requestId ?: 0L
    ) {
        val step = pending ?: return
        if (!running || step.tap != tap || step.requestId != requestId) return
        timeCheck(now)
        if (!running) return
        pending = null
        if (!ok) return pause("Android отменил касание $tap")
        // Discard any queued frames acquired before Android finished the gesture.
        lastFrameAt = now
        when (tap) {
            CombatTap.TARGET -> {
                phaseSince = now
                successfulTargetTaps++
                clearEvidence()
                clearTarget()
                mode = CombatMode.WAIT_TARGET
                status = "«Следующая цель» нажата; ожидаю изменение панели противника"
            }
            CombatTap.ATTACK -> {
                if (observedHp == null || observedHp !in 1..100)
                    return pause("нет исходного HP цели для проверки атаки")
                phaseSince = now
                successfulAttackTaps++
                clearEvidence()
                mode = CombatMode.WATCH_ATTACK
                canCreditZero = true
                beforeHp = observedHp
                lastSeenHp = observedHp
                damageObserved = false
                status = "«Атака» нажата; проверяю HP цели без повторного касания"
            }
            CombatTap.LOOT -> {
                successfulLootTaps++
                clearEvidence()
                status = "Касание «Подобрать» выполнено; получение предмета не подтверждено"
            }
            CombatTap.SKILL -> {
                val slot = step.skillSlot ?: return pause("не определён слот умения")
                if (observedHp == null || observedHp !in 1..100)
                    return pause("нет исходного HP цели для проверки умения")
                successfulSkillTaps++
                rotation.completed(slot, now, observedHp)
                // Never restart the target watchdog, retry Attack or wait for
                // skill effects. Gesture success does not prove a successful cast.
                status = "Касание умения №$slot выполнено; наблюдаю цель"
            }
        }
    }
}
