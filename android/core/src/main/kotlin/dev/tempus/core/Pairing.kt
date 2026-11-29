package dev.tempus.core

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import java.security.MessageDigest

/** QR contents and confirmation code for pairing devices. Rules in spec/FORMAT.md "Pairing"; mirrors Pairing.cs. */
object Pairing {
    const val FOLDER_ID = "tempus-progress"
    const val LISTEN_PORT = 22100

    /** [session] is fresh for every QR code shown, so codes differ each time and can't be worked out in advance. */
    data class Invite(val deviceId: String, val name: String, val addresses: List<String>, val session: String = "")

    fun newSession(): String {
        val b = ByteArray(8)
        java.security.SecureRandom().nextBytes(b)
        return b.joinToString("") { String.format(java.util.Locale.ROOT, "%02x", it) }
    }

    fun encode(invite: Invite): String = Json.encodeToString(JsonObject.serializer(), buildJsonObject {
        put("t", "tempus-pair")
        put("v", 1)
        put("id", invite.deviceId)
        put("name", invite.name)
        putJsonArray("addr") { invite.addresses.forEach { add(JsonPrimitive(it)) } }
        if (invite.session.isNotEmpty()) put("n", invite.session)
    })

    fun decode(text: String): Invite? {
        val o = runCatching { Json.parseToJsonElement(text) as? JsonObject }.getOrNull() ?: return null
        // A list or an object where a plain value belongs just means it isn't our code (no exception).
        fun value(name: String) = o[name] as? JsonPrimitive
        if (value("t")?.contentOrNull != "tempus-pair" || value("v")?.intOrNull != 1) return null
        val id = value("id")?.contentOrNull?.takeIf { it.isNotEmpty() } ?: return null
        val addr = (o["addr"] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }.orEmpty()
        return Invite(id, value("name")?.contentOrNull ?: "device", addr, value("n")?.contentOrNull.orEmpty())
    }

    /** "515 974": the same on both devices, different for any other pair and (with a session) every pairing. */
    fun confirmationCode(idA: String, idB: String, session: String = ""): String {
        val (a, b) = listOf(idA.replace("-", ""), idB.replace("-", "")).sorted()
        val text = if (session.isEmpty()) "tempus-pair:$a:$b" else "tempus-pair:$session:$a:$b"
        val hash = MessageDigest.getInstance("SHA-256").digest(text.toByteArray(Charsets.UTF_8))
        var n = 0UL
        for (i in 0 until 8) n = (n shl 8) or (hash[i].toULong() and 0xFFUL)
        val s = (n % 1_000_000UL).toString().padStart(6, '0')
        return s.substring(0, 3) + " " + s.substring(3)
    }
}
