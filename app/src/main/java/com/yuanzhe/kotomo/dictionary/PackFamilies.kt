package com.yuanzhe.kotomo.dictionary

/** Groups compatible input dictionaries independently of their language and ZIP member. */
object PackFamilies {
    /** Maps each public source to one family, retaining catalog order inside the family. */
    val groups: Map<String, List<DictionarySource>> = Sources.ALL.groupBy { source ->
        when (source.id) {
            "zh-wiki", "zh-wiktionary", "zh-web-slang" -> "wiki"
            else -> source.id.substringAfter('-').substringBefore('-')
        }
    }

    private val byId = groups.flatMap { (key, sources) -> sources.map { it.id to key } }.toMap()

    /** Files needed by separate update batches, such as the Sudachi archives used for station names. */
    internal val sharedInputs = groups.values.flatMap { family ->
        family.flatMap { it.inputs }.map { it.transferKey }.distinct()
    }.groupingBy { it }.eachCount().filterValues { it > 1 }.keys

    /** Leaves legacy packs outside the catalog subject only to their individual and global switches. */
    internal fun enabled(pack: InstalledPack, disabled: Set<String>): Boolean =
        pack.enabled && byId[pack.meta.id] !in disabled

    /** Estimates the transfer for this selection, counting each shared file just once. */
    fun bytes(sources: List<DictionarySource>): Long {
        val seen = hashSetOf<String>()
        return sources.sumOf { source ->
            source.inputs.indices.sumOf { index ->
                if (seen.add(source.inputs[index].transferKey)) source.inputBytes(index) else 0L
            }
        }
    }
}

/** Identifies one upstream download within a pass, including any pin but excluding its ZIP member. */
internal val Input.transferKey: String get() = when (this) {
    is Input.Release -> "$repo/${asset.pattern}"
    is Input.Plain -> "$url#$sha256"
}
