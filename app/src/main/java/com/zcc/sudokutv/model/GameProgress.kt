package com.zcc.sudokutv.model

/**
 * One saved, unfinished game. Each difficulty owns its own slot.
 *
 * [candidateMasks] holds the manual pencil marks (at most 4 per cell). [excludedMasks] holds the
 * candidates the player crossed out while automatic candidates were shown; it is only applied on
 * top of the computed candidates and may contain more than 4 bits.
 */
data class GameProgress(
    val difficulty: Difficulty,
    val puzzleId: Int,
    val entries: IntArray,
    val candidateMasks: IntArray,
    val excludedMasks: IntArray,
    val selectedCell: Int,
    val elapsedMillis: Long,
) {
    fun encode(): String = listOf(
        VERSION, difficulty.name, puzzleId,
        entries.joinToString(","), candidateMasks.joinToString(","), excludedMasks.joinToString(","),
        selectedCell, elapsedMillis,
    ).joinToString("|")

    companion object {
        private const val VERSION = "2"
        private const val LEGACY_VERSION = "1"

        fun decode(encoded: String): GameProgress? = runCatching {
            val fields = encoded.split('|')
            val legacy = fields.size == 7 && fields[0] == LEGACY_VERSION
            require(legacy || (fields.size == 8 && fields[0] == VERSION))
            val difficulty = Difficulty.valueOf(fields[1])
            val puzzleId = fields[2].toInt()
            fun numbers(index: Int) = fields[index].split(',').map { it.toInt() }.toIntArray()
            val entries = numbers(3)
            val candidates = numbers(4)
            val excluded = if (legacy) IntArray(CELL_COUNT) else numbers(5)
            val selectedCell = fields[if (legacy) 5 else 6].toInt()
            val elapsedMillis = fields[if (legacy) 6 else 7].toLong()
            require(entries.size == CELL_COUNT && candidates.size == CELL_COUNT && excluded.size == CELL_COUNT)
            require(entries.all { it in 0..SIDE })
            require(candidates.indices.all {
                candidates[it] in 0 until (1 shl SIDE) && Integer.bitCount(candidates[it]) <= 4
            })
            require(excluded.indices.all { excluded[it] in 0 until (1 shl SIDE) })
            require(candidates.indices.all { entries[it] == 0 || candidates[it] == 0 })
            require(excluded.indices.all { entries[it] == 0 || excluded[it] == 0 })
            require(selectedCell in 0 until CELL_COUNT && elapsedMillis >= 0)
            GameProgress(difficulty, puzzleId, entries, candidates, excluded, selectedCell, elapsedMillis)
        }.getOrNull()
    }
}
