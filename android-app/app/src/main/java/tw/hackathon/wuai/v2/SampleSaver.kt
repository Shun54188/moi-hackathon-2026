package tw.hackathon.wuai.v2

import android.content.Context
import android.graphics.Bitmap
import android.util.Log
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 訓練圖：把鏡頭畫面存成 JPEG，留在手機的 App 專屬資料夾裡（不上傳、不進相簿）。
 * 每張圖旁邊有同名 .txt，記下當時模型看到什麼（之後人工或 5090 端再標正確答案）：
 *   每行「英文名稱 信心 中心x 中心y 寬 高」，座標是 0～1 比例。
 *
 * 位置：/sdcard/Android/data/tw.hackathon.wuai/files/training_samples/
 * 拉到電腦：adb pull /sdcard/Android/data/tw.hackathon.wuai/files/training_samples
 * 影像有路人臉、車牌：只能放在本機訓練資料夾，不能推上 GitHub 或雲端。
 */
class SampleSaver(context: Context) {
    val dir: File = File(context.getExternalFilesDir(null) ?: context.filesDir, "training_samples")
    private var lastAt = 0L

    /**
     * 先佔位：自動存每 [minGapMs] 最多一張，避免同一個畫面存一堆；手動存隨時可以。
     * 超過 [maxFiles] 張就不再自動存。
     */
    @Synchronized
    fun claim(nowMs: Long, force: Boolean): Boolean {
        if (!force && (nowMs - lastAt < MIN_GAP_MS || full)) return false
        lastAt = nowMs
        return true
    }

    @Volatile private var full = false

    /** 存一張；回傳目前總張數，失敗回傳 -1。在背景執行緒呼叫。 */
    fun save(bmp: Bitmap, boxes: List<DetBox>, reason: String): Int = try {
        dir.mkdirs()
        val name = SimpleDateFormat("yyyyMMdd_HHmmss_SSS", Locale.US).format(Date()) + "_" + reason
        FileOutputStream(File(dir, "$name.jpg")).use { bmp.compress(Bitmap.CompressFormat.JPEG, 90, it) }
        val w = bmp.width.toDouble()
        val h = bmp.height.toDouble()
        val lines = boxes.joinToString("\n") { b ->
            val l = b.poly.minOf { it.x } / w
            val r = b.poly.maxOf { it.x } / w
            val t = b.poly.minOf { it.y } / h
            val bt = b.poly.maxOf { it.y } / h
            String.format(Locale.US, "%s %.3f %.5f %.5f %.5f %.5f", b.en.ifEmpty { "unknown" }.replace(' ', '_'), b.score, (l + r) / 2, (t + bt) / 2, r - l, bt - t)
        }
        File(dir, "$name.txt").writeText(lines)
        val n = count()
        full = n >= MAX_FILES
        n
    } catch (t: Throwable) {
        Log.w("SampleSaver", "存訓練圖失敗", t)
        -1
    }

    fun count(): Int = dir.listFiles { f -> f.name.endsWith(".jpg") }?.size ?: 0

    fun deleteAll() {
        dir.listFiles()?.forEach { it.delete() }
        full = false
    }

    private companion object {
        const val MIN_GAP_MS = 1_500L
        const val MAX_FILES = 3_000
    }
}
