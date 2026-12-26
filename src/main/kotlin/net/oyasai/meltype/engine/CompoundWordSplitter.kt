package net.oyasai.meltype.engine

/**
 * 英単語＋日本語の自動分割結果
 * 例: "diamondwosagasou" -> english="diamond", japaneseRaw="wosagasou", japaneseKana="をさがそう"
 */
data class CompoundSplit(
    val english: String,
    val japaneseRaw: String,
    val japaneseKana: String
) {
    /** 変換・確定の直前に使う、語尾の `n` を「ん」にしたもの */
    fun withFinalN(): CompoundSplit = copy(japaneseKana = japaneseKana.withFinalN())
}

/**
 * 文の構成セグメント（日本語または英単語）
 */
data class SentenceSegment(
    val raw: String,
    val isEnglish: Boolean,
    val reading: String
)

/**
 * 複数セグメントからなるハイブリッド文の分割結果
 * 例: "kyouhadiamondwotoriniikou" -> "きょうは" + "diamond" + "をとりにいこう"
 */
data class MultiCompoundSplit(
    val segments: List<SentenceSegment>
) {
    /** 英単語の前後に自然なスペースを入れたプレビュー（例: "きょうは diamond をとりにいこう", "diamond をさがそう"） */
    val previewText: String get() = segments.mapIndexed { idx, seg ->
        if (seg.isEnglish) {
            val prefix = if (idx > 0) " " else ""
            val suffix = if (idx < segments.size - 1) " " else ""
            "$prefix${seg.reading}$suffix"
        } else {
            seg.reading
        }
    }.joinToString("").replace("  ", " ").trim()

    /** スペースなし連結（例: "きょうはdiamondをとりにいこう"） */
    val noSpaceText: String get() = segments.joinToString("") { it.reading }

    /** 変換・確定の直前に使う、日本語の語尾の `n` を「ん」にしたもの */
    fun withFinalN(): MultiCompoundSplit =
        MultiCompoundSplit(segments.map { if (it.isEnglish) it else it.copy(reading = it.reading.withFinalN()) })
}

/**
 * 英語の後に助詞や日本語が連続した場合（例: "diamondwosagasou"）や、
 * 日本語と英単語が助詞（てにをは等）を挟んで混在した一文（例: "kyouhadiamondwotoriniikou"）を
 * 英単語と日本語セグメントに自動分割するクラス
 *
 * 英単語として切り出さない語の一覧は [AmbiguousWords] にある。
 */
class CompoundWordSplitter(
    private val englishDetector: EnglishDetector,
    private val romajiDetector: RomajiDetector
) {

    companion object {
        /** 英単語として切り出す最短の長さ、探す最長の長さ */
        private const val MIN_ENGLISH_WORD_LENGTH = 3
        private const val MAX_ENGLISH_WORD_LENGTH = 20

        /** 分割を試す、入力の最短の長さ（英単語3文字 + 助詞2文字（wo, ni, de 等）） */
        private const val MIN_INPUT_LENGTH = 5

        /** 入力全体がローマ字として読めるとき、この長さ以下の英単語は、日本語の一部とみなして切り出さない */
        private const val MAX_SHORT_WORD_LENGTH = 4

        /**
         * 日本語の助詞・助動詞などのプレフィックス
         * 英単語の直後にこれら（てにをは等）が結合していることを厳密に判定
         * ※単一母音 'o' は douro や sono 等のローマ字末尾と誤爆するため含めない（助詞「を」は "wo"）
         */
        private val ParticlePrefixes = listOf(
            "wo", "ga", "wa", "ha", "no", "ni", "de", "to", "mo", "he",
            "te", "kara", "made", "yori", "dake", "demo", "nara", "da", "desu"
        )
    }

    // ---------------------------------------------------------------------------------
    // 判定の部品
    // ---------------------------------------------------------------------------------

    /**
     * 入力全体が（英単語を含まない前提で）完全に有効なローマ字として読めるか。
     * 読める場合、短い英単語は、日本語の語の一部が英単語に誤判定されたとみなす
     * （例: "hidarite" の末尾 "rite" は英単語ではなく「ひだりて」）
     */
    private fun isPureRomaji(raw: String): Boolean {
        val analysis = romajiDetector.analyze(raw)
        return analysis.isValid && analysis.partial.isEmpty()
    }

    /** [word] を、英単語として切り出してよいか（[pureRomaji]: 入力全体がローマ字として読めるか） */
    private fun isEnglishWordToSplit(word: String, pureRomaji: Boolean): Boolean {
        if (word in AmbiguousWords.excludedFromSplit) return false
        if (pureRomaji && word.length <= MAX_SHORT_WORD_LENGTH) return false
        return englishDetector.isWord(word)
    }

    /**
     * [start]〜[end] が、もっと長い英単語の一部か（例: "together" の中の "get"）。
     * そのときは、切り出さない。
     */
    private fun isInsideLongerEnglishWord(lower: String, start: Int, end: Int): Boolean {
        val word = PunctuatedInput.wordAround(lower, start, end)
        return word.length > end - start && word !in AmbiguousWords.japaneseDailyWords && englishDetector.isWord(word)
    }

    private fun startsWithParticle(text: String): Boolean = ParticlePrefixes.any { text.startsWith(it) }

    private fun endsWithParticle(text: String): Boolean = ParticlePrefixes.any { text.endsWith(it) }

    /** 英単語の前にある部分が、助詞で終わる、完結した日本語（ローマ字）か */
    private fun isJapaneseEndingWithParticle(text: String): Boolean {
        val analysis = romajiDetector.analyze(text)
        return analysis.isValid && analysis.partial.isEmpty() && endsWithParticle(text)
    }

    // ---------------------------------------------------------------------------------
    // 分割
    // ---------------------------------------------------------------------------------

    /**
     * 文字列が「英単語 + 助詞/日本語ローマ字」の複合語であるかを判定し、分割結果を返します
     * @param raw スペースを含まない入力アルファベット列
     * @return 分割できた場合は CompoundSplit、分割できない場合は null
     */
    fun split(raw: String): CompoundSplit? {
        if (raw.length < MIN_INPUT_LENGTH) return null

        val lower = raw.lowercase()
        val pureRomaji = isPureRomaji(lower)

        // 最長一致で英単語プレフィックスを探索 (末尾-1文字から3文字目まで走査)
        for (len in lower.length - 1 downTo MIN_ENGLISH_WORD_LENGTH) {
            val prefix = lower.substring(0, len)
            if (!isEnglishWordToSplit(prefix, pureRomaji)) continue
            if (isInsideLongerEnglishWord(lower, 0, len)) continue

            // 残りの文字列が、助詞/助動詞で始まる、有効なローマ字であること
            val remainder = lower.substring(len)
            if (!startsWithParticle(remainder)) continue
            if (!romajiDetector.analyze(remainder).isValid) continue

            val kana = romajiDetector.toKanaLenient(remainder)
            if (kana.isNotEmpty()) {
                return CompoundSplit(english = prefix, japaneseRaw = remainder, japaneseKana = kana)
            }
        }

        return null
    }

    /**
     * 日本語と英単語が混在した文（例: "kyouhadiamondwotoriniikou"）を走査し、
     * 助詞（てにをは）を手がかりに文全体を日本語・英語セグメントに自動分割します。
     */
    fun splitSentence(raw: String): MultiCompoundSplit? {
        if (raw.length < MIN_INPUT_LENGTH) return null
        val lower = raw.lowercase()
        val pureRomaji = isPureRomaji(lower)

        // 走査: 長い英単語から順に、かつ前後の境界条件を満たすものを探索
        for (len in minOf(lower.length, MAX_ENGLISH_WORD_LENGTH) downTo MIN_ENGLISH_WORD_LENGTH) {
            for (start in 0..(lower.length - len)) {
                val end = start + len
                if (!isEnglishWordToSplit(lower.substring(start, end), pureRomaji)) continue
                if (isInsideLongerEnglishWord(lower, start, end)) continue

                val before = lower.substring(0, start)
                val after = lower.substring(end)

                // before と after の少なくともどちらかが存在すること（単語単体は通常処理へ）
                if (before.isEmpty() && after.isEmpty()) continue

                // 英単語の前は、助詞（てにをは等）で終わる、完結した日本語であること
                if (before.isNotEmpty() && !isJapaneseEndingWithParticle(before)) continue

                // 英単語の後ろは、助詞で始まること
                // （英単語の直後に日本語が続く場合は必ず助詞が来るので、これを条件にして誤爆を防ぐ）
                if (after.isNotEmpty() && !startsWithParticle(after)) continue

                return MultiCompoundSplit(buildSegments(raw, start, end))
            }
        }

        return null
    }

    /**
     * [raw] の [start]〜[end] を英単語として、前・英単語・後ろ のセグメントを作る。
     * 後ろの部分に、さらに英単語があれば、同じように分ける。
     */
    private fun buildSegments(raw: String, start: Int, end: Int): List<SentenceSegment> {
        val segments = mutableListOf<SentenceSegment>()

        if (start > 0) {
            segments.add(japaneseSegment(raw.substring(0, start)))
        }

        val word = raw.substring(start, end)
        segments.add(SentenceSegment(raw = word, isEnglish = true, reading = word))

        if (end < raw.length) {
            val after = raw.substring(end)
            val nested = splitSentence(after)
            if (nested != null) {
                segments.addAll(nested.segments)
            } else {
                segments.add(japaneseSegment(after))
            }
        }

        return segments
    }

    private fun japaneseSegment(raw: String): SentenceSegment =
        SentenceSegment(raw = raw, isEnglish = false, reading = romajiDetector.toKanaLenient(raw.lowercase()))
}
