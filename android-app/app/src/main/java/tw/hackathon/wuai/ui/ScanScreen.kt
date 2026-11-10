package tw.hackathon.wuai.ui

import android.widget.Toast
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import kotlinx.coroutines.delay
import tw.hackathon.wuai.ScanViewModel
import tw.hackathon.wuai.assess.ScanStatus
import tw.hackathon.wuai.assess.StatusKind
import tw.hackathon.wuai.feedback.SpeechFeedback
import tw.hackathon.wuai.ui.theme.WuaiColors

/** 按鈕最小高度（設計規範：至少 64）。 */
private val MinTouch = 64.dp

/** 回報詢問沒回答，幾秒後視為「不用」。 */
private const val ASK_TIMEOUT_MS = 12_000L

@Composable
fun ScanScreen(vm: ScanViewModel = viewModel()) {
    val frame by vm.frame.collectAsStateWithLifecycle()
    val stable by vm.stableStatus.collectAsStateWithLifecycle()
    val error by vm.error.collectAsStateWithLifecycle()
    val speechMode by vm.speech.mode.collectAsStateWithLifecycle()
    val speechEngine by vm.speech.engine.collectAsStateWithLifecycle()
    val log by vm.log.collectAsStateWithLifecycle()
    val askEnabled by vm.askReportEnabled.collectAsStateWithLifecycle()
    val reportAsk by vm.reportAsk.collectAsStateWithLifecycle()

    KeepScreenOn()

    Box(
        Modifier
            .fillMaxSize()
            .background(WuaiColors.Bg)
            .onSizeChanged { vm.onViewSize(it.width, it.height) },
    ) {
        CameraPreview(vm.analyzer, vm.analysisExecutor, Modifier.fillMaxSize())
        DetectionOverlay(frame, vm.zone, Modifier.fillMaxSize())

        Column(
            Modifier
                .align(Alignment.TopCenter)
                .statusBarsPadding()
                .padding(16.dp)
                .fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            StatusBanner(status = stable, error = error, modifier = Modifier.fillMaxWidth())
            SpeechWarning(speechEngine)
        }

        Column(
            Modifier
                .align(Alignment.BottomCenter)
                .navigationBarsPadding()
                .padding(horizontal = 12.dp, vertical = 12.dp)
                .fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            val ask = reportAsk
            if (ask != null) {
                ReportAskCard(ask, onAnswer = vm::answerReport)
            } else {
                TestToolsPanel(
                    vm = vm,
                    log = log,
                    speechMode = speechMode,
                    askEnabled = askEnabled,
                )
            }
            Text(
                "影像只在手機內處理，不儲存、不上傳",
                color = WuaiColors.Muted,
                fontSize = 14.sp,
                modifier = Modifier
                    .fillMaxWidth()
                    .background(WuaiColors.Bg.copy(alpha = 0.8f), RoundedCornerShape(10.dp))
                    .padding(horizontal = 12.dp, vertical = 6.dp),
                textAlign = TextAlign.Center,
            )
        }
    }
}

/** 上方大字狀態列。設成 liveRegion，TalkBack 會在內容改變時自動朗讀。 */
@Composable
private fun StatusBanner(status: ScanStatus?, error: String?, modifier: Modifier = Modifier) {
    val (bg, border) = when {
        error != null -> WuaiColors.Surface to WuaiColors.Front
        status == null -> WuaiColors.Surface to WuaiColors.Border
        else -> when (status.kind) {
            StatusKind.IN_PATH -> WuaiColors.FrontBg to Color(0xFFFF8A80)
            StatusKind.VIEW_BLOCKED -> WuaiColors.MovingBg to WuaiColors.Moving
            StatusKind.SIDE -> WuaiColors.SideBg to WuaiColors.Side
            StatusKind.NONE -> WuaiColors.Surface to WuaiColors.Border
        }
    }
    val text = error ?: status?.message ?: "掃描中…請把鏡頭朝前、略向下對著路面"

    Surface(
        color = bg.copy(alpha = if (bg == WuaiColors.Surface) 0.94f else 1f),
        shape = RoundedCornerShape(20.dp),
        border = BorderStroke(3.dp, border),
        modifier = modifier.semantics { liveRegion = LiveRegionMode.Polite },
    ) {
        Text(
            text,
            color = WuaiColors.Text,
            fontSize = 24.sp,
            lineHeight = 32.sp,
            fontWeight = FontWeight.Black,
            modifier = Modifier.padding(horizontal = 18.dp, vertical = 16.dp),
        )
    }
}

@Composable
private fun SpeechWarning(engine: SpeechFeedback.Engine) {
    val msg = when (engine) {
        SpeechFeedback.Engine.NO_CHINESE -> "手機沒有中文語音：到「設定 › 文字轉語音」下載中文（台灣）"
        SpeechFeedback.Engine.FAILED -> "語音無法啟動，先用震動與狀態列"
        else -> return
    }
    Text(
        msg,
        color = WuaiColors.Bg,
        fontSize = 16.sp,
        fontWeight = FontWeight.Bold,
        modifier = Modifier
            .fillMaxWidth()
            .background(WuaiColors.Side, RoundedCornerShape(12.dp))
            .padding(horizontal = 14.dp, vertical = 10.dp),
    )
}

/**
 * 試用工具：標記、換場景、語音模式、回報詢問開關、分享紀錄。
 * 平常收起來只留「標記」，避免擋住行進範圍。
 */
@Composable
private fun TestToolsPanel(
    vm: ScanViewModel,
    log: ScanViewModel.LogSummary,
    speechMode: SpeechFeedback.Mode,
    askEnabled: Boolean,
) {
    val context = LocalContext.current
    var expanded by rememberSaveable { mutableStateOf(false) }

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (expanded) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                ToolButton(
                    "語音：${speechMode.zh}",
                    description = "語音模式目前是${speechMode.zh}，點一下切換",
                    onClick = vm::cycleSpeechMode,
                )
                ToolButton(
                    if (askEnabled) "回報詢問：開" else "回報詢問：關",
                    description = "回報詢問目前${if (askEnabled) "開啟" else "關閉"}，點一下切換",
                    onClick = vm::toggleAskReport,
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                ToolButton(
                    "下一個場景",
                    description = "目前場景 T${log.scene}，點一下換到下一個",
                    onClick = vm::nextScene,
                )
                ToolButton(
                    "分享紀錄（${log.rows}）",
                    description = "分享試用紀錄 CSV，共 ${log.rows} 筆",
                    onClick = {
                        val f = vm.logFile
                        if (f == null) {
                            Toast.makeText(context, "紀錄檔無法建立", Toast.LENGTH_SHORT).show()
                        } else {
                            context.startActivity(f.shareIntent(context))
                        }
                    },
                )
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            val latency = log.lastLatencyMs?.let { "上次 %.1f 秒".format(it / 1000.0) } ?: "看到障礙就按"
            Button(
                onClick = vm::mark,
                colors = ButtonDefaults.buttonColors(
                    containerColor = WuaiColors.Text,
                    contentColor = WuaiColors.Bg,
                ),
                shape = RoundedCornerShape(16.dp),
                modifier = Modifier
                    .weight(1.6f)
                    .heightIn(min = MinTouch)
                    .semantics { contentDescription = "標記：看清楚障礙物時按，場景 T${log.scene}" },
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text("標記・T${log.scene}", fontSize = 20.sp, fontWeight = FontWeight.Black)
                    Text(latency, fontSize = 13.sp)
                }
            }
            ToolButton(
                if (expanded) "收起工具" else "試用工具",
                description = if (expanded) "收起試用工具" else "展開試用工具",
                onClick = { expanded = !expanded },
            )
        }
    }
}

@Composable
private fun RowScope.ToolButton(label: String, description: String, onClick: () -> Unit) {
    Button(
        onClick = onClick,
        colors = ButtonDefaults.buttonColors(
            containerColor = WuaiColors.Surface2,
            contentColor = WuaiColors.Text,
        ),
        border = BorderStroke(2.dp, WuaiColors.Border),
        shape = RoundedCornerShape(16.dp),
        modifier = Modifier
            .weight(1f)
            .heightIn(min = MinTouch)
            .semantics { contentDescription = description },
    ) {
        Text(label, fontSize = 17.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center)
    }
}

/** 「要回報嗎？」大按鈕卡片。沒回答 12 秒後視為不用，不會送出。 */
@Composable
private fun ReportAskCard(status: ScanStatus, onAnswer: (Boolean) -> Unit) {
    LaunchedEffect(status) {
        delay(ASK_TIMEOUT_MS)
        onAnswer(false)
    }
    Surface(
        color = WuaiColors.Surface,
        border = BorderStroke(3.dp, WuaiColors.Front),
        shape = RoundedCornerShape(20.dp),
        modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
    ) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(
                "要回報「${status.label ?: "障礙物"}」妨礙通行嗎？",
                color = WuaiColors.Text,
                fontSize = 22.sp,
                fontWeight = FontWeight.Black,
            )
            Text(
                "第一版只記在手機，不會送出。12 秒沒回答就當作不用。",
                color = WuaiColors.Muted,
                fontSize = 15.sp,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Button(
                    onClick = { onAnswer(true) },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = WuaiColors.FrontBg,
                        contentColor = WuaiColors.Text,
                    ),
                    shape = RoundedCornerShape(16.dp),
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 76.dp),
                ) { Text("回報", fontSize = 24.sp, fontWeight = FontWeight.Black) }
                Button(
                    onClick = { onAnswer(false) },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = WuaiColors.Surface2,
                        contentColor = WuaiColors.Text,
                    ),
                    border = BorderStroke(2.dp, WuaiColors.Border),
                    shape = RoundedCornerShape(16.dp),
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 76.dp),
                ) { Text("不用", fontSize = 24.sp, fontWeight = FontWeight.Black) }
            }
        }
    }
}

/** 掃描畫面顯示期間保持螢幕常亮。 */
@Composable
private fun KeepScreenOn() {
    val view = LocalView.current
    DisposableEffect(view) {
        view.keepScreenOn = true
        onDispose { view.keepScreenOn = false }
    }
}
