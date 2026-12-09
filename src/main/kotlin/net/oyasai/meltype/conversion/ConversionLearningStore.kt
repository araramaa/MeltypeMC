package net.oyasai.meltype.conversion

import net.oyasai.meltype.MeltypeFiles
import net.oyasai.meltype.config.MeltypeConfig
import java.io.File
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/**
 * 学習済み候補の統計データ（確定回数、最終確定日時）
 */
data class LearnedCandidate(
    val candidate: String,
    val count: Int = 1,
    val lastUsed: Long = System.currentTimeMillis()
)

/**
 * かな漢字変換の学習エンジン
 * ユーザーが確定した候補の頻度・直近度を自動記録し、次回以降の変換時に最有力候補としてトップに配置します。
 * .minecraft/config/meltype/learned_words.txt に永続保存されます。
 *
 * 保存ファイルの形式: 1行に1件、タブ区切りで「読み / 候補 / 回数 / 最後に使った時刻」。`#` で始まる行は説明。
 */
class ConversionLearningStore(
    val storageFile: File? = getDefaultStorageFile()
) {

    // reading -> (candidate -> LearnedCandidate)
    private val memoryStore = ConcurrentHashMap<String, ConcurrentHashMap<String, LearnedCandidate>>()

    /** 保存は、ゲームの画面を止めないように、専用のスレッドで行う */
    private val ioExecutor = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "Meltype-LearningIO").apply {
            isDaemon = true
        }
    }

    /** まだ保存していない変更があるか（続けて何度も頼まれても、保存は1回にまとめる） */
    private val dirty = AtomicBoolean(false)

    private val saveLock = Any()

    init {
        load()
    }

    companion object {
        private const val FIELD_SEPARATOR = '\t'
        private const val COMMENT_PREFIX = "#"

        /** 回数が同じなら、最後に使ったものを先にする */
        private val byPriority: Comparator<LearnedCandidate> =
            compareByDescending<LearnedCandidate> { it.count }.thenByDescending { it.lastUsed }

        /**
         * デフォルトの学習データ保存先ファイルパスを取得
         * Fabric 環境では .minecraft/config/meltype/learned_words.txt
         * テスト環境等ではフォールバック先パス
         */
        fun getDefaultStorageFile(): File =
            MeltypeFiles.configFile("learned_words.txt", fallback = File("build/tmp/meltype/learned_words.txt"))
    }

    // ---------------------------------------------------------------------------------
    // 学習の利用と記録
    // ---------------------------------------------------------------------------------

    /**
     * 読みに対する候補リストを学習履歴に基づいて再ランク付け（最有力候補を先頭へ）
     */
    fun rankCandidates(reading: String, defaultCandidates: List<String>): List<String> {
        // 設定で学習機能が OFF のときは並べ替えない（記録済みデータは消さず、ON に戻せば復活する）
        val learned = getLearnedCandidates(reading)
        if (learned.isEmpty()) return defaultCandidates

        // 学習済みの候補を先に、残りの候補をそのあとに並べる（同じ候補は1つにする）
        return (learned + defaultCandidates).distinct()
    }

    /**
     * 特定の読みに対して学習済みの候補一覧を取得（よく使う順）
     */
    fun getLearnedCandidates(reading: String): List<String> {
        if (!MeltypeConfig.learningEnabled) return emptyList()
        val candidateMap = memoryStore[reading] ?: return emptyList()
        return candidateMap.values.sortedWith(byPriority).map { it.candidate }
    }

    /**
     * ユーザーによる候補選択を学習（確定回数を加算し、最終使用時刻を更新）
     */
    fun recordSelection(reading: String, candidate: String) {
        // 設定で学習機能が OFF のときは記録も保存もしない
        if (!MeltypeConfig.learningEnabled) return
        val trimmedReading = reading.trim()
        val trimmedCandidate = candidate.trim()
        if (trimmedReading.isEmpty() || trimmedCandidate.isEmpty()) return
        // タブ・改行を含むと保存ファイル（1行1件・タブ区切り）が崩れるため学習しない
        if (hasLineBreakOrTab(trimmedReading) || hasLineBreakOrTab(trimmedCandidate)) return

        val candidateMap = memoryStore.computeIfAbsent(trimmedReading) { ConcurrentHashMap() }
        candidateMap.compute(trimmedCandidate) { _, existing ->
            LearnedCandidate(trimmedCandidate, (existing?.count ?: 0) + 1, System.currentTimeMillis())
        }

        saveAsync()
    }

    private fun hasLineBreakOrTab(text: String): Boolean =
        text.any { it == '\t' || it == '\n' || it == '\r' }

    /**
     * メモリ内の学習データをクリア
     */
    fun clear() {
        memoryStore.clear()
        saveAsync()
    }

    // ---------------------------------------------------------------------------------
    // 保存と読み込み
    // ---------------------------------------------------------------------------------

    /**
     * ファイルからの学習データ読み込み（読めない行は飛ばす）
     */
    fun load() {
        val file = storageFile ?: return
        if (!file.exists()) return

        try {
            file.bufferedReader(StandardCharsets.UTF_8).useLines { lines ->
                for (line in lines) {
                    val entry = parseLine(line) ?: continue
                    val (reading, learned) = entry
                    memoryStore.computeIfAbsent(reading) { ConcurrentHashMap() }[learned.candidate] = learned
                }
            }
        } catch (_: Throwable) {
            // 読めない学習ファイルは無視する（学習なしの状態で動く）
        }
    }

    /** 保存ファイルの1行を、(読み, 学習データ) にする。説明の行・空の行・形式が違う行は null */
    private fun parseLine(line: String): Pair<String, LearnedCandidate>? {
        val trimmed = line.trim()
        if (trimmed.isEmpty() || trimmed.startsWith(COMMENT_PREFIX)) return null

        val parts = trimmed.split(FIELD_SEPARATOR)
        if (parts.size < 2) return null
        val reading = parts[0]
        val candidate = parts[1]
        if (reading.isEmpty() || candidate.isEmpty()) return null

        val count = (parts.getOrNull(2)?.toIntOrNull() ?: 1).coerceAtLeast(1)
        val lastUsed = parts.getOrNull(3)?.toLongOrNull() ?: System.currentTimeMillis()
        return reading to LearnedCandidate(candidate, count, lastUsed)
    }

    /**
     * ファイルへの同期保存。
     * いったん別の名前のファイルに全部書いてから、本物と入れ替える（書いている途中でゲームが落ちても、本物が壊れないように）。
     */
    fun save() {
        val file = storageFile ?: return
        synchronized(saveLock) {
            val tempFile = File(file.parentFile, "${file.name}.${System.nanoTime()}.tmp")
            try {
                file.parentFile?.mkdirs()
                writeAll(tempFile)
                replaceFile(tempFile, file)
            } catch (_: Throwable) {
                // 保存できなくても、ゲームは止めない（次に学習したときに、もう一度保存を試みる）
            } finally {
                // 入れ替えに失敗したときに、書きかけのファイルを残さない
                if (tempFile.exists()) tempFile.delete()
            }
        }
    }

    private fun writeAll(target: File) {
        target.bufferedWriter(StandardCharsets.UTF_8).use { writer ->
            writer.write("# Meltype MC Conversion Learning Dictionary\n")
            writer.write("# reading\tcandidate\tcount\tlastUsed\n")
            for ((reading, candidateMap) in memoryStore) {
                for ((candidate, stats) in candidateMap) {
                    writer.write("$reading\t$candidate\t${stats.count}\t${stats.lastUsed}\n")
                }
            }
        }
    }

    /** [source] を [target] に入れ替える。一瞬で入れ替える方法が使えない環境では、普通の上書きにする */
    private fun replaceFile(source: File, target: File) {
        try {
            Files.move(source.toPath(), target.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
        } catch (_: Throwable) {
            Files.move(source.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING)
        }
    }

    /**
     * 非同期で学習データをディスクに保存（ゲームの描画やメインスレッドをブロックしない）
     */
    fun saveAsync() {
        dirty.set(true)
        ioExecutor.submit {
            if (dirty.compareAndSet(true, false)) {
                save()
            }
        }
    }
}
