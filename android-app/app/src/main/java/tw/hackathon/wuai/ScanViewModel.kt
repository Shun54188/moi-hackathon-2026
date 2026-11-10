package tw.hackathon.wuai

import android.app.Application
import android.util.Log
import androidx.camera.core.ImageAnalysis
import androidx.lifecycle.AndroidViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import tw.hackathon.wuai.assess.FrameAssessment
import tw.hackathon.wuai.assess.ObstacleAssessor
import tw.hackathon.wuai.assess.ScanStatus
import tw.hackathon.wuai.assess.StatusKind
import tw.hackathon.wuai.assess.StatusListener
import tw.hackathon.wuai.assess.StatusStabilizer
import tw.hackathon.wuai.assess.TravelZone
import tw.hackathon.wuai.assess.Viewport
import tw.hackathon.wuai.camera.DetectorFrame
import tw.hackathon.wuai.camera.FrameAnalyzer
import tw.hackathon.wuai.detect.MediaPipeObstacleDetector
import tw.hackathon.wuai.detect.ObstacleDetector
import tw.hackathon.wuai.feedback.SpeechFeedback
import tw.hackathon.wuai.feedback.VibrationFeedback
import tw.hackathon.wuai.log.LogFile
import tw.hackathon.wuai.log.TestLog
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

/**
 * 把三層接起來：偵測（Detector）→ 判斷（ObstacleAssessor＋StatusStabilizer）→ 畫面（StateFlow）。
 */
class ScanViewModel(app: Application) : AndroidViewModel(app) {

    val zone: TravelZone = TravelZone.DEFAULT
    private val assessor = ObstacleAssessor(zone)
    private val stabilizer = StatusStabilizer(window = 4, required = 3)
    private val listeners = CopyOnWriteArrayList<StatusListener>()

    private val _frame = MutableStateFlow<FrameAssessment?>(null)
    /** 每一幀的結果（畫框用，不做穩定化）。 */
    val frame: StateFlow<FrameAssessment?> = _frame.asStateFlow()

    private val _stableStatus = MutableStateFlow<ScanStatus?>(null)
    /** 穩定後的狀態（狀態列、震動、之後的語音都用這個）。 */
    val stableStatus: StateFlow<ScanStatus?> = _stableStatus.asStateFlow()

    private val _error = MutableStateFlow<String?>(null)
    val error: StateFlow<String?> = _error.asStateFlow()

    @Volatile private var viewWidth = 0
    @Volatile private var viewHeight = 0

    /** 影像分析專用的單一執行緒。 */
    val analysisExecutor: ExecutorService = Executors.newSingleThreadExecutor()

    private val detector: ObstacleDetector? = try {
        MediaPipeObstacleDetector(app)
    } catch (t: Throwable) {
        Log.e(TAG, "模型載入失敗", t)
        _error.value = "辨識模型載入失敗，請確認 assets 內有 ${MediaPipeObstacleDetector.MODEL_ASSET}"
        null
    }

    val analyzer: ImageAnalysis.Analyzer? = detector?.let { d ->
        FrameAnalyzer(d, ::onFrame) { t -> Log.w(TAG, "單幀分析失敗", t) }
    }

    // ── 回饋：震動、語音 ─────────────────────────────────────────
    val speech = SpeechFeedback(app)

    // ── 試用紀錄（只記文字，不記影像）──────────────────────────────
    val logFile: LogFile? = try {
        LogFile.create(app)
    } catch (t: Throwable) {
        Log.w(TAG, "無法建立紀錄檔", t)
        null
    }
    private val testLog = TestLog(sink = { line -> logFile?.appendLine(line) })

    /** 給畫面顯示的紀錄摘要。 */
    data class LogSummary(val scene: Int, val rows: Int, val lastLatencyMs: Long?)

    private val _log = MutableStateFlow(LogSummary(testLog.currentScene, testLog.size, null))
    val log: StateFlow<LogSummary> = _log.asStateFlow()

    // ── 回報詢問（第一版只記在手機，不送出）─────────────────────────
    private val _askReportEnabled = MutableStateFlow(false)
    /** 預設關閉：試用時每遇到障礙都跳詢問會擋住畫面。 */
    val askReportEnabled: StateFlow<Boolean> = _askReportEnabled.asStateFlow()

    private val _reportAsk = MutableStateFlow<ScanStatus?>(null)
    /** 不是 null 時，畫面顯示「要回報嗎？」卡片。 */
    val reportAsk: StateFlow<ScanStatus?> = _reportAsk.asStateFlow()

    init {
        addStatusListener(VibrationFeedback(app))
        addStatusListener(speech)
        addStatusListener { status ->
            testLog.onStatus(status)
            refreshLog()
        }
        addStatusListener { status ->
            if (status.kind == StatusKind.IN_PATH && _askReportEnabled.value && _reportAsk.value == null) {
                _reportAsk.value = status
                speech.say("要回報嗎？")
            }
        }
    }

    fun mark() {
        testLog.mark()
        refreshLog()
    }

    fun nextScene() {
        testLog.nextScene()
        refreshLog()
    }

    fun cycleSpeechMode() {
        speech.cycleMode()
    }

    fun toggleAskReport() {
        _askReportEnabled.value = !_askReportEnabled.value
        if (!_askReportEnabled.value) _reportAsk.value = null
    }

    /** accepted＝按「回報」；false＝按「不用」或逾時。第一版只記錄在手機。 */
    fun answerReport(accepted: Boolean) {
        val s = _reportAsk.value ?: return
        _reportAsk.value = null
        testLog.onReportAnswer(s, accepted)
        refreshLog()
        if (accepted) speech.say("已記錄在手機", flush = true)
    }

    private fun refreshLog() {
        _log.value = LogSummary(testLog.currentScene, testLog.size, testLog.lastLatencyMs())
    }

    /** 下一步：回報 API 也從這裡接。 */
    fun addStatusListener(listener: StatusListener) {
        listeners += listener
    }

    fun removeStatusListener(listener: StatusListener) {
        listeners -= listener
    }

    /** 畫面尺寸（像素），用來把影像座標換成螢幕座標。 */
    fun onViewSize(width: Int, height: Int) {
        viewWidth = width
        viewHeight = height
    }

    private fun onFrame(frame: DetectorFrame) {
        val vw = viewWidth
        val vh = viewHeight
        val onScreen = if (vw > 0 && vh > 0) {
            frame.objects.map { o ->
                o.copy(box = Viewport.fillCenter(o.box, frame.imageWidth, frame.imageHeight, vw, vh))
            }
        } else {
            frame.objects
        }

        val assessment = assessor.assess(onScreen)
        _frame.value = assessment

        stabilizer.offer(assessment.status)?.let { stable ->
            _stableStatus.value = stable
            listeners.forEach { it.onStableChange(stable) }
        }
    }

    override fun onCleared() {
        speech.shutdown()
        analysisExecutor.execute { detector?.close() }
        analysisExecutor.shutdown()
    }

    private companion object {
        const val TAG = "ScanViewModel"
    }
}
