package com.zcc.sudokutv

import android.content.res.Configuration
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.util.Locale

/** 验证三套 strings 资源能在运行时按 Locale 正确解析。 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class LocalizationTest {
    private val context get() = RuntimeEnvironment.getApplication()

    private fun stringFor(locale: Locale, id: Int): String {
        val config = Configuration(context.resources.configuration)
        config.setLocale(locale)
        return context.createConfigurationContext(config).resources.getString(id)
    }

    @Test
    fun languagesResolveToTheirOwnStrings() {
        assertEquals("简单", stringFor(Locale.SIMPLIFIED_CHINESE, R.string.difficulty_easy))
        assertEquals("簡單", stringFor(Locale.TRADITIONAL_CHINESE, R.string.difficulty_easy))
        assertEquals("Easy", stringFor(Locale.ENGLISH, R.string.difficulty_easy))
        assertEquals("设置", stringFor(Locale.SIMPLIFIED_CHINESE, R.string.settings_title))
        assertEquals("設定", stringFor(Locale.TRADITIONAL_CHINESE, R.string.settings_title))
        assertEquals("Settings", stringFor(Locale.ENGLISH, R.string.settings_title))
    }
}
