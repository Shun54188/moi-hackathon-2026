package tw.hackathon.wuai.v2.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import tw.hackathon.wuai.judge.FrameFit
import tw.hackathon.wuai.judge.Poly
import tw.hackathon.wuai.judge.Pt
import tw.hackathon.wuai.judge.SourceKind
import tw.hackathon.wuai.ui.CameraPreview
import tw.hackathon.wuai.v2.BitmapFrameAnalyzer
import tw.hackathon.wuai.v2.V2ViewModel
import java.util.concurrent.Executors

/** 疊圖要畫哪些東西。 */
data class StageLayers(
    val scanMask: Boolean = true,
    val scanRegion: Boolean = true,
    val calibration: Boolean = true,
    val annotations: Boolean = true,
    val judgement: Boolean = true,
    val detections: Boolean = true,
)

/**
 * 畫面舞台：即時鏡頭（FILL_CENTER）或照片／影片／示範畫面（完整顯示），再疊上
 * 掃描到的人行道、掃描範圍、校正四角、人工標註、候選動線與瓶頸、物件框。
 * [onTap] 回傳影像像素座標。
 */
@Composable
fun FrameStage(
    vm: V2ViewModel,
    modifier: Modifier = Modifier,
    layers: StageLayers = StageLayers(),
    onTap: ((Pt) -> Unit)? = null,
    /** 導引用：點任何地方（不需要影像座標）與長按。 */
    onAnyTap: (() -> Unit)? = null,
    onLongPress: (() -> Unit)? = null,
) {
    var size by remember { mutableStateOf(IntSize.Zero) }
    val live = vm.kind == SourceKind.LIVE
    val img = vm.imageSize
    val fit = if (img != null && size.width > 0) {
        FrameFit(img.width, img.height, size.width.toFloat(), size.height.toFloat(), fill = live)
    } else null

    Box(
        modifier
            .background(V2Colors.Bg)
            .onSizeChanged { size = it },
    ) {
        if (live) {
            LiveCamera(vm)
        } else {
            vm.frame?.let { bmp ->
                Image(
                    bitmap = bmp.asImageBitmap(),
                    contentDescription = if (vm.kind == SourceKind.DEMO) "示範畫面" else "要判斷的畫面",
                    contentScale = ContentScale.Fit,
                    modifier = Modifier.fillMaxSize(),
                )
            }
        }
        if (fit != null) {
            // 點按畫在最上層的疊圖，避免相機預覽吃掉點擊
            Canvas(
                Modifier
                    .fillMaxSize()
                    .semantics { contentDescription = "判斷疊圖" }
                    .let { m ->
                        if (onTap == null && onAnyTap == null && onLongPress == null) m else m.pointerInput(fit) {
                            detectTapGestures(
                                onTap = { o ->
                                    onAnyTap?.invoke()
                                    if (onTap != null) fit.toImage(o.x, o.y)?.let(onTap)
                                },
                                onLongPress = onLongPress?.let { lp -> { _ -> lp() } },
                            )
                        }
                    },
            ) { drawLayers(vm, fit, layers) }
        }
    }
}

@Composable
private fun LiveCamera(vm: V2ViewModel) {
    val executor = remember { Executors.newSingleThreadExecutor() }
    val analyzer = remember { BitmapFrameAnalyzer(vm::onLiveFrame) }
    DisposableEffect(Unit) { onDispose { executor.shutdown() } }
    CameraPreview(analyzer, executor, Modifier.fillMaxSize())
}

private fun DrawScope.drawLayers(vm: V2ViewModel, fit: FrameFit, layers: StageLayers) {
    fun o(p: Pt) = Offset(fit.toViewX(p.x), fit.toViewY(p.y))
    fun poly(points: Poly, close: Boolean = true) = Path().apply {
        points.forEachIndexed { i, p -> if (i == 0) moveTo(fit.toViewX(p.x), fit.toViewY(p.y)) else lineTo(fit.toViewX(p.x), fit.toViewY(p.y)) }
        if (close) close()
    }
    val dp = density
    // 在繪製階段讀取：每收到一幀相機畫面就重畫，連帶讓底下的相機預覽更新
    @Suppress("UNUSED_VARIABLE") val tick = vm.liveTick

    // 掃描到的人行道（白色點；疑似標線用白色斜線）
    val s = vm.scan
    if (layers.scanMask && s != null && s.sidewalk != null) {
        val m = s.sidewalk
        val r = s.region
        val step = if (m.width > 96) 2 else 1
        for (y in 0 until m.height step step) for (x in 0 until m.width step step) {
            if (!m[y * m.width + x]) continue
            val px = r.x + (x + 0.5) / m.width * r.width
            val py = r.y + (y + 0.5) / m.height * r.height
            val c = Offset(fit.toViewX(px), fit.toViewY(py))
            if (s.painted) {
                drawLine(Color.White.copy(alpha = 0.6f), c - Offset(2 * dp, -2 * dp), c + Offset(2 * dp, -2 * dp), 1.5f * dp)
            } else {
                drawCircle(Color.White.copy(alpha = 0.55f), radius = 1.6f * dp, center = c)
            }
        }
    }
    // 掃描範圍：白色四角取景框
    if (layers.scanRegion && s != null && (vm.kind == SourceKind.LIVE || vm.kind == SourceKind.VIDEO)) {
        val r = s.region
        val l = fit.toViewX(r.x.toDouble()); val t = fit.toViewY(r.y.toDouble())
        val rr = fit.toViewX((r.x + r.width).toDouble()); val b = fit.toViewY((r.y + r.height).toDouble())
        val k = 24 * dp
        val w = 5 * dp
        listOf(
            listOf(Offset(l, t + k), Offset(l, t), Offset(l + k, t)),
            listOf(Offset(rr - k, t), Offset(rr, t), Offset(rr, t + k)),
            listOf(Offset(rr, b - k), Offset(rr, b), Offset(rr - k, b)),
            listOf(Offset(l + k, b), Offset(l, b), Offset(l, b - k)),
        ).forEach { pts ->
            val p = Path().apply { moveTo(pts[0].x, pts[0].y); lineTo(pts[1].x, pts[1].y); lineTo(pts[2].x, pts[2].y) }
            drawPath(p, Color.Black.copy(alpha = 0.6f), style = Stroke(w + 3 * dp, cap = StrokeCap.Round))
            drawPath(p, Color.White, style = Stroke(w, cap = StrokeCap.Round))
        }
    }
    // 校正四角與矩形
    if (layers.calibration && vm.calibPts.isNotEmpty()) {
        if (vm.calibPts.size == 4) {
            val p = poly(vm.calibPts)
            drawPath(p, Color.White.copy(alpha = 0.08f))
            drawPath(p, Color.White, style = Stroke(3 * dp, pathEffect = PathEffect.dashPathEffect(floatArrayOf(10 * dp, 8 * dp))))
        }
        vm.calibPts.forEachIndexed { i, p ->
            drawCircle(Color.Black, radius = 14 * dp, center = o(p))
            drawCircle(Color.White, radius = 11 * dp, center = o(p))
            drawCircle(Color.Black, radius = 3 * dp, center = o(p))
        }
    }
    // 人工標註
    if (layers.annotations) {
        val ann = vm.annotations
        ann.floor.filter { it != vm.calibPts.toList() || vm.kind != SourceKind.DEMO }.forEach {
            drawPath(poly(it), Color.White.copy(alpha = 0.15f))
            drawPath(poly(it), Color.White, style = Stroke(2 * dp))
        }
        ann.obstacles.forEach {
            drawPath(poly(it.poly), V2Colors.Red.copy(alpha = 0.35f))
            drawPath(poly(it.poly), V2Colors.Red, style = Stroke(3 * dp))
        }
        ann.occluders.forEach {
            drawPath(poly(it), Color(0xFF9AA1AB).copy(alpha = 0.35f))
            drawPath(poly(it), Color(0xFFC9CDD3), style = Stroke(2 * dp, pathEffect = PathEffect.dashPathEffect(floatArrayOf(8 * dp, 6 * dp))))
        }
        vm.pendingPoly?.let {
            drawPath(poly(it), Color.White.copy(alpha = 0.2f))
            drawPath(poly(it), Color.White, style = Stroke(3 * dp))
        }
        if (vm.draft.isNotEmpty()) {
            drawPath(poly(vm.draft, close = false), Color.White, style = Stroke(3 * dp, join = StrokeJoin.Round))
            vm.draft.forEach { drawCircle(Color.Black, 8 * dp, o(it)); drawCircle(Color.White, 6 * dp, o(it)) }
        }
    }
    // 物件框（藍色虛線，框內保留未知）
    // 物件框：會移動的（行人、狗）＝藍虛線；其他物體＝黃實線（是否擋住輪椅要看通行判斷）
    if (layers.detections && vm.boxesOn) {
        val text = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
            textSize = 15 * dp
            isFakeBoldText = true
            color = android.graphics.Color.rgb(11, 12, 14)
        }
        vm.detections.forEach { d ->
            val color = if (d.moving) V2Colors.Blue else V2Colors.Yellow
            val effect = if (d.moving) PathEffect.dashPathEffect(floatArrayOf(10 * dp, 7 * dp)) else null
            drawPath(poly(d.poly), Color.Black.copy(alpha = 0.55f), style = Stroke(7 * dp))
            drawPath(poly(d.poly), color, style = Stroke(4 * dp, pathEffect = effect))
            val label = if (d.moving) "${d.label}・會移動" else d.label
            val x = fit.toViewX(d.poly.minOf { it.x }).coerceAtLeast(0f)
            val top = fit.toViewY(d.poly.minOf { it.y })
            val w = text.measureText(label) + 16 * dp
            val h = 24 * dp
            val y = (top - h - 2 * dp).coerceAtLeast(0f)
            drawRect(color, Offset(x, y), androidx.compose.ui.geometry.Size(w, h))
            drawContext.canvas.nativeCanvas.drawText(label, x + 8 * dp, y + h - 7 * dp, text)
        }
    }
    // 候選動線（白色粗線）與瓶頸截面（紅線）
    val c = vm.calib
    val a = vm.analysis
    if (layers.judgement && c != null && a != null) {
        a.result.path?.mapNotNull { c.groundToImage(it) }?.takeIf { it.size >= 2 }?.let { pts ->
            val p = poly(pts, close = false)
            drawPath(p, Color.Black.copy(alpha = 0.6f), style = Stroke(10 * dp, cap = StrokeCap.Round, join = StrokeJoin.Round))
            drawPath(p, Color.White, style = Stroke(6 * dp, cap = StrokeCap.Round, join = StrokeJoin.Round))
        }
        a.result.bottleneck?.let { b ->
            val g = vm.grid
            val left = c.groundToImage(Pt(g?.corridor?.leftCm ?: -60.0, b.yCm))
            val right = c.groundToImage(Pt(g?.corridor?.rightCm ?: 60.0, b.yCm))
            if (left != null && right != null) {
                drawLine(Color.Black.copy(alpha = 0.6f), o(left), o(right), 9 * dp)
                drawLine(V2Colors.Red, o(left), o(right), 5 * dp)
            }
        }
    }
}
