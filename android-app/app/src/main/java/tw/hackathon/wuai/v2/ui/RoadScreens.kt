package tw.hackathon.wuai.v2.ui

import android.Manifest
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import tw.hackathon.wuai.road.EventState
import tw.hackathon.wuai.road.EventStatus
import tw.hackathon.wuai.road.RoadEvent
import tw.hackathon.wuai.road.state
import tw.hackathon.wuai.road.timeAgo
import tw.hackathon.wuai.v2.Screen
import tw.hackathon.wuai.v2.SendState
import tw.hackathon.wuai.v2.V2ViewModel
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.cos

private val TIME = SimpleDateFormat("M/d HH:mm", Locale.TAIWAN)
private fun fmt(ms: Long) = TIME.format(Date(ms))

private fun expiryText(hours: Double) = when {
    hours < 1 -> "${(hours * 60).toInt()} 分鐘"
    hours < 24 -> "${hours.toInt()} 小時"
    else -> "${(hours / 24).toInt()} 天"
}

// ── 9-1 我要回報 ─────────────────────────────────────────
@Composable
fun ManualReportScreen(vm: V2ViewModel) {
    Page("我要回報", onBack = { vm.back() }, subtitle = vm.segmentName, backLabel = "取消") {
        InfoCard(live = true) {
            Text(vm.manualHint ?: "要回報什麼？例如機車、雜物、招牌，或是落差。", color = V2Colors.Text, fontSize = 18.sp, fontWeight = FontWeight.Bold, lineHeight = 25.sp)
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                WeightedButton("用說的", { vm.listenManual() })
                MicPermissionButton(vm)
            }
        }
        vm.config.categories.chunked(2).forEach { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                row.forEach { c ->
                    WeightedButton(
                        c.name, { vm.manualReport(c.id) },
                        selected = vm.manualHeardCategory == c.id,
                        minHeight = 92.dp,
                        sub = "資訊有效 ${expiryText(c.expireHours)}",
                    )
                }
            }
        }
        PrivacyLine("只送類別、路段和時間，不含影像。")
    }
}

/** 語音回答需要麥克風；沒有權限時顯示這顆按鈕。 */
@Composable
fun androidx.compose.foundation.layout.RowScope.MicPermissionButton(vm: V2ViewModel) {
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {}
    if (!vm.voice.hasMicPermission()) {
        WeightedButton("允許麥克風", { launcher.launch(Manifest.permission.RECORD_AUDIO) }, sub = "語音回答用")
    }
}

// ── 9-2 回報送出狀態 ─────────────────────────────────────
@Composable
fun ReportSendScreen(vm: V2ViewModel) {
    Page("回報", onBack = { vm.back() }, subtitle = vm.segmentName) {
        when (val s = vm.sendState) {
            SendState.Idle, SendState.Sending -> InfoCard(live = true) {
                Text("送出中…", color = V2Colors.Text, fontSize = 28.sp, fontWeight = FontWeight.Black)
                BodyText("請稍候。")
            }
            is SendState.Failed -> {
                InfoCard(border = V2Colors.RedLine, live = true) {
                    Text("回報沒有送出", color = V2Colors.Text, fontSize = 26.sp, fontWeight = FontWeight.Black)
                    BodyText("送出失敗：${s.message}。可以按「重新送出」，不會重複建立同一筆回報。")
                }
                PrimaryButton("重新送出", { vm.sendPending() }, minHeight = 84.dp)
                SecondaryButton("結束這筆回報", { vm.discardReport(); vm.back() }, minHeight = 76.dp)
                BodyText("這筆回報還沒完成或結束前，不能開始新的回報。", size = 14, color = V2Colors.Muted)
            }
            is SendState.Done -> {
                val e = s.event
                InfoCard(border = V2Colors.Text, live = true) {
                    Text("已回報", color = V2Colors.Text, fontSize = 28.sp, fontWeight = FontWeight.Black)
                    BodyText("${vm.config.segmentName(e.segmentId)}，目前狀態「${e.status.zh}」。其他使用者出發前檢查時會看到。")
                }
                InfoCard {
                    BodyText("類別：${vm.config.categoryName(e.category)}・妨礙通行", bold = true)
                    BodyText("來源：${e.source.zh}")
                    BodyText("有效到：${fmt(e.expiresAtMs)}")
                    BodyText("內容：只有事件資料，不含影像")
                }
                PrimaryButton("查看處理進度", { vm.go(Screen.HISTORY) })
                SecondaryButton("回到鏡頭判斷", { vm.back(); if (vm.screen == Screen.MANUAL_REPORT) vm.back() })
            }
        }
    }
}

// ── 我的紀錄 ─────────────────────────────────────────────
@Composable
fun HistoryScreen(vm: V2ViewModel) {
    @Suppress("UNUSED_VARIABLE") val v = vm.eventsVersion
    val list = vm.events.list().sortedByDescending { it.createdAtMs }
    Page("我的回報", onBack = { vm.back() }) {
        BodyText("共 ${list.size} 筆・處理中 ${list.count { it.status != EventStatus.CLEARED }}・已排除 ${list.count { it.status == EventStatus.CLEARED }}")
        if (list.isEmpty()) InfoCard { BodyText("還沒有回報。到「鏡頭判斷」或「我要回報」回報一筆試試看。") }
        list.forEach { e ->
            val step = when (e.status) { EventStatus.PENDING -> 1; EventStatus.ONSITE -> 2; EventStatus.CLEARED -> 3 }
            InfoCard {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("${vm.config.categoryName(e.category)}・妨礙通行", color = V2Colors.Text, fontSize = 20.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                    StatusPill(e.status, e.state(vm.nowMs))
                }
                BodyText("${vm.config.segmentName(e.segmentId)}・${fmt(e.createdAtMs)}", size = 15)
                Text("第 $step 步，共 3 步", color = V2Colors.Muted, fontSize = 14.sp)
            }
        }
        PrivacyLine("紀錄只存事件資料，不含影像。")
    }
}

// ── 9-3 路線提醒 ─────────────────────────────────────────
@Composable
fun RouteScreen(vm: V2ViewModel) {
    @Suppress("UNUSED_VARIABLE") val v = vm.eventsVersion
    val route = vm.config.route(vm.routeId)
    Page("路線提醒", onBack = { vm.back() }, subtitle = "出發前檢查其他人回報的路障") {
        SecondaryButton(route?.name ?: "", { vm.nextRoute() }, minHeight = 72.dp, sub = "預定路線（點一下換路線）",
            description = "預定路線：${route?.name}，點一下換路線")
        RouteMap(vm, vm.routeId)
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            WeightedButton("出發前檢查", { vm.checkRoute() }, weight = 1.4f, primary = true, minHeight = 76.dp)
            WeightedButton("行進中持續留意", { vm.toggleWatch() }, minHeight = 76.dp,
                sub = if (vm.watch) "已開啟・每 5 秒更新" else "關閉", selected = vm.watch)
        }
        val msg = vm.routeMsg
        if (msg == null) {
            InfoCard(dashed = true) { BodyText("還沒檢查。按「出發前檢查」看這條路線上的回報。") }
        } else {
            InfoCard(border = if (vm.routeHasReports) V2Colors.Text else V2Colors.LineStrong, live = true) {
                BodyText(msg, color = V2Colors.Text, bold = vm.routeHasReports)
                vm.routeExpiredMsg?.let { BodyText(it, size = 15, color = V2Colors.Muted) }
            }
        }
        if (vm.routeActionsVisible) {
            BodyText("目前路線有路障回報，要看替代路線嗎？", color = V2Colors.Text, bold = true)
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                WeightedButton("檢查並切換替代路線", { vm.tryAlternative() }, weight = 1.3f, primary = true, minHeight = 72.dp)
                WeightedButton("維持原路線", { vm.keepRoute() }, minHeight = 72.dp)
            }
        }
        vm.routeAltMsg?.let { InfoCard(dashed = true, live = true) { BodyText(it, color = V2Colors.Text, bold = true) } }
    }
}

// ── 9-4 切換替代路線 ─────────────────────────────────────
@Composable
fun RouteAltScreen(vm: V2ViewModel) {
    val alt = vm.switchedTo
    Page("替代路線", onBack = { vm.back() }) {
        if (alt != null) {
            InfoCard(border = V2Colors.Text, live = true) {
                Text("已切換", color = V2Colors.Muted2, fontSize = 15.sp, fontWeight = FontWeight.Bold)
                Text(alt.name, color = V2Colors.Text, fontSize = 22.sp, fontWeight = FontWeight.Black, lineHeight = 29.sp)
                BodyText("經過：${alt.segments.joinToString("、") { vm.config.segmentName(it) }}")
                BodyText("最近走查：${fmt(alt.checkedAtMs)}（${timeAgo(alt.checkedAtMs, System.currentTimeMillis())}）")
                vm.routeMsg?.let { BodyText(it, size = 15) }
            }
            RouteMap(vm, alt.id)
            InfoCard(dashed = true) { BodyText("語音：「已切換到${alt.name}，最近走查時間${timeAgo(alt.checkedAtMs, System.currentTimeMillis())}。」", size = 15) }
        }
        PrimaryButton("出發，開啟鏡頭判斷", { vm.go(Screen.SOURCE) })
        SecondaryButton("回到路線提醒", { vm.back() })
    }
}

/** 路線地圖：用 config.json 的路段線形（OpenStreetMap）直接畫，不需要網路地圖。 */
@Composable
fun RouteMap(vm: V2ViewModel, selectedRouteId: String, highlightEventId: String? = null) {
    val cfg = vm.config
    val pts = cfg.segments.flatMap { it.path }
    if (pts.isEmpty()) {
        BodyText("設定檔沒有路段線形，不顯示地圖。", size = 14)
        return
    }
    val selected = cfg.route(selectedRouteId)?.segments.orEmpty().toSet()
    val events = vm.events.list()
    val now = vm.nowMs
    Surface(color = V2Colors.Card, shape = RoundedCornerShape(18.dp), border = BorderStroke(2.dp, V2Colors.Line)) {
        Column {
            Canvas(
                Modifier.fillMaxWidth().height(190.dp).semantics {
                    contentDescription = "路線地圖：實線是目前選的路線，虛線是其他路線，圓點是路障回報"
                },
            ) {
                val minLat = pts.minOf { it.lat }; val maxLat = pts.maxOf { it.lat }
                val minLon = pts.minOf { it.lon }; val maxLon = pts.maxOf { it.lon }
                val k = cos(Math.toRadians((minLat + maxLat) / 2))
                val w = (maxLon - minLon) * k
                val h = maxLat - minLat
                val pad = 24.dp.toPx()
                val scale = minOf((size.width - 2 * pad) / w.coerceAtLeast(1e-9), (size.height - 2 * pad) / h.coerceAtLeast(1e-9))
                val ox = (size.width - w * scale) / 2
                val oy = (size.height - h * scale) / 2
                fun p(lat: Double, lon: Double) = Offset((ox + (lon - minLon) * k * scale).toFloat(), (oy + (maxLat - lat) * scale).toFloat())
                cfg.segments.sortedBy { it.id in selected }.forEach { seg ->
                    val path = Path()
                    seg.path.forEachIndexed { i, ll -> val o = p(ll.lat, ll.lon); if (i == 0) path.moveTo(o.x, o.y) else path.lineTo(o.x, o.y) }
                    if (seg.id in selected) {
                        drawPath(path, Color.Black, style = Stroke(10.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
                        drawPath(path, V2Colors.Text, style = Stroke(6.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
                    } else {
                        drawPath(path, Color(0xFF9AA1AB), style = Stroke(3.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(8.dp.toPx(), 7.dp.toPx()))))
                    }
                }
                events.filter { it.state(now) != EventState.CLEARED }.forEachIndexed { i, e ->
                    val seg = cfg.segments.firstOrNull { it.id == e.segmentId } ?: return@forEachIndexed
                    if (seg.path.isEmpty()) return@forEachIndexed
                    val ll = seg.path[(seg.path.size / 2 + i) % seg.path.size]
                    val c = p(ll.lat, ll.lon)
                    val r = (if (e.id == highlightEventId) 14 else 11).dp.toPx()
                    val st = e.state(now)
                    drawCircle(Color.Black, r + 3.dp.toPx(), c)
                    when {
                        st == EventState.EXPIRED -> drawCircle(Color(0xFF9AA1AB), r, c, style = Stroke(3.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(4.dp.toPx(), 3.dp.toPx()))))
                        e.status == EventStatus.ONSITE -> { drawCircle(V2Colors.PurpleBg, r, c); drawCircle(V2Colors.Purple, r, c, style = Stroke(3.dp.toPx())) }
                        else -> drawCircle(V2Colors.Text, r, c, style = Stroke(4.dp.toPx()))
                    }
                }
            }
            Text(
                "實線＝目前路線・虛線＝其他路線・圓點＝回報（白框待確認、紫色現地確認、灰虛線已過期）\n地圖僅供參考，完整路況請看文字。路段線形：OpenStreetMap（ODbL）。",
                color = V2Colors.Muted, fontSize = 12.sp, lineHeight = 17.sp,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 6.dp),
            )
        }
    }
}

// ── 9-5 治理端 ───────────────────────────────────────────
@Composable
fun AdminScreen(vm: V2ViewModel) {
    @Suppress("UNUSED_VARIABLE") val v = vm.eventsVersion
    val now = System.currentTimeMillis()
    val list = vm.events.list().sortedByDescending { it.createdAtMs }
    Page("治理端", onBack = { vm.back() }, subtitle = "承辦人員・共享路況事件") {
        BodyText("查看共享路況事件，更新為「現地確認」或「已排除」。警方勤務系統介接不在本版範圍。", size = 15)
        RouteMap(vm, "")
        SectionTitle("事件（${list.size}）")
        if (list.isEmpty()) InfoCard { BodyText("目前沒有事件。到「鏡頭判斷」回報一筆試試看。") }
        list.forEachIndexed { i, e -> AdminCard(vm, i + 1, e, now) }
    }
}

@Composable
private fun AdminCard(vm: V2ViewModel, n: Int, e: RoadEvent, now: Long) {
    val st = e.state(now)
    InfoCard(border = if (st == EventState.EXPIRED) V2Colors.LineStrong else V2Colors.Line) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("$n・${vm.config.categoryName(e.category)}", color = V2Colors.Text, fontSize = 20.sp, fontWeight = FontWeight.Black, modifier = Modifier.weight(1f))
            StatusPill(e.status, st)
        }
        BodyText("${vm.config.segmentName(e.segmentId)}・${timeAgo(e.createdAtMs, now)}", size = 15)
        if (e.summary.isNotEmpty()) BodyText(e.summary, size = 14)
        BodyText("來源：${e.source.zh}・觀測 ${fmt(e.observedAtMs)}・有效至 ${fmt(e.expiresAtMs)}", size = 14, color = V2Colors.Muted)
        if (st == EventState.EXPIRED) BodyText("資訊已過期，路況待確認", bold = true)
        BodyText("歷程：" + e.history.joinToString(" → ") { "${it.status.zh} ${fmt(it.atMs)}" }, size = 14)
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            if (e.status.next() == EventStatus.ONSITE) WeightedButton("現地確認", { vm.setEventStatus(e.id, EventStatus.ONSITE) })
            if (e.status.next() == EventStatus.CLEARED) WeightedButton("已排除", { vm.setEventStatus(e.id, EventStatus.CLEARED) })
        }
        if (e.status == EventStatus.CLEARED) BodyText("已排除的事件不再觸發路線提醒。", size = 14)
    }
}

// ── 設定 ─────────────────────────────────────────────────
@Composable
fun SettingsScreen(vm: V2ViewModel) {
    Page("設定", onBack = { vm.back() }) {
        FoldSection(vm, "settings_1", "使用者（導引會依此調整）") {
            tw.hackathon.wuai.guide.GuideUser.entries.forEach { u ->
                SecondaryButton(
                    u.zh, { vm.chooseGuideUser(u) }, selected = vm.guideUser == u, minHeight = 72.dp,
                    sub = if (u == tw.hackathon.wuai.guide.GuideUser.BLIND) "語音報方位與遠近，不需要校正" else "也可在支架固定後做一次地面校正，多報「通行空間不足」",
                )
            }
        }
        FoldSection(vm, "settings_2", "手機離地高度（自動校正用）") {
            BodyText("手機鏡頭離地面多高。量一次填好，開鏡頭就能自動判斷距離與通行寬度，不用貼膠帶。", size = 14, color = V2Colors.Muted)
            Surface(color = V2Colors.Card, shape = androidx.compose.foundation.shape.RoundedCornerShape(16.dp), border = androidx.compose.foundation.BorderStroke(2.dp, V2Colors.Line)) {
                Row(Modifier.padding(start = 14.dp, end = 4.dp, top = 4.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("${vm.phoneHeightCm.toInt()} 公分", color = V2Colors.Text, fontSize = 24.sp, fontWeight = FontWeight.Black, modifier = Modifier.weight(1f))
                    SecondaryButton("−", { vm.setPhoneHeight(vm.phoneHeightCm - 5) }, fill = false, description = "離地高度減少 5 公分")
                    SecondaryButton("＋", { vm.setPhoneHeight(vm.phoneHeightCm + 5) }, fill = false, description = "離地高度增加 5 公分")
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                WeightedButton("輪椅扶手 80", { vm.setPhoneHeight(80.0) }, selected = vm.phoneHeightCm == 80.0)
                WeightedButton("嬰兒車 100", { vm.setPhoneHeight(100.0) }, selected = vm.phoneHeightCm == 100.0)
                WeightedButton("胸前 120", { vm.setPhoneHeight(120.0) }, selected = vm.phoneHeightCm == 120.0)
            }
            if (vm.hasSavedCalibration) {
                SecondaryButton("清除已儲存的精準校正（改回自動）", { vm.forgetCalibration() }, danger = true)
            }
        }
        FoldSection(vm, "settings_3", "路面辨識模型（實測比較用）") {
            BodyText("判斷哪裡是可以走的地面、有沒有樓梯。切換後下一次掃描就生效。", size = 14, color = V2Colors.Muted)
            tw.hackathon.wuai.segment.SegModel.entries.forEach { m ->
                SecondaryButton(m.zh, { vm.chooseSegModel(m) }, selected = vm.segModel == m)
            }
        }
        FoldSection(vm, "settings_4", "訓練圖（改進辨識模型用）") {
            androidx.compose.runtime.LaunchedEffect(Unit) { vm.refreshSampleCount() }
            ToggleRow(
                "導引時自動存訓練圖", "報了障礙物、轉完彎、認不出名稱時存一張（每 1.5 秒最多一張）。只存在這支手機裡。",
                vm.autoSaveSamples, { vm.toggleAutoSaveSamples() },
            )
            BodyText(
                "目前 ${if (vm.sampleCount < 0) "…" else vm.sampleCount} 張。接上電腦後用 adb pull 拉到 training 資料夾（見 README）。畫面裡有路人、車牌，請勿上傳。",
                size = 14, color = V2Colors.Muted,
            )
            if (vm.sampleCount > 0) {
                SecondaryButton("刪除手機裡的訓練圖", { vm.deleteAllSamples() }, danger = true)
            }
        }
        FoldSection(vm, "settings_8", "測試紀錄模式（開發用：量漏報、誤報、延遲）") {
            androidx.compose.runtime.LaunchedEffect(Unit) { vm.refreshEvalSummary() }
            ToggleRow(
                "導引時錄測試紀錄",
                "每次導引存一段：每秒 4 張原始鏡頭畫面（不含框和字）＋每次播報、震動、語音開始與結束的時間。音量＋＝看到障礙物、音量－＝報錯了。",
                vm.evalMode, { vm.toggleEvalMode() },
            )
            val (n, mb) = vm.evalSummary
            BodyText(
                "目前 ${if (n < 0) "…" else "$n 段・$mb MB"}。每分鐘約 10～20 MB，手機剩不到 500 MB 會自動停止。" +
                    "接上電腦用 adb pull 拉到 training/data/eval（見 README）。畫面有路人、車牌，不可進 git。",
                size = 14, color = V2Colors.Muted,
            )
            if (n > 0) SecondaryButton("刪除手機裡的測試紀錄", { vm.deleteEvalSessions() }, danger = true)
        }
        FoldSection(vm, "settings_5", "行動方式（系統自動套用通行門檻）") {
            vm.config.profiles.forEach { p ->
                SecondaryButton(
                    p.name, { vm.profileId = p.id }, selected = vm.profileId == p.id, minHeight = 76.dp,
                    sub = "車寬 ${p.widthCm.toInt()}＋兩側各 ${p.sideMarginCm.toInt()}＝需要 ${(p.widthCm + 2 * p.sideMarginCm).toInt()} 公分",
                )
            }
            BodyText("即時鏡頭判斷固定用手動輪椅 90 公分。數值待與身障團體共同訂定。", size = 14, color = V2Colors.Muted)
        }
        FoldSection(vm, "settings_6", "語音") {
            ToggleRow("語音提示與聆聽", "結果念出來；回報時可用說的回答", vm.voiceOn) { vm.voiceOn = !vm.voiceOn }
            Row { MicPermissionButton(vm) }
        }
        FoldSection(vm, "settings_7", "進階") {
            SecondaryButton("校正與進階參數（團隊試跑用）", { vm.go(Screen.PARAMS) })
        }
        PrivacyLine(privacyText(vm))
    }
}
