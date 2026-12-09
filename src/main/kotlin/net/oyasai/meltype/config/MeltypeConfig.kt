package net.oyasai.meltype.config

import net.oyasai.meltype.MeltypeFiles
import net.oyasai.meltype.engine.InputMode
import org.lwjgl.glfw.GLFW
import java.io.File
import java.nio.charset.StandardCharsets
import java.util.Properties

/**
 * Meltype MC の設定クラス
 * 読みやすく、直しやすく、安全に設定を管理・永続化します。
 * .minecraft/config/meltype/config.properties に保存されます。
 *
 * 設定ファイルを手で書き換えたり、古い版のファイルが残っていたりしても、
 * おかしな値は読み込まず、範囲の中の値に直して使う。
 */
object MeltypeConfig {

    // ---------------------------------------------------------------------------------
    // 値の範囲
    // ---------------------------------------------------------------------------------

    /** 変換候補の表示数として選べる値（数字キー 1〜9 で選べる数。生英字・ひらがなを残すため、7 未満にはしない） */
    const val MIN_CANDIDATES = 7
    const val MAX_CANDIDATES = 9

    /** 日本語判定のしきい値の範囲 */
    const val MIN_JAPANESE_THRESHOLD = 1
    const val MAX_JAPANESE_THRESHOLD = 4

    /** 切り替えキーが未設定のときの値 */
    const val NO_KEY = -1

    /** 切り替えキーの判定に使う修飾キー（Shift / Ctrl / Alt） */
    const val TOGGLE_MODIFIER_MASK: Int = GLFW.GLFW_MOD_SHIFT or GLFW.GLFW_MOD_CONTROL or GLFW.GLFW_MOD_ALT

    // ---------------------------------------------------------------------------------
    // 設定値
    // （変換結果を受け取る別スレッドからも読むので、@Volatile を付けてある）
    // ---------------------------------------------------------------------------------

    /** Meltype 日本語入力の有効/無効 */
    @Volatile var enabled: Boolean = true

    /** スラッシュ ('/') 入力時に自動でコマンド入力モード（IMEバイパス）にするか */
    @Volatile var autoCommandModeOnSlash: Boolean = true

    /** 日本語と判定するスコアのしきい値 (Meltype Core 準拠: デフォルト 2) */
    @Volatile var japaneseThreshold: Int = 2

    /** Google CGI API を使った高精度かな漢字変換を使用するか */
    @Volatile var useGoogleCgi: Boolean = true

    /** 変換候補の最大表示数 ([MIN_CANDIDATES] または [MAX_CANDIDATES]) */
    @Volatile var maxCandidates: Int = MIN_CANDIDATES

    /** チャット画面等を開いた際の初期入力モード（デフォルト: HYBRID = 半角全角キー不要でそのまま日本語/英語自動判別） */
    @Volatile var initialInputMode: InputMode = InputMode.HYBRID

    /** 前回の入力モードを画面を跨いで記憶・固定するか（true: 一度切り替えたら次に押すまでモードを固定） */
    @Volatile var rememberLastInputMode: Boolean = true

    /** 画面上にモード切替アイコンボタン（[ A ] / [あ/A]）を表示するか */
    @Volatile var showModeIndicator: Boolean = true

    /** 変換学習機能（よく使う単語を記憶して最上位に表示）を有効にするか */
    @Volatile var learningEnabled: Boolean = true

    /** 「#/」で始まる発言を送るとき、先頭の「#」を外して、相手に「/」から見えるようにするか */
    @Volatile var stripHashBeforeSlash: Boolean = true

    /** 入力モード切り替えキーの GLFW キーコード（[NO_KEY]: 未設定） */
    @Volatile var toggleKeyCode: Int = NO_KEY

    /** 入力モード切り替えキーと同時に押す修飾キー（GLFW_MOD_SHIFT / CONTROL / ALT の組み合わせ） */
    @Volatile var toggleKeyModifiers: Int = 0

    init {
        load()
    }

    // ---------------------------------------------------------------------------------
    // キーの判定
    // ---------------------------------------------------------------------------------

    /** 切り替えキーとして登録できるキーか（通常の文字入力・Enter・Backspace 等を奪わないための制限） */
    fun isAllowedToggleKey(keyCode: Int, modifiers: Int): Boolean {
        val hasCtrlOrAlt = (modifiers and (GLFW.GLFW_MOD_CONTROL or GLFW.GLFW_MOD_ALT)) != 0
        if (isOpenSettingsKey(keyCode, modifiers)) return false // F12 は設定画面を開くキーなので、切り替えには使えない
        return when (keyCode) {
            GLFW.GLFW_KEY_ESCAPE, GLFW.GLFW_KEY_ENTER, GLFW.GLFW_KEY_TAB, GLFW.GLFW_KEY_BACKSPACE,
            GLFW.GLFW_KEY_LEFT, GLFW.GLFW_KEY_RIGHT, GLFW.GLFW_KEY_UP, GLFW.GLFW_KEY_DOWN -> false
            // 文字・数字・記号キー（GLFW 32〜96）は Ctrl / Alt との組み合わせのみ許可
            in GLFW.GLFW_KEY_SPACE..GLFW.GLFW_KEY_GRAVE_ACCENT -> hasCtrlOrAlt
            // 修飾キー単体（Shift / Ctrl / Alt / Super）は登録不可
            in GLFW.GLFW_KEY_LEFT_SHIFT..GLFW.GLFW_KEY_RIGHT_SUPER -> false
            else -> keyCode >= 0
        }
    }

    /** 設定画面を開くキーか（F12。Shift+F12 は「～」、Ctrl/Alt との組み合わせは対象外） */
    fun isOpenSettingsKey(keyCode: Int, modifiers: Int): Boolean =
        keyCode == GLFW.GLFW_KEY_F12 && (modifiers and TOGGLE_MODIFIER_MASK) == 0

    /** 押されたキーが登録済みの切り替えキーと一致するか */
    fun isToggleKey(keyCode: Int, modifiers: Int): Boolean {
        return toggleKeyCode >= 0 && keyCode == toggleKeyCode &&
            (modifiers and TOGGLE_MODIFIER_MASK) == toggleKeyModifiers
    }

    // ---------------------------------------------------------------------------------
    // 保存と読み込み
    // ---------------------------------------------------------------------------------

    /** 設定ファイルの中の、項目の名前 */
    private object Keys {
        const val ENABLED = "enabled"
        const val MAX_CANDIDATES = "maxCandidates"
        const val INITIAL_INPUT_MODE = "initialInputMode"
        const val REMEMBER_LAST_INPUT_MODE = "rememberLastInputMode"
        const val SHOW_MODE_INDICATOR = "showModeIndicator"
        const val AUTO_COMMAND_MODE_ON_SLASH = "autoCommandModeOnSlash"
        const val LEARNING_ENABLED = "learningEnabled"
        const val JAPANESE_THRESHOLD = "japaneseThreshold"
        const val USE_GOOGLE_CGI = "useGoogleCgi"
        const val STRIP_HASH_BEFORE_SLASH = "stripHashBeforeSlash"
        const val TOGGLE_KEY_CODE = "toggleKeyCode"
        const val TOGGLE_KEY_MODIFIERS = "toggleKeyModifiers"
    }

    /**
     * 設定ファイルの取得
     */
    fun getConfigFile(): File =
        MeltypeFiles.configFile("config.properties", fallback = File("config/meltype/config.properties"))

    /**
     * 設定ファイルからの読み込み。
     * ファイルにない項目、読めない値は、今の値のままにする。範囲の外の値は、範囲の中に直す。
     */
    fun load(file: File = getConfigFile()) {
        if (!file.exists()) return

        try {
            val props = Properties()
            file.reader(StandardCharsets.UTF_8).use { props.load(it) }

            props.boolean(Keys.ENABLED)?.let { enabled = it }
            props.int(Keys.MAX_CANDIDATES)?.let { maxCandidates = if (it >= MAX_CANDIDATES) MAX_CANDIDATES else MIN_CANDIDATES }
            props.getProperty(Keys.INITIAL_INPUT_MODE)?.let {
                initialInputMode = if (it.equals("HYBRID", ignoreCase = true)) InputMode.HYBRID else InputMode.DIRECT
            }
            props.boolean(Keys.REMEMBER_LAST_INPUT_MODE)?.let { rememberLastInputMode = it }
            props.boolean(Keys.SHOW_MODE_INDICATOR)?.let { showModeIndicator = it }
            props.boolean(Keys.AUTO_COMMAND_MODE_ON_SLASH)?.let { autoCommandModeOnSlash = it }
            props.boolean(Keys.LEARNING_ENABLED)?.let { learningEnabled = it }
            props.int(Keys.JAPANESE_THRESHOLD)?.let {
                japaneseThreshold = it.coerceIn(MIN_JAPANESE_THRESHOLD, MAX_JAPANESE_THRESHOLD)
            }
            props.boolean(Keys.USE_GOOGLE_CGI)?.let { useGoogleCgi = it }
            props.boolean(Keys.STRIP_HASH_BEFORE_SLASH)?.let { stripHashBeforeSlash = it }
            loadToggleKey(props)
        } catch (_: Throwable) {
            // 読めない設定ファイルは無視して、今の値（初期設定）のまま使う
        }
    }

    /**
     * 切り替えキーを読み込む。
     * 登録できないキー（Enter や文字キー単体、設定画面を開く F12 など）が書かれていたら、未設定に戻す。
     * 古い版で登録したキーや、手で書き換えた値が、入力を奪ってしまわないようにするため。
     */
    private fun loadToggleKey(props: Properties) {
        val code = props.int(Keys.TOGGLE_KEY_CODE) ?: return
        val modifiers = (props.int(Keys.TOGGLE_KEY_MODIFIERS) ?: 0) and TOGGLE_MODIFIER_MASK
        if (code >= 0 && isAllowedToggleKey(code, modifiers)) {
            toggleKeyCode = code
            toggleKeyModifiers = modifiers
        } else {
            toggleKeyCode = NO_KEY
            toggleKeyModifiers = 0
        }
    }

    private fun Properties.boolean(key: String): Boolean? = getProperty(key)?.trim()?.toBooleanStrictOrNull()

    private fun Properties.int(key: String): Int? = getProperty(key)?.trim()?.toIntOrNull()

    /**
     * 設定ファイルへの同期保存
     */
    fun save(file: File = getConfigFile()) {
        try {
            file.parentFile?.mkdirs()
            val props = Properties()
            props.setProperty(Keys.ENABLED, enabled.toString())
            props.setProperty(Keys.MAX_CANDIDATES, maxCandidates.toString())
            props.setProperty(Keys.INITIAL_INPUT_MODE, initialInputMode.name)
            props.setProperty(Keys.REMEMBER_LAST_INPUT_MODE, rememberLastInputMode.toString())
            props.setProperty(Keys.SHOW_MODE_INDICATOR, showModeIndicator.toString())
            props.setProperty(Keys.AUTO_COMMAND_MODE_ON_SLASH, autoCommandModeOnSlash.toString())
            props.setProperty(Keys.LEARNING_ENABLED, learningEnabled.toString())
            props.setProperty(Keys.JAPANESE_THRESHOLD, japaneseThreshold.toString())
            props.setProperty(Keys.USE_GOOGLE_CGI, useGoogleCgi.toString())
            props.setProperty(Keys.STRIP_HASH_BEFORE_SLASH, stripHashBeforeSlash.toString())
            props.setProperty(Keys.TOGGLE_KEY_CODE, toggleKeyCode.toString())
            props.setProperty(Keys.TOGGLE_KEY_MODIFIERS, toggleKeyModifiers.toString())

            file.writer(StandardCharsets.UTF_8).use {
                props.store(it, "Meltype MC Configuration")
            }
        } catch (_: Throwable) {
            // 保存できなくても、ゲームは止めない（次に設定を変えたときに、もう一度保存を試みる）
        }
    }

    /**
     * 有効/無効を切り替えるトグル関数
     * @return 切り替え後の状態
     */
    fun toggleEnabled(): Boolean {
        enabled = !enabled
        save()
        return enabled
    }
}
