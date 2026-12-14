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
    fun legacyScoresWithoutTimestampAreKeptAsUnknown() {
        context.getSharedPreferences("sudoku_scores", Context.MODE_PRIVATE)
            .edit().putString("EASY", "40,20,30").apply()
        val entries = ScoreRepository(context).entries(Difficulty.EASY)
        assertEquals(listOf(20L, 30L, 40L), entries.map { it.seconds })
        assertTrue(entries.none { it.hasCompletedAt })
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
