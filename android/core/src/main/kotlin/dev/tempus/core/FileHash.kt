package dev.tempus.core

/** OpenSubtitles-style hash: size + 64-bit little-endian word sums of the first and last 64 KiB. */
object FileHash {
    private const val CHUNK = 65536

    /**
     * [read] returns exactly `count` bytes starting at `offset`. Kept as a callback
     * so the app can serve it from a SAF ParcelFileDescriptor without this module
     * knowing about Android.
     */
    fun compute(size: Long, read: (offset: Long, count: Int) -> ByteArray): String {
        val n = minOf(CHUNK.toLong(), size).toInt()
        var h = size
        h += sumWords(read(0, n))
        h += sumWords(read(maxOf(0, size - CHUNK), n))
        // Long overflow wraps mod 2^64, which is the point; %x prints it unsigned.
        return String.format(java.util.Locale.ROOT, "%016x", h)
    }

    fun compute(data: ByteArray): String =
        compute(data.size.toLong()) { offset, count -> data.copyOfRange(offset.toInt(), offset.toInt() + count) }

    private fun sumWords(data: ByteArray): Long {
        var sum = 0L
        var i = 0
        while (i < data.size) {
            var word = 0L
            for (b in 0 until 8) {
                val idx = i + b
                if (idx < data.size) word = word or ((data[idx].toLong() and 0xFF) shl (8 * b))
            }
            sum += word
            i += 8
        }
        return sum
    }
}
