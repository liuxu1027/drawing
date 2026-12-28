package com.example.render

import android.graphics.Paint
import android.graphics.Typeface
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import com.example.kernel.CadMesh
import com.example.kernel.CadTriangle
import com.example.kernel.MeshKernel
import com.example.kernel.SectionAxis
import com.example.kernel.UnitSystem
import com.example.kernel.Vec3
import com.example.ui.theme.AxisXColor
import com.example.ui.theme.AxisYColor
import com.example.ui.theme.AxisZColor
import com.example.ui.theme.CadViewportColors
import kotlin.math.abs

object Canvas3DRenderer {

    private data class ProjectedTri(
        val a: Offset,
        val b: Offset,
        val c: Offset,
        val depth: Double,
        val color: Color,
    )

    fun draw3D(
        scope: DrawScope,
        meshes: List<CadMesh>,
        camera: Camera3DState,
        colors: CadViewportColors,
        unitSystem: UnitSystem,
        sectionAxis: SectionAxis,
        sectionPosMm: Double,
        selectedFaceTag: String?,
        showWireframe: Boolean = true,
    ) = with(scope) {
        val w = size.width
        val h = size.height
        val d = density

        drawRect(colors.canvasBackground)

        // 1. 地面 XY 工程基准网格 (-180..180 mm)
        val gridExtent = 180.0
        val step = 30.0
        var g = -gridExtent
        while (g <= gridExtent + 0.1) {
            val isMajor = abs(g % 60.0) < 0.1
            val gCol = if (isMajor) colors.gridMajor else colors.gridMinor
            val a1 = camera.project(Vec3(g, -gridExtent, 0.0), w, h, d)
            val b1 = camera.project(Vec3(g, gridExtent, 0.0), w, h, d)
            drawLine(gCol, Offset(a1.x, a1.y), Offset(b1.x, b1.y), if (isMajor) 1.3f else 0.75f)
            val a2 = camera.project(Vec3(-gridExtent, g, 0.0), w, h, d)
            val b2 = camera.project(Vec3(gridExtent, g, 0.0), w, h, d)
            drawLine(gCol, Offset(a2.x, a2.y), Offset(b2.x, b2.y), if (isMajor) 1.3f else 0.75f)
            g += step
        }

        // 2. 主坐标轴 (X 红, Y 绿, Z 蓝青)
        val o = camera.project(Vec3(0.0, 0.0, 0.0), w, h, d)
        val ax = camera.project(Vec3(110.0, 0.0, 0.0), w, h, d)
        val ay = camera.project(Vec3(0.0, 110.0, 0.0), w, h, d)
        val az = camera.project(Vec3(0.0, 0.0, 110.0), w, h, d)
        drawLine(AxisXColor.copy(0.85f), Offset(o.x, o.y), Offset(ax.x, ax.y), 2.4f)
        drawLine(AxisYColor.copy(0.85f), Offset(o.x, o.y), Offset(ay.x, ay.y), 2.4f)
        drawLine(AxisZColor.copy(0.85f), Offset(o.x, o.y), Offset(az.x, az.y), 2.4f)

        // 3. 收集三角面并执行单平面剖切（若开启）
        val lightDir = Vec3(0.45, -0.55, 0.72).normalized()
        val projTris = mutableListOf<ProjectedTri>()
        val cutSegments = mutableListOf<Pair<Vec3, Vec3>>()

        for (mesh in meshes) {
            val baseCol = Color(mesh.materialColorHex or 0xFF000000)
            val cutRes = if (sectionAxis != SectionAxis.NONE) {
                MeshKernel.sectionCut(mesh.triangles, sectionAxis, sectionPosMm)
            } else null

            val visibleTris: List<CadTriangle> = cutRes?.visibleTriangles ?: mesh.triangles
            if (cutRes != null) cutSegments.addAll(cutRes.cutSegments)

            for (t in visibleTris) {
                val pa = camera.project(t.a, w, h, d)
                val pb = camera.project(t.b, w, h, d)
                val pc = camera.project(t.c, w, h, d)
                val avgDepth = (pa.depth + pb.depth + pc.depth) / 3.0

                val isSelectedFace = selectedFaceTag != null && t.semanticTag == selectedFaceTag
                val shadeBase = if (isSelectedFace) colors.meshSelectedFace else baseCol
                val ndotl = abs(t.normal.dot(lightDir))
                val hemi = (t.normal.z * 0.5 + 0.5).coerceIn(0.0, 1.0)
                val lum = (0.34 + 0.48 * ndotl + 0.18 * hemi).toFloat().coerceIn(0.28f, 1.08f)

                val shaded = Color(
                    red = (shadeBase.red * lum).coerceIn(0f, 1f),
                    green = (shadeBase.green * lum).coerceIn(0f, 1f),
                    blue = (shadeBase.blue * lum).coerceIn(0f, 1f),
                    alpha = 0.96f,
                )
                projTris.add(ProjectedTri(Offset(pa.x, pa.y), Offset(pb.x, pb.y), Offset(pc.x, pc.y), avgDepth, shaded))
            }
        }

        // 4. Painter 深度排序渲染（先远后近）
        projTris.sortBy { it.depth }
        val triPath = Path()
        for (pt in projTris) {
            triPath.reset()
            triPath.moveTo(pt.a.x, pt.a.y)
            triPath.lineTo(pt.b.x, pt.b.y)
            triPath.lineTo(pt.c.x, pt.c.y)
            triPath.close()
            drawPath(triPath, color = pt.color)
            if (showWireframe) {
                drawPath(triPath, color = pt.color.copy(alpha = 0.65f), style = Stroke(width = 0.6f))
            }
        }

        // 5. 锐利结构折边（CAD 工程线框质感）
        for (mesh in meshes) {
            for (edge in mesh.creaseEdges) {
                if (sectionAxis != SectionAxis.NONE) {
                    val ca = coordForAxis(edge.a, sectionAxis)
                    val cb = coordForAxis(edge.b, sectionAxis)
                    if (ca > sectionPosMm + 0.5 && cb > sectionPosMm + 0.5) continue
                }
                val p1 = camera.project(edge.a, w, h, d)
                val p2 = camera.project(edge.b, w, h, d)
                val isBevel = edge.tag.contains("from_edge_tag")
                val isHole = edge.tag.contains("hole_rim")
                drawLine(
                    color = when {
                        isBevel -> colors.entitySelected.copy(alpha = 0.9f)
                        isHole -> colors.entityPreview.copy(alpha = 0.95f)
                        else -> colors.meshEdge.copy(alpha = 0.82f)
                    },
                    start = Offset(p1.x, p1.y),
                    end = Offset(p2.x, p2.y),
                    strokeWidth = if (isBevel || isHole) 2.2f else 1.55f,
                )
            }
        }

        // 6. 单平面剖切断面高亮与半透明基准面
        if (sectionAxis != SectionAxis.NONE) {
            val s = 140.0
            val corners = when (sectionAxis) {
                SectionAxis.X -> listOf(Vec3(sectionPosMm, -s, -20.0), Vec3(sectionPosMm, s, -20.0), Vec3(sectionPosMm, s, 160.0), Vec3(sectionPosMm, -s, 160.0))
                SectionAxis.Y -> listOf(Vec3(-s, sectionPosMm, -20.0), Vec3(s, sectionPosMm, -20.0), Vec3(s, sectionPosMm, 160.0), Vec3(-s, sectionPosMm, 160.0))
                SectionAxis.Z -> listOf(Vec3(-s, -s, sectionPosMm), Vec3(s, -s, sectionPosMm), Vec3(s, s, sectionPosMm), Vec3(-s, s, sectionPosMm))
                SectionAxis.NONE -> emptyList()
            }
            if (corners.size == 4) {
                val planePath = Path()
                corners.forEachIndexed { idx, v ->
                    val sp = camera.project(v, w, h, d)
                    if (idx == 0) planePath.moveTo(sp.x, sp.y) else planePath.lineTo(sp.x, sp.y)
                }
                planePath.close()
                drawPath(planePath, colors.sectionPlane)
                drawPath(planePath, colors.sectionEdge.copy(alpha = 0.65f), style = Stroke(1.6f))
            }
            cutSegments.forEach { (a, b) ->
                val p1 = camera.project(a, w, h, d)
                val p2 = camera.project(b, w, h, d)
                drawLine(colors.sectionEdge, Offset(p1.x, p1.y), Offset(p2.x, p2.y), strokeWidth = 3.2f)
            }
        }

        // 7. 比例尺标识与视图轴标签
        val textPaint = Paint().apply {
            isAntiAlias = true
            typeface = Typeface.MONOSPACE
            textSize = 11f * d
            color = colors.dimensionText.toArgb()
        }
        drawContext.canvas.nativeCanvas.apply {
            drawText("X", ax.x + 6f, ax.y + 4f, textPaint.apply { color = AxisXColor.toArgb() })
            drawText("Y", ay.x + 6f, ay.y + 4f, textPaint.apply { color = AxisYColor.toArgb() })
            drawText("Z", az.x + 6f, az.y + 4f, textPaint.apply { color = AxisZColor.toArgb() })
        }

        // 左下角 100mm 比例尺
        val barMm = 100.0
        val barLenPx = (barMm.toFloat() * camera.zoom * d * 0.72f).coerceIn(40f * d, 140f * d)
        val bx = 20f * d
        val by = h - 24f * d
        drawLine(colors.entityPreview, Offset(bx, by), Offset(bx + barLenPx, by), 2.2f)
        drawLine(colors.entityPreview, Offset(bx, by - 5f * d), Offset(bx, by + 2f * d), 2.2f)
        drawLine(colors.entityPreview, Offset(bx + barLenPx, by - 5f * d), Offset(bx + barLenPx, by + 2f * d), 2.2f)
        drawContext.canvas.nativeCanvas.drawText(
            "${unitSystem.format(barMm)} (${if (camera.orthographic) "正交" else "透视"})",
            bx,
            by - 8f * d,
            textPaint.apply { color = colors.entityDefault.toArgb(); textSize = 10f * d },
        )
    }

    private fun coordForAxis(v: Vec3, axis: SectionAxis): Double = when (axis) {
        SectionAxis.X -> v.x
        SectionAxis.Y -> v.y
        SectionAxis.Z -> v.z
        SectionAxis.NONE -> 0.0
    }
}
