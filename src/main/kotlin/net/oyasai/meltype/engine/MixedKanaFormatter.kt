package net.oyasai.meltype.engine

/**
 * 句読点で区切った語ごとに、日本語はかなにし、英語は打ったままにする部品。
 * 例: "OK。wakatta" → "OK。わかった"、"sumimasen。" → "すみません。"
 */
class MixedKanaFormatter(
    private val romajiDetector: RomajiDetector,
    private val scoreEngine: ScoreEngine
) {

    /** 記号のすぐ前の `n` は「ん」にする。入力の最後の `n` は、続きを打つかもしれないので、そのまま残す */
    fun format(raw: String): String {
        val result = StringBuilder()
        val word = StringBuilder()
        for (c in raw) {
            if (PunctuatedInput.isMark(c)) {
                result.append(formatWord(word.toString()).withFinalN()).append(c)
                word.clear()
            } else {
                word.append(c)
            }
        }
        return result.append(formatWord(word.toString())).toString()
    }

    private fun formatWord(word: String): String =
        if (scoreEngine.isEnglishInput(word)) word else romajiDetector.toKanaLenient(word)
}
