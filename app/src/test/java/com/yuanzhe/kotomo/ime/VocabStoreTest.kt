package com.yuanzhe.kotomo.ime

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/**
 * Unit tests for [VocabFormat] and [VocabStore] verifying versioned persistence, bookmark
 * toggling, unknown field preservation, and rejection of corrupted or unsupported versions.
 */
class VocabStoreTest {
    @Rule
    @JvmField
    val temp = TemporaryFolder()

    /** G3 preserves legacy Japanese words and keeps identical Chinese matches and individual meanings independent. */
    @Test
    fun languageAndSenseAreSeparateBookmarkKeys() {
        val file = File(temp.root, "vocab.json")
        file.writeText("""{"format_version":1,"items":[{"lemma":"手紙","reading":"てがみ","note":"original"}]}""")
        val store = VocabStore(file)
        val chinese = VocabItem("手紙", "shǒu zhǐ", language = "zh", enSummary = "tissue")
        val word = VocabItem("write", "", language = "en", jaSummary = "書く")
        val meaning = word.copy(senseTarget = "zh", senseGloss = "写", example = "Write a letter.", translation = "写一封信。", source = "source")
        try {
            store.flush()
            assertTrue(store.ready.value)
            assertTrue(store.isSaved("手紙", "テガミ"))
            assertFalse(store.isSaved("手紙", language = "zh"))
            assertTrue(store.toggle(chinese))
            assertTrue(store.toggle(word))
            assertTrue(store.toggle(meaning))
            assertTrue(store.toggle(meaning.copy(senseGloss = "撰写")))
            assertEquals(5, store.items.value.size)
            assertTrue(store.remove("write", "write", "en", "zh", "撰写"))
            assertFalse(store.remove("write", "write", "ja", "zh", "写"))
            assertFalse(store.toggle(word))
            assertFalse(store.isSaved("write", language = "en"))
        } finally { store.close() }
        val loaded = VocabFormat.parse(file.readText())!!.items
        assertEquals(listOf("en", "zh", "ja"), loaded.map { it.language })
        assertEquals("original", loaded.last().extra["note"])
        assertEquals("写一封信。", loaded.first().translation)
        assertTrue(loaded.first().contains("WRITE", "en"))
        assertTrue(loaded.first().contains("写", null))
        assertTrue(loaded[1].contains("TISSUE", "zh"))
        assertFalse(loaded[1].contains("tissue", "ja"))
        assertTrue(loaded[1].contains("shǒu", null))
        assertFalse(loaded.first().matches("write", "", "en"))
    }

    @Test
    fun togglesPersistsAndReloadsFromDisk() {
        val file = File(temp.root, "vocab.json")
        var clock = 1_700_000_000_000L
        val store = VocabStore(file) { clock++ }
        store.flush()
        assertFalse(store.isSaved("行く", "いく"))

        assertTrue(
            store.toggle(
                VocabItem(
                    lemma = "行く",
                    reading = "いく",
                    pos = "五段",
                    zhSummary = "去；前往",
                ),
            ),
        )
        assertTrue(
            store.toggle(
                VocabItem(
                    lemma = "習う",
                    reading = "ならう",
                    pos = "五段",
                    zhSummary = "学习",
                ),
            ),
        )
        assertTrue(store.isSaved("行く", "いく"))
        assertTrue(store.isSaved("行く", "イク"))
        assertTrue(store.isSaved("習う"))
        store.flush()
        store.close()

        // Reload in a fresh store and confirm persistence order (newest first).
        val reloaded = VocabStore(file)
        reloaded.flush()
        assertEquals(listOf("習う", "行く"), reloaded.items.value.map { it.lemma })

        // Toggle removes the item and persists removal.
        assertFalse(reloaded.toggle(VocabItem("習う", "ならう")))
        assertFalse(reloaded.isSaved("習う", "ならう"))
        reloaded.flush()
        reloaded.close()

        val afterRemove = VocabStore(file)
        afterRemove.flush()
        assertEquals(listOf("行く"), afterRemove.items.value.map { it.lemma })
        afterRemove.close()
    }

    @Test
    fun preservesUnknownFieldsAndRejectsUnsupportedVersions() {
        val raw = """
            {
              "format_version": 1,
              "updated_utc_ms": 12345,
              "future_sync_cursor": "abc",
              "items": [
                {
                  "lemma": "食べる",
                  "reading": "たべる",
                  "pos": "一段",
                  "zh_summary": "吃",
                  "saved_utc_ms": 999,
                  "note": "keep_me"
                }
              ]
            }
        """.trimIndent()
        val parsed = VocabFormat.parse(raw)
        assertNotNull(parsed)
        val written = VocabFormat.write(parsed!!)
        val reparsed = VocabFormat.parse(written)
        assertNotNull(reparsed)
        assertEquals("abc", reparsed!!.extra["future_sync_cursor"])
        assertEquals("keep_me", reparsed.items.single().extra["note"])

        // Negative: future format_version or malformed JSON returns null cleanly.
        assertNull(VocabFormat.parse("""{"format_version": 99, "items": []}"""))
        assertNull(VocabFormat.parse("{bad json"))
    }
}
