package tw.hackathon.wuai.v2

import tw.hackathon.wuai.guide.TurnDetector
import tw.hackathon.wuai.guide.ObjectTracker
import android.app.Application
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import tw.hackathon.wuai.assess.CocoLabels
import tw.hackathon.wuai.assess.ObjectRole
import tw.hackathon.wuai.detect.MediaPipeObstacleDetector
import tw.hackathon.wuai.detect.YoloOnnxDetector
import tw.hackathon.wuai.guide.Band
import tw.hackathon.wuai.guide.GuideAssessor
import tw.hackathon.wuai.guide.GuideObject
import tw.hackathon.wuai.guide.GuideSpeaker
import tw.hackathon.wuai.guide.GuideUser
import tw.hackathon.wuai.guide.UnknownObstacle
import tw.hackathon.wuai.guide.Vibe
import tw.hackathon.wuai.eval.EvalLog
import tw.hackathon.wuai.eval.StaticGrid
import tw.hackathon.wuai.detect.ObstacleDetector
import tw.hackathon.wuai.judge.Analysis
import tw.hackathon.wuai.judge.AutoCalibration
import tw.hackathon.wuai.judge.AnnotatedObstacle
import tw.hackathon.wuai.judge.Annotate
import tw.hackathon.wuai.judge.AnnotateStep
import tw.hackathon.wuai.judge.Annotations
import tw.hackathon.wuai.judge.Assessment
import tw.hackathon.wuai.judge.Calibration
import tw.hackathon.wuai.judge.Consent
import tw.hackathon.wuai.judge.ConsentClassifier
import tw.hackathon.wuai.judge.DemoScenes
import tw.hackathon.wuai.judge.Grid
import tw.hackathon.wuai.judge.GroundLabel
import tw.hackathon.wuai.judge.ImageSize
import tw.hackathon.wuai.judge.JudgeEngine
import tw.hackathon.wuai.judge.JudgeParams
import tw.hackathon.wuai.judge.JudgeStabilizer
import tw.hackathon.wuai.judge.JudgeStatus
import tw.hackathon.wuai.judge.LiveReport
import tw.hackathon.wuai.judge.Mask
import tw.hackathon.wuai.judge.ParamSettings
import tw.hackathon.wuai.judge.Poly
import tw.hackathon.wuai.judge.Profile
import tw.hackathon.wuai.judge.Pt
import tw.hackathon.wuai.judge.Reason
import tw.hackathon.wuai.judge.Region
import tw.hackathon.wuai.judge.RegionKind
import tw.hackathon.wuai.judge.ScanInput
import tw.hackathon.wuai.judge.SourceKind
import tw.hackathon.wuai.judge.assessLiveScan
import tw.hackathon.wuai.judge.reasonText
import tw.hackathon.wuai.judge.scanRegion
import tw.hackathon.wuai.judge.summarizeScan
import tw.hackathon.wuai.road.EventSource
import tw.hackathon.wuai.road.EventStatus
import tw.hackathon.wuai.road.EventStore
import tw.hackathon.wuai.road.NewReport
import tw.hackathon.wuai.road.RoadEvent
import tw.hackathon.wuai.road.RouteLogic
import tw.hackathon.wuai.road.timeAgo
import tw.hackathon.wuai.segment.SegModel
import tw.hackathon.wuai.segment.SidewalkSegmenter
import java.security.SecureRandom
import java.util.concurrent.Executors
import kotlin.math.abs
import kotlin.math.hypot

enum class Screen {
    HUB, GUIDE, SOURCE, CALIBRATE, JUDGE, GRID, ANNOTATE, VIDEO, PARAMS,
    MANUAL_REPORT, REPORT_SEND, ROUTE, ROUTE_ALT, ADMIN, HISTORY, SETTINGS, QUICK_SCAN,
}

enum class AnnotMode { VIEW, ANNOTATE }

/** 物件框（影像像素）＋中文名稱。moving＝行人、狗、貓這類會移動的物體。 */
/** 一個偵測框。[en]、[score] 是模型原始名稱與信心，存訓練圖時一起記下。 */
data class DetBox(val poly: Poly, val label: String, val moving: Boolean, val en: String = "", val score: Float = 0f)

/** 一次 AI 掃描（給畫面畫色塊、給判斷用）。 */
class ScanState(
    val input: ScanInput,
    val sidewalk: Mask?,
    val painted: Boolean,
    val region: Region,
    val frameSec: Double?,
    val calib: Calibration?,
    val capturedAtMs: Long,
)

/** 畫面上顯示的判斷（即時鏡頭多一個「確認中」）。 */
data class JudgeView(
    val status: JudgeStatus,
    val title: String,
    val detail: String,
    val origin: String,
    val confirming: Boolean = false,
)

class ConsentDialog(val label: GroundLabel, val question: String, hint: String) {
    var hint by mutableStateOf(hint)
}

sealed interface SendState {
    data object Idle : SendState
    data object Sending : SendState
    data class Failed(val message: String) : SendState
    data class Done(val event: RoadEvent) : SendState
}

class V2ViewModel(app: Application) : AndroidViewModel(app) {

    val config = ConfigLoader.load(app)
    val events = EventStore(config)
    val voice = Voice(app)

    // ── 導覽 ─────────────────────────────────────────────
    val backStack = mutableStateListOf(Screen.HUB)
    val screen: Screen get() = backStack.last()

    fun go(s: Screen) {
        if (backStack.last() != s) backStack.add(s)
    }

    fun back(): Boolean {
        if (backStack.size <= 1) return false
        val leaving = backStack.removeAt(backStack.lastIndex)
        if (leaving == Screen.VIDEO || leaving == Screen.JUDGE) playing = false
        if (leaving == Screen.GUIDE) stopGuide()
        return true
    }

    fun home() {
        playing = false
        stopGuide()
        backStack.clear()
        backStack.add(Screen.HUB)
    }

    // ── 設定 ─────────────────────────────────────────────
    var segmentIndex by mutableIntStateOf(0)
    val segmentId: String get() = config.segments[segmentIndex].id
    val segmentName: String get() = config.segments[segmentIndex].name
    fun nextSegment() {
        segmentIndex = (segmentIndex + 1) % config.segments.size
        closeDialog()
    }

    var profileId by mutableStateOf(config.profiles.first().id)
    val profile: Profile get() = config.profiles.firstOrNull { it.id == profileId } ?: config.profiles.first()

    var settings by mutableStateOf(ParamSettings())
        private set
    private var userSettings: ParamSettings? = null

    val params: JudgeParams get() = settings.resolve(profile, kind)

    fun updateSettings(s: ParamSettings) {
        settings = s
        if (calibPts.size == 4) rebuildCalibration(quiet = true)
        resetLive(if (liveConfirmed) Reason.LIVE_SCANNING else Reason.LIVE_CALIBRATION_REQUIRED)
        reanalyze()
    }

    var voiceOn by mutableStateOf(true)
    /** 物件框預設開啟：一開鏡頭就看得到偵測到的機車、行人等。 */
    var boxesOn by mutableStateOf(true)
        private set

    fun toggleBoxes() {
        boxesOn = !boxesOn
        if (!boxesOn) detections = emptyList()
        reanalyze()
    }

    // ── 畫面來源 ─────────────────────────────────────────
    var kind by mutableStateOf<SourceKind?>(null)
        private set
    /** 照片、影片、示範畫面的目前畫面。 */
    var frame by mutableStateOf<Bitmap?>(null)
        private set
    /** 即時鏡頭影像的尺寸（校正與換算座標用）。 */
    var liveSize by mutableStateOf<ImageSize?>(null)
        private set
    @Volatile private var latestLive: Bitmap? = null
    /** 即時鏡頭每收到一幀就加 1（疊圖在繪製時讀它，用來觸發重畫）。 */
    var liveTick by mutableLongStateOf(0L)
        private set
    var demoKey by mutableStateOf(DemoScenes.Key.MIDDLE)

    val imageSize: ImageSize?
        get() = if (kind == SourceKind.LIVE) liveSize else frame?.let { ImageSize(it.width, it.height) }

    private fun resetSource(k: SourceKind) {
        playing = false
        if (k != SourceKind.LIVE) gravitySensor.stop()
        autoCalibOn = false
        autoActive = false
        autoStatus = null
        autoPose = null
        closeDialog()
        userSettings?.let { if (k != SourceKind.DEMO) { settings = it; userSettings = null } }
        kind = k
        calibPts.clear()
        calib = null
        liveConfirmed = false
        clearAnnotations()
        scan = null
        detections = emptyList()
        analysis = null
        judgeView = null
        stabilizer.reset()
        lastAlertAt = 0L
        liveReport = null
        scanStatus = "選擇照片、影片或開啟鏡頭後會自動掃描。"
        video?.close()
        video = null
        mode = if (k == SourceKind.DEMO) AnnotMode.VIEW else AnnotMode.ANNOTATE
    }

    fun startLive() {
        resetSource(SourceKind.LIVE)
        profileId = "manual" // 即時判斷固定用手動輪椅 90 公分
        frame = null
        scanStatus = "正在開啟鏡頭，會自動掃描人行道並偵測物體。第一次要載入模型，約需幾秒。"
        judgeView = viewOf(Assessment(JudgeStatus.UNKNOWN, Reason.LIVE_CALIBRATION_REQUIRED), "鏡頭掃描＋地面校正")
        startAutoCalibration()
        go(Screen.JUDGE) // 自動校正：不用貼膠帶、不用點四角；要更準可按「精準校正」
    }

    fun startDemo(key: DemoScenes.Key) {
        val saved = userSettings ?: settings
        resetSource(SourceKind.DEMO)
        userSettings = saved
        demoKey = key
        val scene = DemoScenes.build(key)
        settings = settings.copy(
            rectWidthCm = DemoScenes.RECT.widthCm, rectLengthCm = DemoScenes.RECT.lengthCm,
            nearCm = DemoScenes.RECT.nearCm, edgeLeftCm = 0.0, edgeRightCm = 0.0, rangeCm = null,
        )
        frame = renderDemo(scene)
        calibPts.addAll(DemoScenes.CALIB_PTS)
        calib = scene.calibration
        annotations = Annotations(
            floor = scene.floor,
            obstacles = scene.obstacles.map { AnnotatedObstacle(it.poly, it.category, it.label) },
            occluders = scene.occluders,
        )
        scanStatus = "目前為內建示範，通行結果使用預設標註。"
        reanalyze()
        go(Screen.JUDGE)
    }

    fun openMedia(uri: Uri, isVideo: Boolean) {
        viewModelScope.launch {
            try {
                if (isVideo) {
                    val v = withContext(Dispatchers.IO) { VideoFrames(getApplication(), uri) }
                    resetSource(SourceKind.VIDEO)
                    video = v
                    videoTime = 0.0
                    frame = withContext(Dispatchers.IO) { v.frameAt(0.0) }
                    scanStatus = "請先暫停在要判斷的畫面，完成地面校正。"
                    go(Screen.VIDEO)
                } else {
                    val bmp = withContext(Dispatchers.IO) { loadImage(getApplication(), uri) } ?: error("無法讀取照片")
                    resetSource(SourceKind.IMAGE)
                    frame = bmp
                    scanFrame(bmp, null)
                    go(Screen.CALIBRATE)
                }
            } catch (t: Throwable) {
                notice = "無法開啟：${t.message}"
            }
        }
    }

    /** CameraX 分析執行緒呼叫。 */
    fun onLiveFrame(bmp: Bitmap) {
        latestLive = bmp
        val frameMs = System.currentTimeMillis() // 畫面擷取時間（測試紀錄算延遲用）
        if (eval.recording && guideOn) {
            eval.frames.incrementAndGet()
            if (!guidePaused) eval.offerFrame(bmp, frameMs)
        }
        val size = ImageSize(bmp.width, bmp.height)
        viewModelScope.launch {
            if (liveSize != size) liveSize = size
            liveTick++ // 每一幀讓疊圖重畫一次，相機預覽（TextureView）才會跟著更新
            pendingSaved?.let { if (it.size == size) applySavedCalibration(it) }
            updateAutoCalibration(size)
        }
        val now = System.currentTimeMillis()
        if (kind != SourceKind.LIVE) return
        // 人行道掃描：一開鏡頭就開始（未校正時掃畫面下半部）；通行寬度判斷要等校正完成
        if (!scanBusy && now >= nextScanAt) {
            scanBusy = true
            if (eval.recording) eval.scans.incrementAndGet()
            viewModelScope.launch { scanFrame(bmp, null) }
        }
        // 物件偵測：比人行道掃描快很多，每 0.25 秒一次
        if (boxesOn && !detBusy && now >= nextDetAt) {
            detBusy = true
            viewModelScope.launch {
                try {
                    val boxes = withContext(detDispatcher) { detect(bmp) }
                    if (kind == SourceKind.LIVE && boxesOn) detections = boxes
                    if (kind == SourceKind.LIVE) guideUpdate(boxes, bmp, frameMs)
                } catch (t: Throwable) {
                    Log.w(TAG, "物件偵測失敗", t)
                } finally {
                    detBusy = false
                    nextDetAt = System.currentTimeMillis() + 60 // 偵測本身約 0.2 秒，做完稍等就做下一次
                }
            }
        }
    }

    /** 不校正，直接看人行道掃描與物件偵測（通行寬度判斷會顯示「無法確認」）。 */
    fun skipCalibration() {
        if (screen == Screen.CALIBRATE) backStack.removeAt(backStack.lastIndex)
        go(Screen.JUDGE)
    }

    // ── 地面校正 ─────────────────────────────────────────
    val calibPts = mutableStateListOf<Pt>()
    var calib by mutableStateOf<Calibration?>(null)
        private set
    var liveConfirmed by mutableStateOf(false)
        private set

    fun addCalibPoint(p: Pt) {
        if (autoActive || autoCalibOn) {
            // 使用者開始手動點四角：改成精準模式，清掉自動產生的校正
            autoCalibOn = false
            autoActive = false
            autoStatus = null
            calibPts.clear()
            calib = null
            liveConfirmed = false
        }
        if (calibPts.size >= 4) { calibPts.clear(); calib = null }
        calibPts.add(p)
        if (calibPts.size == 4) rebuildCalibration(quiet = false)
    }

    fun undoCalibPoint() {
        if (calibPts.isNotEmpty()) calibPts.removeAt(calibPts.lastIndex)
        calib = null
        liveConfirmed = false
        resetLive(Reason.LIVE_CALIBRATION_REQUIRED)
    }

    fun clearCalibration() {
        calibPts.clear()
        calib = null
        liveConfirmed = false
        pendingPoly = null
        resetLive(Reason.LIVE_CALIBRATION_REQUIRED)
        reanalyze()
    }

    private fun rebuildCalibration(quiet: Boolean) {
        val size = imageSize
        calib = if (size != null && calibPts.size == 4) Calibration.make(calibPts.toList(), settings.rect, size) else null
        if (calib == null && !quiet) {
            notice = "校正失敗：請確認實際尺寸，並依近左、近右、遠右、遠左重點四角。"
            calibPts.clear()
        }
        scan = scan?.takeIf { kind == SourceKind.IMAGE } // 校正改了，影片／鏡頭的掃描範圍也要重算
        reanalyze()
    }

    fun toggleLiveConfirm() {
        if (!liveConfirmed && calib == null) { notice = "請先完成四點地面校正。"; return }
        liveConfirmed = !liveConfirmed
        resetLive(if (liveConfirmed) Reason.LIVE_SCANNING else Reason.LIVE_CALIBRATION_REQUIRED)
    }

    val calibReady: Boolean get() = calib != null && (kind != SourceKind.LIVE || liveConfirmed)

    fun finishCalibration() {
        when (kind) {
            SourceKind.VIDEO -> { back(); frame?.let { f -> viewModelScope.launch { scanFrame(f, videoTime) } } }
            SourceKind.IMAGE -> { reanalyze(); backStack.removeAt(backStack.lastIndex); go(Screen.JUDGE) }
            else -> {
                saveCalibration() // 輪椅支架固定後做一次，下次導引自動套用
                if (guideOn) back() // 從導引進來的，回到導引
                else { backStack.removeAt(backStack.lastIndex); go(Screen.JUDGE) }
            }
        }
    }

    // ── 人工標註 ─────────────────────────────────────────
    var mode by mutableStateOf(AnnotMode.VIEW)
    var annotations by mutableStateOf(Annotations())
        private set
    val draft = mutableStateListOf<Pt>()
    var pendingPoly by mutableStateOf<Poly?>(null)
        private set
    var annotCategory by mutableStateOf("goods")
    private var annotTime: Double? = null
    var notice by mutableStateOf<String?>(null)

    val annotStep: AnnotateStep get() = Annotate.step(calibPts.size, calib != null, pendingPoly != null)
    val annotHint: String
        get() = if (mode == AnnotMode.VIEW) "檢視模式：白線是候選動線、紅線是瓶頸截面。要校正或圈範圍，請按「標註」。"
        else Annotate.hint(annotStep, calibPts.size, draft.size, kind == SourceKind.LIVE)

    fun tapAnnotate(p: Pt) {
        if (mode != AnnotMode.ANNOTATE) return
        if (kind == SourceKind.VIDEO && playing) playing = false
        when (annotStep) {
            AnnotateStep.CALIB -> addCalibPoint(p)
            AnnotateStep.CHOOSE -> notice = "請先選剛圈好的範圍是什麼，或按「復原一點」修改。"
            AnnotateStep.DRAW -> {
                if (kind == SourceKind.LIVE) { notice = "即時鏡頭持續變動。請用照片或暫停影片做人工標註。"; return }
                if (kind == SourceKind.VIDEO) annotTime = videoTime
                val w = imageSize?.width ?: 1000
                if (draft.size >= 3 && hypot(draft[0].x - p.x, draft[0].y - p.y) < w * 0.02) { closeDraft(); return }
                draft.add(p)
            }
        }
    }

    fun closeDraft() {
        if (draft.size < 3) { notice = "至少要點 3 個點才能圍出範圍。"; return }
        pendingPoly = draft.toList()
        draft.clear()
    }

    fun chooseRegion(k: RegionKind) {
        val poly = pendingPoly ?: return
        annotations = when (k) {
            RegionKind.OBSTACLE -> annotations.copy(
                obstacles = annotations.obstacles + AnnotatedObstacle(poly, annotCategory, config.categoryName(annotCategory)),
            )
            RegionKind.OCCLUDER -> annotations.copy(occluders = annotations.occluders + listOf(poly))
            RegionKind.FLOOR -> annotations.copy(floor = annotations.floor + listOf(poly))
        }
        pendingPoly = null
        annotTime = if (kind == SourceKind.VIDEO) videoTime else null
        notice = "已標為「${k.zh}」。可以繼續圈下一個範圍，或按「檢視」看結果。"
        reanalyze()
    }

    fun undoAnnot() {
        when (annotStep) {
            AnnotateStep.CALIB -> undoCalibPoint()
            AnnotateStep.CHOOSE -> { draft.addAll(pendingPoly.orEmpty()); pendingPoly = null }
            AnnotateStep.DRAW -> if (draft.isNotEmpty()) draft.removeAt(draft.lastIndex)
        }
    }

    fun clearAnnotations() {
        annotations = Annotations()
        draft.clear()
        pendingPoly = null
        annotTime = null
        reanalyze()
    }

    private fun dropStaleAnnotations() {
        val t = annotTime ?: return
        if (kind == SourceKind.VIDEO && abs(videoTime - t) > 0.05) {
            clearAnnotations()
            notice = "畫面已改變，先前的人工標註只適用於當時的影格，已清除。"
        }
    }

    // ── 影片 ─────────────────────────────────────────────
    private var video: VideoFrames? = null
    val videoDuration: Double get() = video?.durationSec ?: 0.0
    var videoTime by mutableDoubleStateOf(0.0)
        private set
    var jumpSec by mutableDoubleStateOf(5.0)
    private var playJob: Job? = null
    private val playingState = mutableStateOf(false)
    var playing: Boolean
        get() = playingState.value
        set(value) {
            val was = playingState.value
            playingState.value = value
            if (value) startPlayback() else if (was) { playJob?.cancel(); reanalyze() }
        }

    private fun startPlayback() {
        playJob?.cancel()
        dropStaleAnnotations()
        playJob = viewModelScope.launch {
            var last = System.currentTimeMillis()
            while (isActive && playing) {
                val v = video ?: break
                val now = System.currentTimeMillis()
                val t = (videoTime + (now - last) / 1000.0).coerceAtMost(v.durationSec)
                last = now
                val bmp = withContext(Dispatchers.IO) { v.frameAt(t) }
                videoTime = t
                if (bmp != null) frame = bmp
                if (bmp != null && !scanBusy && now >= nextScanAt) {
                    scanBusy = true
                    launch { scanFrame(bmp, t) }
                }
                if (t >= v.durationSec) { playing = false; break }
                delay(120)
            }
        }
    }

    fun seekBy(deltaSec: Double) = seekTo(videoTime + deltaSec)

    fun seekTo(sec: Double) {
        val v = video ?: return
        playing = false
        val t = sec.coerceIn(0.0, v.durationSec)
        viewModelScope.launch {
            val bmp = withContext(Dispatchers.IO) { v.frameAt(t) }
            videoTime = t
            if (bmp != null) frame = bmp
            scan = null
            stabilizer.reset()
            closeDialog()
            dropStaleAnnotations()
            bmp?.let { scanFrame(it, t) }
        }
    }

    /** 「85」或「1:25」→ 秒。 */
    fun parseTime(text: String): Double? {
        val t = text.trim()
        if (t.isEmpty()) return null
        val parts = t.split(":", "：")
        return try {
            if (parts.size == 1) parts[0].toDouble() else parts[0].toDouble() * 60 + parts[1].toDouble()
        } catch (_: NumberFormatException) { null }
    }

    // ── AI 掃描與判斷 ────────────────────────────────────
    private val segExecutor = Executors.newSingleThreadExecutor()
    private val segDispatcher = segExecutor.asCoroutineDispatcher()
    private var segmenter: SidewalkSegmenter? = null
    private var detector: ObstacleDetector? = null
    private val detExecutor = Executors.newSingleThreadExecutor()
    private val detDispatcher = detExecutor.asCoroutineDispatcher()
    @Volatile private var scanBusy = false
    @Volatile private var nextScanAt = 0L
    @Volatile private var detBusy = false
    @Volatile private var nextDetAt = 0L

    var scan by mutableStateOf<ScanState?>(null)
        private set
    var scanStatus by mutableStateOf("選擇照片、影片或開啟鏡頭後會自動掃描。")
        private set
    var detections by mutableStateOf<List<DetBox>>(emptyList())
        private set

    /** 給畫面與 TalkBack 的「偵測到：機車、行人」。 */
    val detectedText: String?
        get() = detections.map { it.label }.distinct().takeIf { it.isNotEmpty() }?.joinToString("、", prefix = "偵測到：")
    var analysis by mutableStateOf<Analysis?>(null)
        private set
    var grid by mutableStateOf<Grid?>(null)
        private set
    var judgeView by mutableStateOf<JudgeView?>(null)
        private set
    private var liveReport: LiveReport? = null
    private val stabilizer = JudgeStabilizer()
    private var lastAlertAt = 0L
    private var judgedScan: ScanState? = null

    /** 優先用自訓模型（台灣騎樓街景，認得招牌、三角錐、攤販桌椅…）；沒有或載入失敗就退回 EfficientDet。 */
    private fun createDetector(): ObstacleDetector {
        val app = getApplication<Application>()
        if (YoloOnnxDetector.available(app)) {
            try {
                return YoloOnnxDetector(app).also { viewModelScope.launch { detectorName = "自訓 YOLO11n（台灣騎樓）" } }
            } catch (t: Throwable) {
                Log.w(TAG, "自訓模型載入失敗，改用 EfficientDet", t)
            }
        }
        viewModelScope.launch { detectorName = "EfficientDet（COCO）" }
        return try {
            MediaPipeObstacleDetector(app, LITE2, 0.35f, 15)
        } catch (t: Throwable) {
            MediaPipeObstacleDetector(app, MediaPipeObstacleDetector.MODEL_ASSET, 0.4f, 15)
        }
    }

    /** 在 detExecutor 上呼叫。只保留 CocoLabels 裡的障礙物與會移動的物體。 */
    private fun detect(bmp: Bitmap): List<DetBox> {
        val d = detector ?: try {
            createDetector().also {
                detector = it
                Log.i(TAG, "物件偵測模型：$detectorName")
            }
        } catch (t: Throwable) {
            viewModelScope.launch { notice = "物件偵測模型載入失敗：${t.message}"; boxesOn = false }
            return emptyList()
        }
        // MediaPipe 用完會回收傳進去的 Bitmap；人行道掃描可能同時在用同一張，所以給它一份複本
        val copy = bmp.copy(Bitmap.Config.ARGB_8888, false) ?: return emptyList()
        val t0 = System.nanoTime()
        val found = d.detect(copy, System.currentTimeMillis())
        val ms = (System.nanoTime() - t0) / 1_000_000
        detectMsAvg = if (detectMsAvg == 0L) ms else (detectMsAvg * 4 + ms) / 5
        if (++detectCount % 20 == 0L) Log.i(TAG, "物件偵測平均 $detectMsAvg ms（${found.size} 個）")
        return found.mapNotNull { o ->
            val info = CocoLabels.lookup(o.labelEn) ?: return@mapNotNull null
            val b = o.box
            val l = (b.left * bmp.width).toDouble(); val t = (b.top * bmp.height).toDouble()
            val r = (b.right * bmp.width).toDouble(); val bt = (b.bottom * bmp.height).toDouble()
            // 不確定時不猜名稱，改說「障礙物」：
            //  - 自訓模型：已用每類門檻過濾；雜物、垃圾桶、圍籬準確度還不夠，一律說「障礙物」
            //  - EfficientDet：信心低於 0.5（例如披著外套的椅子被認成床墊）
            val sure = if (d is YoloOnnxDetector) o.labelEn !in YoloOnnxDetector.WEAK else o.score >= SURE_SCORE
            DetBox(
                listOf(Pt(l, t), Pt(r, t), Pt(r, bt), Pt(l, bt)),
                if (sure) info.nameZh else "障礙物",
                sure && info.role == ObjectRole.MOVING,
                o.labelEn, o.score,
            )
        }
    }

    fun rescan() {
        nextScanAt = 0
        val f = if (kind == SourceKind.LIVE) latestLive else frame
        if (f != null && !scanBusy) {
            scanBusy = true
            viewModelScope.launch { scanFrame(f, if (kind == SourceKind.VIDEO) videoTime else null) }
        }
    }

    private suspend fun scanFrame(bmp: Bitmap, frameSec: Double?) {
        val k = kind ?: return
        if (k == SourceKind.DEMO) { scanBusy = false; return }
        val c = calib
        val region = scanRegion(k, bmp.width, bmp.height, c)
        if (region == null) {
            scanStatus = "校正範圍沒有落在前方 4 公尺內的可見路面，請重做地面校正。"
            scanBusy = false
            return
        }
        if (scan == null) scanStatus = if (segmenter == null) "正在載入模型並掃描人行道…" else "正在掃描人行道…"
        try {
            val (state, boxes) = withContext(segDispatcher) {
                val seg = segmenter?.takeIf { it.model == segModel } ?: SidewalkSegmenter(getApplication(), segModel).also { segmenter = it }
                val r = seg.segment(bmp, region)
                val summary = summarizeScan(r.labels, r.pixels, nearOnly = k == SourceKind.VIDEO || k == SourceKind.LIVE)
                val st = ScanState(
                    ScanInput(r.labels, summary.sidewalk, summary.painted, region),
                    summary.sidewalk, summary.painted, region, frameSec, c, System.currentTimeMillis(),
                )
                describe(k, st, summary.possibleObstacles, frameSec)
                st
            }.let { st ->
                // 即時鏡頭的物件偵測在 onLiveFrame 另外跑；照片、影片在這裡跑一次
                val boxes = if (boxesOn && k != SourceKind.LIVE) withContext(detDispatcher) { detect(bmp) } else null
                st to boxes
            }
            // 期間換了來源或校正就丟掉；自動校正只是隨手機姿態微調，照用（否則走路時結果常被丟掉）
            if (kind != k || (calib !== c && !(autoActive && c != null && calib != null))) return
            scan = state
            if (k == SourceKind.LIVE) updateUnknownBand(state, bmp.width, bmp.height)
            if (boxes != null) detections = boxes
            if (k == SourceKind.LIVE) handleLiveScan(state) else reanalyze()
        } catch (t: Throwable) {
            Log.w(TAG, "掃描失敗", t)
            scanStatus = "人行道掃描失敗，請按「重新掃描」。（${t.message}）"
        } finally {
            scanBusy = false
            // 導引時掃快一點（太近、認不出的東西靠這個）
            nextScanAt = System.currentTimeMillis() + if (guideOn) 900 else 1500
        }
    }

    private fun describe(k: SourceKind, s: ScanState, possible: List<String>, sec: Double?) {
        val scene = when {
            s.painted -> "已標示疑似藍綠色人行標線區（白色斜線），路面用途待確認。"
            s.sidewalk != null -> "已標示可見的人行道（白色點）。"
            else -> "這一格未標出可信的人行道色塊。通行判斷請看結果。"
        }
        val time = if (k == SourceKind.VIDEO && sec != null) "影片 %.1f 秒。".format(sec) else ""
        val scope = when {
            k != SourceKind.VIDEO && k != SourceKind.LIVE -> ""
            s.region.endCm == null -> "範圍：畫面近端（尚未校正距離）。"
            else -> "範圍：校正區內，最遠前方 %.1f 公尺。".format(s.region.endCm / 100)
        }
        val obs = if (possible.isNotEmpty()) "疑似靠近人行道的物體：${possible.joinToString("、")}。" else ""
        viewModelScope.launch { scanStatus = "掃描完成。$time$scope$scene$obs" }
    }

    private fun resetLive(reason: Reason) {
        liveReport = null
        if (kind != SourceKind.LIVE) return
        closeDialog()
        grid = null
        judgeView = viewOf(Assessment(JudgeStatus.UNKNOWN, reason), "鏡頭掃描＋地面校正")
    }

    private fun handleLiveScan(s: ScanState) {
        val c = calib ?: return
        if (!liveConfirmed) return
        if (guideOn && guideUser == GuideUser.BLIND) return // 視障者用校正算距離與方位，不判斷輪椅寬度
        val p = params
        val la = assessLiveScan(s.input, c, p)
        val report = LiveReport.update(liveReport, la.result.status)
        liveReport = report
        grid = la.grid
        val origin = "鏡頭掃描＋地面校正"
        if (la.result.status == JudgeStatus.BLOCKED && report.blocked < 3) {
            judgeView = viewOf(Assessment(JudgeStatus.UNKNOWN, Reason.LIVE_CONFIRMING_BLOCK), origin)
                .copy(title = "確認中（${report.blocked}/3 影格）", confirming = true)
            return
        }
        analysis = Analysis(la.grid, la.result, origin, listOfNotNull(la.obstacle?.let { GroundLabel(null, it.label, it.category, true) }))
        judgeView = viewOf(la.result, origin, la.obstacle?.label)
        if (report.clear >= 2 && dialog != null) closeDialog()
        if (report.shouldPrompt) {
            if (pendingReport != null) { liveReport = report.copy(prompted = false); return }
            askReport(GroundLabel(null, la.obstacle?.label, la.obstacle?.category ?: "other", fromModel = true))
        }
    }

    /** 照片、影片、示範畫面：重新判斷目前畫面。 */
    fun reanalyze() {
        val k = kind ?: return
        if (k == SourceKind.LIVE) return
        val s = currentScan()
        val a = JudgeEngine.analyze(
            k, calib, params, s?.input, s?.frameSec, annotations,
            if (boxesOn) detections.map { it.poly } else emptyList(),
        )
        analysis = a
        grid = a.grid
        val label = a.labels.firstOrNull()?.label
        judgeView = viewOf(a.result, a.origin, label)
        val dynamic = k == SourceKind.VIDEO && playing
        if (!dynamic || (s != null && s !== judgedScan)) {
            judgedScan = s
            val (prev, stable) = stabilizer.offer(a.result.status, dynamic)
            if (a.result.status != JudgeStatus.BLOCKED && dialog != null) closeDialog()
            val now = System.currentTimeMillis()
            if (stable == JudgeStatus.BLOCKED && prev != JudgeStatus.BLOCKED && now - lastAlertAt > 15_000) {
                lastAlertAt = now
                askReport(JudgeEngine.nearestLabel(a.labels, a.result.bottleneck?.yCm))
            }
        } else if (s == null) {
            stabilizer.reset()
            closeDialog()
        }
    }

    private fun currentScan(): ScanState? {
        val s = scan ?: return null
        return when (kind) {
            SourceKind.IMAGE -> s
            SourceKind.VIDEO -> {
                val limit = if (playing) 4.0 else 0.05
                if (s.calib === calib && s.frameSec != null && abs(videoTime - s.frameSec) < limit) s else null
            }
            else -> null
        }
    }

    private fun viewOf(r: Assessment, origin: String, label: String? = null): JudgeView {
        val detail = when {
            r.status == JudgeStatus.BLOCKED && label != null -> "前方有$label，" + r.reasonText(params.requiredCm)
            r.status == JudgeStatus.CANDIDATE -> r.reason.zh + "。只描述已校正的前方一小段，請繼續留意路況。"
            else -> r.reasonText(params.requiredCm)
        }
        return JudgeView(r.status, r.status.zh, detail, origin)
    }

    // ── 回報 ─────────────────────────────────────────────
    var dialog by mutableStateOf<ConsentDialog?>(null)
        private set
    var pendingReport by mutableStateOf<NewReport?>(null)
        private set
    var sendState by mutableStateOf<SendState>(SendState.Idle)
        private set
    var reportMsg by mutableStateOf<String?>(null)
    private var consentJob: Job? = null

    private fun askReport(lab: GroundLabel) {
        if (dialog != null || pendingReport != null) return
        val q = (if (lab.label != null) "前方有${lab.label}，通行空間不足。" else "前方輪椅通行空間不足。") + "要回報這個路段嗎？"
        val d = ConsentDialog(lab, q, if (voiceOn && voice.canListen) "" else "請按「回報」或「不用」。")
        dialog = d
        vibrate()
        if (!voiceOn) return
        consentJob = viewModelScope.launch {
            voice.say(q)
            listenConsent(d, 2)
        }
    }

    private suspend fun listenConsent(d: ConsentDialog, tries: Int) {
        if (dialog !== d) return
        if (!voice.canListen) {
            d.hint = if (!voice.hasMicPermission()) "沒有麥克風權限，請按按鈕回答。" else "這支手機不支援語音聆聽，請按按鈕。"
            return
        }
        d.hint = "聆聽中…請說「好」或「不用」"
        val heard = voice.listenOnce(6000)
        if (dialog !== d) return
        d.hint = if (heard.isNotEmpty()) "聽到：「$heard」" else "沒有聽到回答"
        when (ConsentClassifier.classify(heard)) {
            Consent.YES -> return confirmReport("語音同意")
            Consent.NO -> return declineReport()
            Consent.UNCLEAR -> Unit
        }
        if (tries > 1) {
            voice.say("抱歉，沒有聽清楚。要回報嗎？請說好，或是不用。")
            return listenConsent(d, tries - 1)
        }
        d.hint += "。沒有聽清楚，請按按鈕。"
        voice.say("請按畫面上的按鈕。")
    }

    fun closeDialog() {
        consentJob?.cancel()
        voice.stop()
        dialog = null
    }

    fun confirmReport(how: String) {
        val lab = dialog?.label ?: return
        closeDialog()
        val source = if (lab.fromModel) EventSource.AUTO else EventSource.TRIGGER
        submitReport(
            lab.category, source,
            "${if (lab.label != null) lab.label + "縮窄通道，" else ""}輪椅通行空間不足（$how；${if (source == EventSource.AUTO) "鏡頭與地面校正推估" else "人工標註"}）",
        )
    }

    fun declineReport() {
        closeDialog()
        reportMsg = "好的，不回報。"
        if (voiceOn) viewModelScope.launch { voice.say("好的，不回報。") }
    }

    // 手動回報
    var manualHint by mutableStateOf<String?>(null)
        private set
    var manualHeardCategory by mutableStateOf<String?>(null)
        private set
    private var manualJob: Job? = null

    fun openManualReport() {
        if (pendingReport != null) { notice = "請先完成或結束上一筆回報。"; go(Screen.REPORT_SEND); return }
        manualHint = null
        manualHeardCategory = null
        go(Screen.MANUAL_REPORT)
        if (voiceOn) listenManual()
    }

    fun listenManual() {
        manualJob?.cancel()
        manualJob = viewModelScope.launch {
            voice.say("要回報什麼？例如機車、雜物、招牌，或是落差。")
            if (!voice.canListen) {
                manualHint = if (!voice.hasMicPermission()) "沒有麥克風權限，請按下方按鈕選擇。" else null
                return@launch
            }
            manualHint = "聆聽中…"
            val heard = voice.listenOnce(6000)
            val cat = ConsentClassifier.categoryOf(heard)
            manualHeardCategory = cat
            manualHint = when {
                cat != null -> "聽到「$heard」。若要回報${config.categoryName(cat)}，請按下對應按鈕。"
                heard.isNotEmpty() -> "聽到：「$heard」，請按下方按鈕選擇。"
                else -> "沒有聽到，請按下方按鈕選擇。"
            }
        }
    }

    fun manualReport(category: String) {
        manualJob?.cancel()
        voice.stop()
        submitReport(category, EventSource.MANUAL, "使用者手動回報：${config.categoryName(category)}（按鈕）")
    }

    private fun submitReport(category: String, source: EventSource, summary: String) {
        if (pendingReport != null) { notice = "請先完成或結束上一筆回報。"; return }
        pendingReport = NewReport(newId(), segmentId, category, source, summary, System.currentTimeMillis())
        go(Screen.REPORT_SEND)
        sendPending()
    }

    fun sendPending() {
        val ev = pendingReport ?: return
        if (sendState == SendState.Sending) return
        sendState = SendState.Sending
        viewModelScope.launch {
            try {
                val saved = withContext(Dispatchers.Default) { events.create(ev).event }
                pendingReport = null
                sendState = SendState.Done(saved)
                reportMsg = "已回報：${config.segmentName(saved.segmentId)}，狀態「${saved.status.zh}」。"
                if (voiceOn) voice.say("已回報，目前狀態是${saved.status.zh}。")
            } catch (t: Throwable) {
                sendState = SendState.Failed(t.message ?: "未知錯誤")
                if (voiceOn) voice.say("回報沒有送出，請按重新送出。")
            }
        }
    }

    fun discardReport() {
        if (sendState == SendState.Sending || pendingReport == null) return
        pendingReport = null
        sendState = SendState.Idle
        notice = "已結束這筆待送回報。"
    }

    private fun newId(): String {
        val b = ByteArray(12)
        SecureRandom().nextBytes(b)
        return "ev_" + b.joinToString("") { "%02x".format(it) }
    }

    // ── 路線提醒（使用者 B）──────────────────────────────
    var routeId by mutableStateOf(config.routes.first().id)
        private set
    var routeMsg by mutableStateOf<String?>(null)
        private set
    var routeExpiredMsg by mutableStateOf<String?>(null)
        private set
    var routeHasReports by mutableStateOf(false)
        private set
    var routeActionsVisible by mutableStateOf(false)
        private set
    var routeAltMsg by mutableStateOf<String?>(null)
        private set
    var switchedTo by mutableStateOf<tw.hackathon.wuai.road.Route?>(null)
        private set
    private val seen = HashSet<String>()
    private var watchJob: Job? = null
    var watch by mutableStateOf(false)
        private set

    fun nextRoute() {
        val i = config.routes.indexOfFirst { it.id == routeId }
        selectRoute(config.routes[(i + 1) % config.routes.size].id)
    }

    private fun selectRoute(id: String) {
        routeId = id
        seen.clear()
        routeMsg = null
        routeExpiredMsg = null
        routeAltMsg = null
        routeActionsVisible = false
    }

    fun checkRoute(fromWatch: Boolean = false) {
        if (!fromWatch) { routeAltMsg = null; seen.clear() }
        val route = config.route(routeId) ?: return
        val now = System.currentTimeMillis()
        val c = RouteLogic.check(route, events.list(), now)
        val fresh = c.active.filter { it.id !in seen }
        routeMsg = RouteLogic.summaryText(config, c, now)
        routeExpiredMsg = RouteLogic.expiredText(c)
        routeHasReports = c.active.isNotEmpty()
        if (c.active.isNotEmpty()) {
            c.active.forEach { seen += it.id }
            if (!fromWatch || fresh.isNotEmpty()) {
                routeActionsVisible = true
                if (voiceOn) viewModelScope.launch { voice.say("目前路線有路障回報，要看替代路線嗎？") }
            }
        } else {
            routeActionsVisible = false
        }
    }

    fun toggleWatch() {
        watch = !watch
        watchJob?.cancel()
        if (watch) {
            checkRoute()
            watchJob = viewModelScope.launch {
                while (isActive) { delay(5000); checkRoute(fromWatch = true) }
            }
        }
    }

    fun keepRoute() {
        routeActionsVisible = false
        routeAltMsg = "維持原路線。接近回報路段時請留意。"
    }

    fun tryAlternative() {
        val now = System.currentTimeMillis()
        val text: String
        when (val alt = RouteLogic.alternative(config, routeId, events.list(), now)) {
            RouteLogic.Alternative.NoneWalked -> text = "目前沒有事先走查過的替代路線，無法確認。"
            RouteLogic.Alternative.AltHasReports -> text = "替代路線仍有有效或過期的路障回報，路況待確認。仍維持目前路線。"
            is RouteLogic.Alternative.Switched -> {
                selectRoute(alt.route.id)
                switchedTo = alt.route
                val ago = timeAgo(alt.route.checkedAtMs, now)
                if (voiceOn) viewModelScope.launch { voice.say("已切換到${alt.route.name}，最近走查時間$ago。") }
                checkRoute(fromWatch = true)
                go(Screen.ROUTE_ALT)
                return
            }
        }
        routeAltMsg = text
        if (voiceOn) viewModelScope.launch { voice.say(text) }
    }

    // ── 治理端 ───────────────────────────────────────────
    var eventsVersion by mutableIntStateOf(0)
        private set
    var nowMs by mutableLongStateOf(System.currentTimeMillis())
        private set

    fun setEventStatus(id: String, status: EventStatus) {
        try { events.setStatus(id, status) } catch (t: Throwable) { notice = "更新失敗：${t.message}" }
    }

    // ── 通用導引（視障、輪椅都適用）──────────────────────
    private val prefs = app.getSharedPreferences("wuai_v2", android.content.Context.MODE_PRIVATE)

    var guideUser by mutableStateOf(
        runCatching { GuideUser.valueOf(prefs.getString("guideUser", GuideUser.BLIND.name)!!) }.getOrDefault(GuideUser.BLIND),
    )
        private set

    fun chooseGuideUser(u: GuideUser) {
        guideUser = u
        u.profileId?.let { id -> if (config.profiles.any { it.id == id }) profileId = id }
        prefs.edit().putString("guideUser", u.name).apply()
    }

    var guideOn by mutableStateOf(false)
        private set
    var guidePaused by mutableStateOf(false)
        private set
    var guideText by mutableStateOf("導引中，未偵測到已知障礙物")
        private set

    /** 物件偵測平均每次幾毫秒（測試用）。 */
    @Volatile var detectMsAvg = 0L
        private set
    private val guideSpeaker = GuideSpeaker()
    @Volatile private var unknownBand: Band? = null
    @Volatile private var stairsBand: Band? = null
    private var detectCount = 0L
    /** 目前使用的物件偵測模型（顯示在導引畫面，方便測試時確認）。 */
    var detectorName by mutableStateOf("載入中")
        private set
    @Volatile private var lastGuideObjects: List<GuideObject> = emptyList()
    private val tracker = ObjectTracker()
    private val turnDetector = TurnDetector()
    /** 剛轉完彎：這個時間之前，新出現的東西看到 1 次就報。 */
    private var guideFastUntil = 0L
    /** 最近一次在腳前看到地面的時間（判斷「整片被擋住」用）。 */
    private var groundSeenAt = 0L

    /** 轉彎（陀螺儀，主執行緒）。 */
    private fun onYaw(rate: Double, tMs: Long) {
        val e = turnDetector.update(rate, tMs) ?: return
        if (!guideOn || guidePaused) return
        val now = System.currentTimeMillis()
        if (eval.recording) eval.record { turn(now, e == TurnDetector.Event.STARTED) }
        when (e) {
            TurnDetector.Event.STARTED -> {
                // 舊畫面的提醒作廢，不要轉過去了還在唸剛才的東西
                guideSpeaker.sceneChanged(now, 0)
                tracker.reset()
                unknownBand = null
                stairsBand = null
                voice.dropGuide()
                guideText = "轉彎中…"
            }
            TurnDetector.Event.ENDED -> {
                guideSpeaker.sceneChanged(now, FAST_AFTER_TURN_MS)
                tracker.reset()
                guideFastUntil = now + FAST_AFTER_TURN_MS
                unknownBand = null
                stairsBand = null
                nextScanAt = 0 // 馬上重新掃地面
                nextDetAt = 0
                guideText = "導引中，未偵測到已知障礙物"
                pendingTurnSample = true
            }
        }
    }

    fun startGuide() {
        resetSource(SourceKind.LIVE)
        frame = null
        guideUser.profileId?.let { id -> if (config.profiles.any { it.id == id }) profileId = id }
        if (!boxesOn) boxesOn = true
        guideSpeaker.reset()
        tracker.reset()
        unknownBand = null
        stairsBand = null
        guideFastUntil = 0L
        groundSeenAt = 0L
        guidePaused = false
        guideOn = true
        voice.stillRelevant = { key -> guideSpeaker.stable?.key == key }
        refreshSampleCount()
        guideText = "導引中，未偵測到已知障礙物"
        pendingSaved = if (guideUser != GuideUser.BLIND) loadSavedCalibration() else null
        startAutoCalibration()
        scanStatus = "正在開啟鏡頭並載入辨識模型…"
        judgeView = viewOf(Assessment(JudgeStatus.UNKNOWN, Reason.LIVE_CALIBRATION_REQUIRED), "鏡頭掃描＋地面校正")
        go(Screen.GUIDE)
        say("開始導引。點畫面任何地方重唸，長按暫停。")
        if (evalMode) startEval()
    }

    private fun stopGuide() {
        if (!guideOn) return
        guideOn = false
        voice.stop()
        stopEval()
    }

    fun guideRepeat() {
        if (guidePaused) { say("導引已暫停，長按畫面繼續。", force = true); return }
        say(guideSpeaker.current(), force = true)
    }

    fun toggleGuidePause() {
        guidePaused = !guidePaused
        if (eval.recording) eval.record { pause(System.currentTimeMillis(), guidePaused) }
        guideSpeaker.reset()
        guideText = if (guidePaused) "已暫停導引" else "導引中，未偵測到已知障礙物"
        say(if (guidePaused) "已暫停導引" else "繼續導引", force = true)
    }

    private fun say(text: String, force: Boolean = false) {
        if (!voiceOn && !force) return
        viewModelScope.launch { voice.say(text) }
    }

    private fun guideUpdate(boxes: List<DetBox>, bmp: Bitmap, frameMs: Long) {
        if (!guideOn || guidePaused) return
        val w = bmp.width
        val h = bmp.height
        val now = System.currentTimeMillis()
        if (eval.recording) eval.detects.incrementAndGet()
        val raw = boxes.map { b ->
            GuideObject(
                b.label, b.moving,
                b.poly.minOf { it.x } / w, b.poly.minOf { it.y } / h,
                b.poly.maxOf { it.x } / w, b.poly.maxOf { it.y } / h,
            )
        }
        // 追蹤：同一個東西連續看到才報、漏一兩幀不會消失、位置平滑（剛轉完彎時看到 1 次就報）
        val objs = tracker.update(raw, if (now < guideFastUntil) 1 else 2)
        lastGuideObjects = objs
        val c = calib
        val footprint: ((GuideObject) -> GuideAssessor.Footprint?)? = c?.let { cal ->
            { o ->
                val y = o.bottom * h
                val l = cal.imageToGround(Pt(o.left * w, y))
                val r = cal.imageToGround(Pt(o.right * w, y))
                if (l == null || r == null) null
                else GuideAssessor.Footprint(minOf(l.x, r.x), maxOf(l.x, r.x), (l.y + r.y) / 2)
            }
        }
        val halfPath = if (guideUser == GuideUser.BLIND) 40.0 else params.requiredCm / 2
        val top = GuideAssessor.cues(objs, unknownBand, footprint, halfPath, stairsBand).firstOrNull()
        val u = guideSpeaker.offer(top, now)
        if (!turnDetector.turning) guideText = guideSpeaker.stable?.message ?: "導引中，未偵測到已知障礙物"
        if (eval.recording) eval.record {
            detect(now, frameMs, boxes.map { b ->
                EvalLog.Box(
                    b.en, b.label, b.score,
                    b.poly.minOf { it.x } / w, b.poly.minOf { it.y } / h, b.poly.maxOf { it.x } / w, b.poly.maxOf { it.y } / h,
                )
            }, top?.key)
        }
        if (u != null) {
            vibrate(u.vibe)
            val speak = voiceOn && dialog == null
            if (speak) voice.announce(u.text, u.urgent, u.key)
            if (eval.recording) {
                val cue = guideSpeaker.stable
                eval.record {
                    cue(now, frameMs, u.text, cue?.direction?.name.orEmpty(), cue?.band?.name.orEmpty(), u.urgent, u.key, u.vibe.name)
                    announce(now, u.text, u.urgent, u.key, speak)
                }
                eval.offerFrame(bmp, frameMs, force = true) // 播報依據的那張一定存
            }
        }
        // 訓練圖：報了新東西、轉完彎、或認不出名稱（障礙物）的畫面，都是模型最需要學的
        val reason = when {
            pendingTurnSample -> "turn"
            u != null && u.urgent -> "near"
            u != null -> "cue"
            boxes.any { it.label == "障礙物" } -> "unsure"
            stairsBand != null -> "stairs"
            unknownBand != null -> "blocked"
            else -> null
        }
        if (reason != null && saveSample(bmp, boxes, reason)) pendingTurnSample = false
    }

    private fun updateUnknownBand(s: ScanState, w: Int, h: Int) {
        val ground = UnknownObstacle.groundOf(s.input.labels)
        var band = ground?.let { UnknownObstacle.detect(it, s.region, w, h, lastGuideObjects) }
        // 太近的東西辨識模型常認不出來：剛才腳前還看得到地面，現在整片都不是地面 → 東西已經貼到眼前
        val near = ground?.let { UnknownObstacle.nearGroundFraction(it, s.region, w, h) }
        val now = System.currentTimeMillis()
        val aimedDown = (pose?.pitchDeg ?: 0.0) >= 15
        if (near != null && near >= 0.6) groundSeenAt = now
        if (band == null && near != null && near < 0.2 && aimedDown && now - groundSeenAt < 6_000 &&
            lastGuideObjects.none { it.bottom >= 0.85 && it.left <= 0.6 && it.right >= 0.4 }
        ) band = Band.NEAR
        unknownBand = band
        stairsBand = UnknownObstacle.stairs(s.input.labels, s.region, w, h)
        if (eval.recording) eval.record { ground(now, band?.name, stairsBand?.name) }
    }

    // ── 收起／展開（每個畫面、每個區塊各自記住）────────────
    private val folds = androidx.compose.runtime.mutableStateMapOf<String, Boolean>()

    fun isFolded(key: String): Boolean = folds.getOrPut(key) { prefs.getBoolean("fold_$key", false) }

    fun setFolded(key: String, v: Boolean) {
        folds[key] = v
        prefs.edit().putBoolean("fold_$key", v).apply()
    }

    fun toggleFold(key: String) = setFolded(key, !isFolded(key))

    // ── 路面模型（設定可切換，實測比較用）──────────────────
    var segModel by mutableStateOf(
        runCatching { SegModel.valueOf(prefs.getString("segModel", SegModel.ADE.name)!!) }.getOrDefault(SegModel.ADE),
    )
        private set

    fun chooseSegModel(m: SegModel) {
        if (m == segModel) return
        segModel = m
        prefs.edit().putString("segModel", m.name).apply()
        val old = segmenter
        segmenter = null
        viewModelScope.launch(segDispatcher) { old?.close() }
        rescan() // 馬上用新模型掃一次
    }

    /** 判斷、導引畫面上的一鍵切換：新模型 ⇄ 舊模型，切完唸出來。 */
    fun toggleSegModel() {
        val next = SegModel.entries[(segModel.ordinal + 1) % SegModel.entries.size]
        chooseSegModel(next)
        say("路面辨識改用${next.short}", force = true)
    }

    // ── 測試紀錄模式（開發用：量漏報、誤報、延遲）────────────
    // App 只記錄原始畫面與事件；正確答案來自定點編號、音量鍵標記、事後人工／LLM 看畫面。
    private val eval = EvalRecorder(app)
    private var evalJob: Job? = null
    var evalMode by mutableStateOf(prefs.getBoolean("evalMode", false))
        private set
    var evalSession by mutableStateOf<String?>(null)
        private set
    var evalSeconds by mutableIntStateOf(0)
        private set
    var evalFrames by mutableIntStateOf(0)
        private set
    var evalPoint by mutableIntStateOf(0)
        private set
    var evalObstacle by mutableStateOf(StaticGrid.obstacles.first())
        private set
    var evalMarks by mutableIntStateOf(0)
        private set
    /** 已錄的段數、總 MB（-1＝還沒算）。 */
    var evalSummary by mutableStateOf(-1 to 0L)
        private set

    fun toggleEvalMode() {
        evalMode = !evalMode
        prefs.edit().putBoolean("evalMode", evalMode).apply()
        if (!evalMode) stopEval() else if (guideOn) startEval()
    }

    private fun startEval() {
        val ctx = getApplication<Application>()
        val version = runCatching { ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName }.getOrNull() ?: "?"
        val meta = linkedMapOf(
            "app" to version,
            "device" to "${Build.MANUFACTURER} ${Build.MODEL} Android ${Build.VERSION.RELEASE}",
            "detector" to detectorName,
            "seg_model" to segModel.name,
            "user" to guideUser.name,
            "phone_height_cm" to phoneHeightCm.toInt().toString(),
            "voice" to if (voiceOn) "on" else "off",
            "frame_size" to (liveSize?.let { "${it.width}x${it.height}" } ?: "?"),
        )
        val name = eval.start(meta)
        if (name == null) { notice = "手機空間不到 500 MB，測試紀錄沒有開始"; return }
        evalSession = name
        evalSeconds = 0
        evalFrames = 0
        evalMarks = 0
        eval.record { setPoint(System.currentTimeMillis(), evalPoint, if (evalPoint > 0) evalObstacle else "") }
        voice.onSpeech = { e, item ->
            val t = System.currentTimeMillis()
            val ev = when (e) {
                Voice.SpeechEvent.START -> EvalLog.Event.SPEAK_START
                Voice.SpeechEvent.DONE -> EvalLog.Event.SPEAK_DONE
                Voice.SpeechEvent.STOP -> EvalLog.Event.SPEAK_STOP
            }
            eval.record { speech(t, ev, item.text, item.key) }
        }
        evalJob?.cancel()
        evalJob = viewModelScope.launch {
            var metaDone = false
            while (isActive) {
                delay(1_000)
                val size = liveSize
                if (!metaDone && detectorName != "載入中" && size != null) {
                    eval.updateMeta(mapOf("detector" to detectorName, "frame_size" to "${size.width}x${size.height}"))
                    metaDone = true
                }
                val alive = withContext(Dispatchers.IO) { eval.heartbeat(detectMsAvg) }
                if (!alive) {
                    if (evalSession != null) notice = "手機空間不足，測試紀錄已停止"
                    evalSession = null
                    voice.onSpeech = null
                    break
                }
                evalSeconds = ((System.currentTimeMillis() - eval.startedAt) / 1000).toInt()
                evalFrames = eval.savedTotal.get()
            }
        }
    }

    private fun stopEval() {
        evalJob?.cancel()
        evalJob = null
        voice.onSpeech = null
        if (!eval.recording) return
        eval.stop()
        evalSession?.let { notice = "測試紀錄已存：$it（${evalFrames} 張畫面）" }
        evalSession = null
        refreshEvalSummary()
    }

    /** 音量鍵要不要拿來標記（只在導引中、測試紀錄錄製中）。 */
    val evalKeysActive: Boolean get() = guideOn && eval.recording

    /** 音量＋＝「我看到障礙物了」；音量－＝「剛才報錯了」。短震一下表示收到。 */
    fun evalMark(seen: Boolean) {
        if (!eval.recording) return
        eval.record { mark(System.currentTimeMillis(), seen) }
        evalMarks++
        tick()
    }

    /** 定點測試：換到上一點／下一點（0＝走路測試）。換點會唸出來，方便手不離障礙物。 */
    fun evalStep(delta: Int) {
        evalPoint = (evalPoint + delta).coerceIn(0, StaticGrid.size)
        logPoint()
        say(StaticGrid.label(evalPoint), force = true)
    }

    fun evalNextObstacle() {
        val list = StaticGrid.obstacles
        evalObstacle = list[(list.indexOf(evalObstacle) + 1) % list.size]
        logPoint()
        say(evalObstacle, force = true)
    }

    private fun logPoint() {
        eval.record { setPoint(System.currentTimeMillis(), evalPoint, if (evalPoint > 0) evalObstacle else "") }
    }

    fun refreshEvalSummary() {
        viewModelScope.launch { evalSummary = withContext(Dispatchers.IO) { eval.summary() } }
    }

    fun deleteEvalSessions() {
        viewModelScope.launch {
            withContext(Dispatchers.IO) { eval.deleteAll() }
            refreshEvalSummary()
            notice = "已刪除手機裡的測試紀錄"
        }
    }

    private fun tick() {
        val ctx = getApplication<Application>()
        val vib: Vibrator? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            ctx.getSystemService(VibratorManager::class.java)?.defaultVibrator
        } else {
            @Suppress("DEPRECATION") ctx.getSystemService(Vibrator::class.java)
        }
        if (vib?.hasVibrator() == true) vib.vibrate(VibrationEffect.createOneShot(40, VibrationEffect.DEFAULT_AMPLITUDE))
    }


    // ── 訓練圖（存在手機裡，之後用傳輸線拉到電腦）──────────
    private val samples = SampleSaver(app)
    private var pendingTurnSample = false
    var autoSaveSamples by mutableStateOf(prefs.getBoolean("saveSamples", true))
        private set
    var sampleCount by mutableIntStateOf(-1)
        private set

    fun toggleAutoSaveSamples() {
        autoSaveSamples = !autoSaveSamples
        prefs.edit().putBoolean("saveSamples", autoSaveSamples).apply()
    }

    fun refreshSampleCount() {
        viewModelScope.launch { sampleCount = withContext(Dispatchers.IO) { samples.count() } }
    }

    /** 使用者按「存這張」。 */
    fun saveSampleNow() {
        val bmp = latestLive
        if (kind != SourceKind.LIVE || bmp == null) { notice = "要開著鏡頭才能存"; return }
        if (saveSample(bmp, detections ?: emptyList(), "manual", force = true)) {
            if (voiceOn) say("已存", force = true)
        }
    }

    fun deleteAllSamples() {
        viewModelScope.launch {
            withContext(Dispatchers.IO) { samples.deleteAll() }
            sampleCount = 0
            notice = "已刪除手機裡的訓練圖"
        }
    }

    private fun saveSample(bmp: Bitmap, boxes: List<DetBox>, reason: String, force: Boolean = false): Boolean {
        if (!force && !autoSaveSamples) return false
        if (!samples.claim(System.currentTimeMillis(), force)) return false
        viewModelScope.launch {
            val n = withContext(Dispatchers.IO) { samples.save(bmp, boxes, reason) }
            if (n >= 0) sampleCount = n
        }
        return true
    }

    // 地面校正存在手機裡：輪椅支架固定後做一次，下次開導引自動套用
    private class SavedCalib(val size: ImageSize, val rect: tw.hackathon.wuai.judge.RectSpec, val pts: List<Pt>)

    private var pendingSaved: SavedCalib? = null

    private fun saveCalibration() {
        val c = calib ?: return
        val values = listOf(c.imageSize.width.toDouble(), c.imageSize.height.toDouble(), c.rect.widthCm, c.rect.lengthCm, c.rect.nearCm) +
            c.imagePts.flatMap { listOf(it.x, it.y) }
        prefs.edit().putString("calib", values.joinToString(",")).apply()
    }

    private fun loadSavedCalibration(): SavedCalib? {
        val v = prefs.getString("calib", null)?.split(",")?.mapNotNull { it.toDoubleOrNull() } ?: return null
        if (v.size != 13) return null
        return SavedCalib(
            ImageSize(v[0].toInt(), v[1].toInt()),
            tw.hackathon.wuai.judge.RectSpec(v[2], v[3], v[4]),
            (0 until 4).map { Pt(v[5 + it * 2], v[6 + it * 2]) },
        )
    }

    val hasSavedCalibration: Boolean get() = prefs.contains("calib")

    private fun applySavedCalibration(s: SavedCalib) {
        pendingSaved = null
        autoCalibOn = false
        autoActive = false
        settings = settings.copy(rectWidthCm = s.rect.widthCm, rectLengthCm = s.rect.lengthCm, nearCm = s.rect.nearCm)
        calibPts.clear()
        calibPts.addAll(s.pts)
        calib = Calibration.make(s.pts, s.rect, s.size)
        liveConfirmed = calib != null
        if (calib != null) {
            resetLive(Reason.LIVE_SCANNING)
            notice = "已套用上次的地面校正，會一併判斷通行寬度。"
        }
    }

    fun forgetCalibration() {
        prefs.edit().remove("calib").apply()
        clearCalibration()
    }

    private fun vibrate(v: Vibe) {
        val pattern = when (v) {
            Vibe.NONE -> return
            Vibe.SHORT1 -> longArrayOf(0, 150)
            Vibe.SHORT2 -> longArrayOf(0, 150, 100, 150)
            Vibe.LONG2 -> longArrayOf(0, 400, 150, 400)
        }
        val ctx = getApplication<Application>()
        val vib: Vibrator? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            ctx.getSystemService(VibratorManager::class.java)?.defaultVibrator
        } else {
            @Suppress("DEPRECATION") ctx.getSystemService(Vibrator::class.java)
        }
        if (vib?.hasVibrator() == true) vib.vibrate(VibrationEffect.createWaveform(pattern, -1))
    }

    // ── 自動校正（重力感測器＋鏡頭焦距＋手機離地高度）──────
    /** 使用者沒設定過離地高度時，依身分給預設值。 */
    private fun defaultHeight(u: GuideUser) = when (u) {
        GuideUser.BLIND -> 120.0     // 胸前
        GuideUser.WHEELCHAIR -> 80.0 // 輪椅扶手
        GuideUser.STROLLER -> 100.0  // 嬰兒車把手
    }

    var phoneHeightCm by mutableDoubleStateOf(
        if (prefs.contains("phoneHeight")) prefs.getFloat("phoneHeight", 100f).toDouble() else defaultHeight(guideUser),
    )
        private set

    fun setPhoneHeight(cm: Double) {
        phoneHeightCm = cm.coerceIn(30.0, 200.0)
        prefs.edit().putFloat("phoneHeight", phoneHeightCm.toFloat()).apply()
        autoPose = null // 下一幀用新高度重算
    }

    /** 鏡頭模式是否使用自動校正（手動點四角時關閉）。 */
    var autoCalibOn by mutableStateOf(false)
        private set
    /** 目前的校正是自動產生的。 */
    var autoActive by mutableStateOf(false)
        private set
    /** 給畫面顯示的自動校正狀態，例如「自動校正：離地 80 公分・往下 35°」。 */
    var autoStatus by mutableStateOf<String?>(null)
        private set

    @Volatile private var pose: AutoCalibration.Pose? = null
    private var autoPose: AutoCalibration.Pose? = null
    private var lastAutoAt = 0L
    private val focalPerLong: Double? by lazy { CameraIntrinsics.focalPerLongSide(getApplication()) }
    private val gravitySensor = GravitySensor(app, onYaw = { r, t -> onYaw(r, t) }) { p -> pose = p }

    private fun startAutoCalibration() {
        autoCalibOn = true
        autoActive = false
        autoPose = null
        autoStatus = "自動校正：等待手機姿態…"
        if (!prefs.contains("phoneHeight")) phoneHeightCm = defaultHeight(guideUser)
        gravitySensor.start()
    }

    /** 改回自動校正（從精準校正畫面）。 */
    fun useAutoCalibration() {
        calibPts.clear()
        calib = null
        liveConfirmed = false
        startAutoCalibration()
        if (screen == Screen.CALIBRATE) {
            if (guideOn) back() else { backStack.removeAt(backStack.lastIndex); go(Screen.JUDGE) }
        }
    }

    /** 每一幀（主執行緒）呼叫：姿態變化超過 3 度、或還沒有校正時重算。 */
    private fun updateAutoCalibration(size: ImageSize) {
        if (kind != SourceKind.LIVE || !autoCalibOn) return
        val p = pose ?: return
        val now = System.currentTimeMillis()
        if (calib != null && autoActive && !AutoCalibration.changedEnough(autoPose, p)) return
        if (now - lastAutoAt < 800) return
        lastAutoAt = now
        val longSide = maxOf(size.width, size.height)
        val f = focalPerLong?.let { it * longSide } ?: AutoCalibration.defaultFocalPx(longSide)
        val r = AutoCalibration.build(size, f, phoneHeightCm, p, widthCm = maxOf(120.0, params.requiredCm + 30))
        if (r == null) {
            if (autoActive) {
                calibPts.clear()
                calib = null
                liveConfirmed = false
                autoActive = false
                resetLive(Reason.LIVE_CALIBRATION_REQUIRED)
            }
            autoPose = null
            autoStatus = if (p.pitchDeg < 5) "自動校正：請把鏡頭略往下，對著前方地面" else "自動校正：看不到夠多的地面，請把鏡頭往前抬一點"
            return
        }
        val first = calib == null || !autoActive
        autoPose = p
        settings = settings.copy(rectWidthCm = r.rect.widthCm, rectLengthCm = r.rect.lengthCm, nearCm = r.rect.nearCm)
        calibPts.clear()
        calibPts.addAll(r.imagePts)
        calib = r.calibration
        liveConfirmed = true
        autoActive = true
        autoStatus = "自動校正：離地 ${phoneHeightCm.toInt()} 公分・往下 ${p.pitchDeg.toInt()}°" +
            if (focalPerLong == null) "（鏡頭視角用預設值）" else ""
        if (first) resetLive(Reason.LIVE_SCANNING)
    }

    // ── 其他 ─────────────────────────────────────────────
    private fun vibrate() {
        val ctx = getApplication<Application>()
        val v: Vibrator? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            ctx.getSystemService(VibratorManager::class.java)?.defaultVibrator
        } else {
            @Suppress("DEPRECATION") ctx.getSystemService(Vibrator::class.java)
        }
        if (v?.hasVibrator() == true) v.vibrate(VibrationEffect.createWaveform(longArrayOf(0, 200, 120, 200), -1))
    }

    init {
        events.addListener { viewModelScope.launch { eventsVersion++ } }
        viewModelScope.launch {
            while (isActive) { delay(30_000); nowMs = System.currentTimeMillis() }
        }
    }

    override fun onCleared() {
        eval.shutdown()
        gravitySensor.stop()
        watchJob?.cancel()
        playJob?.cancel()
        voice.shutdown()
        video?.close()
        segExecutor.execute { segmenter?.close() }
        segExecutor.shutdown()
        detExecutor.execute { detector?.close() }
        detExecutor.shutdown()
    }

    private companion object {
        const val TAG = "V2ViewModel"
        const val LITE2 = "efficientdet_lite2.tflite"
        const val SURE_SCORE = 0.5f
        const val FAST_AFTER_TURN_MS = 2_000L
    }
}
