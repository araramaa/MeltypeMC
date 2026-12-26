package net.oyasai.meltype

import net.oyasai.meltype.engine.CompoundWordSplitter
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.lwjgl.glfw.GLFW

/** チャット欄に打った文字が、別の文字に変わってしまわないことのテスト（打ってから Enter で確定した結果を見る） */
class TypedTextTest : MeltypeTestBase() {

    /** [keys] を1文字ずつ打って（空白は Space キー）、最後に Enter で確定した、入力欄の文字を返す */
    private fun type(keys: String, initial: String = ""): String {
        val session = newHybridSession(EchoConverter())
        val box = StringBuilder(initial)
        val insert: (String) -> Unit = { box.append(it) }
        for (c in keys) {
            val key = if (c == ' ') GLFW.GLFW_KEY_SPACE else GLFW.GLFW_KEY_UNKNOWN
            if (session.onKeyPressed(key, 0, 0, insert)) continue
            if (!session.onCharTyped(c, box.toString(), insert)) box.append(c)
        }
        session.onKeyPressed(GLFW.GLFW_KEY_ENTER, 0, 0, insert)
        return box.toString()
    }

    private fun assertTyped(expected: String, keys: String) = assertEquals(expected, type(keys), "打った文字: $keys")

    @Test
    fun finalNBeforePunctuationBecomesKana() {
        assertTyped("すみません。", "sumimasen.")
        assertTyped("ごはん！", "gohan!")
        assertTyped("ほん？", "hon?")
        assertTyped("すみません。ごはん", "sumimasen.gohan")
        assertTyped("漢[すみません。]", "sumimasen. ") // Space で変換しても、英語とみなさない
    }

    @Test
    fun finalNInCompoundBecomesKana() {
        assertTyped("diamondのごはん", "diamondnogohan")
        assertTyped("diamond漢[のごはん]", "diamondnogohan ")
    }

    @Test
    fun minusStaysHalfWidth() {
        assertTyped("-64", "-64")
        assertTyped("100 -64 200", "100 -64 200")
        assertTyped("1-2", "1-2")
        assertEquals("座標-64", type("-64", initial = "座標"))
        // 長音は、これまでどおり
        assertTyped("らーめん", "ra-men")
        assertEquals("すごー", type("-", initial = "すご"))
    }

    @Test
    fun upperCaseShortWordsStayEnglish() {
        for (word in listOf("OK", "Ok", "NO", "GO", "AI", "I", "TNT", "TEN")) assertTyped(word, word)
        assertTyped("OK。わかった", "OK.wakatta")
        assertTyped("の", "no")
    }

    @Test
    fun periodInEnglishStaysHalfWidth() {
        for (text in listOf("github.com", "play.hypixel.net", "mc.oyasai.net", "hello.", "hello!")) assertTyped(text, text)
        assertTyped("github.com ", "github.com ")
        assertTyped("きょう。", "kyou.")
    }

    @Test
    fun slashAfterTypingIsNotCommand() {
        assertTyped("はい/いいえ", "hai/iie")
        assertTyped("/tp hai", "/tp hai") // 先頭の「/」は、これまでどおりコマンド
    }

    @Test
    fun englishWordsAreNeverSplit() {
        assertTyped("together ", "together ")
        assertTyped("nothing", "nothing")

        val splitter = CompoundWordSplitter(englishDetector, romajiDetector)
        val words = javaClass.getResourceAsStream("/dictionaries/english-words.txt")!!.bufferedReader().readLines()
            .map { it.trim() }.filter { it.isNotEmpty() && !it.startsWith("#") }
        val split = words.filter { splitter.splitSentence(it) != null || splitter.split(it) != null }
        assertTrue(split.isEmpty(), "分割された英単語: ${split.take(10)}")
        // 英単語＋日本語は、これまでどおり分ける
        assertTyped("diamondをさがそう", "diamondwosagasou")
    }

    @Test
    fun commonJapaneseWordsArePreferredOverEnglish() {
        assertTyped("漢[まで]", "made ")
        assertTyped("漢[きて]", "kite ")
        assertTyped("漢[みて]", "mite ")
        assertTyped("漢[けん]", "ken ")
        assertTyped("まって", "matte")
        // 英語としてよく使う語は、英語のまま
        for (word in listOf("name", "game", "time", "home", "more")) assertTyped("$word ", "$word ")
    }
}
