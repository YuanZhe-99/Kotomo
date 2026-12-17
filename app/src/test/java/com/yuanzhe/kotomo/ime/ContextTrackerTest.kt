package com.yuanzhe.kotomo.ime

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * T09-C01 & T10-C04: in-memory [ContextTracker] surrogate-safe windowing, commit/undo rollback,
 * sentence-end reset, and ephemeral per-field co-occurrence isolation.
 */
class ContextTrackerTest {
    @Test
    fun trimsToMaxWindowWithoutSplittingSurrogatePairs() { // T09-C01
        // 1 emoji (2 UTF-16 units) + 31 ASCII chars = 33 UTF-16 units; index 1 is the low surrogate.
        val input = "\uD83D\uDE00" + "a".repeat(31)
        val trimmed = ContextTracker.trimSurrogateSafe(input, 32)
        assertEquals(31, trimmed.length)
        assertFalse("must not start with a lone low surrogate", Character.isLowSurrogate(trimmed[0]))
        assertEquals("a".repeat(31), trimmed)

        // Exact 32 UTF-16 units keeps the whole emoji intact.
        val exact = "\uD83D\uDE00" + "b".repeat(30)
        assertEquals(exact, ContextTracker.trimSurrogateSafe(exact, 32))
    }

    @Test
    fun commitAndUndoRollBackWindowAndPairs() { // T09-C01
        val tracker = ContextTracker()
        tracker.seed("我喜欢")
        assertEquals("我喜欢", tracker.current())
        tracker.onCommit("读")
        tracker.onCommit("书")
        assertEquals("我喜欢读书", tracker.current())
        tracker.onUndo()
        assertEquals("我喜欢读", tracker.current())
        assertEquals(0, tracker.inFieldCount("书"))
        // Re-commit works normally.
        tracker.onCommit("树")
        assertEquals("我喜欢读树", tracker.current())
        tracker.onBackspaceCommitted(1)
        assertEquals("我喜欢读", tracker.current())
    }

    @Test
    fun inFieldPairsDistinguishPreviousWordsAndResetAcrossFields() { // T10-C04
        val tracker = ContextTracker()
        // Same field: repeat two different pairings ("读" -> "书" and "种" -> "树").
        repeat(2) {
            tracker.onCommit("。")
            tracker.onCommit("读")
            tracker.onCommit("书")
        }
        repeat(2) {
            tracker.onCommit("。")
            tracker.onCommit("种")
            tracker.onCommit("树")
        }
        tracker.onCommit("。")
        tracker.onCommit("读")
        assertTrue(tracker.inFieldCount("书") >= 2)
        assertEquals(0, tracker.inFieldCount("树"))
        assertEquals(listOf("书"), tracker.topNextWords())

        tracker.onCommit("。")
        tracker.onCommit("种")
        assertTrue(tracker.inFieldCount("树") >= 2)
        assertEquals(0, tracker.inFieldCount("书"))

        // Sentence end disables lookup and next-word suggestions.
        tracker.onCommit("。")
        assertEquals(0, tracker.inFieldCount("树"))
        assertTrue(tracker.topNextWords().isEmpty())

        // Implicit (default) commit or recordPair=false does not increment pair counts.
        tracker.onCommit("读")
        tracker.onCommit("报", explicit = false)
        tracker.onCommit("读")
        assertEquals(0, tracker.inFieldCount("报"))

        // Reset (field switch / privacy gate) wipes everything.
        tracker.reset()
        assertEquals("", tracker.current())
        tracker.seed("读")
        assertEquals(0, tracker.inFieldCount("书"))
    }
}
