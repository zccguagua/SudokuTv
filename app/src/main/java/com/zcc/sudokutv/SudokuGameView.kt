package com.zcc.sudokutv

import android.content.Context
import android.content.res.Configuration
import android.content.res.Resources
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.os.SystemClock
import android.view.GestureDetector
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import com.zcc.sudokutv.audio.SoundEffects
import com.zcc.sudokutv.data.ProgressRepository
import com.zcc.sudokutv.data.PuzzleBank
import com.zcc.sudokutv.data.ScoreRepository
import com.zcc.sudokutv.data.SettingsRepository
import com.zcc.sudokutv.model.AppLanguage
import com.zcc.sudokutv.model.BLOCK_COLUMNS
import com.zcc.sudokutv.model.BLOCK_ROWS
import com.zcc.sudokutv.model.CELL_COUNT
import com.zcc.sudokutv.model.Difficulty
import com.zcc.sudokutv.model.GameProgress
import com.zcc.sudokutv.model.Puzzle
import com.zcc.sudokutv.model.SIDE
import com.zcc.sudokutv.model.SudokuRules
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.min

// 页面状态机：所有界面都由本 View 自绘，page 决定当前显示哪一页
private enum class Page { HOME, LEVEL_SELECT, GAME, REWARD, SCORES }

// 数字选择面板的两种模式：直接填数字 / 编辑候选数（预选）
private enum class PickerMode { VALUE, CANDIDATES }

// 右侧按钮区的焦点：清除填写 / 下一题 / 候选数开关
private enum class SideFocus { NONE, CLEAR_ALL, NEXT, CANDIDATES }

// 设置浮层：未打开 / 设置菜单 / 语言选择 / 清除记录确认
private enum class SettingsLayer { NONE, MENU, LANGUAGE, CONFIRM_CLEAR }

// 数字 / 候选数选择面板的布局尺寸（两种模式复用同一套 3×3 网格）
private data class PickerLayout(
    val key: Float,
    val gap: Float,
    val left: Float,
    val top: Float,
    val right: Float,
    val bottom: Float,
    val gridLeft: Float,
    val gridTop: Float,
) {
    val clearButton: RectF
        get() = RectF(left + 34f, bottom - 92f, right - 34f, bottom - 24f)
}

/**
 * 数独主界面：用一个自绘 View 承载全部页面（首页 / 关卡选择 / 做题 / 结算 / 成绩榜）。
 * 所有图形按 1920×1080 设计坐标绘制后等比居中缩放，按键与触摸都先换算到设计坐标再分发。
 */
class SudokuGameView(context: Context, private val exitApp: () -> Unit) : View(context) {
    // 主题色板
    private val ink = Color.rgb(8, 19, 29)
    private val panel = Color.rgb(16, 37, 53)
    private val panelLight = Color.rgb(24, 54, 74)
    private val mint = Color.rgb(86, 214, 201)
    private val cream = Color.rgb(244, 240, 232)
    private val muted = Color.rgb(157, 176, 188)
    private val coral = Color.rgb(255, 139, 123)
    private val gold = Color.rgb(255, 208, 106)
    private val candidateHighlight = Color.rgb(178, 210, 203)
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val scoreDateFormat = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault())

    // 数据与音效：成绩榜、每难度存档、题库读取、本地音效
    private val scores = ScoreRepository(context)
    private val progress = ProgressRepository(context)
    private val bank = PuzzleBank(context)
    private val sounds = SoundEffects(context)

    // 设置：界面语言、白天/夜晚主题，以及用于本地化取词的 Resources
    private val settings = SettingsRepository(context)
    private var appLanguage = settings.language()
    private var isNight = settings.isNight()
    private var localizedResources: Resources = context.resources
    private val iconSettings by lazy { loadIcon(R.drawable.icon_set) }
    private val iconLanguage by lazy { loadIcon(R.drawable.icon_language) }
    private val iconModeLight by lazy { loadIcon(R.drawable.icon_mode_light) }
    private val iconModeDark by lazy { loadIcon(R.drawable.icon_mode_dark) }

    // 全局页面与首页焦点（homeFocus：0..3=四个难度卡片，4=最好成绩，5=关卡选择，6=继续上局，7=设置）
    private var page = Page.HOME
    private var homeFocus = 0
    private var difficulty = Difficulty.EASY
    private var exitOpen = false
    private var exitSelected = false

    // 设置浮层状态（settingsFocus：菜单 0=语言 1=主题 2=清除记录；语言页 0..2）
    private var settingsLayer = SettingsLayer.NONE
    private var settingsFocus = 0
    private var clearScoresSelected = false

    // 关卡选择页状态（levelFocus：0..3=难度页签，4..15=数字键盘，16=返回，17=随机一题）
    private var levelDifficulty = Difficulty.EASY
    private val levelInput = StringBuilder()
    private var levelFocus = 4
    private var levelMessage: String? = null

    // 成绩榜页状态（scoreFocus：0..3=难度页签，4=返回）
    private var scoreDifficulty = Difficulty.EASY
    private var scoreFocus = 4

    // 做题状态：题面、每格填写、手工预选、自动候选排除、候选数开关
    private var puzzle: Puzzle? = null
    private var entries = IntArray(0)
    private var candidateMasks = IntArray(0)
    private var excludedMasks = IntArray(0)
    private var showCandidates = false
    private var selectedCell = 0
    private var incorrectCells = emptySet<Int>()  // 校验失败时标红的格子下标
    private var statusMessage: String? = null
    private var sideFocus = SideFocus.NONE
    private var confirmClearOpen = false
    private var confirmClearSelected = false

    // 结算页按钮焦点：0=查看成绩，1=下一题，2=返回首页
    private var rewardFocus = 1

    // 数字 / 候选数选择面板状态
    private var pickerOpen = false
    private var pickerSelection = 4
    private var pickerClearFocused = false
    private var pickerMode = PickerMode.VALUE
    private var pickerDraftMask = 0
    private var pickerLimitReached = false
    private var pickerExclusionMode = false

    // 计时：startedAt=本次开始时刻（-1 表示暂停），accumulatedMillis=已累计毫秒
    private var startedAt = -1L
    private var accumulatedMillis = 0L
    private var elapsedSeconds = 0L
    private var newRecord = false

    // 触摸：单击分发点击、长按在空格上打开候选数面板
    private val touchDetector = GestureDetector(context, object : GestureDetector.SimpleOnGestureListener() {
        override fun onDown(event: MotionEvent): Boolean = true

        override fun onSingleTapUp(event: MotionEvent): Boolean {
            performClick()
            val point = toDesignPoint(event.x, event.y)
            if (handleTap(point[0], point[1])) {
                saveProgress()
                invalidate()
            }
            return true
        }

        override fun onLongPress(event: MotionEvent) {
            val point = toDesignPoint(event.x, event.y)
            if (handleLongPress(point[0], point[1])) invalidate()
        }
    })

    // 计时刷新：做题页每 250ms 重算用时并重绘（游戏时间计时在这里驱动）
    private val ticker = object : Runnable {
        override fun run() {
            if (page == Page.GAME && startedAt >= 0L) {
                elapsedSeconds = currentElapsedMillis() / 1000L
                invalidate()
            }
            postDelayed(this, 250L)
        }
    }

    init {
        isFocusable = true
        isFocusableInTouchMode = true
        updateLocalizedResources()
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        postDelayed(ticker, 250L)
    }

    override fun onDetachedFromWindow() {
        removeCallbacks(ticker)
        sounds.release()
        super.onDetachedFromWindow()
    }

    // 统一按设计坐标缩放，再按 page 分派到各页的 drawXxx
    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val scale = min(width / DESIGN_WIDTH, height / DESIGN_HEIGHT)
        canvas.save()
        canvas.translate((width - DESIGN_WIDTH * scale) / 2f, (height - DESIGN_HEIGHT * scale) / 2f)
        canvas.scale(scale, scale)
        drawBackground(canvas)
        when (page) {
            Page.HOME -> drawHome(canvas)
            Page.LEVEL_SELECT -> drawLevelSelect(canvas)
            Page.GAME -> drawGame(canvas)
            Page.REWARD -> drawReward(canvas)
            Page.SCORES -> drawScores(canvas)
        }
        canvas.restore()
    }

    override fun performClick(): Boolean = super.performClick()

    override fun onTouchEvent(event: MotionEvent): Boolean {
        touchDetector.onTouchEvent(event)
        return true
    }

    // 按键总入口：按当前页面分派；处理成功则存档并重绘
    fun handleKey(keyCode: Int): Boolean {
        val handled = when (page) {
            Page.HOME -> handleHomeKey(keyCode)
            Page.LEVEL_SELECT -> handleLevelKey(keyCode)
            Page.GAME -> handleGameKey(keyCode)
            Page.REWARD -> handleRewardKey(keyCode)
            Page.SCORES -> handleScoresKey(keyCode)
        }
        if (handled) {
            saveProgress()
            invalidate()
        }
        return handled
    }

    // 仅在做题页把题号、填写、候选、焦点、用时写入该难度槽位
    fun saveProgress() {
        if (page != Page.GAME) return
        val current = puzzle ?: return
        progress.save(
            GameProgress(
                current.difficulty, current.id, entries, candidateMasks, excludedMasks,
                selectedCell, currentElapsedMillis(),
            )
        )
    }

    // 离开做题页：把本次用时结算进累计值并暂停计时
    fun pauseGame() {
        if (page == Page.GAME) {
            accumulatedMillis = currentElapsedMillis()
            startedAt = -1L
            elapsedSeconds = accumulatedMillis / 1000L
        }
        saveProgress()
    }

    // 回到做题页：恢复计时
    fun resumeGame() {
        if (page == Page.GAME && startedAt < 0L) startedAt = SystemClock.elapsedRealtime()
    }

    // ---------------------------------------------------------------- localization / settings

    // 按当前所选语言重建 Resources，用于取本地化文案
    private fun updateLocalizedResources() {
        val config = Configuration(context.resources.configuration)
        config.setLocale(appLanguage.locale)
        localizedResources = context.createConfigurationContext(config).resources
    }

    private fun s(resId: Int, vararg args: Any): String = localizedResources.getString(resId, *args)

    private fun difficultyLabel(d: Difficulty): String = s(
        when (d) {
            Difficulty.EASY -> R.string.difficulty_easy
            Difficulty.MEDIUM -> R.string.difficulty_medium
            Difficulty.HARD -> R.string.difficulty_hard
            Difficulty.EXPERT -> R.string.difficulty_expert
        }
    )

    private fun difficultyHint(d: Difficulty): String = s(
        when (d) {
            Difficulty.EASY -> R.string.difficulty_easy_hint
            Difficulty.MEDIUM -> R.string.difficulty_medium_hint
            Difficulty.HARD -> R.string.difficulty_hard_hint
            Difficulty.EXPERT -> R.string.difficulty_expert_hint
        }
    )

    @Suppress("DEPRECATION")
    private fun loadIcon(resId: Int): Drawable? = runCatching { context.resources.getDrawable(resId) }.getOrNull()

    private fun drawIcon(canvas: Canvas, drawable: Drawable?, l: Float, t: Float, r: Float, b: Float) {
        drawable ?: return
        drawable.setBounds(l.toInt(), t.toInt(), r.toInt(), b.toInt())
        drawable.draw(canvas)
    }

    // ---------------------------------------------------------------- navigation

    // 点击总入口：按当前页面分派
    private fun handleTap(x: Float, y: Float): Boolean = when (page) {
        Page.HOME -> handleHomeTap(x, y)
        Page.LEVEL_SELECT -> handleLevelTap(x, y)
        Page.GAME -> handleGameTap(x, y)
        Page.REWARD -> handleRewardTap(x, y)
        Page.SCORES -> handleScoresTap(x, y)
    }

    // 长按空格打开候选数面板
    private fun handleLongPress(x: Float, y: Float): Boolean {
        if (page != Page.GAME || pickerOpen) return false
        val current = puzzle ?: return false
        val cellIndex = boardCellAt(x, y) ?: return false
        selectedCell = cellIndex
        sideFocus = SideFocus.NONE
        if (!current.isGiven(cellIndex) && entries[cellIndex] == 0) {
            openCandidatePicker()
        }
        return true
    }

    // ---------------------------------------------------------------- home

    // 首页四个难度卡片的位置
    private fun difficultyCardRect(index: Int): RectF {
        val gap = 20f
        val width = (914f - gap * (Difficulty.entries.size - 1)) / Difficulty.entries.size
        val left = 802f + index * (width + gap)
        return RectF(left, 264f, left + width, 452f)
    }

    private fun homeButtonRect(index: Int): RectF = when (index) {
        0 -> RectF(802f, 800f, 1076f, 920f)
        1 -> RectF(1092f, 800f, 1366f, 920f)
        else -> RectF(1382f, 800f, 1716f, 920f)
    }

    // 首页按键：设置浮层 > 退出确认 > 方向键移动焦点，确定进入，返回弹出退出确认
    private fun handleHomeKey(keyCode: Int): Boolean {
        if (settingsLayer != SettingsLayer.NONE) return handleSettingsKey(keyCode)
        if (exitOpen) {
            when (keyCode) {
                KeyEvent.KEYCODE_DPAD_LEFT -> exitSelected = false
                KeyEvent.KEYCODE_DPAD_RIGHT -> exitSelected = true
                KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER -> {
                    if (exitSelected) exitApp() else exitOpen = false
                }

                KeyEvent.KEYCODE_BACK -> exitOpen = false
                else -> return true
            }
            return true
        }
        when (keyCode) {
            KeyEvent.KEYCODE_DPAD_LEFT -> homeFocus = when {
                homeFocus == 7 -> 7
                homeFocus < 4 -> (homeFocus - 1).coerceAtLeast(0)
                else -> (homeFocus - 1).coerceAtLeast(4)
            }

            KeyEvent.KEYCODE_DPAD_RIGHT -> homeFocus = when {
                homeFocus == 7 -> 7
                homeFocus < 4 -> (homeFocus + 1).coerceAtMost(3)
                else -> (homeFocus + 1).coerceAtMost(6)
            }

            // 从难度卡片向上到右上角设置按钮，其余向上回到难度行
            KeyEvent.KEYCODE_DPAD_UP -> homeFocus =
                if (homeFocus in 0..3 || homeFocus == 7) 7 else (homeFocus - 4).coerceAtMost(3)

            KeyEvent.KEYCODE_DPAD_DOWN -> homeFocus =
                if (homeFocus == 7) 3 else if (homeFocus < 4) (4 + homeFocus).coerceAtMost(6) else homeFocus

            KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER -> activateHome()
            KeyEvent.KEYCODE_BACK -> {
                exitSelected = false
                exitOpen = true
            }

            else -> return false
        }
        return true
    }

    // 首页确定键：难度卡片开局 / 最好成绩 / 关卡选择 / 继续上局
    private fun activateHome() {
        when (homeFocus) {
            in 0..3 -> {
                difficulty = Difficulty.entries[homeFocus]
                startDifficulty(difficulty)
            }

            4 -> {
                scoreDifficulty = difficulty
                scoreFocus = 4
                page = Page.SCORES
            }

            5 -> {
                levelDifficulty = difficulty
                levelInput.clear()
                levelFocus = 4
                levelMessage = null
                page = Page.LEVEL_SELECT
            }

            6 -> progress.latestDifficulty()?.let(::startDifficulty)
            7 -> openSettings()
        }
    }

    // 首页触摸：设置浮层 > 退出确认 > 难度卡片 / 底部按钮 / 右上角设置
    private fun handleHomeTap(x: Float, y: Float): Boolean {
        if (settingsLayer != SettingsLayer.NONE) return handleSettingsTap(x, y)
        if (exitOpen) {
            when {
                contains(x, y, 485f, 588f, 904f, 710f) -> {
                    exitSelected = false
                    exitOpen = false
                }

                contains(x, y, 936f, 588f, 1435f, 710f) -> exitApp()
                else -> Unit
            }
            return true
        }
        if (settingsButtonRect.contains(x, y)) {
            openSettings()
            return true
        }
        Difficulty.entries.forEachIndexed { index, item ->
            if (difficultyCardRect(index).contains(x, y)) {
                homeFocus = index
                difficulty = item
                startDifficulty(item)
                return true
            }
        }
        repeat(3) { index ->
            if (homeButtonRect(index).contains(x, y)) {
                homeFocus = 4 + index
                activateHome()
                return true
            }
        }
        return false
    }

    // ---------------------------------------------------------------- settings

    private val settingsButtonRect: RectF get() = RectF(1800f, 26f, 1890f, 116f)
    private val settingsPanelRect: RectF get() = RectF(560f, 250f, 1360f, 830f)

    private fun settingsRowRect(index: Int): RectF =
        RectF(600f, 400f + index * 140f, 1320f, 400f + index * 140f + 120f)

    private fun languageRowRect(index: Int): RectF =
        RectF(600f, 400f + index * 130f, 1320f, 400f + index * 130f + 110f)

    private fun openSettings() {
        settingsLayer = SettingsLayer.MENU
        settingsFocus = 0
    }

    private fun toggleTheme() {
        isNight = !isNight
        settings.setNight(isNight)
    }

    private fun selectLanguage(language: AppLanguage) {
        if (language != appLanguage) {
            appLanguage = language
            settings.setLanguage(language)
            updateLocalizedResources()
        }
    }

    private fun handleSettingsKey(keyCode: Int): Boolean {
        if (settingsLayer == SettingsLayer.CONFIRM_CLEAR) {
            when (keyCode) {
                KeyEvent.KEYCODE_DPAD_LEFT -> clearScoresSelected = false
                KeyEvent.KEYCODE_DPAD_RIGHT -> clearScoresSelected = true
                KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER -> {
                    if (clearScoresSelected) scores.clear()
                    settingsLayer = SettingsLayer.MENU
                }

                KeyEvent.KEYCODE_BACK -> settingsLayer = SettingsLayer.MENU
                else -> return true
            }
            return true
        }
        val count = if (settingsLayer == SettingsLayer.MENU) 3 else AppLanguage.entries.size
        when (keyCode) {
            KeyEvent.KEYCODE_DPAD_UP -> settingsFocus = (settingsFocus - 1).coerceAtLeast(0)
            KeyEvent.KEYCODE_DPAD_DOWN -> settingsFocus = (settingsFocus + 1).coerceAtMost(count - 1)
            KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER -> activateSettings()
            KeyEvent.KEYCODE_BACK -> {
                if (settingsLayer == SettingsLayer.LANGUAGE) {
                    settingsLayer = SettingsLayer.MENU
                    settingsFocus = 0
                } else {
                    settingsLayer = SettingsLayer.NONE
                }
            }

            else -> return false
        }
        return true
    }

    private fun activateSettings() {
        when (settingsLayer) {
            SettingsLayer.MENU -> when (settingsFocus) {
                0 -> {
                    settingsLayer = SettingsLayer.LANGUAGE
                    settingsFocus = appLanguage.ordinal
                }

                1 -> toggleTheme()
                else -> {
                    clearScoresSelected = false
                    settingsLayer = SettingsLayer.CONFIRM_CLEAR
                }
            }

            SettingsLayer.LANGUAGE -> {
                selectLanguage(AppLanguage.entries[settingsFocus])
                settingsLayer = SettingsLayer.MENU
                settingsFocus = 0
            }

            else -> Unit
        }
    }

    private fun handleSettingsTap(x: Float, y: Float): Boolean {
        if (settingsLayer == SettingsLayer.CONFIRM_CLEAR) {
            when {
                contains(x, y, 485f, 588f, 904f, 710f) -> {
                    clearScoresSelected = false
                    settingsLayer = SettingsLayer.MENU
                }

                contains(x, y, 936f, 588f, 1435f, 710f) -> {
                    scores.clear()
                    settingsLayer = SettingsLayer.MENU
                }
            }
            return true
        }
        if (!settingsPanelRect.contains(x, y)) {
            if (settingsLayer == SettingsLayer.LANGUAGE) {
                settingsLayer = SettingsLayer.MENU
                settingsFocus = 0
            } else {
                settingsLayer = SettingsLayer.NONE
            }
            return true
        }
        if (settingsLayer == SettingsLayer.MENU) {
            repeat(3) { index ->
                if (settingsRowRect(index).contains(x, y)) {
                    settingsFocus = index
                    activateSettings()
                    return true
                }
            }
        } else {
            repeat(AppLanguage.entries.size) { index ->
                if (languageRowRect(index).contains(x, y)) {
                    settingsFocus = index
                    activateSettings()
                    return true
                }
            }
        }
        return true
    }

    // ---------------------------------------------------------------- level select

    // 顶部难度页签
    private fun levelTabRect(index: Int): RectF =
        RectF(96f + index * 196f, 140f, 96f + index * 196f + 180f, 206f)

    // 3×4 自绘数字键盘：1–9、←（删除）、0、确定
    private fun levelKeyRect(index: Int): RectF {
        val row = index / 3
        val column = index % 3
        return RectF(
            LEVEL_KEY_LEFT + column * (LEVEL_KEY + LEVEL_KEY_GAP), LEVEL_KEY_TOP + row * (LEVEL_KEY + LEVEL_KEY_GAP),
            LEVEL_KEY_LEFT + column * (LEVEL_KEY + LEVEL_KEY_GAP) + LEVEL_KEY,
            LEVEL_KEY_TOP + row * (LEVEL_KEY + LEVEL_KEY_GAP) + LEVEL_KEY
        )
    }

    private fun levelButtonRect(index: Int): RectF = when (index) {
        0 -> RectF(96f, 780f, 340f, 890f)
        else -> RectF(360f, 780f, 604f, 890f)
    }

    private fun levelMaxDigits(): Int = bank.count(levelDifficulty).toString().length

    // 关卡选择：数字键输入题号，方向键在键盘上移动，确定执行
    private fun handleLevelKey(keyCode: Int): Boolean {
        if (keyCode in KeyEvent.KEYCODE_0..KeyEvent.KEYCODE_9) {
            appendLevelDigit(keyCode - KeyEvent.KEYCODE_0)
            return true
        }
        if (keyCode in KeyEvent.KEYCODE_NUMPAD_0..KeyEvent.KEYCODE_NUMPAD_9) {
            appendLevelDigit(keyCode - KeyEvent.KEYCODE_NUMPAD_0)
            return true
        }
        when (keyCode) {
            KeyEvent.KEYCODE_DEL, KeyEvent.KEYCODE_FORWARD_DEL -> {
                if (levelInput.isNotEmpty()) levelInput.deleteCharAt(levelInput.length - 1)
                levelMessage = null
            }

            KeyEvent.KEYCODE_DPAD_LEFT -> levelFocus = when {
                levelFocus in 0..3 -> (levelFocus - 1).coerceAtLeast(0)
                levelFocus in 4..15 -> if ((levelFocus - 4) % 3 > 0) levelFocus - 1 else levelFocus
                levelFocus == 17 -> 16
                else -> levelFocus
            }

            KeyEvent.KEYCODE_DPAD_RIGHT -> levelFocus = when {
                levelFocus in 0..3 -> (levelFocus + 1).coerceAtMost(3)
                levelFocus in 4..15 -> if ((levelFocus - 4) % 3 < 2) levelFocus + 1 else levelFocus
                levelFocus == 16 -> 17
                else -> levelFocus
            }

            KeyEvent.KEYCODE_DPAD_UP -> levelFocus = when {
                levelFocus in 0..3 -> levelFocus
                levelFocus in 4..15 -> if (levelFocus - 4 >= 3) levelFocus - 3 else levelFocus - 4
                levelFocus == 16 -> 13
                levelFocus == 17 -> 14
                else -> levelFocus
            }

            KeyEvent.KEYCODE_DPAD_DOWN -> levelFocus = when {
                levelFocus in 0..3 -> 4 + levelFocus.coerceAtMost(2)
                levelFocus in 4..15 -> if (levelFocus - 4 < 9) levelFocus + 3 else 16
                else -> levelFocus
            }

            KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER -> activateLevelFocus()
            KeyEvent.KEYCODE_BACK -> page = Page.HOME
            else -> return false
        }
        return true
    }

    // 当前焦点对应的键盘按键：难度页签 / 数字 / 删除 / 确定 / 返回 / 随机一题
    private fun activateLevelFocus() {
        when {
            levelFocus in 0..3 -> {
                levelDifficulty = Difficulty.entries[levelFocus]
                levelMessage = null
            }

            levelFocus in 4..15 -> when (val key = levelFocus - 4) {
                in 0..8 -> appendLevelDigit(key + 1)
                9 -> if (levelInput.isNotEmpty()) levelInput.deleteCharAt(levelInput.length - 1)
                10 -> appendLevelDigit(0)
                else -> confirmLevelInput()
            }

            levelFocus == 16 -> {
                levelInput.clear()
                page = Page.HOME
            }

            levelFocus == 17 -> {
                levelInput.clear()
                levelMessage = null
                startRandom(levelDifficulty)
            }
        }
    }

    private fun appendLevelDigit(digit: Int) {
        if (digit == 0 && levelInput.isEmpty()) return
        if (levelInput.length >= levelMaxDigits()) return
        levelInput.append(digit)
        levelMessage = null
        sounds.playClick()
    }

    // 校验题号在 1..count 内后从题库读取并开局
    private fun confirmLevelInput() {
        val count = bank.count(levelDifficulty)
        val id = levelInput.toString().toIntOrNull()
        if (id == null || id !in 1..count) {
            levelMessage = s(R.string.level_invalid, count)
            return
        }
        val selected = bank.read(levelDifficulty, id)
        if (selected == null) {
            levelMessage = s(R.string.level_bank_error)
            return
        }
        levelMessage = null
        beginGame(selected)
    }

    // 关卡选择触摸：页签 / 数字键 / 底部按钮
    private fun handleLevelTap(x: Float, y: Float): Boolean {
        Difficulty.entries.forEachIndexed { index, item ->
            if (levelTabRect(index).contains(x, y)) {
                levelFocus = index
                levelDifficulty = item
                levelMessage = null
                return true
            }
        }
        repeat(12) { index ->
            if (levelKeyRect(index).contains(x, y)) {
                levelFocus = 4 + index
                activateLevelFocus()
                return true
            }
        }
        repeat(2) { index ->
            if (levelButtonRect(index).contains(x, y)) {
                levelFocus = 16 + index
                activateLevelFocus()
                return true
            }
        }
        return false
    }

    // ---------------------------------------------------------------- game start / resume

    // 开始某难度：有存档就继续，否则随机开一题
    private fun startDifficulty(target: Difficulty) {
        difficulty = target
        if (progress.has(target)) startSaved(target) else startRandom(target)
    }

    // 从该难度题库随机取一题
    private fun startRandom(target: Difficulty) {
        val id = bank.randomId(target)
        val selected = bank.read(target, id) ?: return
        beginGame(selected)
    }

    // 读取存档并用存档题号重读题面；题面格不一致则丢弃存档改随机
    private fun startSaved(target: Difficulty) {
        val saved = progress.load(target)
        val selected = saved?.let { bank.read(it.difficulty, it.puzzleId) }
        if (saved == null || selected == null || !isConsistent(saved, selected)) {
            progress.clear(target)
            startRandom(target)
            return
        }
        puzzle = selected
        entries = saved.entries.copyOf()
        candidateMasks = saved.candidateMasks.copyOf()
        excludedMasks = saved.excludedMasks.copyOf()
        selectedCell = saved.selectedCell
        incorrectCells = emptySet()
        statusMessage = null
        sideFocus = SideFocus.NONE
        pickerOpen = false
        accumulatedMillis = saved.elapsedMillis
        elapsedSeconds = accumulatedMillis / 1000L
        startedAt = SystemClock.elapsedRealtime()
        newRecord = false
        page = Page.GAME
    }

    private fun isConsistent(saved: GameProgress, selected: Puzzle): Boolean =
        saved.entries.size == CELL_COUNT &&
                saved.candidateMasks.size == CELL_COUNT &&
                saved.excludedMasks.size == CELL_COUNT &&
                saved.selectedCell in 0 until CELL_COUNT &&
                saved.entries.indices.all { !selected.isGiven(it) || saved.entries[it] == selected.givens[it] }

    // 初始化一局的全部状态并清零计时
    private fun beginGame(selected: Puzzle) {
        puzzle = selected
        difficulty = selected.difficulty
        entries = selected.givens.copyOf()
        candidateMasks = IntArray(CELL_COUNT)
        excludedMasks = IntArray(CELL_COUNT)
        selectedCell = selected.givens.indexOfFirst { it == 0 }.coerceAtLeast(0)
        incorrectCells = emptySet()
        statusMessage = null
        sideFocus = SideFocus.NONE
        pickerOpen = false
        accumulatedMillis = 0L
        elapsedSeconds = 0L
        startedAt = SystemClock.elapsedRealtime()
        newRecord = false
        page = Page.GAME
        saveProgress()
    }

    // 清除所有填写：恢复题面、清空预选与错误，保留计时与焦点
    private fun clearAllEntries() {
        val current = puzzle ?: return
        entries = current.givens.copyOf()
        candidateMasks = IntArray(CELL_COUNT)
        excludedMasks = IntArray(CELL_COUNT)
        incorrectCells = emptySet()
        pickerOpen = false
        confirmClearOpen = false
        statusMessage = s(R.string.status_cleared)
        sideFocus = SideFocus.NONE
    }

    // 这里是自动下一关按钮：同难度随机换一题（排除当前题），并重新计时
    private fun nextPuzzle() {
        val current = puzzle ?: return
        val id = bank.randomId(current.difficulty, current.id)
        val next = bank.read(current.difficulty, id) ?: return
        beginGame(next)
    }

    /** 在右侧按钮间循环切换：清除填写 → 下一题 → 候选数 → 清除填写… */
    private fun cycleSideFocus(forward: Boolean): SideFocus {
        val order = listOf(SideFocus.CLEAR_ALL, SideFocus.NEXT, SideFocus.CANDIDATES)
        val index = order.indexOf(sideFocus).coerceAtLeast(0)
        val step = if (forward) 1 else order.size - 1
        return order[(index + step) % order.size]
    }

    private fun toggleCandidates() {
        showCandidates = !showCandidates
    }

    // 当前用时 = 已累计毫秒 + 本次运行时长
    private fun currentElapsedMillis(): Long = accumulatedMillis +
            if (startedAt >= 0L) (SystemClock.elapsedRealtime() - startedAt).coerceAtLeast(0L) else 0L

    // ---------------------------------------------------------------- game keys

    // 做题页按键：弹窗 > 选择面板 > 右侧按钮区 > 棋盘四向移动与填数
    private fun handleGameKey(keyCode: Int): Boolean {
        val current = puzzle ?: return false
        if (confirmClearOpen) {
            when (keyCode) {
                KeyEvent.KEYCODE_DPAD_LEFT -> confirmClearSelected = false
                KeyEvent.KEYCODE_DPAD_RIGHT -> confirmClearSelected = true
                KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER -> {
                    if (confirmClearSelected) clearAllEntries()
                    confirmClearOpen = false
                }

                KeyEvent.KEYCODE_BACK -> confirmClearOpen = false
                else -> return true
            }
            return true
        }
        if (pickerOpen) return handlePickerKey(keyCode)

        if (sideFocus != SideFocus.NONE) {
            when (keyCode) {
                KeyEvent.KEYCODE_DPAD_UP -> sideFocus = cycleSideFocus(forward = false)
                KeyEvent.KEYCODE_DPAD_DOWN -> sideFocus = cycleSideFocus(forward = true)
                KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER -> {
                    when (sideFocus) {
                        SideFocus.CLEAR_ALL -> {
                            confirmClearOpen = true
                            confirmClearSelected = false
                        }

                        SideFocus.NEXT -> nextPuzzle()
                        SideFocus.CANDIDATES -> toggleCandidates()
                        SideFocus.NONE -> Unit
                    }
                }

                KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_BACK -> sideFocus = SideFocus.NONE
                else -> return false
            }
            return true
        }

        val row = selectedCell / SIDE
        val column = selectedCell % SIDE
        when (keyCode) {
            KeyEvent.KEYCODE_DPAD_UP -> selectedCell = (row - 1).coerceAtLeast(0) * SIDE + column
            KeyEvent.KEYCODE_DPAD_DOWN -> selectedCell = (row + 1).coerceAtMost(SIDE - 1) * SIDE + column
            KeyEvent.KEYCODE_DPAD_LEFT -> selectedCell = row * SIDE + (column - 1).coerceAtLeast(0)
            KeyEvent.KEYCODE_DPAD_RIGHT -> if (column == SIDE - 1) {
                sideFocus = SideFocus.CLEAR_ALL
            } else {
                selectedCell = row * SIDE + column + 1
            }

            KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER -> {
                if (!current.isGiven(selectedCell)) openValuePicker()
            }

            KeyEvent.KEYCODE_MENU -> {
                if (!current.isGiven(selectedCell) && entries[selectedCell] == 0) openCandidatePicker()
            }

            KeyEvent.KEYCODE_BACK -> showHome()
            else -> return false
        }
        return true
    }

    // 做题页触摸
    private fun handleGameTap(x: Float, y: Float): Boolean {
        val current = puzzle ?: return false
        if (confirmClearOpen) {
            if (confirmClearCancelRect.contains(x, y)) {
                confirmClearOpen = false
                return true
            }
            if (confirmClearConfirmRect.contains(x, y)) {
                clearAllEntries()
                confirmClearOpen = false
                return true
            }
            return true
        }
        if (pickerOpen) return handlePickerTap(x, y)

        if (clearAllRect.contains(x, y)) {
            confirmClearOpen = true
            confirmClearSelected = false
            return true
        }
        if (nextPuzzleRect.contains(x, y)) {
            nextPuzzle()
            return true
        }
        if (candidateToggleRect.contains(x, y)) {
            sideFocus = SideFocus.CANDIDATES
            toggleCandidates()
            return true
        }
        val cellIndex = boardCellAt(x, y) ?: return false
        selectedCell = cellIndex
        sideFocus = SideFocus.NONE
        if (!current.isGiven(cellIndex)) openValuePicker()
        return true
    }

    // 填入数字；填满 81 格后一次性校验，错误则标红
    private fun enterValue(value: Int) {
        val current = puzzle ?: return
        if (current.isGiven(selectedCell)) return
        entries[selectedCell] = value
        candidateMasks[selectedCell] = 0
        excludedMasks[selectedCell] = 0
        incorrectCells = emptySet()
        statusMessage = null
        if (value != 0) sounds.playDigit()
        if (entries.all { it != 0 }) {
            if (current.isValidCompletion(entries)) {
                finishGame(current)
            } else {
                incorrectCells = SudokuRules.conflictingCells(entries)
                    .filterTo(mutableSetOf()) { !current.isGiven(it) }
                statusMessage = s(R.string.status_incorrect)
            }
        }
    }

    // 完成：停止计时、清存档、记录成绩、进入结算页
    private fun finishGame(current: Puzzle) {
        elapsedSeconds = currentElapsedMillis() / 1000L
        startedAt = -1L
        sounds.playVictory()
        progress.clear(current.difficulty)
        newRecord = scores.record(
            current.difficulty,
            elapsedSeconds,
            puzzleId = current.id,
            ratingTenths = current.ratingTenths,
        )
        rewardFocus = 1
        page = Page.REWARD
    }

    // ---------------------------------------------------------------- picker

    // 打开填数字面板（默认聚焦 5，底部可清除）
    private fun openValuePicker() {
        pickerMode = PickerMode.VALUE
        pickerExclusionMode = false
        pickerClearFocused = false
        pickerSelection = 4
        pickerDraftMask = 0
        pickerLimitReached = false
        pickerOpen = true
    }

    // 打开候选数 / 预选面板
    private fun openCandidatePicker() {
        pickerMode = PickerMode.CANDIDATES
        pickerClearFocused = false
        pickerExclusionMode = showCandidates && candidateMasks[selectedCell] == 0
        pickerDraftMask = if (pickerExclusionMode) {
            SudokuRules.candidateMask(entries, selectedCell) and excludedMasks[selectedCell].inv()
        } else {
            candidateMasks[selectedCell]
        }
        pickerSelection = (0 until SIDE).firstOrNull { pickerDraftMask and (1 shl it) != 0 } ?: 4
        pickerLimitReached = false
        pickerOpen = true
    }

    private fun togglePickerCandidate() {
        val bit = 1 shl pickerSelection
        if (pickerExclusionMode) {
            // 只能切换棋盘当前仍允许的数字；划掉后该候选数不再显示
            if (SudokuRules.candidateMask(entries, selectedCell) and bit == 0) return
            pickerDraftMask = pickerDraftMask xor bit
            pickerLimitReached = false
            return
        }
        if (pickerDraftMask and bit != 0) {
            pickerDraftMask = pickerDraftMask and bit.inv()
            pickerLimitReached = false
        } else if (Integer.bitCount(pickerDraftMask) < 4) {
            pickerDraftMask = pickerDraftMask or bit
            pickerLimitReached = false
        } else {
            pickerLimitReached = true
        }
    }

    /** 提交选择面板的草稿：写入手工预选，或写入对自动候选的排除。 */
    private fun applyCandidateDraft() {
        if (pickerExclusionMode) {
            val auto = SudokuRules.candidateMask(entries, selectedCell)
            val kept = excludedMasks[selectedCell] and auto.inv()
            excludedMasks[selectedCell] = kept or (auto and pickerDraftMask.inv())
            candidateMasks[selectedCell] = 0
        } else {
            candidateMasks[selectedCell] = pickerDraftMask
            excludedMasks[selectedCell] = 0
        }
    }

    private fun handlePickerKey(keyCode: Int): Boolean {
        val row = pickerSelection / 3
        val column = pickerSelection % 3
        when (keyCode) {
            KeyEvent.KEYCODE_DPAD_LEFT -> if (!pickerClearFocused && column > 0) {
                pickerSelection--
                pickerLimitReached = false
            }

            KeyEvent.KEYCODE_DPAD_RIGHT -> if (!pickerClearFocused && column < 2) {
                pickerSelection++
                pickerLimitReached = false
            }

            KeyEvent.KEYCODE_DPAD_UP -> {
                if (pickerClearFocused) {
                    pickerClearFocused = false
                } else if (row > 0) {
                    pickerSelection -= 3
                    pickerLimitReached = false
                }
            }

            KeyEvent.KEYCODE_DPAD_DOWN -> if (!pickerClearFocused) {
                if (row < 2) {
                    pickerSelection += 3
                    pickerLimitReached = false
                } else if (pickerMode == PickerMode.VALUE) {
                    pickerClearFocused = true
                }
            }

            KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER -> {
                pickerOpen = false
                if (pickerMode == PickerMode.VALUE) {
                    enterValue(if (pickerClearFocused) 0 else pickerSelection + 1)
                } else {
                    applyCandidateDraft()
                }
            }

            KeyEvent.KEYCODE_MENU -> if (pickerMode == PickerMode.CANDIDATES) togglePickerCandidate()
            KeyEvent.KEYCODE_BACK -> {
                pickerOpen = false
                pickerLimitReached = false
            }

            else -> return false
        }
        return true
    }

    private fun handlePickerTap(x: Float, y: Float): Boolean {
        val layout = pickerLayout()
        repeat(9) { index ->
            val column = index % 3
            val row = index / 3
            val left = layout.gridLeft + column * (layout.key + layout.gap)
            val top = layout.gridTop + row * (layout.key + layout.gap)
            if (contains(x, y, left, top, left + layout.key, top + layout.key)) {
                pickerSelection = index
                pickerLimitReached = false
                if (pickerMode == PickerMode.VALUE) {
                    pickerOpen = false
                    enterValue(index + 1)
                } else {
                    togglePickerCandidate()
                }
                return true
            }
        }
        if (pickerMode == PickerMode.CANDIDATES) {
            val buttonTop = layout.bottom - 92f
            val middle = (layout.left + layout.right) / 2f
            when {
                contains(x, y, layout.left + 34f, buttonTop, middle - 8f, layout.bottom - 24f) -> {
                    pickerOpen = false
                    pickerLimitReached = false
                    return true
                }

                contains(x, y, middle + 8f, buttonTop, layout.right - 34f, layout.bottom - 24f) -> {
                    applyCandidateDraft()
                    pickerOpen = false
                    pickerLimitReached = false
                    return true
                }

                else -> Unit
            }
        } else {
            val clearButton = layout.clearButton
            if (clearButton.contains(x, y)) {
                pickerOpen = false
                enterValue(0)
                return true
            }
        }
        if (!contains(x, y, layout.left, layout.top, layout.right, layout.bottom)) {
            pickerOpen = false
            pickerLimitReached = false
        }
        return true
    }

    // 选择面板的居中布局
    private fun pickerLayout(): PickerLayout {
        val columns = 3
        val rows = 3
        val panelWidth = 620f
        val key = 128f
        val gap = 16f
        val footerHeight = 170f
        val panelHeight = 125f + rows * (key + gap) + footerHeight
        val right = 1848f
        val left = right - panelWidth
        val top = (1080f - panelHeight) / 2f
        val gridWidth = columns * key + (columns - 1) * gap
        return PickerLayout(
            key = key,
            gap = gap,
            left = left,
            top = top,
            right = right,
            bottom = top + panelHeight,
            gridLeft = (left + right - gridWidth) / 2f,
            gridTop = top + 105f,
        )
    }

    // 把设计坐标换算成棋盘格子下标，落在棋盘外返回 null
    private fun boardCellAt(x: Float, y: Float): Int? {
        val left = 96f
        val top = 48f
        val boardPixels = 984f
        if (!contains(x, y, left, top, left + boardPixels, top + boardPixels)) return null
        val cell = boardPixels / SIDE
        val column = ((x - left) / cell).toInt().coerceIn(0, SIDE - 1)
        val row = ((y - top) / cell).toInt().coerceIn(0, SIDE - 1)
        return row * SIDE + column
    }

    // ---------------------------------------------------------------- reward / scores

    private fun handleRewardKey(keyCode: Int): Boolean {
        when (keyCode) {
            KeyEvent.KEYCODE_DPAD_LEFT -> rewardFocus = (rewardFocus - 1).coerceAtLeast(0)
            KeyEvent.KEYCODE_DPAD_RIGHT -> rewardFocus = (rewardFocus + 1).coerceAtMost(2)
            KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER -> activateReward()
            KeyEvent.KEYCODE_BACK -> showHome()
            else -> return false
        }
        return true
    }

    // 结算页三个按钮：查看成绩 / 下一题 / 返回首页
    private fun activateReward() {
        when (rewardFocus) {
            0 -> {
                scoreDifficulty = puzzle?.difficulty ?: difficulty
                scoreFocus = 4
                page = Page.SCORES
            }

            1 -> nextPuzzle()
            else -> showHome()
        }
    }

    private fun handleRewardTap(x: Float, y: Float): Boolean {
        when {
            contains(x, y, 560f, 680f, 860f, 800f) -> {
                rewardFocus = 0
                activateReward()
            }

            contains(x, y, 900f, 680f, 1200f, 800f) -> {
                rewardFocus = 1
                activateReward()
            }

            contains(x, y, 1240f, 680f, 1540f, 800f) -> {
                rewardFocus = 2
                activateReward()
            }

            else -> return false
        }
        return true
    }

    private fun scoreTabRect(index: Int): RectF =
        RectF(64f + index * 160f, 190f, 64f + index * 160f + 144f, 246f)

    private fun handleScoresKey(keyCode: Int): Boolean {
        when (keyCode) {
            KeyEvent.KEYCODE_DPAD_LEFT -> if (scoreFocus in 1 until 4) scoreFocus--
            KeyEvent.KEYCODE_DPAD_RIGHT -> if (scoreFocus in 0 until 3) scoreFocus++
            KeyEvent.KEYCODE_DPAD_UP -> if (scoreFocus == 4) scoreFocus = scoreDifficulty.ordinal
            KeyEvent.KEYCODE_DPAD_DOWN -> if (scoreFocus in 0..3) scoreFocus = 4
            KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER -> {
                if (scoreFocus in 0..3) scoreDifficulty = Difficulty.entries[scoreFocus] else showHome()
            }

            KeyEvent.KEYCODE_BACK -> showHome()
            else -> return false
        }
        return true
    }

    private fun handleScoresTap(x: Float, y: Float): Boolean {
        Difficulty.entries.forEachIndexed { index, item ->
            if (scoreTabRect(index).contains(x, y)) {
                scoreFocus = index
                scoreDifficulty = item
                return true
            }
        }
        if (contains(x, y, 1635f, 65f, 1855f, 130f)) {
            scoreFocus = 4
            showHome()
            return true
        }
        return false
    }

    // 返回首页：先存档，再清空做题状态
    private fun showHome() {
        pauseGame()
        puzzle = null
        entries = IntArray(0)
        candidateMasks = IntArray(0)
        excludedMasks = IntArray(0)
        pickerOpen = false
        sideFocus = SideFocus.NONE
        exitOpen = false
        page = Page.HOME
    }

    // ---------------------------------------------------------------- drawing

    // 背景：深色底 + 两个装饰圆
    private fun drawBackground(canvas: Canvas) {
        canvas.drawColor(ink)
        paint.color = panel
        canvas.drawCircle(110f, 25f, 390f, paint)
        paint.color = Color.argb(15, 86, 214, 201)
        canvas.drawCircle(1760f, 970f, 500f, paint)
    }

    // 首页：左侧标题/提示，右侧难度选择与底部按钮
    private fun drawHome(canvas: Canvas) {
        text(canvas, s(R.string.app_name), 128f, 330f, 126f, cream, true)
        text(canvas, s(R.string.brand_subtitle), 132f, 430f, 44f, mint)
        text(canvas, s(R.string.home_headline), 132f, 500f, 30f, muted)
        paint.color = mint
        canvas.drawCircle(137f, 600f, 8f, paint)
        text(canvas, s(R.string.home_input_hint), 164f, 613f, 27f, cream)
        val latest = progress.latestDifficulty()
        if (latest != null) {
            text(canvas, s(R.string.home_unfinished, difficultyLabel(latest)), 132f, 660f, 25f, muted)
        }

        rounded(canvas, 726f, 84f, 1792f, 996f, 32f, panel)
        text(canvas, s(R.string.home_select_difficulty), 803f, 200f, 46f, cream, true)
        text(canvas, s(R.string.home_rating_source), 1715f, 201f, 28f, muted, align = Paint.Align.RIGHT)
        // 这里是首页难度选择：四个难度卡片（有存档时标注“继续上局”）
        Difficulty.entries.forEachIndexed { index, item ->
            val rect = difficultyCardRect(index)
            val saved = progress.has(item)
            optionCard(
                canvas, rect.left, rect.top, rect.right, rect.bottom,
                difficultyLabel(item),
                if (saved) s(R.string.home_continue) else difficultyHint(item),
                difficulty == item, homeFocus == index, saved,
            )
        }
        text(canvas, s(R.string.home_saved_note), 803f, 520f, 27f, muted)

        // 底部按钮：最好成绩 / 关卡选择 / 继续上局（无存档时禁用）
        actionButton(canvas, 802f, 800f, 1076f, 920f, s(R.string.best_scores), homeFocus == 4, false)
        actionButton(canvas, 1092f, 800f, 1366f, 920f, s(R.string.level_title), homeFocus == 5, false)
        actionButton(
            canvas, 1382f, 800f, 1716f, 920f,
            s(R.string.home_continue), homeFocus == 6, latest != null,
            enabled = latest != null,
        )

        // 右上角设置按钮与设置浮层
        drawSettingsButton(canvas)
        if (settingsLayer != SettingsLayer.NONE) drawSettings(canvas)
        if (exitOpen) drawExitDialog(canvas)
    }

    // 首页右上角设置按钮（齿轮图标）
    private fun drawSettingsButton(canvas: Canvas) {
        val r = settingsButtonRect
        val focused = homeFocus == 7
        rounded(canvas, r.left, r.top, r.right, r.bottom, 22f, panelLight)
        strokeRound(
            canvas,
            r.left,
            r.top,
            r.right,
            r.bottom,
            22f,
            if (focused) cream else panel,
            if (focused) 5f else 2f
        )
        drawIcon(canvas, iconSettings, r.left + 18f, r.top + 18f, r.right - 18f, r.bottom - 18f)
    }

    private fun drawSettings(canvas: Canvas) {
        paint.color = Color.argb(205, 8, 19, 29)
        canvas.drawRect(0f, 0f, 1920f, 1080f, paint)
        val panelRect = settingsPanelRect
        rounded(canvas, panelRect.left, panelRect.top, panelRect.right, panelRect.bottom, 30f, panel)
        strokeRound(canvas, panelRect.left, panelRect.top, panelRect.right, panelRect.bottom, 30f, panelLight, 4f)
        if (settingsLayer == SettingsLayer.LANGUAGE) {
            textCenter(canvas, s(R.string.settings_language_title), 960f, 335f, 48f, cream, true)
            AppLanguage.entries.forEachIndexed { index, language ->
                drawLanguageRow(canvas, index, language)
            }
        } else {
            textCenter(canvas, s(R.string.settings_title), 960f, 335f, 48f, cream, true)
            drawSettingsRow(canvas, 0, iconLanguage, s(R.string.settings_language), appLanguage.displayName)
            drawSettingsRow(
                canvas, 1, if (isNight) iconModeDark else iconModeLight, s(R.string.settings_theme),
                s(if (isNight) R.string.theme_night else R.string.theme_day),
            )
            drawSettingsRow(canvas, 2, null, s(R.string.settings_clear_scores), "")
        }
        if (settingsLayer == SettingsLayer.CONFIRM_CLEAR) drawClearScoresDialog(canvas)
    }

    private fun drawSettingsRow(canvas: Canvas, index: Int, icon: Drawable?, label: String, value: String) {
        val rect = settingsRowRect(index)
        val focused = settingsFocus == index
        rounded(canvas, rect.left, rect.top, rect.right, rect.bottom, 20f, if (focused) mint else panelLight)
        if (focused) strokeRound(canvas, rect.left, rect.top, rect.right, rect.bottom, 20f, cream, 5f)
        if (icon != null) {
            drawIcon(canvas, icon, rect.left + 26f, rect.top + 16f, rect.left + 114f, rect.top + 104f)
        }
        text(
            canvas,
            label,
            if (icon != null) rect.left + 140f else rect.left + 40f,
            (rect.top + rect.bottom) / 2f + 14f,
            38f,
            if (focused) ink else cream,
            true
        )
        text(
            canvas, value, rect.right - 34f, (rect.top + rect.bottom) / 2f + 12f, 30f,
            if (focused) ink else muted, align = Paint.Align.RIGHT
        )
    }

    private fun drawLanguageRow(canvas: Canvas, index: Int, language: AppLanguage) {
        val rect = languageRowRect(index)
        val focused = settingsFocus == index
        val current = language == appLanguage
        rounded(
            canvas, rect.left, rect.top, rect.right, rect.bottom, 18f, when {
                focused -> mint
                current -> Color.rgb(31, 74, 84)
                else -> panelLight
            }
        )
        if (focused) strokeRound(canvas, rect.left, rect.top, rect.right, rect.bottom, 18f, cream, 5f)
        val textColor = when {
            focused -> ink
            current -> mint
            else -> cream
        }
        text(canvas, language.displayName, rect.left + 40f, (rect.top + rect.bottom) / 2f + 14f, 38f, textColor, true)
        if (current) {
            paint.color = if (focused) ink else gold
            canvas.drawCircle(rect.right - 46f, (rect.top + rect.bottom) / 2f, 10f, paint)
        }
    }

    // 退出应用确认框
    private fun drawExitDialog(canvas: Canvas) {
        paint.color = Color.argb(215, 8, 19, 29)
        canvas.drawRect(0f, 0f, 1920f, 1080f, paint)
        rounded(canvas, 390f, 300f, 1530f, 782f, 32f, panel)
        strokeRound(canvas, 390f, 300f, 1530f, 782f, 32f, panelLight, 4f)
        textCenter(canvas, s(R.string.exit_title), 960f, 430f, 52f, cream, true)
        textCenter(canvas, s(R.string.exit_message), 960f, 510f, 30f, muted)
        actionButton(canvas, 485f, 588f, 904f, 710f, s(R.string.cancel), !exitSelected, !exitSelected)
        actionButton(canvas, 936f, 588f, 1435f, 710f, s(R.string.exit_app), exitSelected, exitSelected)
    }

    // 清除记录确认框（清空所有难度的最好成绩）
    private fun drawClearScoresDialog(canvas: Canvas) {
        paint.color = Color.argb(215, 8, 19, 29)
        canvas.drawRect(0f, 0f, 1920f, 1080f, paint)
        rounded(canvas, 390f, 300f, 1530f, 782f, 32f, panel)
        strokeRound(canvas, 390f, 300f, 1530f, 782f, 32f, panelLight, 4f)
        textCenter(canvas, s(R.string.clear_scores_title), 960f, 430f, 52f, cream, true)
        textCenter(canvas, s(R.string.clear_scores_message), 960f, 510f, 30f, muted)
        actionButton(canvas, 485f, 588f, 904f, 710f, s(R.string.cancel), !clearScoresSelected, !clearScoresSelected)
        actionButton(
            canvas, 936f, 588f, 1435f, 710f, s(R.string.clear_confirm), clearScoresSelected, clearScoresSelected
        )
    }

    // 清除填写确认框
    private fun drawConfirmClearDialog(canvas: Canvas) {
        paint.color = Color.argb(215, 8, 19, 29)
        canvas.drawRect(0f, 0f, 1920f, 1080f, paint)
        rounded(canvas, 390f, 300f, 1530f, 782f, 32f, panel)
        strokeRound(canvas, 390f, 300f, 1530f, 782f, 32f, panelLight, 4f)
        textCenter(canvas, s(R.string.clear_title), 960f, 430f, 52f, cream, true)
        textCenter(canvas, s(R.string.clear_message), 960f, 510f, 30f, muted)
        actionButton(canvas, 485f, 588f, 904f, 710f, s(R.string.cancel), !confirmClearSelected, !confirmClearSelected)
        actionButton(
            canvas,
            936f,
            588f,
            1435f,
            710f,
            s(R.string.clear_confirm),
            confirmClearSelected,
            confirmClearSelected
        )
    }

    // 这里是手动选择关卡页：难度页签 + 题号输入 + 3×4 自绘键盘
    private fun drawLevelSelect(canvas: Canvas) {
        text(canvas, s(R.string.level_title), 96f, 110f, 54f, cream, true)
        text(canvas, s(R.string.level_note), 96f, 700f, 25f, muted)

        Difficulty.entries.forEachIndexed { index, item ->
            val rect = levelTabRect(index)
            rounded(
                canvas, rect.left, rect.top, rect.right, rect.bottom, 16f,
                if (levelDifficulty == item) Color.rgb(31, 74, 84) else ink
            )
            if (levelFocus == index) strokeRound(canvas, rect.left, rect.top, rect.right, rect.bottom, 16f, cream, 5f)
            textCenter(
                canvas, difficultyLabel(item), (rect.left + rect.right) / 2f, (rect.top + rect.bottom) / 2f + 12f,
                30f, if (levelDifficulty == item) mint else cream, true
            )
        }

        rounded(canvas, 96f, 250f, 900f, 430f, 28f, panel)
        strokeRound(canvas, 96f, 250f, 900f, 430f, 28f, panelLight, 3f)
        text(canvas, s(R.string.level_number_label), 132f, 320f, 30f, muted)
        val count = bank.count(levelDifficulty)
        val input = levelInput.toString()
        text(
            canvas, if (input.isEmpty()) "—" else input, 132f, 400f, 92f,
            if (input.isEmpty()) muted else cream, true
        )
        textCenter(canvas, s(R.string.level_input_range, count), 690f, 400f, 26f, muted)
        levelMessage?.let { text(canvas, it, 96f, 500f, 34f, coral, true) }

        // 3×4 数字键盘：1–9、←、0、确定
        repeat(3) { row ->
            repeat(3) { column ->
                val index = row * 3 + column
                drawLevelKey(canvas, index, (index + 1).toString())
            }
        }
        drawLevelKey(canvas, 9, "←")
        drawLevelKey(canvas, 10, "0")
        drawLevelKey(canvas, 11, s(R.string.key_confirm))
        actionButton(
            canvas, levelButtonRect(0).left, levelButtonRect(0).top, levelButtonRect(0).right,
            levelButtonRect(0).bottom, s(R.string.back), levelFocus == 16, false
        )
        actionButton(
            canvas, levelButtonRect(1).left, levelButtonRect(1).top, levelButtonRect(1).right,
            levelButtonRect(1).bottom, s(R.string.random_puzzle), levelFocus == 17, false
        )
    }

    private fun drawLevelKey(canvas: Canvas, index: Int, label: String) {
        val rect = levelKeyRect(index)
        val focused = levelFocus == 4 + index
        rounded(canvas, rect.left, rect.top, rect.right, rect.bottom, 20f, if (focused) mint else ink)
        if (focused) {
            strokeRound(canvas, rect.left, rect.top, rect.right, rect.bottom, 20f, cream, 5f)
        } else {
            strokeRound(canvas, rect.left, rect.top, rect.right, rect.bottom, 20f, panelLight, 2f)
        }
        textCenter(
            canvas, label, (rect.left + rect.right) / 2f, (rect.top + rect.bottom) / 2f + 14f,
            if (index == 11) 34f else 56f, if (focused) ink else cream, true
        )
    }

    // 这里是游戏九宫格：先画格子底色与宫线，再填数字、候选数，最后画右侧信息与按钮
    private fun drawGame(canvas: Canvas) {
        val current = puzzle ?: return
        val left = 96f
        val top = 48f
        val boardPixels = 984f
        val cell = boardPixels / SIDE
        paint.style = Paint.Style.FILL
        paint.color = if (isNight) panel else cream
        canvas.drawRect(left, top, left + boardPixels, top + boardPixels, paint)

        val selectedRow = selectedCell / SIDE
        val selectedColumn = selectedCell % SIDE
        // 格子底色：当前选中格、同行同列同宫、题面格
        entries.indices.forEach { index ->
            val row = index / SIDE
            val column = index % SIDE
            val sameGroup = row == selectedRow || column == selectedColumn ||
                    (row / BLOCK_ROWS == selectedRow / BLOCK_ROWS && column / BLOCK_COLUMNS == selectedColumn / BLOCK_COLUMNS)
            paint.color = when {
                index == selectedCell -> mint
                sameGroup -> if (isNight) Color.rgb(34, 60, 78) else Color.rgb(225, 234, 231)
                current.isGiven(index) -> if (isNight) Color.rgb(24, 48, 66) else Color.rgb(241, 238, 231)
                else -> if (isNight) Color.rgb(16, 38, 54) else Color.WHITE
            }
            canvas.drawRect(
                left + column * cell,
                top + row * cell,
                left + (column + 1) * cell,
                top + (row + 1) * cell,
                paint
            )
        }
        // 宫线：3×3 粗线，其余细线
        val thickLine = if (isNight) ink else panel
        val thinLine = if (isNight) Color.rgb(70, 98, 118) else Color.rgb(154, 173, 181)
        for (line in 0..SIDE) {
            paint.color = if (line % BLOCK_COLUMNS == 0) thickLine else thinLine
            paint.strokeWidth = if (line % BLOCK_COLUMNS == 0) 5f else 1.5f
            canvas.drawLine(left + line * cell, top, left + line * cell, top + boardPixels, paint)
            paint.color = if (line % BLOCK_ROWS == 0) thickLine else thinLine
            paint.strokeWidth = if (line % BLOCK_ROWS == 0) 5f else 1.5f
            canvas.drawLine(left, top + line * cell, left + boardPixels, top + line * cell, paint)
        }
        // 已填数字（错误显示红色，题面为深色）
        entries.forEachIndexed { index, value ->
            if (value != 0) {
                val color = when {
                    index in incorrectCells -> coral
                    index == selectedCell -> ink
                    current.isGiven(index) -> if (isNight) cream else Color.rgb(20, 38, 50)
                    else -> if (isNight) mint else Color.rgb(19, 121, 119)
                }
                val row = index / SIDE
                val column = index % SIDE
                textCenter(
                    canvas, value.toString(), left + column * cell + cell / 2f,
                    top + row * cell + cell * .72f, cell * .66f, color, true
                )
            }
        }
        // 这里是候选数的显示：已填数字会高亮所有空格里相同的候选数
        val highlightValue = entries[selectedCell]
        candidateMasks.forEachIndexed { index, mask ->
            if (entries[index] == 0 && mask != 0) {
                val row = index / SIDE
                val column = index % SIDE
                val cellLeft = left + column * cell
                val cellTop = top + row * cell
                var slot = 0
                repeat(SIDE) { numberIndex ->
                    if (mask and (1 shl numberIndex) != 0 && slot < 4) {
                        val xFactor = if (slot % 2 == 0) .23f else .77f
                        val yFactor = if (slot < 2) .32f else .86f
                        val value = numberIndex + 1
                        drawCandidateDigit(
                            canvas, value,
                            cellLeft + cell * xFactor, cellTop + cell * yFactor,
                            min(cell * .28f, 34f),
                            if (index == selectedCell) ink else if (isNight) mint else Color.rgb(19, 121, 119),
                            value == highlightValue, true,
                        )
                        slot++
                    }
                }
            }
        }
        if (showCandidates) {
            // 自动候选数只补没有手工预选的空格，两者可以共存
            entries.indices.forEach { index ->
                if (entries[index] == 0 && candidateMasks[index] == 0) {
                    val mask = SudokuRules.candidateMask(entries, index) and excludedMasks[index].inv()
                    drawAutoCandidates(canvas, index, mask, left, top, cell, highlightValue)
                }
            }
        }
        strokeRect(
            canvas, left + selectedColumn * cell + 3f, top + selectedRow * cell + 3f,
            left + (selectedColumn + 1) * cell - 3f, top + (selectedRow + 1) * cell - 3f, mint, 7f
        )

        text(
            canvas,
            s(R.string.game_title, difficultyLabel(current.difficulty), current.id),
            1165f,
            135f,
            40f,
            mint,
            true
        )
        text(canvas, s(R.string.game_rating, current.rating), 1165f, 190f, 28f, muted)
        // 游戏时间计时显示在这里（右侧上方）
        text(canvas, formatTime(elapsedSeconds), 1165f, 290f, 74f, cream)
        text(canvas, s(R.string.game_elapsed_label), 1165f, 345f, 26f, muted)

        // 右侧按钮区：清除填写 / 下一题 / 候选数开关
        actionButton(
            canvas, 1165f, 400f, 1480f, 520f, s(R.string.game_clear),
            sideFocus == SideFocus.CLEAR_ALL, false
        )
        actionButton(
            canvas, 1495f, 400f, 1824f, 520f, s(R.string.game_next),
            sideFocus == SideFocus.NEXT, false
        )
        actionButton(
            canvas, 1165f, 540f, 1824f, 624f,
            s(if (showCandidates) R.string.candidates_on else R.string.candidates_off),
            sideFocus == SideFocus.CANDIDATES, showCandidates
        )
        text(canvas, s(R.string.game_side_hint), 1165f, 668f, 23f, muted)

        // 完成度进度条
        val filled = entries.count { it != 0 }
        text(canvas, s(R.string.game_progress, filled, entries.size), 1165f, 720f, 27f, cream)
        rounded(canvas, 1165f, 740f, 1824f, 756f, 8f, panelLight)
        rounded(canvas, 1165f, 740f, 1165f + 659f * filled / entries.size, 756f, 8f, mint)

        // 操作提示
        text(canvas, s(R.string.game_controls_title), 1165f, 814f, 32f, cream, true)
        text(canvas, s(R.string.game_controls_move), 1165f, 856f, 25f, muted)
        text(canvas, s(R.string.game_controls_marks), 1165f, 896f, 25f, muted)
        statusMessage?.let { text(canvas, it, 1165f, 950f, 27f, coral, true) }
        text(canvas, s(R.string.game_autosave), 1165f, 1010f, 25f, muted)

        if (pickerOpen) drawPicker(canvas)
        if (confirmClearOpen) drawConfirmClearDialog(canvas)
    }

    /** 把某个空格的候选数以 3×3 小数字画在格子里。 */
    private fun drawAutoCandidates(
        canvas: Canvas, index: Int, mask: Int, left: Float, top: Float, cell: Float,
        highlightValue: Int,
    ) {
        if (mask == 0) return
        val cellLeft = left + (index % SIDE) * cell
        val cellTop = top + (index / SIDE) * cell
        val color = if (index == selectedCell) ink else if (isNight) mint else Color.rgb(19, 121, 119)
        val size = min(cell * .22f, 24f)
        repeat(SIDE) { numberIndex ->
            if (mask and (1 shl numberIndex) != 0) {
                val value = numberIndex + 1
                val xFactor = .2f + (numberIndex % 3) * .3f
                val yFactor = .32f + (numberIndex / 3) * .28f
                drawCandidateDigit(
                    canvas, value, cellLeft + cell * xFactor, cellTop + cell * yFactor,
                    size, color, value == highlightValue, false
                )
            }
        }
    }

    /** 画一个候选数小数字，命中当前选中数字时加深色底高亮。 */
    private fun drawCandidateDigit(
        canvas: Canvas, value: Int, x: Float, baseline: Float, size: Float,
        color: Int, highlighted: Boolean, bold: Boolean,
    ) {
        if (highlighted) {
            val halfWidth = size * .52f
            val halfHeight = size * .5f
            val centerY = baseline - size * .36f
            rounded(
                canvas, x - halfWidth, centerY - halfHeight, x + halfWidth, centerY + halfHeight,
                size * .22f, candidateHighlight
            )
            textCenter(canvas, value.toString(), x, baseline, size, ink, bold)
        } else {
            textCenter(canvas, value.toString(), x, baseline, size, color, bold)
        }
    }

    // 数字 / 候选数选择面板：3×3 网格 + 底部按钮
    private fun drawPicker(canvas: Canvas) {
        paint.color = Color.argb(145, 8, 19, 29)
        canvas.drawRect(0f, 0f, 1920f, 1080f, paint)
        val layout = pickerLayout()
        rounded(canvas, layout.left, layout.top, layout.right, layout.bottom, 28f, panel)
        strokeRound(canvas, layout.left, layout.top, layout.right, layout.bottom, 28f, panelLight, 3f)
        textCenter(
            canvas, s(
                when {
                    pickerMode == PickerMode.VALUE -> R.string.picker_select_number
                    pickerExclusionMode -> R.string.picker_edit_candidates
                    else -> R.string.picker_preselect
                }
            ), (layout.left + layout.right) / 2f, layout.top + 76f, 38f, cream, true
        )
        val autoMask = if (pickerExclusionMode) SudokuRules.candidateMask(entries, selectedCell) else (1 shl SIDE) - 1
        repeat(9) { index ->
            val column = index % 3
            val row = index / 3
            val x = layout.gridLeft + column * (layout.key + layout.gap)
            val y = layout.gridTop + row * (layout.key + layout.gap)
            val focused = !pickerClearFocused && index == pickerSelection
            val chosen = pickerMode == PickerMode.CANDIDATES && pickerDraftMask and (1 shl index) != 0
            val unavailable = pickerExclusionMode && autoMask and (1 shl index) == 0
            rounded(
                canvas, x, y, x + layout.key, y + layout.key, 18f, when {
                    focused -> mint
                    chosen -> Color.rgb(31, 74, 84)
                    else -> ink
                }
            )
            strokeRound(
                canvas, x, y, x + layout.key, y + layout.key, 18f, when {
                    focused -> cream
                    chosen -> gold
                    else -> panelLight
                }, if (focused) 5f else if (chosen) 4f else 2f
            )
            textCenter(
                canvas, "${index + 1}", x + layout.key / 2f, y + layout.key * .7f, 58f, when {
                    unavailable -> muted
                    focused -> ink
                    chosen -> gold
                    else -> cream
                }, true
            )
            if (chosen) {
                paint.color = gold
                canvas.drawCircle(x + layout.key - 18f, y + 18f, 8f, paint)
            }
        }
        if (pickerMode == PickerMode.CANDIDATES) {
            val buttonTop = layout.bottom - 92f
            val middle = (layout.left + layout.right) / 2f
            actionButton(
                canvas,
                layout.left + 34f,
                buttonTop,
                middle - 8f,
                layout.bottom - 24f,
                s(R.string.cancel),
                false,
                false
            )
            actionButton(
                canvas,
                middle + 8f,
                buttonTop,
                layout.right - 34f,
                layout.bottom - 24f,
                s(if (pickerExclusionMode) R.string.picker_save_candidates else R.string.picker_save_preselect),
                false,
                true
            )
            val footer = s(
                when {
                    pickerExclusionMode -> R.string.picker_footer_exclusion
                    pickerLimitReached -> R.string.picker_footer_limit
                    else -> R.string.picker_footer_toggle
                }
            )
            textCenter(
                canvas, footer, (layout.left + layout.right) / 2f, layout.bottom - 112f, 22f,
                if (pickerLimitReached) coral else muted
            )
        } else {
            val clearButton = layout.clearButton
            actionButton(
                canvas, clearButton.left, clearButton.top, clearButton.right, clearButton.bottom,
                s(R.string.picker_clear), pickerClearFocused, false
            )
            textCenter(
                canvas, s(R.string.picker_footer_value), (layout.left + layout.right) / 2f,
                layout.bottom - 112f, 22f, muted
            )
        }
    }

    // 结算页：完成提示、用时、新纪录，以及查看成绩/下一题/返回首页三个按钮
    private fun drawReward(canvas: Canvas) {
        val current = puzzle
        textCenter(canvas, s(R.string.reward_done), 960f, 315f, 108f, mint, true)
        val subtitle = current?.let {
            s(R.string.reward_subtitle, difficultyLabel(it.difficulty), it.id, it.rating)
        } ?: s(R.string.reward_fallback)
        textCenter(canvas, subtitle, 960f, 385f, 30f, muted)
        textCenter(canvas, formatTime(elapsedSeconds), 960f, 525f, 86f, cream)
        if (newRecord) textCenter(canvas, s(R.string.reward_new_record), 960f, 590f, 31f, gold, true)
        actionButton(canvas, 560f, 680f, 860f, 800f, s(R.string.reward_view_scores), rewardFocus == 0, false)
        actionButton(canvas, 900f, 680f, 1200f, 800f, s(R.string.game_next), rewardFocus == 1, true)
        actionButton(canvas, 1240f, 680f, 1540f, 800f, s(R.string.reward_home), rewardFocus == 2, false)
    }

    // 这里是最好成绩列表：四个难度页签 + 每条成绩的用时、题号、评分与完成时间
    private fun drawScores(canvas: Canvas) {
        text(canvas, s(R.string.best_scores), 64f, 110f, 54f, cream, true)
        text(canvas, s(R.string.scores_note), 64f, 150f, 25f, muted)
        Difficulty.entries.forEachIndexed { index, item ->
            val rect = scoreTabRect(index)
            actionButton(
                canvas, rect.left, rect.top, rect.right, rect.bottom, difficultyLabel(item),
                scoreFocus == index, scoreDifficulty == item
            )
        }
        actionButton(canvas, 1635f, 65f, 1855f, 130f, s(R.string.back), scoreFocus == 4, true)

        // 这里是最好成绩列表：每条显示名次、用时、题号、评分与完成时间
        val values = scores.entries(scoreDifficulty)
        if (values.isEmpty()) {
            textCenter(canvas, s(R.string.scores_empty), 960f, 540f, 42f, cream, true)
            textCenter(canvas, s(R.string.scores_empty_hint), 960f, 595f, 28f, muted)
        } else {
            values.forEachIndexed { index, entry ->
                val column = index / 5
                val row = index % 5
                val x = 150f + column * 850f
                val y = 300f + row * 120f
                rounded(canvas, x, y, x + 760f, y + 92f, 16f, panel)
                text(
                    canvas, "%02d".format(index + 1), x + 35f, y + 60f, 28f,
                    if (index < 3) gold else muted, true
                )
                text(canvas, formatTime(entry.seconds), x + 140f, y + 62f, 36f, cream, true)
                if (entry.hasPuzzleId) {
                    text(
                        canvas, s(R.string.scores_puzzle_id, entry.puzzleId),
                        x + 330f, y + 42f, 22f, cream
                    )
                }
                if (entry.hasRating) {
                    text(
                        canvas, s(R.string.scores_rating, entry.rating),
                        x + 330f, y + 70f, 20f, muted
                    )
                }
                if (entry.hasCompletedAt) {
                    text(
                        canvas, scoreDateFormat.format(Date(entry.completedAtMillis)),
                        x + 730f, y + 58f, 22f, muted, align = Paint.Align.RIGHT
                    )
                }
            }
        }
    }

    // ---------------------------------------------------------------- primitives

    private val clearAllRect: RectF get() = RectF(1165f, 400f, 1480f, 520f)
    private val nextPuzzleRect: RectF get() = RectF(1495f, 400f, 1824f, 520f)
    private val candidateToggleRect: RectF get() = RectF(1165f, 540f, 1824f, 624f)
    private val confirmClearCancelRect: RectF get() = RectF(485f, 588f, 904f, 710f)
    private val confirmClearConfirmRect: RectF get() = RectF(936f, 588f, 1435f, 710f)

    // 首页难度卡片样式
    private fun optionCard(
        canvas: Canvas, l: Float, t: Float, r: Float, b: Float,
        title: String, subtitle: String, selected: Boolean, focused: Boolean, saved: Boolean,
    ) {
        rounded(canvas, l, t, r, b, 24f, if (selected) Color.rgb(31, 74, 84) else ink)
        if (selected || focused) strokeRound(
            canvas,
            l,
            t,
            r,
            b,
            24f,
            if (focused) cream else mint,
            if (focused) 5f else 4f
        )
        textCenter(canvas, title, (l + r) / 2f, t + 89f, 42f, if (selected) mint else cream, true)
        textCenter(canvas, subtitle, (l + r) / 2f, t + 145f, 24f, if (saved) gold else muted)
    }

    // 通用按钮样式
    private fun actionButton(
        canvas: Canvas, l: Float, t: Float, r: Float, b: Float,
        label: String, focused: Boolean, primary: Boolean, enabled: Boolean = true,
    ) {
        val background = when {
            !enabled -> panel
            primary || focused -> mint
            else -> panelLight
        }
        rounded(canvas, l, t, r, b, 18f, background)
        if (focused) strokeRound(canvas, l, t, r, b, 18f, cream, 7f)
        val textColor = when {
            !enabled -> muted
            primary || focused -> ink
            else -> cream
        }
        textCenter(canvas, label, (l + r) / 2f, (t + b) / 2f + 14f, 36f, textColor, true)
    }

    // 绘制单行文字
    private fun text(
        canvas: Canvas, value: String, x: Float, baseline: Float, size: Float, color: Int,
        bold: Boolean = false, align: Paint.Align = Paint.Align.LEFT,
    ) {
        paint.style = Paint.Style.FILL
        paint.color = color
        paint.textSize = size
        paint.textAlign = align
        paint.typeface = Typeface.create(Typeface.SANS_SERIF, if (bold) Typeface.BOLD else Typeface.NORMAL)
        canvas.drawText(value, x, baseline, paint)
    }

    // 居中绘制文字
    private fun textCenter(
        canvas: Canvas,
        value: String,
        x: Float,
        baseline: Float,
        size: Float,
        color: Int,
        bold: Boolean = false
    ) =
        text(canvas, value, x, baseline, size, color, bold, Paint.Align.CENTER)

    // 填充圆角矩形
    private fun rounded(canvas: Canvas, l: Float, t: Float, r: Float, b: Float, radius: Float, color: Int) {
        paint.style = Paint.Style.FILL
        paint.color = color
        canvas.drawRoundRect(RectF(l, t, r, b), radius, radius, paint)
    }

    // 描边圆角矩形
    private fun strokeRound(
        canvas: Canvas,
        l: Float,
        t: Float,
        r: Float,
        b: Float,
        radius: Float,
        color: Int,
        width: Float
    ) {
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = width
        paint.color = color
        canvas.drawRoundRect(RectF(l, t, r, b), radius, radius, paint)
        paint.style = Paint.Style.FILL
    }

    // 描边矩形
    private fun strokeRect(canvas: Canvas, l: Float, t: Float, r: Float, b: Float, color: Int, width: Float) {
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = width
        paint.color = color
        canvas.drawRect(l, t, r, b, paint)
        paint.style = Paint.Style.FILL
    }

    // 点是否在矩形内（右/下边界开区间）
    private fun contains(x: Float, y: Float, l: Float, t: Float, r: Float, b: Float): Boolean =
        x >= l && x < r && y >= t && y < b

    // 屏幕坐标 → 设计坐标（与 onDraw 的缩放公式一致）
    private fun toDesignPoint(x: Float, y: Float): FloatArray {
        val scale = min(width / DESIGN_WIDTH, height / DESIGN_HEIGHT)
        if (scale <= 0f) return floatArrayOf(-1f, -1f)
        return floatArrayOf(
            (x - (width - DESIGN_WIDTH * scale) / 2f) / scale,
            (y - (height - DESIGN_HEIGHT * scale) / 2f) / scale,
        )
    }

    // 秒数格式化为 mm:ss 或 h:mm:ss
    private fun formatTime(totalSeconds: Long): String {
        val hours = totalSeconds / 3600
        val minutes = totalSeconds % 3600 / 60
        val seconds = totalSeconds % 60
        return if (hours > 0) "%d:%02d:%02d".format(hours, minutes, seconds) else "%02d:%02d".format(minutes, seconds)
    }

    private companion object {
        const val DESIGN_WIDTH = 1920f
        const val DESIGN_HEIGHT = 1080f
        const val LEVEL_KEY_LEFT = 1050f
        const val LEVEL_KEY_TOP = 230f
        const val LEVEL_KEY = 170f
        const val LEVEL_KEY_GAP = 20f
    }
}
