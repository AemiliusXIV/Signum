package dev.tempus.app.ui

import android.graphics.Bitmap
import java.util.Collections
import java.util.WeakHashMap
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Where to cut a card out of a picture that's wider than the card. Banners run to 5:1 and the
 * character often stands to one side, so the middle can be empty sky; take the stretch with the
 * most detail and colour instead. Same scoring as the PC's ArtCrop.
 */
object ArtFocus {
    private val seen = Collections.synchronizedMap(WeakHashMap<Bitmap, MutableMap<Int, Float>>())

    /** Horizontal bias for [ContentScale.Crop] (-1 left .. 1 right); 0 when the picture isn't wider than the card. */
    fun bias(bmp: Bitmap, aspect: Float): Float {
        if (bmp.width.toFloat() / bmp.height <= aspect * 1.02f) return 0f
        val byAspect = seen.getOrPut(bmp) { HashMap() }
        val k = (aspect * 100).roundToInt()
        return byAspect.getOrPut(k) { runCatching { busiest(bmp, aspect) }.getOrDefault(0f) }
    }

    private fun busiest(bmp: Bitmap, aspect: Float): Float {
        val w = 128
        val h = max(4, (bmp.height * w.toFloat() / bmp.width).roundToInt())
        val win = (h * aspect).roundToInt()
        if (win >= w) return 0f
        val small = Bitmap.createScaledBitmap(bmp, w, h, true)
        val px = IntArray(w * h)
        small.getPixels(px, 0, w, 0, 0, w, h)
        if (small !== bmp) small.recycle()
        fun luma(c: Int) = 0.299 * ((c shr 16) and 0xFF) + 0.587 * ((c shr 8) and 0xFF) + 0.114 * (c and 0xFF)
        val column = DoubleArray(w)
        for (x in 1 until w) for (y in 1 until h) {
            val c = px[y * w + x]
            val r = (c shr 16) and 0xFF; val g = (c shr 8) and 0xFF; val b = c and 0xFF
            column[x] += abs(luma(c) - luma(px[y * w + x - 1])) + abs(luma(c) - luma(px[(y - 1) * w + x])) +
                0.25 * (max(r, max(g, b)) - min(r, min(g, b)))
        }
        var sum = (0 until win).sumOf { column[it] }
        var best = (w - win) / 2
        var bestScore = Double.NEGATIVE_INFINITY
        for (x in 0..(w - win)) {
            if (x > 0) sum += column[x + win - 1] - column[x - 1]
            // A light pull towards the middle, so a flat picture stays centred.
            val offCentre = abs(x + win / 2.0 - w / 2.0) / (w / 2.0)
            val score = sum * (1 - 0.15 * offCentre)
            if (score > bestScore) { bestScore = score; best = x }
        }
        return (best.toFloat() / (w - win)) * 2f - 1f
    }
}
