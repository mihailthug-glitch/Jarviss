package com.kumar.jarvis

import org.json.JSONArray
import org.json.JSONObject

/** Single-account drafts. Export is used only by the encrypted personal vault. */
internal class MessengerDraftShelf(
    private val maxChats: Int = 64,
    private val maxFailedPerChat: Int = 5
) {
    private data class Entry(var text: String = "", val failed: MutableList<String> = mutableListOf())
    private var account = ""
    private val entries = LinkedHashMap<String, Entry>(16, 0.75f, true)

    fun bind(scope: String) {
        if (scope != account) {
            entries.clear()
            account = scope
        }
    }

    private fun valid(scope: String, cid: String) = scope.isNotBlank() && scope == account && cid.isNotBlank()
    fun text(scope: String, cid: String): String = if (valid(scope, cid)) entries[cid]?.text.orEmpty() else ""
    fun failures(scope: String, cid: String): List<String> =
        if (valid(scope, cid)) entries[cid]?.failed?.toList().orEmpty() else emptyList()
    fun hasWork(scope: String, cid: String) = text(scope, cid).isNotBlank() || failures(scope, cid).isNotEmpty()

    private fun update(scope: String, cid: String, change: (Entry) -> Unit) {
        if (!valid(scope, cid)) return
        val current = entries.getOrPut(cid) { Entry() }
        change(current)
        if (current.text.isBlank() && current.failed.isEmpty()) entries.remove(cid)
        while (entries.size > maxChats) entries.remove(entries.keys.first())
    }

    fun save(scope: String, cid: String, value: String) = update(scope, cid) { it.text = value }

    /** Never overwrite a newer draft. Failed messages require deliberate user action. */
    fun fail(scope: String, cid: String, value: String) = update(scope, cid) {
        if (value.isBlank()) return@update
        if (it.text.isBlank()) it.text = value
        else {
            it.failed.add(value)
            while (it.failed.size > maxFailedPerChat) it.failed.removeAt(0)
        }
    }

    fun recover(scope: String, cid: String): String? {
        var restored: String? = null
        update(scope, cid) {
            if (it.text.isBlank() && it.failed.isNotEmpty()) {
                restored = it.failed.removeAt(0)
                it.text = restored.orEmpty()
            }
        }
        return restored
    }
    fun export(scope: String): JSONArray = JSONArray().apply {
        if (scope == account && scope.isNotBlank()) entries.forEach { (cid, item) ->
            put(JSONObject().put("cid", cid).put("text", item.text)
                .put("failed", JSONArray(item.failed)))
        }
    }

    fun restore(scope: String, data: JSONArray) {
        if (scope.isBlank() || scope != account) return
        entries.clear()
        val start = maxOf(0, data.length() - maxChats)
        for (i in start until data.length()) {
            val row = data.optJSONObject(i) ?: continue
            val cid = row.optString("cid")
            if (cid.isBlank()) continue
            val text = row.optString("text")
            val failures = row.optJSONArray("failed") ?: JSONArray()
            val list = (maxOf(0, failures.length() - maxFailedPerChat) until failures.length())
                .map { failures.optString(it) }.filter { it.isNotBlank() }.toMutableList()
            if (text.isNotBlank() || list.isNotEmpty()) entries[cid] = Entry(text, list)
        }
    }

}

internal fun inboxPriority(pinned: Boolean, unread: Int, hasDraft: Boolean, favorite: Boolean): Int =
    when {
        pinned -> 0
        unread > 0 -> 1
        hasDraft -> 2
        favorite -> 3
        else -> 4
    }
