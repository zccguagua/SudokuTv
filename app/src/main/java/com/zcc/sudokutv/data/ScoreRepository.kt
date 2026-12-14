package com.zcc.sudokutv.data

import android.content.Context
import com.zcc.sudokutv.model.Difficulty

/**
 * 一条通关成绩：用时（秒）+ 完成时刻（毫秒）。
 * 旧版本的存档没有完成时刻，读出时记为 [UNKNOWN_TIME]，界面不显示时间。
 */
data class ScoreEntry(val seconds: Long, val completedAtMillis: Long) {
    val hasCompletedAt: Boolean get() = completedAtMillis > 0L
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
    ): Boolean {
        val oldEntries = entries(difficulty)
        val updated = (oldEntries + ScoreEntry(elapsedSeconds, completedAtMillis))
            .sortedBy { it.seconds }
            .take(MAX_SCORES)
        preferences.edit()
            .putString(key(difficulty), updated.joinToString(",") { encode(it) })
            .apply()
        return oldEntries.isEmpty() || elapsedSeconds < oldEntries.first().seconds
    }

    // 新格式 "秒数@完成时刻"，旧格式只有 "秒数"，此时完成时刻记为未知。
    private fun decode(raw: String): ScoreEntry? {
        val parts = raw.split(SEPARATOR)
        val seconds = parts.first().toLongOrNull() ?: return null
        val completedAt = parts.getOrNull(1)?.toLongOrNull() ?: UNKNOWN_TIME
        return ScoreEntry(seconds, completedAt)
    }

    private fun encode(entry: ScoreEntry) = "${entry.seconds}$SEPARATOR${entry.completedAtMillis}"

    private fun key(difficulty: Difficulty) = difficulty.name

    private companion object {
        const val MAX_SCORES = 10
        const val SEPARATOR = '@'
        const val UNKNOWN_TIME = 0L
    }
}
