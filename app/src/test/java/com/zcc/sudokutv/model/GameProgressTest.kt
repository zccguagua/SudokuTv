package com.zcc.sudokutv.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class GameProgressTest {
    private fun progress(difficulty: Difficulty = Difficulty.HARD): GameProgress {
        val entries = IntArray(CELL_COUNT)
        val candidates = IntArray(CELL_COUNT)
        val excluded = IntArray(CELL_COUNT)
        entries[3] = 7
        candidates[4] = 0b1010
        return GameProgress(difficulty, 12345, entries, candidates, excluded, 4, 61_000L)
    }

    @Test
    fun roundTripKeepsEveryField() {
        val original = progress()
        val decoded = GameProgress.decode(original.encode())
        assertEquals(Difficulty.HARD, decoded?.difficulty)
        assertEquals(12345, decoded?.puzzleId)
        assertTrue(original.entries.contentEquals(decoded?.entries))
        assertTrue(original.candidateMasks.contentEquals(decoded?.candidateMasks))
        assertTrue(original.excludedMasks.contentEquals(decoded?.excludedMasks))
        assertEquals(4, decoded?.selectedCell)
        assertEquals(61_000L, decoded?.elapsedMillis)
    }

    @Test
    fun roundTripKeepsExclusions() {
        val original = progress()
        original.excludedMasks[6] = 0b100000000
        val decoded = GameProgress.decode(original.encode())
        assertTrue(original.excludedMasks.contentEquals(decoded?.excludedMasks))
    }

    @Test
    fun decodesLegacyV1WithoutExclusions() {
        // v2 field order: version | difficulty | id | entries | candidates | excluded | cell | elapsed
        val fields = progress().encode().split('|')
        val v1 = listOf("1", fields[1], fields[2], fields[3], fields[4], fields[6], fields[7])
            .joinToString("|")
        val decoded = GameProgress.decode(v1)
        assertTrue(decoded != null)
        assertTrue(decoded!!.excludedMasks.all { it == 0 })
    }

    @Test
    fun filledCellCannotKeepCandidates() {
        val original = progress()
        original.candidateMasks[3] = 0b0011
        assertNull(GameProgress.decode(original.encode()))
    }

    @Test
    fun filledCellCannotKeepExclusions() {
        val original = progress()
        original.excludedMasks[3] = 0b0011
        assertNull(GameProgress.decode(original.encode()))
    }

    @Test
    fun rejectsUnknownVersion() {
        val encoded = progress().encode().replaceFirst("^2\\|".toRegex(), "3|")
        assertNull(GameProgress.decode(encoded))
    }

    @Test
    fun rejectsTooManyCandidates() {
        val original = progress()
        original.candidateMasks[5] = 0b11111
        assertNull(GameProgress.decode(original.encode()))
    }
}
