package com.zcc.sudokutv.data

import android.content.Context
import com.zcc.sudokutv.model.CELL_COUNT
import com.zcc.sudokutv.model.Difficulty
import com.zcc.sudokutv.model.GameProgress
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class RepositoryTest {
    private val context get() = RuntimeEnvironment.getApplication()

    @Test
    fun entriesKeepTheTenFastestPerDifficulty() {
        val repository = ScoreRepository(context)
        (30 downTo 1).forEach {
            repository.record(Difficulty.HARD, it.toLong(), completedAtMillis = it * 1_000L)
        }
        val entries = repository.entries(Difficulty.HARD)
        assertEquals(10, entries.size)
        assertEquals(listOf(1L, 2L, 3L), entries.take(3).map { it.seconds })
        assertEquals(3_000L, entries.first { it.seconds == 3L }.completedAtMillis)
        assertTrue(repository.entries(Difficulty.EXPERT).isEmpty())
        assertTrue(repository.record(Difficulty.EXPERT, 50))
        assertFalse(repository.record(Difficulty.EXPERT, 60))
    }

    @Test
    fun newScoresKeepPuzzleIdAndRating() {
        val repository = ScoreRepository(context)
        repository.record(
            Difficulty.HARD,
            120L,
            completedAtMillis = 5_000L,
            puzzleId = 12345,
            ratingTenths = 47,
        )
        val entry = repository.entries(Difficulty.HARD).single()
        assertEquals(120L, entry.seconds)
        assertEquals(5_000L, entry.completedAtMillis)
        assertEquals(12345, entry.puzzleId)
        assertEquals(47, entry.ratingTenths)
        assertEquals("4.7", entry.rating)
        assertTrue(entry.hasCompletedAt)
        assertTrue(entry.hasPuzzleId)
        assertTrue(entry.hasRating)
    }

    @Test
    fun legacyScoresWithoutTimestampAreKeptAsUnknown() {
        context.getSharedPreferences("sudoku_scores", Context.MODE_PRIVATE)
            .edit().putString("EASY", "40,20,30").putString("MEDIUM", "20@1000").apply()
        val entries = ScoreRepository(context).entries(Difficulty.EASY)
        assertEquals(listOf(20L, 30L, 40L), entries.map { it.seconds })
        assertTrue(entries.none { it.hasCompletedAt })
        assertTrue(entries.none { it.hasPuzzleId })
        assertTrue(entries.none { it.hasRating })
        val timestampOnly = ScoreRepository(context).entries(Difficulty.MEDIUM).single()
        assertTrue(timestampOnly.hasCompletedAt)
        assertFalse(timestampOnly.hasPuzzleId)
        assertFalse(timestampOnly.hasRating)
    }

    @Test
    fun clearRemovesAllScores() {
        val repository = ScoreRepository(context)
        repository.record(Difficulty.EASY, 10L, completedAtMillis = 1_000L, puzzleId = 5, ratingTenths = 12)
        repository.record(Difficulty.HARD, 20L, completedAtMillis = 2_000L, puzzleId = 6, ratingTenths = 45)
        repository.clear()
        assertTrue(repository.entries(Difficulty.EASY).isEmpty())
        assertTrue(repository.entries(Difficulty.HARD).isEmpty())
    }

    @Test
    fun progressKeepsOneSlotPerDifficulty() {
        val repository = ProgressRepository(context)
        assertFalse(repository.hasAny())
        assertNull(repository.latestDifficulty())

        repository.save(progress(Difficulty.EASY, 11))
        repository.save(progress(Difficulty.EXPERT, 22))
        assertTrue(repository.hasAny())
        assertTrue(repository.has(Difficulty.EASY))
        assertTrue(repository.has(Difficulty.EXPERT))
        assertEquals(Difficulty.EXPERT, repository.latestDifficulty())
        assertEquals(22, repository.load(Difficulty.EXPERT)?.puzzleId)

        repository.clear(Difficulty.EXPERT)
        assertFalse(repository.has(Difficulty.EXPERT))
        assertEquals(Difficulty.EASY, repository.latestDifficulty())
    }

    private fun progress(difficulty: Difficulty, id: Int) = GameProgress(
        difficulty = difficulty,
        puzzleId = id,
        entries = IntArray(CELL_COUNT),
        candidateMasks = IntArray(CELL_COUNT),
        excludedMasks = IntArray(CELL_COUNT),
        selectedCell = 0,
        elapsedMillis = 1_000L,
    )
}
