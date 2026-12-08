package com.linguareader.app.ai

import com.linguareader.shared.ai.glossaryTermKey

internal enum class GlossaryCategory(val kind: String) {
    CHARACTERS(GlossaryEntry.KIND_CHARACTER),
    PLACES("place"),
    TERMS("glossary"),
    UNCLASSIFIED("unclassified")
}

internal val GlossaryEntry.category: GlossaryCategory
    get() = when {
        kind == "place" -> GlossaryCategory.PLACES
        kind == GlossaryCategory.UNCLASSIFIED.kind || isFrequencyCandidate -> GlossaryCategory.UNCLASSIFIED
        kind == GlossaryEntry.KIND_CHARACTER || kind == GlossaryEntry.KIND_CHARACTER_ALIAS ->
            GlossaryCategory.CHARACTERS
        else -> GlossaryCategory.TERMS
    }

private val GlossaryEntry.isFrequencyCandidate: Boolean
    get() = origin != "manual" && note.startsWith("本书出现 ")

internal data class GlossaryGroup(
    val main: GlossaryEntry,
    val category: GlossaryCategory,
    val variants: List<GlossaryEntry>,
    val otherNames: List<String>,
    val canOwnAliases: Boolean
)

internal fun groupGlossaryEntries(entries: List<GlossaryEntry>): List<GlossaryGroup> {
    val entriesByKey = entries.associateBy { it.key }
    val explicitTargets = entries.mapNotNull { it.aliasOf?.let(::glossaryTermKey)?.takeIf(String::isNotEmpty) }.toSet()
    val namePartsByKey = entries.associate { entry ->
        entry.key to nameParts.findAll(entry.key).map { it.value }.toList()
    }
    // Older profiles can file a mentioned person under general terms. Two independently
    // translated frequency candidates matching a full transliterated name give us stronger evidence.
    val inferredCharacters = entries.filter { entry ->
        if (entry.kind != "glossary" || entry.origin != "auto") return@filter false
        // Updating a matched alias can change its translation; keep its confirmed owner.
        if (entry.key in explicitTargets) return@filter true
        val parts = namePartsByKey.getValue(entry.key)
        val translated = entry.translation.split(transliteratedNameSeparators).map(String::trim)
        parts.size >= 2 && parts.first() != parts.last() && translated.size >= 2 &&
            entriesByKey[parts.first()]?.let {
                it.isFrequencyCandidate && it.translation.trim().equals(translated.first(), ignoreCase = true)
            } == true &&
            entriesByKey[parts.last()]?.let {
                it.isFrequencyCandidate && it.translation.trim().equals(translated.last(), ignoreCase = true)
            } == true
    }.mapTo(mutableSetOf()) { it.key }
    val characters = entries.filter {
        (it.kind == GlossaryEntry.KIND_CHARACTER || it.key in inferredCharacters) && it.aliasOf.isNullOrEmpty()
    }
    val characterKeys = characters.mapTo(mutableSetOf()) { it.key }
    val declaredOwners = characters.flatMap { character ->
        character.aliases.map { glossaryTermKey(it) to character }
    }.groupBy({ it.first }, { it.second })
    val fullNamesByPart = characters.filterNot { it.isFrequencyCandidate }.flatMap { character ->
        val parts = namePartsByKey.getValue(character.key)
        if (parts.size < 2) emptyList() else listOf(parts.first(), parts.last()).distinct().map {
            it to character
        }
    }.groupBy({ it.first }, { it.second })

    val owners = entries.mapNotNull { entry ->
        val parentKey = entry.aliasOf?.let(::glossaryTermKey)
        val owner = if (parentKey != null) {
            entriesByKey[parentKey]?.takeIf {
                it.key != entry.key && it.key in characterKeys
            }
        } else if (entry.origin != "manual" && entry.kind != "place" && entry.key !in explicitTargets) {
            val declared = declaredOwners[entry.key].orEmpty().distinctBy { it.key }
            val matchingNames = fullNamesByPart[entry.key].orEmpty()
            declared.singleOrNull()?.takeIf {
                it.key != entry.key && entry.enabled == it.enabled &&
                    (entry.category == GlossaryCategory.CHARACTERS || entry.isFrequencyCandidate)
            } ?: matchingNames.singleOrNull()?.takeIf {
                declared.isEmpty() && entry.enabled == it.enabled &&
                    (entry.kind == GlossaryEntry.KIND_CHARACTER || entry.isFrequencyCandidate) &&
                    entry.translation.isNotBlank() &&
                    it.translation.split(translatedNameSeparators).any { part ->
                        part.equals(entry.translation.trim(), ignoreCase = true)
                    } &&
                    (entry.gender !in knownGenders || it.gender !in knownGenders || entry.gender == it.gender)
            }
        } else {
            null
        }
        owner?.let { entry.key to it.key }
    }.toMap()
    // Automatic grouping is conservative when relationships are chained or cyclic.
    val directOwners = owners.filterValues { it !in owners }
    val variants = entries.filter { it.key in directOwners }.groupBy { directOwners.getValue(it.key) }
    return entries.filterNot { it.key in directOwners }.map { entry ->
        val linked = variants[entry.key].orEmpty().sortedBy { it.key }
        val aliases = entry.aliases.map(String::trim).filter {
            val key = glossaryTermKey(it)
            key.isNotEmpty() && key != entry.key && key !in entriesByKey &&
                declaredOwners[key].orEmpty().distinctBy { owner -> owner.key }.size == 1
        }.distinctBy(::glossaryTermKey)
        val category = if (entry.key in inferredCharacters) GlossaryCategory.CHARACTERS else entry.category
        GlossaryGroup(entry, category, linked, aliases, entry.key in characterKeys)
    }.sortedBy { it.main.key }
}

private val nameParts = Regex("""\p{L}+(?:['’\-]\p{L}+)*""")
private val transliteratedNameSeparators = Regex("""[·・‧•∙]""")
private val translatedNameSeparators = Regex("""[\s·・‧•∙]+""")
private val knownGenders = setOf("male", "female")
