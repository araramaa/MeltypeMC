package net.oyasai.meltype

import net.fabricmc.api.ClientModInitializer
import net.fabricmc.fabric.api.client.message.v1.ClientSendMessageEvents
import net.fabricmc.fabric.api.client.screen.v1.ScreenEvents
import net.fabricmc.fabric.api.client.screen.v1.ScreenKeyboardEvents
import net.fabricmc.fabric.api.client.screen.v1.ScreenMouseEvents
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.components.EditBox
import net.minecraft.client.gui.screens.ChatScreen
import net.minecraft.client.gui.screens.Screen
import net.minecraft.client.gui.screens.inventory.AbstractSignEditScreen
import net.minecraft.client.gui.screens.inventory.AnvilScreen
import net.minecraft.client.gui.screens.inventory.BookEditScreen
import net.minecraft.client.input.CharacterEvent
import net.oyasai.meltype.conversion.GoogleCgiConverter
import net.oyasai.meltype.config.MeltypeConfig
import net.oyasai.meltype.engine.EnglishDetector
import net.oyasai.meltype.engine.HashSlashMessage
import net.oyasai.meltype.engine.MeltypeSession
import net.oyasai.meltype.engine.RomajiDetector
import net.oyasai.meltype.engine.ScoreEngine
import net.oyasai.meltype.engine.SlashCommandGate
import net.oyasai.meltype.gui.CompositionRenderer
import net.oyasai.meltype.gui.IndicatorLayout
import net.oyasai.meltype.gui.MeltypeConfigScreen
import org.slf4j.LoggerFactory

/**
 * Meltype MC クライアントエントリポイント
 * Fabric Screen API を使用して、マッピング非依存かつ安全・確実にキーボードイベントを処理します。
 */
object MeltypeClient : ClientModInitializer {

    private val logger = LoggerFactory.getLogger("MeltypeMC")

    /** マウスのボタンの番号（GLFW 方式。[KeyEventCompat.mouseButton] が、版の違いをそろえる） */
    private const val MOUSE_BUTTON_LEFT = 0
    private const val MOUSE_BUTTON_RIGHT = 1

    /** 辞書ファイルの場所 */
    private const val ENGLISH_DICTIONARY_RESOURCE = "/dictionaries/english-words.txt"

    lateinit var romajiDetector: RomajiDetector
        private set
    lateinit var englishDetector: EnglishDetector
        private set
    lateinit var scoreEngine: ScoreEngine
        private set
    lateinit var slashCommandGate: SlashCommandGate
        private set
    lateinit var session: MeltypeSession
        private set

    private val attachedScreens: MutableSet<Screen> = java.util.Collections.newSetFromMap(java.util.WeakHashMap())

    override fun onInitializeClient() {
        logger.info("[MeltypeMC] Initializing Meltype Japanese Input (Fabric Screen API mode)...")

        // 1. 各エンジンの初期化
        romajiDetector = RomajiDetector()
        englishDetector = EnglishDetector.loadFromResource(ENGLISH_DICTIONARY_RESOURCE)
        if (englishDetector.wordCount == 0) {
            // 辞書が読めないと、英単語がすべて日本語として変換されてしまうので、原因が分かるように記録する
            logger.warn("[MeltypeMC] English dictionary is empty or missing: $ENGLISH_DICTIONARY_RESOURCE")
        }
        scoreEngine = ScoreEngine(romajiDetector, englishDetector)
        slashCommandGate = SlashCommandGate()

        // 2. セッションの構築
        session = MeltypeSession(
            romajiDetector = romajiDetector,
            englishDetector = englishDetector,
            scoreEngine = scoreEngine,
            slashCommandGate = slashCommandGate,
            converter = GoogleCgiConverter()
        )

        // 3. Fabric Screen API のライフサイクルイベント登録
        // Fabric Screen API では init() や resize() のたびに画面インスタンス内部のイベントが破棄・再生成されるため、
        // 画面が完全に構築された AFTER_INIT のタイミングで各種ハンドラを画面インスタンスへ登録します。
        ScreenEvents.AFTER_INIT.register(ScreenEvents.AfterInit { _, screen, _, _ ->
            registerScreenHandlers(screen)
        })

        // 「#/」で始まる発言は、送信するときに先頭の「#」を外す（コマンドとして実行されず、相手に「/」から見える）
        ClientSendMessageEvents.MODIFY_CHAT.register(ClientSendMessageEvents.ModifyChat { message ->
            if (MeltypeConfig.enabled && MeltypeConfig.stripHashBeforeSlash) HashSlashMessage.strip(message) else message
        })

        logger.info("[MeltypeMC] Successfully initialized! Auto English/Japanese detection and '/' command mode are ready.")
    }

    // ---------------------------------------------------------------------------------
    // 画面へのハンドラの登録
    // ---------------------------------------------------------------------------------

    private fun registerScreenHandlers(screen: Screen) {
        if (!isTextInputActive(screen)) return

        // 同じ画面が作り直された（ウィンドウの大きさの変更、F11 の全画面の切り替えなど）ときは、
        // Fabric が、その画面のイベント（キー・文字・マウス・描画）を、すべて作り直して空にする。
        // そのため、登録は毎回やり直す。入力途中の文字や候補は、そのまま残す。
        val isNewScreen = attachedScreens.add(screen)
        if (isNewScreen) {
            logger.info("[MeltypeMC] Attaching input handlers to screen: ${screen.javaClass.simpleName}")
            session.resetForNewScreen()
        }

        registerKeyHandler(screen)
        registerMouseHandler(screen)
        registerCharHandler(screen)
        registerRenderHandler(screen)
        registerRemoveHandler(screen)
    }

    /** 特殊キー入力（Space, Enter, Backspace, Tab, 矢印キー等）のインターセプト */
    private fun registerKeyHandler(screen: Screen) {
        ScreenKeyboardEvents.allowKeyPress(screen).register(ScreenKeyboardEvents.AllowKeyPress { s, keyEvent ->
            if (!isTextInputActive(s)) return@AllowKeyPress true

            try {
                // Minecraft の版によるキー番号の違いは、KeyEventCompat で、26.2 までの番号（GLFW 方式）に揃える
                val key = KeyEventCompat.glfwKey(keyEvent)
                val modifiers = KeyEventCompat.glfwModifiers(keyEvent)
                val scancode = KeyEventCompat.scancode(keyEvent)

                // F12（修飾キーなし）は、設定画面を開く
                if (MeltypeConfig.enabled && MeltypeConfig.isOpenSettingsKey(key, modifiers)) {
                    openConfigScreen(s)
                    return@AllowKeyPress false
                }

                val handled = session.onKeyPressed(key, scancode, modifiers) { commitText ->
                    insertTextToScreen(s, commitText)
                }
                // Meltypeで処理された場合はバニラ画面の通常キー処理をキャンセル
                !handled
            } catch (e: Throwable) {
                logger.error("[MeltypeMC] Error in allowKeyPress", e)
                true // 例外時はバニラ通常処理に安全にフォールバック
            }
        })
    }

    /** マウスクリック（アイコンの左クリックでモード切り替え / 右クリックで設定画面） */
    private fun registerMouseHandler(screen: Screen) {
        ScreenMouseEvents.allowMouseClick(screen).register(ScreenMouseEvents.AllowMouseClick { s, mouseButtonEvent ->
            try {
                if (IndicatorLayout.isClicked(s, mouseButtonEvent.x(), mouseButtonEvent.y())) {
                    when (KeyEventCompat.mouseButton(mouseButtonEvent)) {
                        MOUSE_BUTTON_LEFT -> {
                            session.toggleInputMode { commitText -> insertTextToScreen(s, commitText) }
                            return@AllowMouseClick false // クリックを消費
                        }
                        MOUSE_BUTTON_RIGHT -> {
                            openConfigScreen(s)
                            return@AllowMouseClick false // クリックを消費
                        }
                    }
                }
            } catch (e: Throwable) {
                logger.error("[MeltypeMC] Error in allowMouseClick", e)
            }
            true
        })
    }

    /** 文字入力イベント（charTyped）のインターセプト */
    private fun registerCharHandler(screen: Screen) {
        ScreenKeyboardEvents.allowCharType(screen).register(ScreenKeyboardEvents.AllowCharType { s, charEvent ->
            if (!isTextInputActive(s)) return@AllowCharType true

            try {
                val codepoint = charEvent.codepoint()
                // 絵文字など、1文字（Char）に収まらない文字は、Meltype では扱わない。
                // 入力中の文字があれば先に確定して、その文字はバニラにそのまま入力してもらう
                // （Char に切り詰めると、別の文字に化けてしまうため）
                if (!Character.isBmpCodePoint(codepoint)) {
                    if (session.isComposing) session.commitCurrent { commitText -> insertTextToScreen(s, commitText) }
                    return@AllowCharType true
                }

                val c = codepoint.toChar()
                val currentText = getCurrentTextFromScreen(s)
                val handled = session.onCharTyped(c, currentText) { commitText ->
                    insertTextToScreen(s, commitText)
                }
                // Meltypeで処理された場合はバニラ画面への文字直接入力をキャンセル
                !handled
            } catch (e: Throwable) {
                logger.error("[MeltypeMC] Error in allowCharType", e)
                true // 例外時はバニラ通常処理に安全にフォールバック
            }
        })
    }

    /** 描画フェーズ（インライン候補ウィンドウ＆下線プレビュー＆モードインジケーター） */
    private fun registerRenderHandler(screen: Screen) {
        ScreenEvents.afterForeground(screen).register(ScreenEvents.AfterForeground { s, extractor, mouseX, mouseY, _ ->
            if (isTextInputActive(s)) {
                try {
                    CompositionRenderer.render(s, extractor, session, mouseX, mouseY)
                } catch (_: Throwable) {
                }
            }
        })
    }

    /** 画面を閉じた時のセッションリセット */
    private fun registerRemoveHandler(screen: Screen) {
        ScreenEvents.remove(screen).register(ScreenEvents.Remove { s ->
            try {
                attachedScreens.remove(s)
                session.resetForNewScreen()
                slashCommandGate.reset()
            } catch (_: Throwable) {
            }
        })
    }

    // ---------------------------------------------------------------------------------
    // 画面まわりの補助
    // ---------------------------------------------------------------------------------

    /** Meltype の設定画面を開く（元の画面は、設定画面を閉じたときに戻る） */
    private fun openConfigScreen(parent: Screen) {
        Minecraft.getInstance().setScreenAndShow(MeltypeConfigScreen(parent, session.learningStore))
    }

    /**
     * テキスト入力がアクティブな画面・ウィジェットであるかを安全に判定
     */
    private fun isTextInputActive(screen: Screen): Boolean {
        val className = screen.javaClass.name
        if (screen is ChatScreen || screen is AnvilScreen || screen is AbstractSignEditScreen || screen is BookEditScreen) {
            return true
        }
        if (className.contains("Chat") || className.contains("Sign") || className.contains("Anvil") || className.contains("Book")) {
            return true
        }
        val focused = screen.focused
        if (focused is EditBox && focused.isFocused && focused.visible) {
            return true
        }
        if (focused != null && focused.javaClass.name.contains("EditBox")) {
            return true
        }
        return false
    }

    /**
     * 現在の入力テキスト（スラッシュコマンド判定用）を取得
     */
    private fun getCurrentTextFromScreen(screen: Screen): String {
        try {
            val focused = screen.focused
            if (focused is EditBox) {
                return focused.value
            }
        } catch (_: Throwable) {
        }
        return ""
    }

    /**
     * 変換確定したテキストを画面の対象テキストフィールドへ直接挿入
     */
    private fun insertTextToScreen(screen: Screen, text: String) {
        try {
            if (screen is ChatScreen) {
                screen.insertText(text, false)
                return
            }
            val focused = screen.focused
            if (focused is EditBox) {
                focused.insertText(text)
                return
            }
            // 看板（AbstractSignEditScreen）や本（BookEditScreen）向けフォールバック
            // 1文字ずつ入力として渡す（2つの Char で1文字になる漢字が割れないよう、コードポイント単位で渡す）
            text.codePoints().forEach { codepoint ->
                screen.charTyped(CharacterEvent(codepoint))
            }
        } catch (e: Throwable) {
            logger.error("[MeltypeMC] Failed to insert text to screen: $text", e)
        }
    }
}
