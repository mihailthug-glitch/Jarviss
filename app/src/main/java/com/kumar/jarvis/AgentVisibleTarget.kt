package com.kumar.jarvis

import java.text.Normalizer
import java.util.Locale

/** Resolve a model's label to a real, unique accessibility reference.
 * Never infer a coordinate, partial substring, or unobserved element. */
internal object AgentVisibleTarget {
    data class Candidate(val ref: String, val label: String)
    data class Resolution(val ref: String?, val ambiguous: Boolean = false)

    private val reference = Regex("^@ui:[0-9a-f]{16}$")
    private val row = Regex("""^(@ui:[0-9a-f]{16})\s+\[([^]]+)](?:\s+\[строка \d+])?\s*(.*)$""")
    private val separators = Regex("""[\s\p{Z},;:·]+""")
    // Presence is metadata, not part of a contact's name. Only known,
    // trailing complete status phrases can be removed, never arbitrary words.
    private val presence = Regex("""\s+(?:в сети|не в сети|был(?:а)? в сети недавно|online|offline|last seen recently)$""")

    fun normalize(text: String): String =
        Normalizer.normalize(text, Normalizer.Form.NFKC).lowercase(Locale.ROOT)
            .replace('ё', 'е').replace(separators, " ").trim()

    private fun withoutPresence(text: String): String = text.replace(presence, "").trim()

    fun resolve(request: String, candidates: List<Candidate>): Resolution {
        if (request.startsWith("@ui:")) {
            if (!reference.matches(request)) return Resolution(null)
            val hits = candidates.filter { it.ref == request }
            return Resolution(hits.singleOrNull()?.ref, hits.size > 1)
        }
        val wanted = normalize(request)
        if (wanted.isBlank()) return Resolution(null)
        val exact = candidates.filter { normalize(it.label) == wanted }
        if (exact.isNotEmpty()) return Resolution(exact.singleOrNull()?.ref, exact.size > 1)
        val base = withoutPresence(wanted)
        if (base.isBlank()) return Resolution(null)
        val matches = candidates.filter {
            val label = normalize(it.label)
            val candidateBase = withoutPresence(label)
            candidateBase == base && (candidateBase != label || base != wanted)
        }
        return Resolution(matches.singleOrNull()?.ref, matches.size > 1)
    }

    fun candidates(snapshot: String): List<Candidate> = snapshot.lineSequence().mapNotNull { line ->
        val match = row.matchEntire(line.trim()) ?: return@mapNotNull null
        if (match.groupValues[2].contains("недоступно", ignoreCase = true)) null
        else Candidate(match.groupValues[1], match.groupValues[3])
    }.toList()

    fun resolveSnapshot(request: String, snapshot: String): Resolution = resolve(request, candidates(snapshot))

    /** A UI may relayout during planning. Rebind only one complete, unique
     * label observed on both screens in the same app; never a partial guess.
     * Android rechecks the new ref against the live tree before clicking. */
    fun rebind(ref: String, observed: String, current: String): String? {
        val app = observed.lineSequence().firstOrNull().orEmpty()
        if (!app.startsWith("Приложение: ") || app != current.lineSequence().firstOrNull()) return null
        val old = candidates(observed)
        val selected = old.singleOrNull { it.ref == ref } ?: return null
        val label = normalize(selected.label)
        val currentCandidates = candidates(current)
        // If a previously unique label becomes ambiguous, replan instead
        // of trusting an old position-bound hash in a reordered list.
        if (stillVisible(ref, observed, current)) {
            if (label.isNotBlank() && old.count { normalize(it.label) == label } == 1 &&
                currentCandidates.count { normalize(it.label) == label } > 1) return null
            return ref
        }
        if (label.isBlank() || selected.label.length >= 90) return null
        // Search fields deliberately conceal content and may expose identical hints.
        if (observed.lineSequence().any { it.startsWith(ref) && it.contains("[поле ввода, текст скрыт;") }) return null
        if (old.count { normalize(it.label) == label } != 1) return null
        return currentCandidates.singleOrNull { normalize(it.label) == label }?.ref
    }

    /** Other list rows/statuses may animate while the model thinks. Accept
     * only an identical target reference still visible in the same app. */
    fun stillVisible(ref: String, observed: String, current: String): Boolean {
        val app = observed.lineSequence().firstOrNull().orEmpty()
        if (!app.startsWith("Приложение: ") || app != current.lineSequence().firstOrNull()) return false
        return resolveSnapshot(ref, observed).ref == ref && resolveSnapshot(ref, current).ref == ref
    }
}
