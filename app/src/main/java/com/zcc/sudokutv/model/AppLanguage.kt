package com.zcc.sudokutv.model

import java.util.Locale

/**
 * 应用内可选界面语言。显示名用各自语言书写，便于在语言选择列表里识别。
 * locale 用于构造本地化 Resources（默认资源为简体中文，另配 values-en / values-zh-rTW）。
 */
enum class AppLanguage(val locale: Locale, val displayName: String) {
    SIMPLIFIED(Locale.SIMPLIFIED_CHINESE, "简体中文"),
    TRADITIONAL(Locale.TRADITIONAL_CHINESE, "繁體中文"),
    ENGLISH(Locale.ENGLISH, "English"),
}
