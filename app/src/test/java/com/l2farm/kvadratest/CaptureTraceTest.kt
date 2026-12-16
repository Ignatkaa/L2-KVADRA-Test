package com.l2farm.kvadratest

import org.junit.Assert.*
import org.junit.Test

class CaptureTraceTest {
    @Test fun distinguishesNoCallbacksEmptyReadsAndDuplicateTimestamps() {
        val t = CaptureTrace()
        assertTrue(t.describe(2_000).startsWith("Android ещё не прислал кадры"))
        t.callbacks = 1; t.empty = 1
        assertTrue(t.describe(2_000).startsWith("Вызовы есть, но кадров нет"))
        t.callbacks++; t.images++; t.invalidTimestamp++; t.lastImageAt = 1_999
        assertTrue(t.describe(2_000).startsWith("Время кадров невалидно"))
        assertTrue(t.describe(5_000).startsWith("Новые кадры не поступают"))
    }

    @Test fun distinguishesFocusHudAndControlsWithoutRecordingWindowContents() {
        val t = CaptureTrace()
        t.callbacks = 3; t.images = 3; t.lastImageAt = 900
        t.recordBlock(ForegroundBlock.DISPLAY)
        t.recordBlock(ForegroundBlock.OTHER_APP)
        assertTrue(t.describe(1000).startsWith("Кадры есть, но игра не подтверждена"))
        assertTrue(t.describe(1000).contains("виден другой экран: 1"))
        assertTrue(t.describe(1000).contains("активное окно не игры: 1"))
        t.gameFrames = 1; t.hudRejected = 1
        assertTrue(t.describe(1000).startsWith("Игра подтверждена, интерфейс не распознан"))
        t.hudFrames = 1
        assertTrue(t.describe(1000).startsWith("Интерфейс распознан, кнопки не подтверждены"))
        t.controlFrames = 1
        assertTrue(t.describe(1000).startsWith("Интерфейс и кнопки распознавались"))
        t.ended = "Android остановил захват"
        assertTrue(t.describe(1000).startsWith("Android остановил захват"))
    }

    @Test fun keepsTheScreenAndForegroundGuardFailClosed() {
        val own = "com.test.bot"
        val game = "net.test.game"
        fun reason(single: Boolean = true, read: () -> String?) =
            GameForegroundPolicy.block(TouchDestination.GAME, own, game, true, false, false, single, read)
        assertEquals(ForegroundBlock.DISPLAY, reason(false) { error("must not read") })
        assertEquals(ForegroundBlock.NO_WINDOW, reason { null })
        assertEquals(ForegroundBlock.OTHER_APP, reason { "org.example.other" })
        assertEquals(ForegroundBlock.ERROR, reason { throw IllegalStateException() })
        assertNull(reason { game })
    }
}
