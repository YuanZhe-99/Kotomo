package com.yuanzhe.kotomo.settings

import com.yuanzhe.kotomo.dictionary.Dictionaries
import com.yuanzhe.kotomo.dictionary.InstalledPack
import com.yuanzhe.kotomo.dictionary.JpRefDictionaries
import com.yuanzhe.kotomo.dictionary.JpRefMeta
import com.yuanzhe.kotomo.dictionary.JpRefSources
import com.yuanzhe.kotomo.dictionary.JpRefStore
import com.yuanzhe.kotomo.dictionary.KdicWriter
import com.yuanzhe.kotomo.dictionary.Lang
import com.yuanzhe.kotomo.dictionary.PackFamilies
import com.yuanzhe.kotomo.dictionary.PackInfo
import com.yuanzhe.kotomo.dictionary.Sources
import com.yuanzhe.kotomo.ime.JapaneseDict
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** G3 dictionary shelf coverage for grouped inputs, exclusive editions and reversible switches. */
class DictionaryCatalogTest {
    @get:Rule val temp = TemporaryFolder()

    /** G3 gives every source one row, including study files, without treating editions as siblings. */
    @Test fun catalogIsCompleteAndEditionsAreExclusive() {
        val common = JpRefMeta(JpRefSources.COMMON, "Common", "download", "1", "CC BY-SA 4.0", "EDRDG", 1, true)
        val local = common.copy(id = "import-1", sourceKind = "import")
        val rows = catalogFamilies(Dictionaries(), JpRefDictionaries(listOf(common, local)))
        val ids = Sources.ALL.map { it.id } + JpRefSources.ALL.map { it.id } + local.id
        assertEquals(ids.sorted(), rows.flatMap { it.branches }.map { it.id }.sorted())
        assertEquals(rows.size, catalogCount(ids))
        val jm = rows.single { it.editions }
        assertTrue(jm.complete)
        assertFalse(jm.grouped)
        assertEquals(JpRefSources.FULL, jm.missing.single().id)
        assertTrue(rows.single { it.key == local.id }.local)
        assertEquals(11, rows.single { it.key == "thuocl" }.branches.size)
        assertEquals(4, rows.single { it.key == "ice" }.branches.size)
        val kaikki = rows.single { it.key == JpRefSources.KAIKKI }
        assertEquals(6, kaikki.branches.size)
        assertEquals(Lang.entries.toSet(), kaikki.languages.toSet())
        assertEquals(332_736_047L, kaikki.branches.sumOf { it.reference!!.downloadBytes })
        assertTrue(kaikki.study)
        assertEquals(15, rows.count { !it.local })
    }

    /** G3 completes only missing domains and counts the verified archive once, including English. */
    @Test fun partialWanxiangKeepsDisabledBranch() {
        val sources = PackFamilies.groups.getValue("wanxiang")
        val src = sources.first { it.lang == Lang.ZH }
        val info = PackInfo(src.id, src.titles, src.lang, src.category, src.license, src.attribution, "1", true)
        val d = Dictionaries(packs = listOf(InstalledPack(info, 50, false, false, 1000)))
        val row = catalogFamilies(d, JpRefDictionaries()).single { it.key == "wanxiang" }
        assertEquals(8, row.branches.size)
        assertEquals(7, row.missing.size)
        assertFalse(row.missing.any { it.id == src.id })
        assertFalse(row.installed.single().enabled)
        assertTrue(Lang.EN in row.languages && Lang.ZH in row.languages)
        assertEquals(src.downloadBytes, PackFamilies.bytes(row.missing.mapNotNull { it.input }))
        assertEquals(1, catalogCount(sources.map { it.id }))
        assertTrue(row.branches.any { it.matches("Wanxiang") })
        assertFalse(row.branches.any { it.matches("SudachiDict") })
    }

    /** G3 keeps branch opt-outs and unrelated imports through a family toggle, update and removal. */
    @Test fun kaikkiMaskPersistsWithoutOverwritingBranches() = runBlocking {
        val dir = temp.newFolder("kaikki")
        val index = temp.newFile("test.kdic")
        KdicWriter(temp.newFolder("work")).use { writer ->
            writer.addEntry("駅", "", "", listOf(JapaneseDict.Reading("えき", emptyList(), true)), emptyList())
            writer.finish(index)
        }
        val store = JpRefStore(dir)
        val sc = JpRefMeta("${JpRefSources.KAIKKI}-sc", "A", "download", "1", "", "", 1, true)
        val tc = sc.copy(id = "${JpRefSources.KAIKKI}-tc", title = "B")
        val other = sc.copy(id = "import-1", sourceKind = "import")
        val english = sc.copy(id = "study-en-ja", title = "C")
        for (meta in listOf(sc, tc, english, other)) assertTrue(store.installCompiled(meta, index))
        assertTrue(store.setEnabled(sc.id, false))
        assertTrue(store.setKaikkiEnabled(false))
        assertTrue(store.installCompiled(sc.copy(version = "2"), index))
        val restored = JpRefStore(dir).also { it.load() }
        assertFalse(restored.state.value.kaikkiEnabled)
        assertEquals(listOf(other.id), restored.openLayers().map { it.id })
        assertTrue(restored.openLayers(study = true).isEmpty())
        assertTrue(restored.setKaikkiEnabled(true))
        assertEquals(listOf(tc.id, other.id), restored.openLayers().map { it.id })
        assertEquals(listOf(english.id), restored.openLayers(study = true).map { it.id })
        assertTrue(restored.setKaikkiEnabled(false))
        assertTrue(restored.removeKaikki())
        assertEquals(other.id, restored.state.value.packs.single().id)
        assertTrue(restored.state.value.kaikkiEnabled)
        assertFalse(restored.setKaikkiEnabled(false))
    }
}
