package com.l2farm.kvadratest

import kotlin.math.abs

/** Local icon template. A different resolution, flat patch, or changed icon
 * disables the optional skill; there is no coordinate-only fallback. */
data class SkillTemplate(
    val width: Int, val height: Int, val x: Int, val y: Int, val samples: List<Int>
) {
    fun encode(): String = listOf(width, height, x, y).joinToString(",") +
        ":" + samples.joinToString(",") { it.toString(16) }

    fun matches(w: Int, h: Int, pixel: (Int, Int) -> Int?): Boolean {
        if (w != width || h != height || !valid()) return false
        var distance = 0
        var good = 0
        var i = 0
        for (dy in offsets) for (dx in offsets) {
            val current = pixel(x + dx, y + dy) ?: return false
            val old = samples[i++]
            val d = abs((current shr 16 and 255) - (old shr 16 and 255)) +
                    abs((current shr 8 and 255) - (old shr 8 and 255)) +
                    abs((current and 255) - (old and 255))
            distance += d
            if (d <= 63) good++
        }
        return good >= 44 && distance <= 43 * sampleSize
    }

    private fun valid(): Boolean = validPoint(width, height, x, y) &&
        samples.size == sampleSize && samples.all { it in 0..0xffffff } && hasDetail(samples)

    companion object {
        private val offsets = -12..12 step 4
        private const val sampleSize = 49
        private fun validPoint(w: Int, h: Int, x: Int, y: Int): Boolean =
            w in 480..5000 && h in 300..3000 && w > h &&
                x in 20 until w-20 && y in (h * 52 / 100) until h-20

        private fun hasDetail(samples: List<Int>): Boolean {
            val luma = samples.map { ((it shr 16 and 255) * 3 +
                (it shr 8 and 255) * 6 + (it and 255)) / 10 }
            if ((luma.maxOrNull() ?: return false) - (luma.minOrNull() ?: return false) < 48)
                return false
            return luma.map { it / 16 }.distinct().size >= 4
        }

        fun fromPixels(w: Int, h: Int, x: Int, y: Int, pixel: (Int, Int) -> Int?): SkillTemplate? {
            if (!validPoint(w,h,x,y)) return null
            val samples = ArrayList<Int>(sampleSize)
            for (dy in offsets) for (dx in offsets)
                samples.add((pixel(x+dx,y+dy) ?: return null) and 0xffffff)
            return SkillTemplate(w,h,x,y,samples).takeIf { it.valid() }
        }

        fun parse(text: String?): SkillTemplate? {
            if (text == null || text.length !in 1..470) return null
            val split = text.split(':')
            if (split.size != 2) return null
            val parts = split[0].split(',').map { it.toIntOrNull() ?: return null }
            if (parts.size != 4) return null
            val samples = split[1].split(',').map { it.toIntOrNull(16) ?: return null }
            return SkillTemplate(parts[0],parts[1],parts[2],parts[3],samples)
                .takeIf { it.valid() }
        }
    }
}
