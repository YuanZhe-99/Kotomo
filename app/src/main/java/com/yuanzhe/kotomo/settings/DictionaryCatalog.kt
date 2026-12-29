package com.yuanzhe.kotomo.settings

import android.content.Context
import android.text.format.Formatter.formatShortFileSize
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import com.yuanzhe.kotomo.R
import com.yuanzhe.kotomo.dictionary.Dictionaries
import com.yuanzhe.kotomo.dictionary.DictionarySource
import com.yuanzhe.kotomo.dictionary.InstalledPack
import com.yuanzhe.kotomo.dictionary.JpRefDictionaries
import com.yuanzhe.kotomo.dictionary.JpRefMeta
import com.yuanzhe.kotomo.dictionary.JpRefSource
import com.yuanzhe.kotomo.dictionary.JpRefSources
import com.yuanzhe.kotomo.dictionary.Lang
import com.yuanzhe.kotomo.dictionary.PackFamilies
import com.yuanzhe.kotomo.dictionary.Sources

/** Maps every public source to exactly one shelf, keeping local reference imports separate. */
private val catalogKeys by lazy {
    buildMap {
        for ((key, sources) in PackFamilies.groups) sources.forEach { put(it.id, key) }
        for (source in JpRefSources.ALL) put(source.id, when {
            JpRefSources.alternative(source.id) != null -> JM_DICT
            source.isKaikki -> JpRefSources.KAIKKI
            else -> source.id
        })
    }
}

internal const val JM_DICT = "jmdict"

/** Counts one row per family for both the home badge and dictionary summary. */
internal fun catalogCount(ids: Collection<String>): Int = ids.distinctBy { catalogKeys[it] ?: it }.size

/** Pairs an optional public source with its installed index. Local imports have only a layer. */
internal data class CatalogBranch(
    val id: String,
    val input: DictionarySource? = null,
    val pack: InstalledPack? = null,
    val reference: JpRefSource? = null,
    val layer: JpRefMeta? = null,
) {
    val installed get() = pack != null || layer != null
    val enabled get() = pack?.enabled ?: layer?.enabled ?: false
    val size get() = pack?.bytes ?: layer?.bytes ?: 0L
    val entries get() = pack?.count ?: layer?.entryCount ?: 0
    val local get() = input == null && reference == null
    val study get() = reference?.id?.startsWith("study-") == true
    val lang get() = input?.lang ?: pack?.meta?.lang ?: if (study) Lang.of(id.removePrefix("study-").substringBefore('-')) else Lang.JA
    val license get() = input?.license ?: reference?.license ?: layer?.license ?: pack?.meta?.license.orEmpty()
    val attribution get() = input?.attribution ?: reference?.attribution ?: layer?.attribution ?: pack?.meta?.attribution.orEmpty()

    /** Resolves localized publisher names, retaining imported titles as supplied. */
    fun title(language: String) = input?.title(language) ?: reference?.title(language) ?: layer?.title ?: pack?.meta?.title(language).orEmpty()

    /** Keeps the publisher on the family heading, leaving more room for each subject. */
    fun subject(language: String) = input?.branchTitles?.get(language) ?: title(language)

    /** Selects an illustration for each subject within a family. */
    @get:DrawableRes
    val cover get() = when (id.substringAfterLast('-')) {
        "yixue", "medical" -> R.drawable.art_cover_med
        "huaxue" -> R.drawable.art_cover_chem
        "yaopin" -> R.drawable.art_cover_pill
        "wuzhong", "animal", "food", "ext" -> R.drawable.art_cover_plant
        "fangyan", "slang", "wiktionary" -> R.drawable.art_cover_chat
        "shici", "poetry", "idioms" -> R.drawable.art_cover_seal
        "people", "personal", "names" -> R.drawable.art_cover_name
        "it", "tech", "wanxiang" -> R.drawable.art_cover_code
        "base", "small" -> R.drawable.art_cover_snow
        "41448", "tc", "sc" -> R.drawable.art_cover_kanji
        else -> R.drawable.art_cover_city
    }

    /** Matches translated titles, publisher names and categories entirely on device. */
    fun matches(query: String): Boolean = attribution.contains(query, true) ||
        (input?.titles ?: reference?.titles ?: pack?.meta?.titles).orEmpty().values.any { it.contains(query, true) } ||
        layer?.title?.contains(query, true) == true || input?.category?.contains(query, true) == true
}

/** Describes a single catalog row. Only JMdict alternatives are mutually exclusive. */
internal data class CatalogFamily(val key: String, val branches: List<CatalogBranch>, val master: Boolean) {
    val editions = key == JM_DICT
    val grouped = branches.size > 1 && !editions
    val installed = branches.filter { it.installed }
    val enabledCount = if (master) installed.count { it.enabled } else 0
    val missing = branches.filterNot { it.installed || it.local }
    val active = installed.firstOrNull()
    val enabled = if (grouped) master else active?.enabled == true
    val size = installed.sumOf { it.size }
    val entries = installed.sumOf { it.entries.toLong() }
    val study = branches.any { it.study }
    val local = branches.first().local
    val languages = branches.mapNotNull { it.lang }.distinct()
    val complete = installed.isNotEmpty() && (missing.isEmpty() || editions)

    /** Names families independently of the first installed branch and interface locale. */
    fun title(context: Context, language: String): String = when (key) {
        JM_DICT -> context.getString(R.string.catalog_jmdict)
        JpRefSources.KAIKKI -> context.getString(R.string.catalog_kaikki)
        "wanxiang" -> context.getString(R.string.catalog_wanxiang)
        "thuocl" -> context.getString(R.string.catalog_thuocl)
        "ice" -> context.getString(R.string.catalog_ice)
        "frost" -> context.getString(R.string.catalog_frost)
        "wiki" -> context.getString(R.string.catalog_wiki)
        "sudachi" -> context.getString(R.string.catalog_sudachi)
        "ut" -> context.getString(R.string.catalog_ut)
        else -> branches.first().title(language)
    }

    /** Selects the book art by source or subject. */
    @get:DrawableRes
    val cover get() = when (key) {
        JM_DICT, "sudachi" -> R.drawable.art_cover_fuji
        JpRefSources.ACCENTS -> R.drawable.art_cover_wave
        JpRefSources.KANJI, JpRefSources.KAIKKI -> R.drawable.art_cover_kanji
        "ice" -> R.drawable.art_cover_snow
        "frost" -> R.drawable.art_cover_plant
        "wanxiang", "rail" -> R.drawable.art_cover_city
        "names", "ut" -> R.drawable.art_cover_name
        "scowl" -> R.drawable.art_cover_code
        "wiki", JpRefSources.TOMOSHI -> R.drawable.art_cover_chat
        "thuocl" -> R.drawable.art_cover_seal
        else -> if (study) R.drawable.art_cover_chat else R.drawable.art_cover_kanji
    }
}

/** Builds a snapshot in stable publisher order. Unknown installed files remain manageable. */
internal fun catalogFamilies(d: Dictionaries, jp: JpRefDictionaries): List<CatalogFamily> {
    val packs = d.packs.associateBy { it.meta.id }
    val layers = jp.packs.associateBy { it.id }
    val branches = buildList {
        Sources.ALL.forEach { add(CatalogBranch(it.id, input = it, pack = packs[it.id])) }
        JpRefSources.ALL.forEach { add(CatalogBranch(it.id, reference = it, layer = layers[it.id])) }
        packs.forEach { (id, pack) -> if (Sources.of(id) == null) add(CatalogBranch(id, pack = pack)) }
        layers.forEach { (id, layer) -> if (JpRefSources.of(id) == null) add(CatalogBranch(id, layer = layer)) }
    }
    return branches.groupBy { catalogKeys[it.id] ?: it.id }.map { (key, items) ->
        CatalogFamily(key, items, if (key == JpRefSources.KAIKKI) jp.kaikkiEnabled else key !in d.disabledFamilies)
    }
}

/** Formats only the requested transfers, counting shared archives once. */
internal fun transferSize(context: Context, branches: List<CatalogBranch>): String {
    val inputs = branches.mapNotNull { it.input }
    if (inputs.isNotEmpty()) return formatShortFileSize(context, PackFamilies.bytes(inputs))
    return formatShortFileSize(context, branches.sumOf { it.reference?.downloadBytes ?: 0L })
}

/** Names a language for catalog group headings, personal words and filters. */
@get:StringRes
internal val Lang.catalogLabel get() = when (this) {
    Lang.ZH -> R.string.mode_chinese
    Lang.JA -> R.string.mode_japanese
    Lang.EN -> R.string.mode_english
}
