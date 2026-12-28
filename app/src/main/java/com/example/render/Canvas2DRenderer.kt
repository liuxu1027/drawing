package com.example.render

import android.graphics.Paint
import android.graphics.Typeface
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import com.example.kernel.Arc2D
import com.example.kernel.Circle2D
import com.example.kernel.ConstraintKind
import com.example.kernel.Line2D
import com.example.kernel.Point2D
import com.example.kernel.SketchDoc
import com.example.kernel.SketchSolveCache
import com.example.kernel.SnapKind
import com.example.kernel.SnapResult
import com.example.kernel.UnderlayConfig
import com.example.kernel.UnitSystem
import com.example.kernel.Vec2
import com.example.kernel.pointAngleRad
import com.example.kernel.sampleArcPoints
import com.example.ui.theme.AxisXColor
import com.example.ui.theme.AxisYColor
import com.example.ui.theme.CadViewportColors
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max

data class SketchRenderOverlay(
    val selectedEntityId: String? = null,
    val selectedConstraintId: String? = null,
    val activeSnap: SnapResult? = null,
    val touchScreenPos: Offset? = null,
    val previewPoints: List<Vec2> = emptyList(),
    val previewCircleRadiusMm: Double? = null,
    val calibrationPointA: Vec2? = null,
    val calibrationPointB: Vec2? = null,
    val showConstraints: Boolean = true,
    val showDimensions: Boolean = true,
)

object Canvas2DRenderer {

    fun draw2D(
        scope: DrawScope,
        sketch: SketchDoc,
        cache: SketchSolveCache,
        unitSystem: UnitSystem,
        gridSpacingMm: Double,
        scalePxPerMm: Float,
        pan: Offset,
        colors: CadViewportColors,
        overlay: SketchRenderOverlay,
        underlay: UnderlayConfig,
    ) = with(scope) {
        val w = size.width
        val h = size.height

        fun toScreen(x: Double, y: Double) = Offset(
            w * 0.5f + pan.x + (x * scalePxPerMm).toFloat(),
            h * 0.5f + pan.y - (y * scalePxPerMm).toFloat(),
        )

        drawRect(color = colors.canvasBackground)

        // 1. 工程网格（次网格 + 主网格）
        val safeGrid = gridSpacingMm.coerceAtLeast(1.0)
        val stepPx = (safeGrid * scalePxPerMm).toFloat()
        val effectiveStepMm = if (stepPx < 16f) safeGrid * 5.0 else safeGrid
        val majorStepMm = effectiveStepMm * 5.0

        val minWx = ((-w * 0.5f - pan.x) / scalePxPerMm).toDouble()
        val maxWx = ((w * 0.5f - pan.x) / scalePxPerMm).toDouble()
        val minWy = ((-h * 0.5f + pan.y) / scalePxPerMm).toDouble()
        val maxWy = ((h * 0.5f + pan.y) / scalePxPerMm).toDouble()

        var gx = floor(minWx / effectiveStepMm) * effectiveStepMm
        while (gx <= maxWx + effectiveStepMm) {
            val isMajor = kotlin.math.abs((gx / majorStepMm) - kotlin.math.round(gx / majorStepMm)) < 0.01
            val sx = w * 0.5f + pan.x + (gx * scalePxPerMm).toFloat()
            drawLine(
                color = if (isMajor) colors.gridMajor else colors.gridMinor,
                start = Offset(sx, 0f),
                end = Offset(sx, h),
                strokeWidth = if (isMajor) 1.4f else 0.8f,
            )
            gx += effectiveStepMm
        }
        var gy = floor(minWy / effectiveStepMm) * effectiveStepMm
        while (gy <= maxWy + effectiveStepMm) {
            val isMajor = kotlin.math.abs((gy / majorStepMm) - kotlin.math.round(gy / majorStepMm)) < 0.01
            val sy = h * 0.5f + pan.y - (gy * scalePxPerMm).toFloat()
            drawLine(
                color = if (isMajor) colors.gridMajor else colors.gridMinor,
                start = Offset(0f, sy),
                end = Offset(w, sy),
                strokeWidth = if (isMajor) 1.4f else 0.8f,
            )
            gy += effectiveStepMm
        }

        // 原点坐标轴
        val origin = toScreen(0.0, 0.0)
        drawLine(AxisXColor.copy(alpha = 0.55f), Offset(0f, origin.y), Offset(w, origin.y), strokeWidth = 1.6f)
        drawLine(AxisYColor.copy(alpha = 0.55f), Offset(origin.x, 0f), Offset(origin.x, h), strokeWidth = 1.6f)

        val textPaint = Paint().apply {
            isAntiAlias = true
            typeface = Typeface.MONOSPACE
            textSize = 11.5f * density
            color = colors.dimensionText.toArgb()
        }
        val bgPillPaint = Paint().apply {
            isAntiAlias = true
            color = colors.panelGlass.toArgb()
        }

        // 2. 已闭合环半透明翠绿填充（提示可直接拉伸成体）
        cache.closedLoops.forEach { loop ->
            if (loop.vertices.size >= 3) {
                val path = Path()
                loop.vertices.forEachIndexed { idx, v ->
                    val s = toScreen(v.x, v.y)
                    if (idx == 0) path.moveTo(s.x, s.y) else path.lineTo(s.x, s.y)
                }
                path.close()
                drawPath(
                    path = path,
                    color = if (loop.isHole) colors.canvasBackground.copy(alpha = 0.7f) else colors.loopSolvedFill,
                )
            }
        }

        val pts = sketch.points().associateBy { it.id }
        val conflictedTargetIds = sketch.constraints
            .filter { it.id in cache.conflictedConstraintIds }
            .flatMap { it.targetIds }
            .toSet()

        val dashEffect = PathEffect.dashPathEffect(floatArrayOf(12f, 8f), 0f)

        // 3. 绘制直线、圆、圆弧
        sketch.lines().forEach { ln ->
            val a = pts[ln.startId] ?: return@forEach
            val b = pts[ln.endId] ?: return@forEach
            val sa = toScreen(a.x, a.y)
            val sb = toScreen(b.x, b.y)
            val isSel = ln.id == overlay.selectedEntityId
            val isErr = ln.id in conflictedTargetIds
            val strokeColor = when {
                isErr -> colors.conflictError
                isSel -> colors.entitySelected
                ln.isConstruction -> colors.entityConstruction
                else -> colors.entityDefault
            }
            drawLine(
                color = strokeColor,
                start = sa,
                end = sb,
                strokeWidth = if (isSel || isErr) 4.2f else 2.6f,
                pathEffect = if (ln.isConstruction) dashEffect else null,
            )
        }

        sketch.circles().forEach { c ->
            val cen = pts[c.centerId] ?: return@forEach
            val sc = toScreen(cen.x, cen.y)
            val rPx = (c.radiusMm * scalePxPerMm).toFloat()
            val isSel = c.id == overlay.selectedEntityId
            val isErr = c.id in conflictedTargetIds
            drawCircle(
                color = when {
                    isErr -> colors.conflictError
                    isSel -> colors.entitySelected
                    c.isConstruction -> colors.entityConstruction
                    else -> colors.entityDefault
                },
                radius = rPx,
                center = sc,
                style = Stroke(width = if (isSel || isErr) 4.2f else 2.6f, pathEffect = if (c.isConstruction) dashEffect else null),
            )
        }

        sketch.arcs().forEach { arc ->
            val cen = pts[arc.centerId] ?: return@forEach
            val sPt = pts[arc.startId] ?: return@forEach
            val ePt = pts[arc.endId] ?: return@forEach
            val sa = pointAngleRad(cen.toVec2(), sPt.toVec2())
            val ea = pointAngleRad(cen.toVec2(), ePt.toVec2())
            val samples = sampleArcPoints(cen.toVec2(), arc.radiusMm, sa, ea, arc.ccw, steps = 24)
            val path = Path()
            samples.forEachIndexed { idx, v ->
                val sp = toScreen(v.x, v.y)
                if (idx == 0) path.moveTo(sp.x, sp.y) else path.lineTo(sp.x, sp.y)
            }
            val isSel = arc.id == overlay.selectedEntityId
            drawPath(
                path = path,
                color = if (isSel) colors.entitySelected else colors.entityDefault,
                style = Stroke(width = if (isSel) 4.2f else 2.6f),
            )
        }

        // 4. 绘制控制点与固定锁点标记
        sketch.points().forEach { p ->
            val sp = toScreen(p.x, p.y)
            val isSel = p.id == overlay.selectedEntityId
            val col = when {
                isSel -> colors.entitySelected
                p.fixed -> colors.loopSolvedStroke
                else -> colors.entityPreview
            }
            drawCircle(color = colors.canvasBackground, radius = 6.5f, center = sp)
            drawCircle(color = col, radius = if (p.fixed) 5.5f else 4.2f, center = sp, style = Stroke(2f))
        }

        // 5. 断口高亮警示（红圈 + 间隙距离）
        cache.openGaps.forEach { gap ->
            val sa = toScreen(gap.pointA.x, gap.pointA.y)
            val sb = toScreen(gap.pointB.x, gap.pointB.y)
            drawCircle(colors.conflictError, radius = 12f, center = sa, style = Stroke(2.6f))
            drawCircle(colors.conflictError, radius = 12f, center = sb, style = Stroke(2.6f))
            drawLine(colors.conflictError, sa, sb, strokeWidth = 2.0f, pathEffect = dashEffect)
            val mid = Offset((sa.x + sb.x) * 0.5f, (sa.y + sb.y) * 0.5f - 10f)
            val label = "断口 ${unitSystem.format(gap.distanceMm)}"
            drawBadgeText(drawContext.canvas.nativeCanvas, label, mid, textPaint.apply { color = colors.conflictError.toArgb() }, bgPillPaint)
        }

        // 6. 尺寸与几何约束徽标
        if (overlay.showDimensions || overlay.showConstraints) {
            sketch.constraints.forEach { cs ->
                val isConf = cs.id in cache.conflictedConstraintIds
                val isSel = cs.id == overlay.selectedConstraintId
                val ln = sketch.lines().firstOrNull { it.id in cs.targetIds }
                val cir = sketch.circles().firstOrNull { it.id in cs.targetIds }
                val pos = when {
                    ln != null -> {
                        val a = pts[ln.startId] ?: return@forEach
                        val b = pts[ln.endId] ?: return@forEach
                        val mid = toScreen((a.x + b.x) * 0.5, (a.y + b.y) * 0.5)
                        val offsetY = if (cs.kind == ConstraintKind.DISTANCE) -16f * density else 14f * density
                        Offset(mid.x, mid.y + offsetY)
                    }
                    cir != null -> {
                        val cen = pts[cir.centerId] ?: return@forEach
                        toScreen(cen.x + cir.radiusMm * 0.7, cen.y + cir.radiusMm * 0.7)
                    }
                    else -> null
                } ?: return@forEach

                val color = when {
                    isConf -> colors.conflictError
                    isSel -> colors.entitySelected
                    else -> colors.dimensionText
                }
                if (cs.value != null && overlay.showDimensions) {
                    val txt = when (cs.kind) {
                        ConstraintKind.RADIUS -> "R ${unitSystem.format(cs.value)}"
                        ConstraintKind.ANGLE -> "${"%.1f".format(cs.value)}°"
                        else -> unitSystem.format(cs.value)
                    }
                    drawBadgeText(drawContext.canvas.nativeCanvas, txt, pos, textPaint.apply { this.color = color.toArgb() }, bgPillPaint)
                } else if (cs.value == null && overlay.showConstraints) {
                    drawBadgeText(drawContext.canvas.nativeCanvas, cs.kind.badge, pos, textPaint.apply { this.color = color.toArgb() }, bgPillPaint)
                }
            }
        }

        // 7. 照片底图双点标定标记
        if (underlay.pointA != null || overlay.calibrationPointA != null) {
            val pa = overlay.calibrationPointA ?: underlay.pointA
            val pb = overlay.calibrationPointB ?: underlay.pointB
            pa?.let {
                val s = toScreen(it.x, it.y)
                drawCircle(colors.snapBadge, 10f, s, style = Stroke(3f))
                drawBadgeText(drawContext.canvas.nativeCanvas, "标定A", s + Offset(12f, -14f), textPaint.apply { color = colors.snapBadge.toArgb() }, bgPillPaint)
            }
            pb?.let {
                val s = toScreen(it.x, it.y)
                drawCircle(colors.snapBadge, 10f, s, style = Stroke(3f))
                drawBadgeText(drawContext.canvas.nativeCanvas, "标定B", s + Offset(12f, -14f), textPaint.apply { color = colors.snapBadge.toArgb() }, bgPillPaint)
                if (pa != null) {
                    drawLine(colors.snapBadge, toScreen(pa.x, pa.y), s, strokeWidth = 2.4f, pathEffect = dashEffect)
                }
            }
        }

        // 8. 正在绘制的橡皮筋预览
        if (overlay.previewPoints.size >= 2) {
            val r = overlay.previewCircleRadiusMm
            if (r != null) {
                val c = toScreen(overlay.previewPoints[0].x, overlay.previewPoints[0].y)
                drawCircle(colors.entityPreview, (r * scalePxPerMm).toFloat(), c, style = Stroke(2.6f, pathEffect = dashEffect))
                val label = "R ${unitSystem.format(r)}"
                drawBadgeText(drawContext.canvas.nativeCanvas, label, toScreen(overlay.previewPoints[1].x, overlay.previewPoints[1].y) + Offset(0f, -20f), textPaint.apply { color = colors.entityPreview.toArgb() }, bgPillPaint)
            } else {
                val a = overlay.previewPoints[0]
                val b = overlay.previewPoints[1]
                val sa = toScreen(a.x, a.y)
                val sb = toScreen(b.x, b.y)
                drawLine(colors.entityPreview, sa, sb, strokeWidth = 3f, pathEffect = dashEffect)
                val len = a.distanceTo(b)
                drawBadgeText(drawContext.canvas.nativeCanvas, unitSystem.format(len), Offset((sa.x + sb.x) * 0.5f, (sa.y + sb.y) * 0.5f - 18f), textPaint.apply { color = colors.entityPreview.toArgb() }, bgPillPaint)
            }
        }

        // 9. 吸附标记 + 手指上方放大镜 Loupe（解决手机遮挡与选点误差）
        overlay.activeSnap?.let { snap ->
            if (snap.kind != SnapKind.NONE) {
                val sp = toScreen(snap.point.x, snap.point.y)
                when (snap.kind) {
                    SnapKind.ENDPOINT -> drawRect(colors.snapBadge, sp - Offset(8f, 8f), Size(16f, 16f), style = Stroke(2.6f))
                    SnapKind.MIDPOINT, SnapKind.INTERSECTION, SnapKind.CENTER -> drawCircle(colors.snapBadge, 10f, sp, style = Stroke(2.6f))
                    SnapKind.ORTHO, SnapKind.GRID -> {
                        drawLine(colors.snapBadge, sp - Offset(9f, 0f), sp + Offset(9f, 0f), 2f)
                        drawLine(colors.snapBadge, sp - Offset(0f, 9f), sp + Offset(0f, 9f), 2f)
                    }
                    SnapKind.NONE -> Unit
                }
                drawBadgeText(drawContext.canvas.nativeCanvas, "${snap.kind.symbol} ${snap.kind.labelZh}", sp + Offset(14f, -14f), textPaint.apply { color = colors.snapBadge.toArgb() }, bgPillPaint)
            }
        }

        // 放大镜 Loupe（触摸拖动期间浮现在手指上方）
        val touch = overlay.touchScreenPos
        val snap = overlay.activeSnap
        if (touch != null && snap != null) {
            val loupeR = 46f * density
            val loupeCenter = Offset(
                (touch.x).coerceIn(loupeR + 12f, w - loupeR - 12f),
                max(loupeR + 16f, touch.y - 96f * density),
            )
            drawCircle(colors.panelGlass, loupeR, loupeCenter)
            drawCircle(colors.entityPreview, loupeR, loupeCenter, style = Stroke(2.2f * density))
            // 放大十字准星
            drawLine(colors.snapBadge.copy(alpha = 0.8f), loupeCenter - Offset(loupeR * 0.65f, 0f), loupeCenter + Offset(loupeR * 0.65f, 0f), 1.4f)
            drawLine(colors.snapBadge.copy(alpha = 0.8f), loupeCenter - Offset(0f, loupeR * 0.65f), loupeCenter + Offset(0f, loupeR * 0.65f), 1.4f)
            val coord = "${unitSystem.format(snap.point.x, false)}, ${unitSystem.format(snap.point.y, false)}"
            drawBadgeText(drawContext.canvas.nativeCanvas, coord, loupeCenter + Offset(0f, loupeR * 0.45f), textPaint.apply { color = colors.entityDefault.toArgb(); textSize = 9.5f * density }, bgPillPaint)
        }
    }

    private fun drawBadgeText(canvas: android.graphics.Canvas, text: String, center: Offset, textPaint: Paint, bgPaint: Paint) {
        val tw = textPaint.measureText(text)
        val padH = 8f
        val fm = textPaint.fontMetrics
        val th = fm.descent - fm.ascent
        val rect = android.graphics.RectF(
            center.x - tw * 0.5f - padH,
            center.y - th * 0.5f - 4f,
            center.x + tw * 0.5f + padH,
            center.y + th * 0.5f + 4f,
        )
        canvas.drawRoundRect(rect, 6f, 6f, bgPaint)
        canvas.drawText(text, center.x - tw * 0.5f, center.y - (fm.ascent + fm.descent) * 0.5f, textPaint)
    }
}
