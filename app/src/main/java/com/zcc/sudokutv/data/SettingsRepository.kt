package com.zcc.sudokutv.data

import android.content.Context
import com.zcc.sudokutv.model.AppLanguage

/** 保存界面语言与白天/夜晚主题，仅本地存储。 */
class SettingsRepository(context: Context) {
    private val preferences = context.getSharedPreferences("sudoku_settings", Context.MODE_PRIVATE)

    fun language(): AppLanguage =
        preferences.getString(KEY_LANGUAGE, null)
            ?.let { name -> AppLanguage.entries.firstOrNull { it.name == name } }
            ?: AppLanguage.SIMPLIFIED

    fun setLanguage(language: AppLanguage) {
        preferences.edit().putString(KEY_LANGUAGE, language.name).apply()
    }

    fun isNight(): Boolean = preferences.getBoolean(KEY_NIGHT, false)

    fun setNight(night: Boolean) {
        preferences.edit().putBoolean(KEY_NIGHT, night).apply()
    }

    private companion object {
        const val KEY_LANGUAGE = "language"
        const val KEY_NIGHT = "night"
    }
}
