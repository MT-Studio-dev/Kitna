package app.kitna.data

import android.content.Context
import app.kitna.core.Book
import app.kitna.core.Group
import app.kitna.core.activeMemberIds
import kotlinx.serialization.json.*
import java.security.MessageDigest
import java.util.UUID

internal data class GroupSplitDefault(val weights: Map<String, Long> = emptyMap()) {
    val mode: String get() = if (weights.isEmpty()) "Equal" else "Shares"
}

/** Personal editor defaults only; these preferences never alter a saved bill or shared group. */
internal class GroupSplitPreference(context: Context) {
    private val preferences = context.applicationContext.getSharedPreferences("group_split_defaults", Context.MODE_PRIVATE)
    private fun key(book: Book, group: Group, accountId: String?): String {
        val local = preferences.getString("local_identity", null) ?: UUID.randomUUID().toString().also { preferences.edit().putString("local_identity", it).commit() }
        val link = book.sharedGroups.find { it.groupId == group.id }
        val identity = accountId?.let { "account:$it" } ?: "local:$local"
        val ledger = link?.let { "shared:${it.remoteId}" } ?: "local:${group.id}"
        return MessageDigest.getInstance("SHA-256").digest("$identity\n$ledger".toByteArray()).joinToString("") { "%02x".format(it) }
    }
    fun read(book: Book, group: Group, accountId: String?): GroupSplitDefault {
        val key = key(book, group, accountId)
        val raw = preferences.getString(key, null) ?: return GroupSplitDefault()
        val result = runCatching {
            val stored = Json.parseToJsonElement(raw).jsonObject
            val roster = stored.getValue("members").jsonArray.map { it.jsonPrimitive.content }.toSet()
            require(roster == book.activeMemberIds(group).toSet())
            val weights = stored.getValue("weights").jsonObject.mapValues { it.value.jsonPrimitive.long }
            validate(weights, roster)
            GroupSplitDefault(weights)
        }.getOrNull()
        if (result == null) preferences.edit().remove(key).apply()
        return result ?: GroupSplitDefault()
    }
    fun save(book: Book, group: Group, accountId: String?, weights: Map<String, Long>) {
        require(!group.deleted) { "Restore this group before changing its default split." }
        val key = key(book, group, accountId)
        if (weights.isEmpty()) { preferences.edit().remove(key).apply(); return }
        val members = book.activeMemberIds(group).toSet()
        validate(weights, members)
        val raw = buildJsonObject {
            put("members", JsonArray(members.sorted().map(::JsonPrimitive)))
            put("weights", JsonObject(weights.mapValues { JsonPrimitive(it.value) }))
        }.toString()
        check(preferences.edit().putString(key, raw).commit()) { "Could not save the default split on this phone." }
    }
    private fun validate(weights: Map<String, Long>, members: Set<String>) {
        require(weights.keys == members && weights.values.all { it in 0..1_000_000 } && weights.values.any { it > 0 }) { "Use a whole number of shares from 0 to 1,000,000 for each member, with at least one share above zero." }
    }
}
