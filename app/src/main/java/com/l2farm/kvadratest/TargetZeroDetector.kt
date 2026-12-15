package com.l2farm.kvadratest

/**
 * One-frame evidence for a literal "0%" label, NOT a kill classifier.
 * A missing red bar alone still means unknown. No OCR cache, saved screen
 * content, numeric fallback, or decision to touch the display here.
 *
 * Conservative by design: calibrated only for the two 2000 x 1110 panels.
 * The controller separately requires consecutive new frames.
 */
object TargetZeroDetector {
    fun matches(
        width: Int,
        height: Int,
        position: TargetBarPosition?,
        packedRgb: (Int, Int) -> Int?
    ): Boolean {
        if (width != 2000 || height != 1110) return false
        val center = when (position) {
            TargetBarPosition.LEFT_755 -> 916
            TargetBarPosition.RIGHT_980 -> 1141
            TargetBarPosition.KVADRA_GOLD -> return false
            null -> return false
        }
        // Both horizontal samples lie above the text. Require the actual
        // empty burgundy trough across its entire width, including pixel 1.
        // Even a tiny bright fill or unavailable pixel is a veto.
        for (x in center - 160..center + 160) {
            for (y in 72..73) {
                val rgb = packedRgb(x, y) ?: return false
                val r = (rgb ushr 16) and 255
                val g = (rgb ushr 8) and 255
                val b = rgb and 255
                if (r !in 64..109 || g !in 12..38 || b !in 18..50 ||
                    r - g < 39 || b < g) return false
            }
        }

        // White text spans about 24x13 px. A second digit would make it
        // wider. Match the topology of one hollow zero and a percent sign.
        val rows = IntArray(13)
        for (y in 0..12) {
            for (x in -24..24) {
                val rgb = packedRgb(center + x, y + 75) ?: return false
                val r = (rgb ushr 16) and 255
                val g = (rgb ushr 8) and 255
                val b = rgb and 255
                val white = minOf(r, g, b) > 135 &&
                    maxOf(r, g, b) - minOf(r, g, b) < 48
                if (!white) continue
                if (x !in -12..13) return false
                rows[y] = rows[y] or (1 shl (x + 12))
            }
        }
        fun ink(y: Int, left: Int, right: Int): Int {
            val mask = (1 shl (right - left + 1)) - 1
            return Integer.bitCount((rows[y] ushr (left + 12)) and mask)
        }
        // The middle of 0 is hollow throughout: excludes 8, 6, 9. Both
        // outer strokes must remain solid, and both caps must be present.
        for (y in 2..10) {
            if (ink(y, -12, -9) < 1 || ink(y, -5, -3) < 1 ||
                ink(y, -8, -6) != 0) return false
        }
        if (ink(0, -10, -5) < 3 || ink(12, -10, -5) < 3) return false
        // Require upper and lower loops of %, plus the descending stroke.
        if (ink(0, 0, 3) < 2 || ink(6, 0, 3) < 2 ||
            ink(6, 8, 12) < 2 || ink(12, 8, 12) < 2) return false
        for (y in 2..4) {
            if (ink(y, -1, 0) == 0 || ink(y, 3, 4) == 0 ||
                ink(y, 1, 2) != 0) return false
        }
        for (y in 8..10) {
            if (ink(y, 7, 9) == 0 || ink(y, 11, 13) == 0 ||
                ink(y, 10, 10) != 0) return false
        }
        for (y in 0..12) {
            val diagonal = 9 - (y + 1) / 2
            if (ink(y, diagonal - 1, diagonal + 1) == 0) return false
        }
        return true
    }
}
