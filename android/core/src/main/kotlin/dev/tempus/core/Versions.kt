package dev.tempus.core

/** Release version numbers ("v1.2", "1.2.0.0"). Mirrors desktop's Versions.cs. */
object Versions {
    /** Numbers of a tag, missing parts as 0; null for anything that isn't a plain version. */
    fun parse(text: String): List<Int>? {
        val t = text.trim().removePrefix("v").removePrefix("V")
        if (t.isEmpty()) return null
        return t.split('.').map { it.toIntOrNull()?.takeIf { n -> n >= 0 } ?: return null }
    }

    /** The SHA-256 for [file] in a SHA256SUMS.txt ("<hex>  <name>" lines), lower case, or null. */
    fun checksumFor(sums: String, file: String): String? = sums.lineSequence()
        .map { it.trim().split(Regex("""\s+"""), limit = 2) }
        .firstOrNull { it.size == 2 && it[1].removePrefix("*") == file && it[0].length == 64 }
        ?.get(0)?.lowercase()

    /** Is [candidate] a later release than [current]? Anything unreadable counts as no. */
    fun isNewer(candidate: String, current: String): Boolean {
        val a = parse(candidate) ?: return false
        val b = parse(current) ?: return false
        for (i in 0 until maxOf(a.size, b.size)) {
            val x = a.getOrElse(i) { 0 }
            val y = b.getOrElse(i) { 0 }
            if (x != y) return x > y
        }
        return false
    }
}
