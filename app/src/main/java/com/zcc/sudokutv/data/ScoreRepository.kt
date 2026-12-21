package com.zcc.sudokutv.data

import android.content.Context
import com.zcc.sudokutv.model.Difficulty
import java.util.Locale

/**
 * 一条通关成绩：用时（秒）+ 完成时刻（毫秒）+ 题号 + 题目评分（十分制）。
 * 旧版本的记录没有完成时刻 / 题号 / 评分，读出时分别记为 [UNKNOWN_TIME] / 0 / 0，界面不显示对应项。
 */
data class ScoreEntry(
    val seconds: Long,
    val completedAtMillis: Long,
    val puzzleId: Int = 0,
    val ratingTenths: Int = 0,
) {
    val hasCompletedAt: Boolean get() = completedAtMillis > 0L
    val hasPuzzleId: Boolean get() = puzzleId > 0
    val hasRating: Boolean get() = ratingTenths > 0
    val rating: String get() = String.format(Locale.US, "%.1f", ratingTenths / 10.0)
}

class ScoreRepository(context: Context) {
    private val preferences = context.getSharedPreferences("sudoku_scores", Context.MODE_PRIVATE)

    fun entries(difficulty: Difficulty): List<ScoreEntry> =
        preferences.getString(key(difficulty), null)
            ?.split(',')
            ?.mapNotNull(::decode)
            ?.sortedBy { it.seconds }
            ?.take(MAX_SCORES)
            .orEmpty()

    fun record(
        difficulty: Difficulty,
        elapsedSeconds: Long,
        completedAtMillis: Long = System.currentTimeMillis(),
        puzzleId: Int = 0,
        ratingTenths: Int = 0,
    ): Boolean {
        val oldEntries = entries(difficulty)
        val updated = (oldEntries + ScoreEntry(elapsedSeconds, completedAtMillis, puzzleId, ratingTenths))
            .sortedBy { it.seconds }
            .take(MAX_SCORES)
        preferences.edit()
            .putString(key(difficulty), updated.joinToString(",") { encode(it) })
            .apply()
        return oldEntries.isEmpty() || elapsedSeconds < oldEntries.first().seconds
    }

    fun clear() {
        preferences.edit().clear().apply()
    }

    // 新格式 "秒数@完成时刻@题号@评分"；旧格式缺少字段时对应项记为未知。
    private fun decode(raw: String): ScoreEntry? {
        val parts = raw.split(SEPARATOR)
        val seconds = parts.getOrNull(0)?.toLongOrNull() ?: return null
        val completedAt = parts.getOrNull(1)?.toLongOrNull() ?: UNKNOWN_TIME
        val puzzleId = parts.getOrNull(2)?.toIntOrNull()?.takeIf { it > 0 } ?: 0
        val ratingTenths = parts.getOrNull(3)?.toIntOrNull()?.takeIf { it > 0 } ?: 0
        return ScoreEntry(seconds, completedAt, puzzleId, ratingTenths)
    }

    private fun encode(entry: ScoreEntry) =
        "${entry.seconds}$SEPARATOR${entry.completedAtMillis}$SEPARATOR${entry.puzzleId}$SEPARATOR${entry.ratingTenths}"

    private fun key(difficulty: Difficulty) = difficulty.name

    private companion object {
        const val MAX_SCORES = 10
        const val SEPARATOR = '@'
        const val UNKNOWN_TIME = 0L
    }
}
