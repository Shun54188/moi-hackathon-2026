package tw.hackathon.wuai.v2

import tw.hackathon.wuai.guide.SpeechPlan
import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Bundle
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject
import tw.hackathon.wuai.judge.DemoScenes
import tw.hackathon.wuai.judge.Profile
import tw.hackathon.wuai.road.AppConfig
import tw.hackathon.wuai.road.Category
import tw.hackathon.wuai.road.LatLon
import tw.hackathon.wuai.road.Route
import tw.hackathon.wuai.road.Segment
import java.time.OffsetDateTime
import java.util.Locale
import kotlin.coroutines.resume
import kotlin.math.max
import kotlin.math.roundToInt

/** 讀 assets/config.json（與 AI_race 同格式：路段、動線、障礙類別、行動方式）。 */
object ConfigLoader {
    fun load(context: Context): AppConfig {
        val json = JSONObject(context.assets.open("config.json").bufferedReader(Charsets.UTF_8).use { it.readText() })
        val segs = json.getJSONArray("segments")
        val routes = json.getJSONArray("routes")
        val cats = json.getJSONArray("categories")
        val profs = json.getJSONArray("profiles")
        val alts = json.optJSONObject("alternatives")
        return AppConfig(
            segments = (0 until segs.length()).map { i ->
                val s = segs.getJSONObject(i)
                val path = s.optJSONArray("path")
                Segment(
                    s.getString("id"), s.getString("name"),
                    (0 until (path?.length() ?: 0)).map { k ->
                        val p = path!!.getJSONArray(k)
                        LatLon(p.getDouble(0), p.getDouble(1))
                    },
                )
            },
            routes = (0 until routes.length()).map { i ->
                val r = routes.getJSONObject(i)
                val ids = r.getJSONArray("segments")
                Route(
                    r.getString("id"), r.getString("name"),
                    (0 until ids.length()).map { ids.getString(it) },
                    runCatching { OffsetDateTime.parse(r.getString("checkedAt")).toInstant().toEpochMilli() }.getOrDefault(0L),
                )
            },
            alternatives = alts?.keys()?.asSequence()?.associateWith { alts.getString(it) } ?: emptyMap(),
            categories = (0 until cats.length()).map { i ->
                val c = cats.getJSONObject(i)
                Category(c.getString("id"), c.getString("name"), c.getDouble("expireHours"))
            },
            profiles = (0 until profs.length()).map { i ->
                val p = profs.getJSONObject(i)
                Profile(p.getString("id"), p.getString("name"), p.getDouble("widthCm"), p.getDouble("sideMarginCm"))
            },
        )
    }
}

/** CameraX：把每一幀轉正成 Bitmap 交給 [onFrame]（只在記憶體，不存檔）。 */
class BitmapFrameAnalyzer(private val onFrame: (Bitmap) -> Unit) : ImageAnalysis.Analyzer {
    override fun analyze(image: ImageProxy) {
        try {
            val raw = image.toBitmap()
            val deg = image.imageInfo.rotationDegrees
            val bmp = if (deg == 0) raw else {
                Bitmap.createBitmap(raw, 0, 0, raw.width, raw.height, Matrix().apply { postRotate(deg.toFloat()) }, true)
                    .also { raw.recycle() }
            }
            onFrame(bmp)
        } catch (_: Throwable) {
        } finally {
            image.close()
        }
    }
}

/** 讀照片，最長邊縮到 1280 以內。 */
fun loadImage(context: Context, uri: Uri): Bitmap? {
    val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, opts) }
    var sample = 1
    while (max(opts.outWidth, opts.outHeight) / sample > 2560) sample *= 2
    val bmp = context.contentResolver.openInputStream(uri)?.use {
        BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = sample })
    } ?: return null
    return limit(bmp, 1280)
}

private fun limit(bmp: Bitmap, maxSide: Int): Bitmap {
    val m = max(bmp.width, bmp.height)
    if (m <= maxSide) return bmp
    val s = maxSide.toFloat() / m
    return Bitmap.createScaledBitmap(bmp, (bmp.width * s).roundToInt(), (bmp.height * s).roundToInt(), true)
        .also { if (it !== bmp) bmp.recycle() }
}

/** 影片：用 MediaMetadataRetriever 取指定時間的畫面（只在記憶體）。 */
class VideoFrames(context: Context, uri: Uri) : AutoCloseable {
    private val retriever = MediaMetadataRetriever().apply { setDataSource(context, uri) }
    val durationSec: Double =
        (retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L) / 1000.0

    @Synchronized
    fun frameAt(sec: Double): Bitmap? {
        val us = (sec.coerceIn(0.0, durationSec) * 1_000_000).toLong()
        val bmp = retriever.getFrameAtTime(us, MediaMetadataRetriever.OPTION_CLOSEST) ?: return null
        return limit(bmp, 960)
    }

    override fun close() {
        retriever.release()
    }
}

/** 把示範畫面畫成 Bitmap。 */
fun renderDemo(scene: DemoScenes.Scene): Bitmap {
    val bmp = Bitmap.createBitmap(DemoScenes.SIZE.width, DemoScenes.SIZE.height, Bitmap.Config.ARGB_8888)
    val c = Canvas(bmp)
    val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    for (s in scene.shapes) {
        val path = Path()
        s.points.forEachIndexed { i, p -> if (i == 0) path.moveTo(p.x.toFloat(), p.y.toFloat()) else path.lineTo(p.x.toFloat(), p.y.toFloat()) }
        if (s.fill != null) {
            path.close()
            paint.style = Paint.Style.FILL
            paint.color = s.fill.toInt()
            c.drawPath(path, paint)
        }
        if (s.stroke != null) {
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = s.strokeWidth
            paint.color = s.stroke.toInt()
            c.drawPath(path, paint)
        }
    }
    return bmp
}

/**
 * 語音：念出結果（手機內建文字轉語音），以及「只在提問後聽一次」的語音回答。
 * 語音辨識由手機的語音服務處理；本 App 不傳送任何影像。
 */
class Voice(private val context: Context) : TextToSpeech.OnInitListener {
    private val tts = TextToSpeech(context.applicationContext, this)
    @Volatile private var ready = false
    private val pending = HashMap<String, CompletableDeferred<Unit>>()
    // 排隊規則見 SpeechPlan：普通提醒不打斷正在唸的話；「前方很近」可以打斷普通提醒
    private val plan = SpeechPlan()
    private var currentId: String? = null

    /** 排隊的導引提醒輪到時，那件事還在不在（由 ViewModel 提供）。 */
    @Volatile var stillRelevant: (key: String) -> Boolean = { true }

    /** 測試紀錄用：語音真的開始／唸完／被打斷時通知（在語音執行緒呼叫）。 */
    @Volatile var onSpeech: ((event: SpeechEvent, item: SpeechPlan.Item) -> Unit)? = null
    enum class SpeechEvent { START, DONE, STOP }
    private val spoken = HashMap<String, SpeechPlan.Item>()

    private fun notify(id: String?, e: SpeechEvent) {
        val item = synchronized(spoken) { if (e == SpeechEvent.START) spoken[id] else spoken.remove(id) } ?: return
        onSpeech?.invoke(e, item)
    }

    private fun remember(id: String, item: SpeechPlan.Item) {
        synchronized(spoken) {
            if (spoken.size > 50) spoken.clear()
            spoken[id] = item
        }
    }

    override fun onInit(status: Int) {
        if (status != TextToSpeech.SUCCESS) return
        val ok = listOf(Locale.TAIWAN, Locale.TRADITIONAL_CHINESE, Locale.CHINESE).any {
            val r = tts.setLanguage(it)
            r != TextToSpeech.LANG_MISSING_DATA && r != TextToSpeech.LANG_NOT_SUPPORTED
        }
        tts.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(id: String?) { notify(id, SpeechEvent.START) }
            override fun onDone(id: String?) { notify(id, SpeechEvent.DONE); finish(id) }
            @Deprecated("Deprecated in Java")
            override fun onError(id: String?) { notify(id, SpeechEvent.STOP); finish(id) }
            override fun onStop(id: String?, interrupted: Boolean) { notify(id, SpeechEvent.STOP); finish(id) }
        })
        ready = ok
    }

    private fun finish(id: String?) {
        synchronized(pending) { pending.remove(id) }?.complete(Unit)
        val next = synchronized(plan) {
            if (id == null || id != currentId) return
            currentId = null
            plan.finished(System.currentTimeMillis()) { it.key.isEmpty() || stillRelevant(it.key) }
        }
        next?.let { speakNow(it) }
    }

    private fun clean(text: String) = text.replace("（", "，").replace("）", "")

    /** 唸 [item]（會打斷目前正在唸的）。回傳這次的編號。 */
    private fun speakNow(item: SpeechPlan.Item): String {
        val id = "v2-${System.nanoTime()}"
        synchronized(plan) { currentId = id }
        remember(id, item)
        tts.speak(clean(item.text), TextToSpeech.QUEUE_FLUSH, null, id)
        return id
    }

    /**
     * 導引提醒：不會把正在唸的話切斷（除非 [urgent]＝前方很近）。
     * 正在唸時排在後面，只留最新一句；輪到時那件事已經不在就不唸。
     */
    fun announce(text: String, urgent: Boolean, key: String) {
        if (!ready) return
        val item = SpeechPlan.Item(text, urgent, key, System.currentTimeMillis())
        val now = synchronized(plan) { plan.submit(item) } ?: return
        speakNow(now)
    }

    /** 轉彎了：正在唸或排隊的導引提醒都是舊畫面的，停掉。問答、重唸等不受影響。 */
    fun dropGuide() {
        val stop = synchronized(plan) {
            plan.dropQueued()
            val cur = plan.speaking
            val guide = cur != null && cur.key.isNotEmpty()
            if (guide) { plan.clear(); currentId = null }
            guide
        }
        if (stop) tts.stop()
    }

    val canSpeak: Boolean get() = ready

    /** 使用者主動要聽的話（重唸、問答、操作回饋）：立刻唸，念完才回傳（最多等 15 秒）。 */
    suspend fun say(text: String) {
        if (!ready) return
        val id = "v2-${System.nanoTime()}"
        val done = CompletableDeferred<Unit>()
        synchronized(pending) { pending[id] = done }
        val item = SpeechPlan.Item(text, urgent = false)
        synchronized(plan) {
            plan.force(item)
            currentId = id
        }
        remember(id, item)
        tts.speak(clean(text), TextToSpeech.QUEUE_FLUSH, null, id)
        withTimeoutOrNull(15_000) { done.await() }
    }

    fun stop() {
        synchronized(plan) { plan.clear(); currentId = null }
        tts.stop()
    }

    fun hasMicPermission(): Boolean =
        ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

    val canListen: Boolean get() = hasMicPermission() && SpeechRecognizer.isRecognitionAvailable(context)

    /** 聽一次（最多 [timeoutMs]），回傳聽到的文字；沒聽到回傳空字串。 */
    suspend fun listenOnce(timeoutMs: Long = 6000): String = withContext(Dispatchers.Main) {
        if (!canListen) return@withContext ""
        val recognizer = SpeechRecognizer.createSpeechRecognizer(context)
        try {
            withTimeoutOrNull(timeoutMs + 2000) {
                suspendCancellableCoroutine { cont ->
                    recognizer.setRecognitionListener(object : RecognitionListener {
                        override fun onResults(results: Bundle?) {
                            val text = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull() ?: ""
                            if (cont.isActive) cont.resume(text)
                        }
                        override fun onError(error: Int) { if (cont.isActive) cont.resume("") }
                        override fun onReadyForSpeech(params: Bundle?) {}
                        override fun onBeginningOfSpeech() {}
                        override fun onRmsChanged(rmsdB: Float) {}
                        override fun onBufferReceived(buffer: ByteArray?) {}
                        override fun onEndOfSpeech() {}
                        override fun onPartialResults(partialResults: Bundle?) {}
                        override fun onEvent(eventType: Int, params: Bundle?) {}
                    })
                    val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                        putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                        putExtra(RecognizerIntent.EXTRA_LANGUAGE, "zh-TW")
                        putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)
                        putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, 1500L)
                    }
                    recognizer.startListening(intent)
                    cont.invokeOnCancellation { recognizer.cancel() }
                }
            } ?: ""
        } finally {
            recognizer.destroy()
        }
    }

    fun shutdown() {
        tts.stop()
        tts.shutdown()
    }
}
