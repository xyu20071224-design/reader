package com.linguareader.shared.ai

/** Consolidate characters only when a profile explicitly claims the other name as an alias. */
internal fun BookContextProfile.withCanonicalCharacters(): BookContextProfile {
    if (characterProfiles.isEmpty()) return this
    val profiles = linkedMapOf<String, CharacterProfile>()
    for (profile in characterProfiles) {
        if (profile.key.isNotEmpty()) {
            profiles[profile.key] = profiles[profile.key]?.mergedWith(profile) ?: profile
        }
    }
    val terms = characters.associateBy { nameKey(it.term) }
    val knownNames = profiles.keys + terms.keys
    val nonCharacters = (places + glossary).mapTo(mutableSetOf()) { nameKey(it.term) }
    val claims = mutableMapOf<String, MutableSet<String>>()
    for ((key, profile) in profiles) {
        if (key in nonCharacters || key in genericNames) continue
        for (alias in profile.aliases.map(::nameKey)) {
            if (alias.isNotEmpty() && alias != key && alias in knownNames &&
                alias !in nonCharacters && alias !in genericNames
            ) {
                claims.getOrPut(alias) { mutableSetOf() }.add(key)
            }
        }
    }
    val owners = claims.mapNotNull { (alias, candidates) ->
        candidates.singleOrNull()?.let { alias to it }
    }.toMap()
    val candidateRoots = knownNames.associateWith { canonicalName(it, owners) }
    val conflictedRoots = candidateRoots.entries.groupBy({ it.value }, { it.key })
        .filterValues { names ->
            names.mapNotNull { profiles[it]?.gender?.trim()?.lowercase() }
                .filter { it == "male" || it == "female" }.distinct().size > 1
        }.keys
    val roots = candidateRoots.mapValues { (name, root) ->
        if (root in conflictedRoots) name else root
    }
    val mergedProfiles = profiles.values.groupBy { roots.getValue(it.key) }.map { (root, members) ->
        val canonical = profiles.getValue(root)
        val merged = members.filter { it.key != root }.fold(canonical, CharacterProfile::mergedWith)
        val aliases = merged.aliases + members.filter { it.key != root }.map { it.name } +
            characters.filter { nameKey(it.term) != root && roots[nameKey(it.term)] == root }
                .map { it.term }
        merged.copy(aliases = aliases.map(String::trim).filter {
            val key = nameKey(it)
            key.isNotEmpty() && key != root && key !in nonCharacters && key !in genericNames &&
                (roots[key] == null || roots[key] == root)
        }.distinctBy(::nameKey))
    }

    val mergedTerms = characters.map { term ->
        val key = nameKey(term.term)
        val root = roots.getValue(key)
        if (key == root) term else {
            // A translated nickname can have a different spelling from the canonical name.
            terms[root] ?: ContextTerm(profiles.getValue(root).name, note = term.note)
        }
    }.distinctBy { nameKey(it.term) }
    return copy(characters = mergedTerms, characterProfiles = mergedProfiles)
}

private fun canonicalName(name: String, owners: Map<String, String>): String {
    var current = name
    val visited = linkedSetOf<String>()
    while (visited.add(current)) current = owners[current] ?: return current
    // In a cycle each name was explicitly identified with the next. Prefer the fuller name.
    return visited.dropWhile { it != current }
        .maxWith(compareBy<String> { it.length }.thenByDescending { it })
}

private fun nameKey(name: String): String = name.trim().lowercase()

private val genericNames = setOf(
    "i", "me", "you", "he", "she", "they", "we", "it", "narrator", "dialogue", "unknown",
    "我", "你", "他", "她", "他们", "她们", "我们", "有人", "某人", "旁白", "未知"
)
