# AGENTS.md — 数独（题库版）

> 面向 Android TV / 横屏设备的离线九宫数独。题目来自公有领域的 Sudoku Exchange Puzzle Bank。

## 1. 系统概述

- 技术栈：Kotlin、Android 原生 `View` + `Canvas`、`SharedPreferences`、Gradle（AGP 8.7.3 / Kotlin 2.0.21）；
  `minSdk 19`（Android 4.4），主题按 `values`（Holo）/ `values-v21`（Material）/ `values-v31` 分段。
- 刻意不使用 Compose：目标电视上原生 View 的首键响应更稳定。
- 只有一个 Activity（`MainActivity`），所有页面由 `SudokuGameView` 自绘并共用一套 1920×1080 设计坐标。
- 不联网、不登录、无广告；音效只用内置本地资源，成绩与进度只存本地。

## 2. 目录导航

| 路径 | 职责 |
|---|---|
| `app/src/main/java/com/zcc/sudokutv/MainActivity.kt` | 承载视图、转发按键、暂停/恢复 |
| `app/src/main/java/com/zcc/sudokutv/SudokuGameView.kt` | 页面状态机（首页/关卡选择/做题/结算/排行榜）、绘制、触摸与遥控器 |
| `app/src/main/java/com/zcc/sudokutv/input/GamepadInput.kt` | 手柄按键/摇杆 → 现有键码（AB 确定、XY 菜单、方向键） |
| `app/src/main/java/com/zcc/sudokutv/audio/SoundEffects.kt` | 内置音效（填数、关卡输入、完成胜利），`SoundPool`/`MediaPlayer` 容错加载 |
| `app/src/main/java/com/zcc/sudokutv/model/Puzzle.kt` | `Difficulty`、`Puzzle`、棋盘常量（9×9，3×3 宫） |
| `app/src/main/java/com/zcc/sudokutv/model/SudokuRules.kt` | 完整盘面校验与冲突格定位 |
| `app/src/main/java/com/zcc/sudokutv/model/GameProgress.kt` | 单局存档编解码（v2，兼容 v1） |
| `app/src/main/java/com/zcc/sudokutv/model/AppLanguage.kt` | 可选界面语言（简体/繁体/英文）及其 Locale |
| `app/src/main/java/com/zcc/sudokutv/data/PuzzleCodec.kt` | 42 字节题库记录解码 |
| `app/src/main/java/com/zcc/sudokutv/data/PuzzleBank.kt` | `AssetManager.openFd` 随机读取题库 |
| `app/src/main/java/com/zcc/sudokutv/data/ScoreRepository.kt` | 每个难度最快 10 次成绩（含完成时间戳、题号与题目评分，兼容旧版缺字段记录） |
| `app/src/main/java/com/zcc/sudokutv/data/ProgressRepository.kt` | 每个难度一局未完成存档 + `latest` 指针 |
| `app/src/main/java/com/zcc/sudokutv/data/SettingsRepository.kt` | 本地设置：界面语言与白天/夜晚主题 |
| `app/src/main/res/values/strings.xml` | 简体中文文案（默认资源） |
| `app/src/main/res/values-zh-rTW/strings.xml` | 繁体中文文案 |
| `app/src/main/res/values-en/strings.xml` | 英文文案 |
| `app/src/main/res/drawable-nodpi/icon_{set,language,mode_light,mode_dark}.png` | 设置/语言/白天/夜晚图标 |
| `app/src/main/assets/bank/*.bin` | 固定题库二进制，**随仓库提交**（每难度前 20000 题，各 840,000 字节，共约 3.2 MiB），不再提供生成流程 |
| `app/src/test/java/com/zcc/sudokutv/` | JVM 测试（规则、编解码、成绩/存档、题库回读） |
| `app/build.gradle.kts` | `verifyPuzzleBank`（preBuild 检查资产）、`noCompress`、R8 |
| `PLAN.md` | 阶段计划与实施进度 |

## 3. 核心业务场景

- **打开应用**：`MainActivity.onCreate` → `SudokuGameView.requestFocus` → `Page.HOME`。
- **首页选择难度**：`activateHome` → 该难度有存档则 `startSaved`，否则 `startRandom`。
  - `startRandom` → `PuzzleBank.randomId` → `PuzzleBank.read` → `beginGame`。
  - `startSaved` → `ProgressRepository.load` → 用存档中的题号重新读题面；题面/填写不一致则丢弃并随机开题。
- **关卡选择**：`Page.LEVEL_SELECT` → `levelInput` + 自绘 3×4 键盘 → `confirmLevelInput`
  → 范围 `1..count` 校验 → `beginGame`。
- **填数**：`handleGameKey`/`handleGameTap` → `openValuePicker` → `enterValue`。
  - 填满 81 格后 `Puzzle.isValidCompletion` 判定：通过则 `finishGame`，否则 `SudokuRules.conflictingCells` 标红。
- **预选数字**：遥控器菜单键（空格）或长按空格 → `openCandidatePicker` → 每格最多 4 个。
- **清除填写**：右侧按钮 → `clearAllEntries`（恢复题面、清空预选与错误，保留计时与焦点）。
- **候选数显示**：右侧开关 → `toggleCandidates`，开启后每帧按当前填写实时计算并绘制空格候选数
  （行/列/宫排除）；已有手工预选的格子保持原样，自动候选数只补没有手工预选的空格。
  在自动候选模式下编辑某格候选时，取消勾选记为该格的「排除」，其余候选继续实时刷新，被排除的数字不再出现。
- **候选数高亮**：焦点落在已填数字（含题面数字）上时，所有空格候选中等于该数字的小数字加深色底；
  切换焦点后按当前数字实时刷新。
- **音效**：游戏内确认填入数字播放 `raw/double_click`；关卡选择输入题号播放 `raw/mouse_click_1`；
  正确完成一局播放 `raw/victory_winning`。
- **下一题**：右侧按钮或结算页 → `nextPuzzle`（同难度、排除当前题、计时归零、覆盖该难度槽位）。
- **结算**：`finishGame` → 清除该难度存档 → `ScoreRepository.record` → `Page.REWARD`。
- **排行榜**：`Page.SCORES` → 四个难度页签 → 最快 10 次，每条显示用时、题号、评分与完成日期时间（旧版无时间戳/题号/评分的记录不显示对应项）。
- **设置（语言 / 主题 / 清除记录）**：首页右上角齿轮（`homeFocus == 7`）→ 设置浮层，含「语言」「主题」「清除记录」三项。
  - 清除记录：二次确认后清空 `sudoku_scores` 中所有难度的最好成绩（不影响未完成存档）。
  - 语言：选择 简体中文 / 繁體中文 / English → 用 `AppLanguage.locale` 重建 `Resources` 取本地化文案，
    立即生效并存入 `SettingsRepository`（默认简体中文）。
  - 主题：白天/夜晚切换；夜晚模式把棋盘白格改为深色、数字改浅色；默认白天。
- **退出应用**：首页返回键 → 退出确认框 → `MainActivity.finishAffinity`。

## 4. 固定约束

- 棋盘固定 9×9、3×3 宫；不要重新引入四宫/六宫或 24 点。
- 布局以 1920×1080 设计坐标等比居中缩放（`onDraw` 与 `toDesignPoint` 必须使用同一公式）。
- 数字面板：3×3、默认聚焦 5、底部「清除」；预选面板复用同一网格。
- 手柄映射：`A/B → KEYCODE_ENTER`，`X/Y → KEYCODE_MENU`，十字键/左摇杆 → `KEYCODE_DPAD_*`；
  只在按下边沿触发，忽略 `repeatCount > 0`，同一动作 80 ms 内去重。
- 判断手柄来源必须用 `(source and SOURCE_GAMEPAD) == SOURCE_GAMEPAD`，不能用 `!= 0`
  （`SOURCE_DPAD` 与 `SOURCE_GAMEPAD` 共享类别位，会误判）。
- 遥控器拓扑：棋盘最右列按右进入右侧按钮区，按钮区上下切换「清除填写 / 下一题 / 候选数」
  三个按钮、确定执行，左方向键回棋盘；其余按键保持与 `sudoku-assistant-tv` 的九宫一致。
- 校验时机：只在最后一个空格填满后校验，不做逐格即时判错；题库保证唯一解，因此不需要保存答案。
- 计时：`SystemClock.elapsedRealtime()`，离开游戏时累计毫秒并暂停，恢复后接续。
- 存档：**每个难度一个槽位**，只存题号、填写、手工预选、自动候选排除、焦点、累计毫秒；恢复时重新读题面并校验题面格一致。
- 成绩记录：`SharedPreferences` 的 `sudoku_scores`，每条格式 `秒数@完成时刻@题号@评分`（字段向后追加，旧格式缺失项视为未知、界面不显示）。
- 界面文案统一走 string 资源（`values` 简体 / `values-zh-rTW` 繁体 / `values-en` 英文），绘制代码里不要写死中文。
- 语言与主题存 `SettingsRepository`（`sudoku_settings`），切换即时生效；主题只影响棋盘配色，不改页面结构。
- 题库格式：每记录 42 字节 = 81 格 × 4bit + 1 字节评分（评分 × 10）。记录下标 = 题号 − 1；
  题号是单个难度文件内的行号。
- 题库资产必须 `noCompress`，否则 `AssetManager.openFd` 无法随机定位；读取时一次只读 42 字节。
- 题库是**固定数据**，不新增、不替换；不要重新引入题库生成流程或外部题库依赖。
- 每个难度只保留源题库前 20000 题，题号范围固定 `1..20000`；只能按连续前缀裁剪（`openFd` 按 `id-1` 偏移定位，
  不能抽样）。若要补回高分题，只能追加到文件末尾。
- 题库资产必须随仓库提交，缺失时 `verifyPuzzleBank` 会在构建前报错。
- 发布使用 Release APK + 覆盖安装；不要卸载或清数据。
- 运行时不得新增网络、账号、广告或外部音频依赖；音效仅使用 `res/raw` 内置资源。

## 5. 构建与验证

```bash
./gradlew :app:testDebugUnitTest :app:lintRelease :app:assembleRelease
```

真机/模拟器建议检查：启动首键响应、棋盘四向移动、面板填数与清除、预选四角、
右侧三个按钮（含候选数开关实时刷新）、关卡选择输入合法/非法题号、填满自动校验、音效、返回首页后再继续。

## 6. 维护规则

- 修改模型、数据格式、遥控器映射或页面流程后，同步更新本文件与 `PLAN.md` 的进度。
- 新增或修改界面文案时，必须同时更新 `values` / `values-zh-rTW` / `values-en` 三套 `strings.xml`。
- 题库记录格式若变化，必须同时更新 `PuzzleCodec`、`BankAssetTest`、`README.md` 与 `.bin` 资产。
- 不要提交 `local.properties`、`captures/` 下的截图。
