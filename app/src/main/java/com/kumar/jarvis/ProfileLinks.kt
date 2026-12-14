package com.kumar.jarvis

/** Profile deep links. The server's Kumar ID is "k" + user id (negative for app accounts). */
object ProfileLinks {
    private val ID = Regex("^k(-?[1-9][0-9]{0,17})$")

    fun link(kumarId: String) = "kumar://id/$kumarId"

    fun userId(kumarId: String?): Long? =
        ID.matchEntire(kumarId.orEmpty().trim())?.groupValues?.get(1)?.toLongOrNull()

    fun parse(uri: String?): Long? {
        val prefix = "kumar://id/"
        val value = uri.orEmpty().trim()
        if (!value.startsWith(prefix)) return null
        return userId(value.removePrefix(prefix).trimEnd('/'))
    }
}
