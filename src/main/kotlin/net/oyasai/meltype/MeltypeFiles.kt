package net.oyasai.meltype

import java.io.File
import java.nio.file.Path

/**
 * Meltype MC が保存するファイル（設定・学習データ）の場所を決める部品。
 *
 * ゲームの中では `.minecraft/config/meltype/` を使う。
 * Fabric がない環境（テストなど）では、呼び出し側が渡した代わりの場所を使う。
 */
object MeltypeFiles {

    private const val DIRECTORY_NAME = "meltype"

    /**
     * 保存先のファイルを返す。
     * @param fileName ファイル名（例: `config.properties`）
     * @param fallback Fabric の設定フォルダが分からないときに使う場所
     */
    fun configFile(fileName: String, fallback: File): File =
        fabricConfigDir()?.resolve(DIRECTORY_NAME)?.resolve(fileName)?.toFile() ?: fallback

    /**
     * Fabric の設定フォルダ（`.minecraft/config`）。Fabric がない環境では null。
     * テストでも読み込めるように、Fabric のクラスを直接は参照せず、名前から探す。
     */
    private fun fabricConfigDir(): Path? = try {
        val loaderClass = Class.forName("net.fabricmc.loader.api.FabricLoader")
        val loader = loaderClass.getMethod("getInstance").invoke(null)
        loaderClass.getMethod("getConfigDir").invoke(loader) as? Path
    } catch (_: Throwable) {
        null
    }
}
