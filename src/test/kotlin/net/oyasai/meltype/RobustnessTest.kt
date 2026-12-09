package net.oyasai.meltype

import net.oyasai.meltype.config.MeltypeConfig
import net.oyasai.meltype.conversion.ConversionLearningStore
import net.oyasai.meltype.engine.AmbiguousWords
import net.oyasai.meltype.engine.CompoundWordSplitter
import net.oyasai.meltype.engine.hiraganaToKatakana
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.lwjgl.glfw.GLFW
import java.io.File

/** 壊れた設定ファイル・学習ファイルを読んでも、おかしな状態にならないことのテスト */
class RobustnessTest : MeltypeTestBase() {

    /** 設定ファイルの中身を [lines] にして読み込み、[check] を実行する。終わったら、設定を元に戻す */
    private fun withConfigFile(vararg lines: String, check: () -> Unit) {
        val backup = File.createTempFile("meltype_config_backup", ".properties")
        val broken = File.createTempFile("meltype_config_broken", ".properties")
        try {
            MeltypeConfig.save(backup)
            broken.writeText(lines.joinToString("\n"), Charsets.UTF_8)
            MeltypeConfig.load(broken)
            check()
        } finally {
            MeltypeConfig.load(backup)
            backup.delete()
            broken.delete()
        }
    }

    @Test
    fun thresholdOutOfRangeIsClamped() {
        withConfigFile("japaneseThreshold=100") {
            assertEquals(MeltypeConfig.MAX_JAPANESE_THRESHOLD, MeltypeConfig.japaneseThreshold)
        }
        withConfigFile("japaneseThreshold=-5") {
            assertEquals(MeltypeConfig.MIN_JAPANESE_THRESHOLD, MeltypeConfig.japaneseThreshold)
        }
    }

    @Test
    fun candidatesCountIsAlwaysSevenOrNine() {
        withConfigFile("maxCandidates=3") { assertEquals(7, MeltypeConfig.maxCandidates) }
        withConfigFile("maxCandidates=50") { assertEquals(9, MeltypeConfig.maxCandidates) }
    }

    @Test
    fun toggleKeyThatCannotBeRegisteredIsNotLoaded() {
        // Enter や文字キー単体は、入力を奪うので読み込まない
        withConfigFile("toggleKeyCode=${GLFW.GLFW_KEY_ENTER}", "toggleKeyModifiers=0") {
            assertEquals(MeltypeConfig.NO_KEY, MeltypeConfig.toggleKeyCode)
        }
        withConfigFile("toggleKeyCode=${GLFW.GLFW_KEY_A}", "toggleKeyModifiers=0") {
            assertEquals(MeltypeConfig.NO_KEY, MeltypeConfig.toggleKeyCode)
        }
        // 古い版で登録した F12（今は設定画面を開くキー）も、未設定に戻す
        withConfigFile("toggleKeyCode=${GLFW.GLFW_KEY_F12}", "toggleKeyModifiers=0") {
            assertEquals(MeltypeConfig.NO_KEY, MeltypeConfig.toggleKeyCode)
        }
        // 登録できるキーは、そのまま読み込む
        withConfigFile("toggleKeyCode=${GLFW.GLFW_KEY_J}", "toggleKeyModifiers=${GLFW.GLFW_MOD_CONTROL}") {
            assertEquals(GLFW.GLFW_KEY_J, MeltypeConfig.toggleKeyCode)
            assertEquals(GLFW.GLFW_MOD_CONTROL, MeltypeConfig.toggleKeyModifiers)
        }
    }

    @Test
    fun unreadableValuesKeepCurrentSettings() {
        val before = MeltypeConfig.showModeIndicator
        withConfigFile("showModeIndicator=maybe", "japaneseThreshold=abc", "これは設定ではない行") {
            assertEquals(before, MeltypeConfig.showModeIndicator)
            assertTrue(MeltypeConfig.japaneseThreshold in MeltypeConfig.MIN_JAPANESE_THRESHOLD..MeltypeConfig.MAX_JAPANESE_THRESHOLD)
        }
    }

    @Test
    fun brokenLearningFileLinesAreSkipped() {
        val file = File.createTempFile("meltype_learning_broken", ".txt").also { it.deleteOnExit() }
        file.writeText(
            listOf(
                "# 説明の行",
                "たいや\t鯛焼き\t3\t1000",
                "タブがない行",
                "\t候補だけ\t1\t1000",          // 読みが空
                "よみだけ\t",                   // 候補が空
                "かうんと\t回数が変\tabc\txyz", // 回数・時刻が読めない（1回として読む）
                "まいなす\tマイナス\t-9\t1000"   // 回数がマイナス（1回として読む）
            ).joinToString("\n"),
            Charsets.UTF_8
        )

        val store = ConversionLearningStore(file)
        assertEquals(listOf("鯛焼き"), store.getLearnedCandidates("たいや"))
        assertEquals(listOf("回数が変"), store.getLearnedCandidates("かうんと"))
        assertEquals(listOf("マイナス"), store.getLearnedCandidates("まいなす"))
        assertTrue(store.getLearnedCandidates("よみだけ").isEmpty())
        assertTrue(store.getLearnedCandidates("").isEmpty())
    }

    @Test
    fun savingLearningDataLeavesNoTemporaryFiles() {
        val dir = java.nio.file.Files.createTempDirectory("meltype_learning_dir").toFile()
        try {
            val file = File(dir, "learned_words.txt")
            val store = ConversionLearningStore(file)
            store.recordSelection("たいや", "鯛焼き")
            store.save()
            store.save()

            assertEquals(listOf("learned_words.txt"), dir.list()?.sorted())
            assertEquals(listOf("鯛焼き"), ConversionLearningStore(file).getLearnedCandidates("たいや"))
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun dailyJapaneseWordsAreNeverSplitAsEnglish() {
        // 日本語として扱う語は、英日判定と、英単語の切り出しの両方で、同じ一覧を使う
        assertTrue(AmbiguousWords.excludedFromSplit.containsAll(AmbiguousWords.japaneseDailyWords))
        assertTrue(AmbiguousWords.isJapaneseDailyWord("motto"))
        assertFalse(AmbiguousWords.isJapaneseDailyWord("diamond"))

        val splitter = CompoundWordSplitter(englishDetector, romajiDetector)
        // "sake"（酒）は日本語の日常語なので、英単語 sake として切り出さない
        assertNull(splitter.split("sakewonomu"))
        // 本物の英単語は、これまでどおり切り出す
        assertEquals("diamond", splitter.split("diamondwosagasou")?.english)
    }

    @Test
    fun hiraganaToKatakanaKeepsOtherCharacters() {
        assertEquals("ガッコウ", "がっこう".hiraganaToKatakana())
        assertEquals("ABC123ー、。", "ABC123ー、。".hiraganaToKatakana())
        assertEquals("", "".hiraganaToKatakana())
    }
}
