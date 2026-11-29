package dev.tempus.app

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import android.util.LruCache
import dev.tempus.core.Library
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import java.io.File
import java.security.MessageDigest
import kotlin.math.sqrt

/**
 * Still frames from the user's own videos for cards and rows (docs/DESIGN.md "Frames").
 * Grabbed only while the app is open, two at a time, cached as small WebP files.
 */
object Frames {
    private const val W = 480
    private const val H = 270
    private const val CACHE_BYTES = 64L * 1024 * 1024
    private val FIRST = listOf(0.18, 0.24, 0.30, 0.36) // past cold opens, before credits and late spoilers
    private val FALLBACK = listOf(0.45, 0.55)

    private val gate = Semaphore(2)
    private val failed = java.util.Collections.newSetFromMap(java.util.concurrent.ConcurrentHashMap<String, Boolean>())
    private val memory = object : LruCache<String, Bitmap>(16 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Bitmap) = value.byteCount
    }

    /** Bumped by "Pick another frame", so visible frames reload. */
    private val _version = MutableStateFlow(0)
    val version: StateFlow<Int> = _version

    /** Renders on the PC have no video files; they hand in pictures here. */
    @Volatile var testSource: ((Library.Entry) -> Bitmap?)? = null

    /** The frame if it's already made (memory or disk); never grabs. */
    fun cached(context: Context, entry: Library.Entry): Bitmap? {
        testSource?.let { return it(entry) }
        val key = key(context, entry)
        memory.get(key)?.let { return it }
        val f = file(context, key)
        if (!f.exists()) return null
        return BitmapFactory.decodeFile(f.path)?.also { memory.put(key, it) }
    }

    /** Cached, or grabbed now (blocking; call off the main thread). Null: no usable frame. */
    suspend fun get(context: Context, entry: Library.Entry): Bitmap? {
        cached(context, entry)?.let { return it }
        val key = key(context, entry)
        if (key in failed) return null
        return gate.withPermit {
            cached(context, entry) ?: runCatching { make(context, entry, key) }.getOrNull().also { if (it == null) failed += key }
        }
    }

    /** Long-press "Pick another frame": next best candidate for this file. */
    fun pickAnother(context: Context, entry: Library.Entry) {
        val prefs = context.getSharedPreferences("frames", Context.MODE_PRIVATE)
        prefs.edit().putInt(entry.uri, prefs.getInt(entry.uri, 0) + 1).apply()
        _version.value++
    }

    private fun make(context: Context, entry: Library.Entry, key: String): Bitmap? {
        val r = MediaMetadataRetriever()
        try {
            r.setDataSource(context, Uri.parse(entry.uri))
            val durMs = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: return null
            if (durMs <= 0) return null
            val pick = context.getSharedPreferences("frames", Context.MODE_PRIVATE).getInt(entry.uri, 0)

            fun grab(points: List<Double>) = points.mapNotNull { p -> grabAt(r, (durMs * p * 1000).toLong()) }
                .map { it to score(it) }.filter { it.second != null }.sortedByDescending { it.second }

            var good = grab(FIRST)
            if (good.isEmpty()) good = grab(FALLBACK)
            if (good.isEmpty()) return null
            val chosen = good[pick % good.size].first
            save(context, key, chosen)
            memory.put(key, chosen)
            return chosen
        } finally {
            runCatching { r.release() }
        }
    }

    private fun grabAt(r: MediaMetadataRetriever, us: Long): Bitmap? = runCatching {
        if (Build.VERSION.SDK_INT >= 27) {
            r.getScaledFrameAtTime(us, MediaMetadataRetriever.OPTION_CLOSEST_SYNC, W, H)
        } else {
            r.getFrameAtTime(us, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)?.let { Bitmap.createScaledBitmap(it, W, H, true) }
        }
    }.getOrNull()

    /**
     * On a 64 x 36 copy: drop near-black, washed-out and flat frames; otherwise prefer
     * sharp (Laplacian variance), contrasty and colourful ones.
     */
    private fun score(b: Bitmap): Double? {
        val s = Bitmap.createScaledBitmap(b, 64, 36, true)
        val px = IntArray(64 * 36)
        s.getPixels(px, 0, 64, 0, 0, 64, 36)
        val luma = DoubleArray(px.size)
        var sum = 0.0
        var rgSum = 0.0; var ybSum = 0.0; var rgSq = 0.0; var ybSq = 0.0
        for (i in px.indices) {
            val c = px[i]
            val r = (c shr 16 and 0xFF) / 255.0
            val g = (c shr 8 and 0xFF) / 255.0
            val bl = (c and 0xFF) / 255.0
            luma[i] = 0.2126 * r + 0.7152 * g + 0.0722 * bl
            sum += luma[i]
            val rg = r - g
            val yb = 0.5 * (r + g) - bl
            rgSum += rg; ybSum += yb; rgSq += rg * rg; ybSq += yb * yb
        }
        val n = px.size
        val mean = sum / n
        val std = sqrt(luma.sumOf { (it - mean) * (it - mean) } / n)
        if (mean < 0.08 || mean > 0.90 || std < 0.06) return null

        var lapSum = 0.0; var lapSq = 0.0; var m = 0
        for (y in 1 until 35) for (x in 1 until 63) {
            val i = y * 64 + x
            val l = 4 * luma[i] - luma[i - 1] - luma[i + 1] - luma[i - 64] - luma[i + 64]
            lapSum += l; lapSq += l * l; m++
        }
        val lapVar = lapSq / m - (lapSum / m) * (lapSum / m)
        val rgMean = rgSum / n; val ybMean = ybSum / n
        val colour = sqrt((rgSq / n - rgMean * rgMean) + (ybSq / n - ybMean * ybMean)) + 0.3 * sqrt(rgMean * rgMean + ybMean * ybMean)
        return 0.5 * lapVar * 10 + 0.3 * std + 0.2 * colour
    }

    private fun save(context: Context, key: String, b: Bitmap) {
        val f = file(context, key)
        f.parentFile?.mkdirs()
        @Suppress("DEPRECATION")
        val format = if (Build.VERSION.SDK_INT >= 30) Bitmap.CompressFormat.WEBP_LOSSY else Bitmap.CompressFormat.WEBP
        f.outputStream().use { b.compress(format, 80, it) }
        trim(f.parentFile!!)
    }

    /** Oldest out first once the folder passes 64 MB. */
    private fun trim(dir: File) {
        val files = dir.listFiles().orEmpty().sortedBy { it.lastModified() }
        var total = files.sumOf { it.length() }
        for (f in files) {
            if (total <= CACHE_BYTES) break
            total -= f.length()
            f.delete()
        }
    }

    private fun key(context: Context, entry: Library.Entry): String {
        val pick = context.getSharedPreferences("frames", Context.MODE_PRIVATE).getInt(entry.uri, 0)
        val d = MessageDigest.getInstance("SHA-1").digest("${entry.uri}|${entry.size}|$pick".toByteArray())
        return d.joinToString("") { "%02x".format(it) }
    }

    private fun file(context: Context, key: String) = File(File(context.cacheDir, "frames"), "$key.webp")
}
