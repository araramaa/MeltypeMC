package net.oyasai.meltype.engine

/**
 * 句読点（、。？！～）を含む入力を、句読点で区切って扱うための部品。状態を持たない。
 *
 * 入力中に打った `.` や `!` は、日本語の記号（。！）としてバッファに入る（[InputCharacters.toFullWidthPunctuation]）。
 * 英語かどうかは、記号を除いた1語ずつで判定しないと、「すみません。」や「github.com」を間違えるため、ここで区切る。
 */
internal object PunctuatedInput {

    private const val MARKS = "、。？！～"

    /** ホスト名（例: mc.oyasai.net）の最後に来る語。日本語の文の最後に、単独では来ないものだけを入れる */
    private val hostNameEndings = setOf("com", "net", "org", "jp", "xyz", "info", "dev", "app")

    fun isMark(c: Char): Boolean = c in MARKS

    fun hasMark(text: String): Boolean = text.any(::isMark)

    /** 記号で区切った語（空の語は除く） */
    fun words(text: String): List<String> = text.split(*MARKS.toCharArray()).filter { it.isNotEmpty() }

    /** ホスト名の形（語が「。」だけでつながり、com・net などで終わる）か */
    fun isHostName(text: String): Boolean {
        val parts = text.split('。')
        return parts.size >= 2 && parts.none { it.isEmpty() || hasMark(it) } && parts.last().lowercase() in hostNameEndings
    }

    /** 英語として確定するとき、記号を、打ったとおりの半角に戻す（「～」は、そのまま） */
    fun toHalfWidthMarks(text: String): String =
        text.replace('、', ',').replace('。', '.').replace('？', '?').replace('！', '!')

    /** [text] の [start]〜[end] を含む、記号で区切った1語 */
    fun wordAround(text: String, start: Int, end: Int): String {
        var from = start
        var to = end
        while (from > 0 && !isMark(text[from - 1])) from--
        while (to < text.length && !isMark(text[to])) to++
        return text.substring(from, to)
    }
}
