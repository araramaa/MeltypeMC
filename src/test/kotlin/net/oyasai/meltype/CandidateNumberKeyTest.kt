package net.oyasai.meltype

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.lwjgl.glfw.GLFW

/** 数字キー（1〜9）が、「候補の番号選び」になる場面と、「数字の入力」になる場面のテスト */
class CandidateNumberKeyTest : MeltypeTestBase() {

    private fun typeAndConvert(committed: MutableList<String>): net.oyasai.meltype.engine.MeltypeSession {
        val session = newHybridSession(EchoConverter())
        val insert: (String) -> Unit = { committed.add(it) }
        "kyou".forEach { session.onCharTyped(it, "", insert) }
        session.onKeyPressed(GLFW.GLFW_KEY_SPACE, 0, 0, insert) // 変換して、候補を出す
        return session
    }

    /** 変換してから、Space をもう1回押して、候補を選び始めた状態にする */
    private fun typeAndStartChoosing(committed: MutableList<String>): net.oyasai.meltype.engine.MeltypeSession {
        val session = typeAndConvert(committed)
        session.onKeyPressed(GLFW.GLFW_KEY_SPACE, 0, 0) { committed.add(it) }
        return session
    }

    @Test
    fun digitRightAfterConversionIsTypedAsDigit() {
        val committed = mutableListOf<String>()
        val insert: (String) -> Unit = { committed.add(it) }
        val session = typeAndConvert(committed)
        val firstCandidate = session.candidates.first()

        // キーは消費せず、続けて届く文字で、変換を確定してから数字を入れる
        assertFalse(session.onKeyPressed(GLFW.GLFW_KEY_2, 0, 0, insert))
        assertTrue(session.onCharTyped('2', "", insert))
        assertEquals(listOf(firstCandidate, "2"), committed)

        // 続く数字は、普通の入力（バニラに任せる）
        assertFalse(session.onKeyPressed(GLFW.GLFW_KEY_0, 0, 0, insert))
        assertFalse(session.onCharTyped('0', "", insert))
    }

    @Test
    fun digitSelectsCandidateAfterMovingWithArrowOrTab() {
        for (key in listOf(GLFW.GLFW_KEY_DOWN, GLFW.GLFW_KEY_UP, GLFW.GLFW_KEY_TAB, GLFW.GLFW_KEY_RIGHT)) {
            val committed = mutableListOf<String>()
            val insert: (String) -> Unit = { committed.add(it) }
            val session = typeAndConvert(committed)

            session.onKeyPressed(key, 0, 0, insert)
            assertTrue(session.onKeyPressed(GLFW.GLFW_KEY_1, 0, 0, insert), "key=$key")
            assertFalse(session.isComposing)
        }
    }

    @Test
    fun shiftWithDigitNeverSelectsCandidate() {
        val committed = mutableListOf<String>()
        val insert: (String) -> Unit = { committed.add(it) }
        val session = typeAndStartChoosing(committed)

        // Shift+数字は記号の入力なので、候補の番号選びにしない
        assertFalse(session.onKeyPressed(GLFW.GLFW_KEY_3, 0, GLFW.GLFW_MOD_SHIFT, insert))
        assertTrue(session.onCharTyped('#', "", insert))
        assertEquals("#", committed.last())
    }

    @Test
    fun nextConversionStartsWithoutChoosing() {
        val committed = mutableListOf<String>()
        val insert: (String) -> Unit = { committed.add(it) }
        val session = typeAndStartChoosing(committed)
        session.onKeyPressed(GLFW.GLFW_KEY_ENTER, 0, 0, insert)

        "kyou".forEach { session.onCharTyped(it, "", insert) }
        session.onKeyPressed(GLFW.GLFW_KEY_SPACE, 0, 0, insert)
        assertFalse(session.onKeyPressed(GLFW.GLFW_KEY_2, 0, 0, insert))
    }

    @Test
    fun digitCharAfterSelectingCandidateIsDiscardedOnce() {
        val committed = mutableListOf<String>()
        val insert: (String) -> Unit = { committed.add(it) }
        val session = typeAndStartChoosing(committed)

        assertTrue(session.onKeyPressed(GLFW.GLFW_KEY_2, 0, 0, insert)) // 2番目の候補を選んで確定
        assertEquals(1, committed.size)

        // 続けて文字としても「2」が届く。MOD が消費して、チャット欄に入れさせない
        assertTrue(session.onCharTyped('2', "", insert))
        assertEquals(1, committed.size)

        // その1回だけ。次の「2」は、普通の入力（バニラに任せる）
        assertFalse(session.onCharTyped('2', "", insert))
    }

    @Test
    fun skipIsClearedWhenAnotherKeyIsPressedFirst() {
        val committed = mutableListOf<String>()
        val insert: (String) -> Unit = { committed.add(it) }
        val session = typeAndStartChoosing(committed)

        session.onKeyPressed(GLFW.GLFW_KEY_1, 0, 0, insert)
        // 数字の文字が届かないまま、別のキーが押されたら、記憶は消える
        session.onKeyPressed(GLFW.GLFW_KEY_A, 0, 0, insert)
        assertFalse(session.onCharTyped('1', "", insert))
    }

    @Test
    fun onlyTheSelectedDigitIsDiscarded() {
        val committed = mutableListOf<String>()
        val insert: (String) -> Unit = { committed.add(it) }
        val session = typeAndStartChoosing(committed)

        session.onKeyPressed(GLFW.GLFW_KEY_3, 0, 0, insert)
        // 違う数字が届いたら、捨てない
        assertFalse(session.onCharTyped('5', "", insert))
    }
}
