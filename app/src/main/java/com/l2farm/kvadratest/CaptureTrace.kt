package com.l2farm.kvadratest

/** Main-thread counters only. No pixels, identities or window content. */
internal class CaptureTrace {
    var dimensions = "?"
    var ended: String? = null
    var callbacks = 0
    var images = 0
    var empty = 0
    var readerErrors = 0
    var invalidTimestamp = 0
    var lastImageAt: Long? = null
    var gameFrames = 0
    var uiFrames = 0
    var deathFrames = 0
    var hudRejected = 0
    var hudFrames = 0
    var controlFrames = 0
    var analysisErrors = 0
    private val blocks = IntArray(ForegroundBlock.entries.size)

    fun recordBlock(block: ForegroundBlock) { blocks[block.ordinal]++ }

    fun describe(now: Long): String {
        val stale = lastImageAt?.let { now - it >= 3_000L } == true
        val status = ended ?: when {
            callbacks == 0 -> "Android ещё не прислал кадры"
            images == 0 -> "Вызовы есть, но кадров нет"
            stale -> "Новые кадры не поступают"
            invalidTimestamp == images -> "Время кадров невалидно или не меняется"
            gameFrames == 0 -> "Кадры есть, но игра не подтверждена"
            analysisErrors > 0 && hudFrames == 0 -> "Ошибка анализа игровых кадров"
            deathFrames > 0 && hudFrames == 0 -> "Распознано окно смерти"
            hudFrames == 0 -> "Игра подтверждена, интерфейс не распознан"
            controlFrames == 0 -> "Интерфейс распознан, кнопки не подтверждены"
            else -> "Интерфейс и кнопки распознавались"
        }
        val rejects = ForegroundBlock.entries.filter { blocks[it.ordinal] > 0 }
            .joinToString("; ") { "${it.label}: ${blocks[it.ordinal]}" }
        return "$status · $dimensions\n" +
            "Кадры: $images/$callbacks · пустых: $empty · ошибок чтения: $readerErrors · метка времени: $invalidTimestamp\n" +
            "Игра: $gameFrames · HUD: $hudFrames · кнопки: $controlFrames · HUD не найден: $hudRejected · UI: $uiFrames · смерть: $deathFrames · ошибки анализа: $analysisErrors" +
            if (rejects.isEmpty()) "" else "\nФильтр окна: $rejects"
    }
}
