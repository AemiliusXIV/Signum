package dev.tempus.core

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter

/** One line of a progress file. See spec/FORMAT.md; mirrors desktop's ProgressRecord.cs. */
data class ProgressRecord(
    val key: String,
    val pos: Long,
    val dur: Long,
    val watched: Boolean,
    val ts: Instant,
    val device: String,
    val hash: String? = null,
    val size: Long? = null,
    val name: String? = null,
    /** "Forget this": hides every older record for the key, on every device (spec "Forgetting"). */
    val forgotten: Boolean = false,
) {
    fun toJsonLine(): String {
        val o = buildJsonObject {
            put("v", VERSION)
            put("key", key)
            put("pos", pos)
            put("dur", dur)
            put("watched", watched)
            put("ts", formatTs(ts))
            put("device", device)
            hash?.let { put("hash", it) }
            size?.let { put("size", it) }
            name?.let { put("name", it) }
            if (forgotten) put("forgotten", true)
        }
        return Json.encodeToString(JsonObject.serializer(), o)
    }

    companion object {
        const val VERSION = 1

        // Same shape check as desktop: Instant.parse alone would accept things .NET rejects.
        private val TS_SHAPE = Regex("""^[0-9]{4}-[0-9]{2}-[0-9]{2}T[0-9]{2}:[0-9]{2}:[0-9]{2}(\.[0-9]{1,7})?Z$""")
        private val TS_OUT = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'").withZone(ZoneOffset.UTC)

        /** The line that makes every device forget [key] up to now; watching again starts fresh. */
        fun forget(key: String, device: String, ts: Instant) = ProgressRecord(key, 0, 0, false, ts, device, forgotten = true)

        fun formatTs(ts: Instant): String = TS_OUT.format(ts)

        fun parseTs(text: String): Instant? =
            if (!TS_SHAPE.matches(text)) null else runCatching { Instant.parse(text) }.getOrNull()

        /** Parse one line; null for anything the spec says to skip. */
        fun tryParse(line: String): ProgressRecord? {
            if (line.isBlank()) return null
            val o = runCatching { Json.parseToJsonElement(line) }.getOrNull() as? JsonObject ?: return null

            if (o.int("v") != VERSION.toLong()) return null
            val key = o.str("key") ?: return null
            val device = o.str("device") ?: return null
            val pos = o.int("pos")?.takeIf { it >= 0 } ?: return null
            val dur = o.int("dur")?.takeIf { it >= 0 } ?: return null
            val watched = o.bool("watched") ?: return null
            val ts = o.str("ts")?.let(::parseTs) ?: return null

            return ProgressRecord(key, pos, dur, watched, ts, device, o.str("hash"), o.int("size"), o.str("name"), o.bool("forgotten") ?: false)
        }

        private fun JsonObject.prim(name: String) = this[name] as? JsonPrimitive

        private fun JsonObject.str(name: String): String? = prim(name)?.takeIf { it.isString }?.content

        // Whole JSON numbers only: "900000" (a string) and 1.5 are both rejected, as on desktop.
        private fun JsonObject.int(name: String): Long? =
            prim(name)?.takeIf { !it.isString && it.content != "null" }?.content?.toLongOrNull()

        private fun JsonObject.bool(name: String): Boolean? =
            prim(name)?.takeIf { !it.isString }?.content?.let {
                when (it) { "true" -> true; "false" -> false; else -> null }
            }
    }
}
