package tw.hackathon.wuai.v2.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import tw.hackathon.wuai.judge.Calibration
import tw.hackathon.wuai.judge.Cell
import tw.hackathon.wuai.judge.DemoScenes
import tw.hackathon.wuai.judge.JudgeStatus
import tw.hackathon.wuai.judge.ParamSettings
import tw.hackathon.wuai.judge.RegionKind
import tw.hackathon.wuai.judge.SourceKind
import tw.hackathon.wuai.judge.AnnotateStep
import tw.hackathon.wuai.ui.CameraPermissionGate
import tw.hackathon.wuai.v2.AnnotMode
import tw.hackathon.wuai.v2.Screen
import tw.hackathon.wuai.v2.V2ViewModel
import kotlin.math.roundToInt

// ── 8-0 功能選單 ─────────────────────────────────────────
@Composable
fun HubScreen(vm: V2ViewModel) {
    Page("無礙智瞳", onBack = null, subtitle = "v2.0.0") {
        InfoCard(dashed = true) {
            BodyText("展示模式：同一支手機可切換三種身分。事件只保留到 App 關閉，不會送出，也不會同步到其他手機。", size = 15)
        }
        PrimaryButton(
            "開始導引", { vm.startGuide() }, minHeight = 120.dp,
            sub = "${vm.guideUser.zh}・用語音與震動提醒前方障礙",
        )
        SecondaryButton("通行寬度判斷（輪椅，需校正）", { vm.go(Screen.SOURCE) }, minHeight = 88.dp, sub = "使用者 A・照片、影片、示範畫面或鏡頭")
        SecondaryButton("設定", { vm.go(Screen.SETTINGS) }, minHeight = 64.dp)
        FoldSection(vm, "hub_more", "更多功能（路線、治理端、紀錄）") {
            SecondaryButton("路線提醒", { vm.go(Screen.ROUTE) }, minHeight = 96.dp, sub = "使用者 B・出發前檢查路線上的路障回報")
            SecondaryButton("治理端", { vm.go(Screen.ADMIN) }, minHeight = 96.dp, sub = "承辦人員・查看共享路況，更新處理狀態")
            SecondaryButton("快速掃描（v1 障礙提醒）", { vm.go(Screen.QUICK_SCAN) }, minHeight = 76.dp, sub = "不用校正，只提醒行進範圍內的障礙物")
            SecondaryButton("我的紀錄", { vm.go(Screen.HISTORY) })
        }
        PrivacyLine(privacyText(vm))
    }
}

// ── 8-1 選路段與畫面來源 ─────────────────────────────────
@Composable
fun SourceScreen(vm: V2ViewModel) {
    val context = LocalContext.current
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) {
            val type = context.contentResolver.getType(uri).orEmpty()
            vm.openMedia(uri, type.startsWith("video"))
        }
    }
    Page("鏡頭判斷", onBack = { vm.back() }) {
        SecondaryButton(vm.segmentName, { vm.nextSegment() }, minHeight = 76.dp, sub = "目前路段（點一下換下一段）",
            description = "目前路段：${vm.segmentName}，點一下換下一段")
        InfoCard {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(vm.profile.name, color = V2Colors.Text, fontSize = 19.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                SecondaryButton("更改", { vm.go(Screen.SETTINGS) }, fill = false, minHeight = 48.dp)
            }
            BodyText(vm.settings.resolve(vm.profile, SourceKind.IMAGE).thresholdText())
            BodyText("數值待與身障團體共同訂定；即時鏡頭固定用手動輪椅 90 公分。", size = 14, color = V2Colors.Muted)
        }
        SectionTitle("選擇畫面來源")
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            WeightedButton("開啟鏡頭", { vm.startLive() }, weight = 1.2f, primary = true, minHeight = 92.dp)
            WeightedButton("影片或照片", {
                picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageAndVideo))
            }, minHeight = 92.dp)
        }
        FoldSection(vm, "source_demo", "或用示範畫面") {
            DemoScenes.Key.entries.chunked(2).forEach { row ->
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    row.forEach { k ->
                        WeightedButton(k.zh, { vm.demoKey = k }, selected = vm.demoKey == k, minHeight = 72.dp, sub = "預期：${k.expect}")
                    }
                }
            }
            SecondaryButton("用「${vm.demoKey.zh}」開始", { vm.startDemo(vm.demoKey) })
        }
    }
}

// ── 8-2 地面四點校正 ─────────────────────────────────────
@Composable
fun CalibrateScreen(vm: V2ViewModel) {
    var help by remember { mutableStateOf(!vm.hasSavedCalibration && vm.calibPts.isEmpty()) }
    val collapsed = vm.isFolded("calibrate")
    val content: @Composable () -> Unit = {
        if (vm.kind == SourceKind.LIVE) KeepScreenOnV2()
        Box(Modifier.fillMaxSize().background(V2Colors.Bg)) {
            FrameStage(vm, Modifier.fillMaxSize(), StageLayers(judgement = false), onTap = { vm.addCalibPoint(it) })
            Column(
                Modifier.align(Alignment.TopCenter).statusBarsPadding().padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    SecondaryButton("返回", { vm.back() }, fill = false)
                    val n = vm.calibPts.size
                    InfoCard(Modifier.weight(1f), background = V2Colors.Card.copy(alpha = 0.94f), live = true) {
                        Text(if (n >= 4) "地面校正・4 點都完成" else "地面校正・第 ${n + 1} 點，共 4 點", color = V2Colors.Muted, fontSize = 14.sp)
                        Text(
                            when {
                                n < 4 -> "請點【${Calibration.CORNER_NAMES[n]}】角"
                                vm.calib == null -> "校正失敗，請重點四角"
                                vm.kind == SourceKind.LIVE && !vm.liveConfirmed -> "請勾選下方的量測條件"
                                else -> "可以完成校正了"
                            },
                            color = V2Colors.Text, fontSize = 21.sp, fontWeight = FontWeight.Black,
                        )
                    }
                }
                if (!collapsed) {
                    InfoCard(background = V2Colors.Card.copy(alpha = 0.9f)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                "矩形 寬 ${vm.settings.rectWidthCm.roundToInt()} × 長 ${vm.settings.rectLengthCm.roundToInt()} 公分\n輪椅前緣到矩形近端 ${vm.settings.nearCm.roundToInt()} 公分",
                                color = V2Colors.Muted2, fontSize = 14.sp, lineHeight = 20.sp, modifier = Modifier.weight(1f),
                            )
                            SecondaryButton("修改尺寸", { vm.go(Screen.PARAMS) }, fill = false, minHeight = 48.dp)
                        }
                    }
                    SecondaryButton("怎麼校正？（圖解）", { help = true }, minHeight = 48.dp)
                }
            }
            Column(
                Modifier.align(Alignment.BottomCenter).fillMaxWidth()
                    .background(V2Colors.Bg.copy(alpha = 0.92f)).navigationBarsPadding().padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
              if (collapsed) {
                // 收起時只留最常用的三顆，畫面留給鏡頭
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    WeightedButton("展開按鈕", { vm.setFolded("calibrate", false) })
                    WeightedButton("復原一點", { vm.undoCalibPoint() })
                    if (vm.calibReady) WeightedButton("完成校正", { vm.finishCalibration() }, primary = true)
                }
              } else {
                SecondaryButton("收起按鈕，看大畫面", { vm.setFolded("calibrate", true) })
                if (vm.kind == SourceKind.LIVE) {
                    ToggleRow("我已確認矩形橫跨整個人行道，且鏡頭固定在同一平坦路面上", null, vm.liveConfirmed) { vm.toggleLiveConfirm() }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    WeightedButton("復原一點", { vm.undoCalibPoint() }, minHeight = 76.dp)
                    if (vm.calibReady) {
                        WeightedButton("完成校正", { vm.finishCalibration() }, weight = 1.3f, primary = true, minHeight = 76.dp)
                    } else {
                        WeightedButton("完成校正", {}, weight = 1.3f, minHeight = 76.dp, sub = "點完四角" + if (vm.kind == SourceKind.LIVE) "並勾選後可按" else "後可按")
                    }
                }
                if (vm.kind == SourceKind.LIVE) {
                    SecondaryButton("改用自動校正（不用貼膠帶）", { vm.useAutoCalibration() }, sub = "依手機傾斜角度與離地高度 ${vm.phoneHeightCm.toInt()} 公分換算，到「設定」可改高度")
                } else if (vm.kind == SourceKind.IMAGE) {
                    SecondaryButton("先不校正，直接看偵測", { vm.skipCalibration() }, sub = "會偵測物體與人行道；通行寬度顯示「無法確認」")
                }
                BodyText("先停下並固定鏡頭。移動支架、換到不同坡度或寬度的路面，要重新校正。", size = 14, color = V2Colors.Muted)
              }
            }
            // 圖解畫在最上層，才不會被下方按鈕蓋住
            if (help) CalibHelp { help = false }
        }
    }
    if (vm.kind == SourceKind.LIVE) CameraPermissionGate { content() } else content()
}

// ── 8-3 人行道掃描＋通行判斷（鏡頭、照片、示範畫面）──────
@Composable
fun JudgeScreen(vm: V2ViewModel) {
    val live = vm.kind == SourceKind.LIVE
    val collapsed = vm.isFolded("judge")
    val content: @Composable () -> Unit = {
        if (live) KeepScreenOnV2()
        Box(Modifier.fillMaxSize().background(V2Colors.Bg)) {
            FrameStage(vm, Modifier.fillMaxSize())
            Column(
                Modifier.align(Alignment.TopCenter).statusBarsPadding().padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    SecondaryButton(vm.segmentName, { vm.back() }, fill = false, minHeight = 48.dp, description = "返回，目前路段 ${vm.segmentName}")
                    Text("  需要 ${vm.params.requiredCm.roundToInt()} 公分", color = V2Colors.Text, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                }
                if (collapsed) {
                    // 收起時只留一行結果
                    val v = vm.judgeView
                    Text(
                        v?.title ?: "無法確認", color = V2Colors.Text, fontSize = 20.sp, fontWeight = FontWeight.Black,
                        modifier = Modifier
                            .background(
                                if (v?.status == JudgeStatus.BLOCKED && v.confirming.not()) V2Colors.RedBg else V2Colors.Card.copy(alpha = 0.92f),
                                RoundedCornerShape(12.dp),
                            )
                            .padding(horizontal = 12.dp, vertical = 6.dp)
                            .semantics { liveRegion = LiveRegionMode.Polite },
                    )
                } else {
                    JudgeCard(vm.judgeView)
                }
                vm.detectedText?.let { t ->
                    Text(
                        t, color = V2Colors.Text, fontSize = 17.sp, fontWeight = FontWeight.Bold,
                        modifier = Modifier
                            .background(V2Colors.Bg.copy(alpha = 0.88f), RoundedCornerShape(10.dp))
                            .padding(horizontal = 10.dp, vertical = 4.dp)
                            .semantics { liveRegion = LiveRegionMode.Polite },
                    )
                }
                if (!collapsed) {
                    Text(
                        "判斷依據：${vm.judgeView?.origin ?: "—"}・只看前方已校正的一小段",
                        color = V2Colors.Muted2, fontSize = 13.sp,
                        modifier = Modifier.background(V2Colors.Bg.copy(alpha = 0.85f), RoundedCornerShape(8.dp)).padding(horizontal = 8.dp, vertical = 2.dp),
                    )
                }
            }
            Column(
                Modifier.align(Alignment.BottomCenter).fillMaxWidth()
                    .background(V2Colors.Bg.copy(alpha = 0.93f)).navigationBarsPadding().padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                val d = vm.dialog
                if (d != null) {
                    ConsentCard(vm)
                } else if (collapsed) {
                    // 收起時只留兩顆，畫面留給鏡頭
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        WeightedButton("展開按鈕", { vm.setFolded("judge", false) })
                        WeightedButton("我要回報", { vm.openManualReport() })
                    }
                } else {
                    SecondaryButton("收起按鈕，看大畫面", { vm.setFolded("judge", true) })
                    vm.reportMsg?.let { BodyText(it, bold = true) }
                    SecondaryButton(
                        "路面辨識：${vm.segModel.zh}", { vm.toggleSegModel() },
                        sub = "點一下切換新／舊模型，比較哪個判斷比較準",
                    )
                    if (live) {
                        vm.autoStatus?.let { BodyText(it, size = 14, color = V2Colors.Text, bold = true) }
                        SecondaryButton(
                            if (vm.autoActive || vm.autoCalibOn) "精準校正（貼膠帶，選用）" else "重新精準校正", { vm.go(Screen.CALIBRATE) },
                            sub = if (vm.autoActive) "目前用自動校正：依手機傾斜角度與離地高度換算" else null,
                        )
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        WeightedButton("看判斷依據", { vm.go(Screen.GRID) })
                        WeightedButton("我要回報", { vm.openManualReport() })
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        WeightedButton("語音聆聽：${if (vm.voiceOn) "開" else "關"}", { vm.voiceOn = !vm.voiceOn })
                        WeightedButton("物件框：${if (vm.boxesOn) "開" else "關"}", { vm.toggleBoxes() })
                    }
                    if (!live) {
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            WeightedButton("標註修正", { vm.go(Screen.ANNOTATE) })
                            if (vm.kind != SourceKind.DEMO) WeightedButton("重新掃描", { vm.rescan() })
                        }
                    }
                    BodyText(vm.scanStatus, size = 13, color = V2Colors.Muted)
                    PrivacyLine("影像只在手機內處理；判斷模型已內建在 App，不需連網")
                }
            }
        }
    }
    if (live) CameraPermissionGate { content() } else content()
}

/** 地面校正圖解（第一次進校正畫面自動顯示）。 */
@Composable
private fun CalibHelp(onClose: () -> Unit) {
    // 手機的返回鍵也能關掉圖解
    androidx.activity.compose.BackHandler { onClose() }
    Box(
        Modifier.fillMaxSize().background(V2Colors.Bg).statusBarsPadding().navigationBarsPadding().padding(16.dp)
            // 擋住點擊，避免點到後面的鏡頭畫面被當成校正點
            .pointerInput(Unit) { detectTapGestures { } },
    ) {
        Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                SecondaryButton("返回", onClose, fill = false)
                Text("地面校正怎麼做", color = V2Colors.Text, fontSize = 24.sp, fontWeight = FontWeight.Black)
            }
            BodyText("目的：讓手機知道畫面上一格是地上幾公分，才能算出路寬夠不夠輪椅過。只要知道前方有沒有東西，不需要校正。", size = 15)
            Canvas(Modifier.fillMaxWidth().height(230.dp).semantics { contentDescription = "示意圖：輪椅前方地上貼一個長方形，四個角依序是近左、近右、遠右、遠左" }) {
                val w = size.width
                val px = w / 360f
                // 透視的長方形（遠端較窄）
                val nl = Offset(80 * px, 170 * px); val nr = Offset(280 * px, 170 * px)
                val fr = Offset(235 * px, 40 * px); val fl = Offset(125 * px, 40 * px)
                val path = Path().apply { moveTo(nl.x, nl.y); lineTo(nr.x, nr.y); lineTo(fr.x, fr.y); lineTo(fl.x, fl.y); close() }
                drawPath(path, Color.White.copy(alpha = 0.1f))
                drawPath(path, Color.White, style = Stroke(3.dp.toPx()))
                listOf(nl to "1", nr to "2", fr to "3", fl to "4").forEach { (p, n) ->
                    drawCircle(Color.White, 16 * px, p)
                    drawContext.canvas.nativeCanvas.drawText(n, p.x - 5 * px, p.y + 6 * px,
                        android.graphics.Paint().apply { textSize = 18 * px; isFakeBoldText = true; color = android.graphics.Color.BLACK })
                }
                // 輪椅
                drawRect(V2Colors.Muted, Offset(150 * px, 198 * px), Size(60 * px, 30 * px))
                val label = android.graphics.Paint().apply { textSize = 13 * px; color = android.graphics.Color.WHITE }
                drawContext.canvas.nativeCanvas.drawText("輪椅＋手機", 150 * px, 194 * px, label)
                drawContext.canvas.nativeCanvas.drawText("寬 120 公分", 145 * px, 188 * px - 30 * px, label)
                drawContext.canvas.nativeCanvas.drawText("長 200 公分", 250 * px, 110 * px, label)
            }
            BodyText("1. 先把手機固定在輪椅上，鏡頭朝前、略向下。之後支架不要再動。", size = 15, color = V2Colors.Text)
            BodyText("2. 在輪椅正前方平坦的地上，用膠帶貼一個寬 120 × 長 200 公分的長方形，近端離輪椅前緣 50 公分。尺寸不同就按「修改尺寸」輸入實際量到的數字。", size = 15, color = V2Colors.Text)
            BodyText("3. 在畫面上依序點長方形的四個角：① 近左 → ② 近右 → ③ 遠右 → ④ 遠左（「近」在畫面下方）。點錯按「復原一點」。", size = 15, color = V2Colors.Text)
            BodyText("4. 勾選確認，按「完成校正」。手機會記住，下次不用重做；膠帶可以撕掉。", size = 15, color = V2Colors.Text)
            PrimaryButton("知道了，開始點", onClose)
        }
    }
}

/** 「要回報這個路段嗎？」大按鈕（語音只在提問後聽一次）。 */
@Composable
fun ConsentCard(vm: V2ViewModel) {
    val d = vm.dialog ?: return
    InfoCard(border = V2Colors.RedLine, live = true) {
        Text(d.question, color = V2Colors.Text, fontSize = 21.sp, fontWeight = FontWeight.Black, lineHeight = 28.sp)
        if (d.hint.isNotEmpty()) BodyText(d.hint, size = 15)
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.padding(top = 6.dp)) {
            WeightedButton("回報", { vm.confirmReport("按鈕同意") }, primary = true, minHeight = 80.dp)
            WeightedButton("不用", { vm.declineReport() }, minHeight = 80.dp)
        }
    }
}

// ── 8-4 俯視格網（判斷依據）─────────────────────────────
@Composable
fun GridScreen(vm: V2ViewModel) {
    Page("判斷依據", onBack = { vm.back() }) {
        JudgeCard(vm.judgeView)
        BodyText("判斷依據：${vm.judgeView?.origin ?: "—"}。結果只描述畫面中已校正的這一小段。", size = 14)
        val g = vm.grid
        Surface(color = V2Colors.Card, shape = RoundedCornerShape(18.dp), border = BorderStroke(2.dp, V2Colors.Line)) {
            if (g == null) {
                Box(Modifier.fillMaxWidth().height(160.dp), contentAlignment = Alignment.Center) {
                    BodyText("尚未校正，沒有地面格網")
                }
            } else {
                Column(Modifier.padding(10.dp)) {
                    Text("前方 ${g.range.endCm.roundToInt()} cm", color = V2Colors.Muted2, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                    BirdGrid(vm, Modifier.fillMaxWidth().aspectRatio(g.cols.toFloat() / g.rows.coerceAtLeast(1)).heightIn(max = 420.dp))
                    Text("輪椅需求 ${vm.params.requiredCm.roundToInt()} cm（下方是輪椅端）", color = V2Colors.Text, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                }
            }
        }
        FoldSection(vm, "grid_legend", "圖例") { Legend() }
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            if (vm.kind != SourceKind.LIVE) WeightedButton("標註修正", { vm.go(Screen.ANNOTATE) })
            WeightedButton("回到畫面", { vm.back() }, primary = true)
        }
    }
}

@Composable
private fun BirdGrid(vm: V2ViewModel, modifier: Modifier) {
    val g = vm.grid ?: return
    val a = vm.analysis
    Canvas(modifier.semantics { contentDescription = "地面俯視格網：${vm.judgeView?.title ?: ""}" }) {
        val cw = size.width / g.cols
        val ch = size.height / g.rows
        fun yTop(r: Int) = size.height - (r + 1) * ch // 第 0 列在最下面（輪椅端）
        for (r in 0 until g.rows) for (c in 0 until g.cols) {
            val color = when (g.at(r, c)) {
                Cell.FREE -> Color(0xFF5E636C)
                Cell.BLOCKED -> V2Colors.Red
                else -> Color(0xFF2A2D33)
            }
            drawRect(color, Offset(c * cw, yTop(r)), Size(cw, ch))
            if (g.at(r, c) == Cell.UNKNOWN) {
                drawLine(Color(0xFF9AA1AB), Offset(c * cw, yTop(r) + ch), Offset(c * cw + cw, yTop(r)), 1.5f)
            }
        }
        fun toX(x: Double) = ((x - g.corridor.leftCm) / g.cellCm * cw).toFloat()
        fun toY(y: Double) = (size.height - (y - g.range.startCm) / g.cellCm * ch).toFloat()
        a?.result?.path?.let { path ->
            val p = Path()
            path.forEachIndexed { i, pt -> if (i == 0) p.moveTo(toX(pt.x), toY(pt.y)) else p.lineTo(toX(pt.x), toY(pt.y)) }
            drawPath(p, Color.Black, style = Stroke(8.dp.toPx()))
            drawPath(p, Color.White, style = Stroke(5.dp.toPx()))
        }
        a?.result?.bottleneck?.let { b ->
            drawLine(Color.Black, Offset(0f, toY(b.yCm)), Offset(size.width, toY(b.yCm)), 7.dp.toPx())
            drawLine(V2Colors.Red, Offset(0f, toY(b.yCm)), Offset(size.width, toY(b.yCm)), 4.dp.toPx())
        }
        drawRect(Color.White, style = Stroke(2.dp.toPx()))
    }
}

@Composable
private fun Legend() {
    val items = listOf(
        Color(0xFF5E636C) to "已觀察的可用地面",
        V2Colors.Red to "確定阻隔",
        Color(0xFF2A2D33) to "未知（看不到或量不準）",
        Color.White to "候選動線（白線）",
        V2Colors.Red to "瓶頸截面（紅線）",
    )
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        items.forEach { (c, t) ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.height(16.dp).aspectRatio(1f).clip(RoundedCornerShape(3.dp)).background(c))
                Text("  $t", color = V2Colors.Muted2, fontSize = 14.sp)
            }
        }
        Text("近端盲區假設已淨空（受控測試）。", color = V2Colors.Muted, fontSize = 13.sp)
    }
}

// ── 8-5 標註修正 ─────────────────────────────────────────
@Composable
fun AnnotateScreen(vm: V2ViewModel) {
    Column(
        Modifier.fillMaxSize().background(V2Colors.Bg).statusBarsPadding().navigationBarsPadding().padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            SecondaryButton("返回", { vm.back() }, fill = false)
            Column {
                Text("標註修正", color = V2Colors.Text, fontSize = 25.sp, fontWeight = FontWeight.Black)
                if (vm.kind == SourceKind.VIDEO) Text("影片 %.1f 秒・已暫停".format(vm.videoTime), color = V2Colors.Muted, fontSize = 14.sp)
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            WeightedButton("檢視", { vm.mode = AnnotMode.VIEW }, selected = vm.mode == AnnotMode.VIEW)
            WeightedButton("標註（校正＋圈範圍）", { vm.mode = AnnotMode.ANNOTATE }, weight = 1.6f, selected = vm.mode == AnnotMode.ANNOTATE)
        }
        FrameStage(
            vm,
            Modifier.fillMaxWidth().weight(1f).clip(RoundedCornerShape(18.dp)),
            onTap = { vm.tapAnnotate(it) },
        )
        Text(vm.annotHint, color = V2Colors.Text, fontSize = 15.sp, fontWeight = FontWeight.Bold, lineHeight = 21.sp,
            modifier = Modifier.semantics { contentDescription = vm.annotHint })
        val folded = vm.isFolded("annotate")
        if (vm.mode == AnnotMode.ANNOTATE && folded) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FoldCell(vm, "annotate")
                if (vm.annotStep == AnnotateStep.DRAW && vm.draft.size >= 3) WeightedButton("完成這個範圍", { vm.closeDraft() }, primary = true)
                WeightedButton("復原一點", { vm.undoAnnot() })
            }
        } else if (vm.mode == AnnotMode.ANNOTATE) {
            FoldButton(vm, "annotate")
            if (vm.annotStep == AnnotateStep.CHOOSE) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    RegionKind.entries.forEach { k -> WeightedButton(k.zh, { vm.chooseRegion(k) }) }
                }
                SecondaryButton("障礙物類別：${vm.config.categoryName(vm.annotCategory)}", {
                    val cats = vm.config.categories
                    val i = cats.indexOfFirst { it.id == vm.annotCategory }
                    vm.annotCategory = cats[(i + 1) % cats.size].id
                }, minHeight = 56.dp, description = "障礙物類別：${vm.config.categoryName(vm.annotCategory)}，點一下換類別")
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (vm.annotStep == AnnotateStep.DRAW && vm.draft.size >= 3) WeightedButton("完成這個範圍", { vm.closeDraft() }, primary = true)
                WeightedButton("復原一點", { vm.undoAnnot() })
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                WeightedButton("重新校正", { vm.clearCalibration(); vm.go(Screen.CALIBRATE) })
                WeightedButton("清除圈選", { vm.clearAnnotations() }, danger = true)
            }
        }
        if (!folded) BodyText("即時鏡頭持續變動，只能用照片或暫停的影片標註。換畫面後，舊的標註會自動清除。", size = 13, color = V2Colors.Muted)
    }
}

// ── 8-6 影片播放與跳轉 ───────────────────────────────────
@Composable
fun VideoScreen(vm: V2ViewModel) {
    var startText by remember { mutableStateOf("") }
    Column(
        Modifier.fillMaxSize().background(V2Colors.Bg).statusBarsPadding().navigationBarsPadding().padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            SecondaryButton("返回", { vm.back() }, fill = false)
            Text("影片判斷", color = V2Colors.Text, fontSize = 25.sp, fontWeight = FontWeight.Black)
        }
        Box(Modifier.fillMaxWidth().weight(1f).clip(RoundedCornerShape(18.dp))) {
            FrameStage(vm, Modifier.fillMaxSize())
            vm.judgeView?.let {
                Text(
                    it.title, color = V2Colors.Text, fontSize = 14.sp, fontWeight = FontWeight.Bold,
                    modifier = Modifier.padding(8.dp)
                        .background(if (it.status == JudgeStatus.BLOCKED) V2Colors.RedBg else V2Colors.Card, RoundedCornerShape(10.dp))
                        .padding(horizontal = 10.dp, vertical = 3.dp),
                )
            }
        }
        if (vm.dialog != null) ConsentCard(vm)
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("影片進度", color = V2Colors.Text, fontSize = 15.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
            Text("%.1f / %.1f 秒".format(vm.videoTime, vm.videoDuration), color = V2Colors.Text, fontSize = 15.sp)
        }
        Slider(
            value = vm.videoTime.toFloat(),
            onValueChange = { vm.seekTo(it.toDouble()) },
            valueRange = 0f..vm.videoDuration.toFloat().coerceAtLeast(0.1f),
            colors = SliderDefaults.colors(thumbColor = V2Colors.Text, activeTrackColor = V2Colors.Text),
            modifier = Modifier.semantics { contentDescription = "影片進度" },
        )
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            val j = jumpLabel(vm.jumpSec)
            WeightedButton("向後 $j", { vm.seekBy(-vm.jumpSec) }, minHeight = 72.dp)
            WeightedButton(if (vm.playing) "暫停" else "播放", { vm.playing = !vm.playing }, weight = 1.2f, primary = true, minHeight = 72.dp)
            WeightedButton("向前 $j", { vm.seekBy(vm.jumpSec) }, minHeight = 72.dp)
        }
        FoldButton(vm, "video")
        if (!vm.isFolded("video")) {
        listOf(listOf(0.5, 1.0, 5.0), listOf(10.0, 30.0, 60.0)).forEach { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                row.forEach { s -> WeightedButton(jumpLabel(s), { vm.jumpSec = s }, selected = vm.jumpSec == s) }
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(
                value = startText, onValueChange = { startText = it },
                label = { Text("從指定時間開始（例如 85 或 1:25）") },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Text),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedTextColor = V2Colors.Text, unfocusedTextColor = V2Colors.Text,
                    focusedBorderColor = V2Colors.Text, unfocusedBorderColor = V2Colors.LineStrong,
                    focusedLabelColor = V2Colors.Text, unfocusedLabelColor = V2Colors.Muted,
                ),
                modifier = Modifier.weight(1f),
            )
            SecondaryButton("從此播放", {
                val t = vm.parseTime(startText)
                if (t == null) vm.notice = "請輸入秒數（例如 85）或分:秒（例如 1:25）。"
                else { vm.seekTo(t); vm.playing = true }
            }, fill = false)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            WeightedButton(if (vm.calib == null) "地面校正" else "重新校正", { vm.playing = false; vm.clearCalibration(); vm.go(Screen.CALIBRATE) },
                primary = vm.calib == null)
            WeightedButton("看判斷依據", { vm.go(Screen.GRID) })
            WeightedButton("暫停並標註", { vm.playing = false; vm.go(Screen.ANNOTATE) })
        }
        BodyText(vm.scanStatus, size = 13, color = V2Colors.Muted)
        }
    }
}

private fun jumpLabel(s: Double) = when {
    s >= 60 -> "1 分鐘"
    s < 1 -> "0.5 秒"
    else -> "${s.roundToInt()} 秒"
}

// ── 8-7 校正與進階參數 ───────────────────────────────────
@Composable
fun ParamsScreen(vm: V2ViewModel) {
    val s = vm.settings
    Page("校正與進階參數", onBack = { vm.back() }, subtitle = "團隊試跑用") {
        InfoCard {
            BodyText("在要通過的平坦路面量出矩形，到「地面校正」依序點【近左、近右、遠右、遠左】四角。影片請先暫停；鏡頭角度改變時要重新校正。", size = 15)
        }
        FoldSection(vm, "params_1", "校正矩形") {
            Stepper("矩形寬（公分）", s.rectWidthCm, null, 5.0, 20.0) { vm.updateSettings(s.copy(rectWidthCm = it)) }
            Stepper("矩形長（公分）", s.rectLengthCm, null, 5.0, 20.0) { vm.updateSettings(s.copy(rectLengthCm = it)) }
            Stepper("輪椅前緣到矩形近端（公分）", s.nearCm, null, 5.0, 0.0) { vm.updateSettings(s.copy(nearCm = it)) }
        }
        FoldSection(vm, "params_2", "通道範圍") {
            Stepper("通道左緣外推（公分）", s.edgeLeftCm, null, 5.0, -100.0) { vm.updateSettings(s.copy(edgeLeftCm = it)) }
            Stepper("通道右緣外推（公分）", s.edgeRightCm, null, 5.0, -100.0) { vm.updateSettings(s.copy(edgeRightCm = it)) }
            Stepper("分析到多遠（公分）", s.rangeCm, s.nearCm + s.rectLengthCm, 10.0, 20.0, "自動＝矩形遠端") { vm.updateSettings(s.copy(rangeCm = it)) }
            Stepper("輪椅中心相對矩形中線（公分）", s.startXCm, null, 5.0, -100.0) { vm.updateSettings(s.copy(startXCm = it)) }
        }
        FoldSection(vm, "params_3", "判斷精度") {
            Stepper("格子大小（公分）", s.cellCm, null, 1.0, 2.0, max = 20.0) { vm.updateSettings(s.copy(cellCm = it)) }
            Stepper("量測誤差（公分）", s.marginCm, null, 1.0, 0.0, max = 30.0) { vm.updateSettings(s.copy(marginCm = it)) }
        }
        FoldSection(vm, "params_4", "輪椅尺寸（自動＝依行動方式）") {
            Stepper("實量車寬（公分）", s.widthCm, vm.profile.widthCm, 1.0, 30.0, "自動＝${vm.profile.name} ${vm.profile.widthCm.roundToInt()}") { vm.updateSettings(s.copy(widthCm = it)) }
            Stepper("實量兩側餘裕（公分）", s.sideCm, vm.profile.sideMarginCm, 1.0, 0.0, "自動＝每側 ${vm.profile.sideMarginCm.roundToInt()}") { vm.updateSettings(s.copy(sideCm = it)) }
            SecondaryButton("全部改回自動與預設值", { vm.updateSettings(ParamSettings()) })
        }
        FoldSection(vm, "params_5", "顯示與語音") {
            ToggleRow("語音提示與聆聽", "結果念出來；回報時可用說的回答", vm.voiceOn) { vm.voiceOn = !vm.voiceOn }
            ToggleRow("顯示物件框", "偵測框內保留為未知", vm.boxesOn) { vm.toggleBoxes() }
            SecondaryButton("清除校正", { vm.clearCalibration() }, danger = true)
        }
        InfoCard(dashed = true) {
            BodyText("v2 限制：只判斷平坦路面上已校正的一小段；尚未計入車身長度與轉彎；距離與左右方向未經實測驗證，因此語音不報數字、不說「可以通過」。影像只在手機內處理，不上傳。", size = 14, color = V2Colors.Muted)
        }
    }
}

@Composable
private fun Stepper(
    label: String,
    value: Double?,
    autoBase: Double?,
    step: Double,
    min: Double,
    autoText: String? = null,
    max: Double = 9999.0,
    onChange: (Double) -> Unit,
) {
    val base = value ?: autoBase ?: 0.0
    Surface(color = V2Colors.Card, shape = RoundedCornerShape(16.dp), border = BorderStroke(2.dp, V2Colors.Line)) {
        Row(Modifier.padding(start = 14.dp, end = 4.dp, top = 4.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Column(Modifier.weight(1f)) {
                Text(label, color = V2Colors.Muted2, fontSize = 15.sp)
                Text(
                    if (value == null) autoText ?: "自動" else formatNum(value),
                    color = V2Colors.Text, fontSize = 21.sp, fontWeight = FontWeight.Black,
                )
            }
            SecondaryButton("−", { onChange((base - step).coerceIn(min, max)) }, fill = false, description = "$label 減少 ${formatNum(step)}")
            SecondaryButton("＋", { onChange((base + step).coerceIn(min, max)) }, fill = false, description = "$label 增加 ${formatNum(step)}")
        }
    }
}

private fun formatNum(v: Double) = if (v == Math.floor(v)) v.toLong().toString() else "%.1f".format(v)
