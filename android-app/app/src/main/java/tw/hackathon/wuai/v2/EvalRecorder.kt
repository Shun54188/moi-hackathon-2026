package tw.hackathon.wuai.v2

import android.content.Context
import android.graphics.Bitmap
import android.os.Build
import android.os.PowerManager
import android.util.Log
import tw.hackathon.wuai.eval.EvalLog
import tw.hackathon.wuai.eval.FrameSampler
import java.io.BufferedWriter
import java.io.File
import java.io.FileOutputStream
import java.io.OutputStreamWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger

/**
 * 測試紀錄模式（開發用，設定裡開）：導引時把**原始鏡頭畫面**（不含框和字）＋事件紀錄存在手機。
 * 每次導引＝一段，放在：
 *   /sdcard/Android/data/tw.hackathon.wuai/files/eval_sessions/<開始時間>/
 *     meta.txt     手機、模型、離地高度…
 *     events.csv   事件紀錄（欄位見 EvalLog）
 *     frames/<擷取時間毫秒>.jpg
 * 拉到電腦：adb pull /sdcard/Android/data/tw.hackathon.wuai/files/eval_sessions training/data/eval
 * 影像含路人臉、車牌：只放本機，不進 git。
 */
class EvalRecorder(private val context: Context) {
    val root: File = File(context.getExternalFilesDir(null) ?: context.filesDir, "eval_sessions")

    private val io = Executors.newSingleThreadExecutor { r -> Thread(r, "eval-io").apply { priority = Thread.MIN_PRIORITY } }
    private val sampler = FrameSampler(FRAME_INTERVAL_MS)
    private val backlog = AtomicInteger(0)

    @Volatile var recording = false
        private set
    private var dir: File? = null
    private var framesDir: File? = null
    private var writer: BufferedWriter? = null
    private var log: EvalLog? = null
    var startedAt = 0L
        private set

    // 心跳計數（每秒歸零）
    val frames = AtomicInteger(0)
    val detects = AtomicInteger(0)
    val scans = AtomicInteger(0)
    private val saved = AtomicInteger(0)
    private val skipped = AtomicInteger(0)
    /** 這一段總共存了幾張畫面。 */
    val savedTotal = AtomicInteger(0)

    /** 開始新的一段。回傳資料夾名稱；空間不夠回傳 null。 */
    @Synchronized
    fun start(meta: Map<String, String>): String? {
        if (recording) stop()
        if ((root.mkdirs() || root.exists()) && root.usableSpace < MIN_FREE_BYTES) return null
        val now = System.currentTimeMillis()
        val name = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date(now))
        val d = File(root, name).apply { mkdirs() }
        val f = File(d, "frames").apply { mkdirs() }
        this.meta.clear(); this.meta.putAll(meta)
        File(d, "meta.txt").writeText(metaText())
        val w = BufferedWriter(OutputStreamWriter(FileOutputStream(File(d, "events.csv")), Charsets.UTF_8))
        w.write("﻿") // 讓 Excel 用 UTF-8 開中文
        dir = d; framesDir = f; writer = w; startedAt = now
        log = EvalLog(now) { line -> w.write(line); w.write("\n") }
        log!!.start(now, meta.entries.joinToString(";") { "${it.key}=${it.value}" })
        savedTotal.set(0)
        listOf(frames, detects, scans, saved, skipped).forEach { it.set(0) }
        recording = true
        return name
    }

    private val meta = LinkedHashMap<String, String>()
    private fun metaText() = meta.entries.joinToString("\n") { "${it.key}=${it.value}" } + "\n"

    /** 開始錄時還不知道的資訊（模型載入完、第一張畫面進來後）補寫進 meta.txt。 */
    @Synchronized
    fun updateMeta(extra: Map<String, String>) {
        val d = dir ?: return
        meta.putAll(extra)
        val text = metaText()
        io.execute { runCatching { File(d, "meta.txt").writeText(text) } }
    }

    @Synchronized
    fun stop() {
        if (!recording) return
        recording = false
        log?.stop(System.currentTimeMillis())
        val w = writer
        io.execute { runCatching { w?.flush(); w?.close() } }
        writer = null; log = null
    }

    /** 對紀錄做一件事（任何執行緒都可以呼叫；沒在錄就不做）。 */
    @Synchronized
    fun record(block: EvalLog.() -> Unit) {
        val l = log ?: return
        try { l.block() } catch (t: Throwable) { Log.w(TAG, "寫紀錄失敗", t) }
    }

    val point: Int @Synchronized get() = log?.point ?: 0
    val obstacle: String @Synchronized get() = log?.obstacle ?: ""

    /** 每一幀呼叫：照間隔存一張；[force]＝播報的那張一定存。 */
    fun offerFrame(bmp: Bitmap, frameMs: Long, force: Boolean = false) {
        if (!recording) return
        if (!force && !sampler.take(frameMs)) return
        val f = framesDir ?: return
        val out = File(f, "$frameMs.jpg")
        if (force && out.exists()) return
        if (backlog.get() >= MAX_BACKLOG) { skipped.incrementAndGet(); return } // 寫不完就跳過，不要拖慢導引
        val session = log
        backlog.incrementAndGet()
        io.execute {
            try {
                if (bmp.isRecycled) { skipped.incrementAndGet(); return@execute }
                FileOutputStream(out).use { bmp.compress(Bitmap.CompressFormat.JPEG, JPEG_QUALITY, it) }
                saved.incrementAndGet()
                savedTotal.incrementAndGet()
                synchronized(this) { if (log === session) session?.frame(frameMs) }
            } catch (t: Throwable) {
                skipped.incrementAndGet()
                Log.w(TAG, "存畫面失敗", t)
            } finally {
                backlog.decrementAndGet()
            }
        }
    }

    /** 每秒呼叫一次：寫心跳並把紀錄寫進檔案（App 當掉也最多掉 1 秒）。空間不夠就自動停。 */
    fun heartbeat(detectMs: Long): Boolean {
        if (!recording) return false
        val t = System.currentTimeMillis()
        record {
            heartbeat(t, frames.getAndSet(0), detects.getAndSet(0), scans.getAndSet(0), saved.getAndSet(0), skipped.getAndSet(0), detectMs, thermal())
        }
        val w = writer
        io.execute { runCatching { w?.flush() } }
        if (root.usableSpace < MIN_FREE_BYTES) { stop(); return false }
        return true
    }

    /** 手機溫度狀態（0＝正常；越大越燙，手機會降速）。 */
    private fun thermal(): Int =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            context.getSystemService(PowerManager::class.java)?.currentThermalStatus ?: -1
        } else -1

    /** 已錄的段數與總大小（MB）。在背景執行緒呼叫。 */
    fun summary(): Pair<Int, Long> {
        val sessions = root.listFiles { f -> f.isDirectory } ?: return 0 to 0L
        val bytes = sessions.sumOf { s -> s.walkTopDown().filter { it.isFile }.sumOf { it.length() } }
        return sessions.size to bytes / (1024 * 1024)
    }

    /** 刪除所有錄好的段（錄製中的那段不刪）。在背景執行緒呼叫。 */
    fun deleteAll() {
        val keep = if (recording) dir else null
        root.listFiles()?.filter { it != keep }?.forEach { it.deleteRecursively() }
    }

    fun shutdown() {
        stop()
        io.shutdown()
    }

    private companion object {
        const val TAG = "EvalRecorder"
        const val FRAME_INTERVAL_MS = 250L // 每秒 4 張
        const val JPEG_QUALITY = 80
        const val MAX_BACKLOG = 4
        const val MIN_FREE_BYTES = 500L * 1024 * 1024
    }
}
