package net.oyasai.meltype.engine

/**
 * 英語とも日本語（ローマ字）とも読めてしまう語の一覧。
 *
 * 「日本語として扱ってほしいのに、英単語と間違われる語」を見つけたら、[japaneseDailyWords] に足す。
 * ここに足せば、英日判定（[ScoreEngine]）と、英単語＋日本語の分割（[CompoundWordSplitter]）の両方に効く。
 * （以前は、2つのクラスが別々の一覧を持っていて、片方だけに足すと直らなかった）
 */
object AmbiguousWords {

    /**
     * 英語辞書に含まれているが、日本語の日常語（ローマ字）としてよく使うので、日本語を優先する語
     * （例: sore=それ, are=あれ, dare=だれ, sake=酒）
     */
    val japaneseDailyWords: Set<String> = setOf(
        "are", "sore", "dare", "tame", "sake", "date", "mine", "fine", "line",
        "kome", "mono", "koto", "shite", "shita", "demo", "doko", "nani",
        "soko", "koko", "haka", "mori", "kami", "kaze", "tsuki", "hoshi",
        "machi", "michi", "kane", "ame", "asa", "hiru", "yoru", "hana",
        "kawa", "yama", "kiri", "sora", "ima", "ano", "kono", "sono",
        "ohayou", "arigatou", "you", "motto", "dame",
        // まで・来て・見て・して・ので・待って・俺・訳 など、会話でよく使う語
        "made", "kite", "mite", "site", "node", "matte", "ore", "wake", "hare",
        // 竹・金・銀・剣・骨・パン・点・面・変 など、マイクラの会話でよく使う語
        "take", "kin", "gin", "ken", "hone", "pan", "ten", "men", "hen", "karate", "kimono", "judo"
    )

    /**
     * 文の中から英単語を切り出すときにだけ、英単語として扱わない語。
     * 短い英単語や、ローマ字の一部と同じつづりになる語（例: "to"・"no" は助詞、"kou"・"tai" は日本語の一部）。
     */
    private val notSplitAsEnglish: Set<String> = setOf(
        "an", "in", "on", "at", "to", "no", "is", "he", "me", "do", "go",
        "so", "my", "by", "us", "am", "it", "as", "if", "or", "tou",
        "sou", "kou", "kai", "dai", "mai", "tai", "sai", "kan", "man", "tan",
        "saga", "sagas"
    )

    /** 文の中から英単語として切り出さない語（[japaneseDailyWords] も、すべて含む） */
    val excludedFromSplit: Set<String> = japaneseDailyWords + notSplitAsEnglish

    /** 日本語の日常語として、日本語を優先する語か（小文字で渡す） */
    fun isJapaneseDailyWord(lowercaseWord: String): Boolean = lowercaseWord in japaneseDailyWords
}
