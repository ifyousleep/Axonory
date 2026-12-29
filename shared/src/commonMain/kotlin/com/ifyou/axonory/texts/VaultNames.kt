package com.ifyou.axonory.texts

/** Device preferences only. A missing origin predates these labels and cannot safely be inferred from notes. */
object VaultNames {
    private const val SAMPLE = "sample"
    private const val COPY = "copy:"
    private const val LEGACY = "private:"

    /** Allocate only missing preferences. Existing numbers belong to vault IDs, never to list positions. */
    fun legacyOrigins(ids: List<String>, existing: Map<String, String>): Map<String, String> {
        val missing = ids.filterNot(existing::containsKey)
        if (missing.isEmpty()) return emptyMap()
        val used = existing.values.toSet()
        var next = 1
        return missing.sorted().associateWith {
            while ("$LEGACY$next" in used) next++
            "$LEGACY${next++}"
        }
    }

    /** Reserve a stable label for repeated samples and imports, independent of the current language. */
    fun origin(folder: String?, existing: List<String>): String {
        val base = if (folder == null) SAMPLE else COPY + folder
        val used = existing.toSet()
        if (base !in used) return base
        return generateSequence(2) { it + 1 }.map { "$base ($it)" }.first { it !in used }
    }

    fun label(origin: String?): String {
        val words = AxonoryTexts.current
        return when {
            origin != null && origin.startsWith(LEGACY) -> words.privateVault + " " + origin.removePrefix(LEGACY)
            origin == SAMPLE -> words.sampleVault
            origin != null && origin.startsWith("$SAMPLE (") -> words.sampleVault + origin.removePrefix(SAMPLE)
            origin != null && origin.startsWith(COPY) -> words.importedVault + " · " + origin.removePrefix(COPY)
            else -> words.privateVault
        }
    }
}
