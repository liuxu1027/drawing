package com.example.export

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.pdf.PdfDocument
import com.example.data.CadJson
import com.example.kernel.BomEntry
import com.example.kernel.CadMesh
import com.example.kernel.Circle2D
import com.example.kernel.ConstraintKind
import com.example.kernel.Line2D
import com.example.kernel.ProjectDocument
import com.example.kernel.SketchDoc
import com.example.kernel.Vec3
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

enum class ExportFormat(
    val ext: String,
    val mimeType: String,
    val titleZh: String,
    val categoryZh: String,
    val descZh: String,
) {
    GSCAD("gscad", "application/json", "原生工程包 (.gscad)", "可回溯归档", "保留完整参数树、约束、回退游标与单位制"),
    DXF("dxf", "application/dxf", "DXF 施工下料图", "施工/下料", "2D 轮廓与尺寸标注，显式写入 mm 单位头"),
    PDF("pdf", "application/pdf", "PDF 矢量工程图", "施工/下料", "A4 横版三视图 + 图签 + 比例尺 + BOM 表"),
    GLB("glb", "model/gltf-binary", "GLB 轻量化 3D", "审阅/展示", "glTF 2.0 二进制格式，含层级节点与材质颜色"),
    STL("stl", "application/octet-stream", "STL 制造网格", "制造/3D打印", "二进制三角网格，导出前执行流形与水密校验"),
    PNG("png", "image/png", "PNG 带标注快照", "审阅/沟通", "高清带比例尺、视图标签与尺寸水印截图"),
}

object CadExporters {

    /**
     * 规范化导出文件名：显式带单位与比例，防止下游打开缩放失真
     */
    fun buildFileName(project: ProjectDocument, format: ExportFormat): String {
        val safeName = project.name
            .replace(Regex("[\\\\/:*?\"<>|\\s]+"), "_")
            .trim('_')
            .ifBlank { "structdraft" }
        val unitTag = project.unitSystem.symbol
        val scaleTag = if (format == ExportFormat.GLB) "mm_to_m" else "1to1"
        return "${safeName}_${unitTag}_${scaleTag}.${format.ext}"
    }

    fun exportGscadBytes(project: ProjectDocument): ByteArray =
        CadJson.encodeProject(project).toByteArray(Charsets.UTF_8)

    /**
     * ASCII DXF R2000 导出器：显式设置 $INSUNITS = 4 (mm)，输出轮廓线/圆/尺寸文字
     */
    fun exportDxfBytes(project: ProjectDocument, sketch: SketchDoc?): ByteArray {
        val target = sketch ?: project.activeSketch()
        val sb = StringBuilder()
        fun pair(code: Int, value: String) {
            sb.append(code).append("\n").append(value).append("\n")
        }
        // Header with explicit mm unit
        pair(0, "SECTION"); pair(2, "HEADER")
        pair(9, "\$INSUNITS"); pair(70, "4") // 4 = Millimeters
        pair(9, "\$MEASUREMENT"); pair(70, "1") // 1 = Metric
        pair(0, "ENDSEC")

        // Tables (Layers)
        pair(0, "SECTION"); pair(2, "TABLES")
        pair(0, "TABLE"); pair(2, "LAYER")
        listOf("CONTOUR" to "7", "DIMENSION" to "4", "INFO" to "2").forEach { (layer, col) ->
            pair(0, "LAYER"); pair(2, layer); pair(70, "0"); pair(62, col); pair(6, "CONTINUOUS")
        }
        pair(0, "ENDTAB"); pair(0, "ENDSEC")

        // Entities
        pair(0, "SECTION"); pair(2, "ENTITIES")
        if (target != null) {
            val pts = target.points().associateBy { it.id }
            target.lines().forEach { ln ->
                val a = pts[ln.startId] ?: return@forEach
                val b = pts[ln.endId] ?: return@forEach
                pair(0, "LINE"); pair(8, "CONTOUR")
                pair(10, "%.4f".format(a.x)); pair(20, "%.4f".format(a.y)); pair(30, "0.0")
                pair(11, "%.4f".format(b.x)); pair(21, "%.4f".format(b.y)); pair(31, "0.0")
            }
            target.circles().forEach { c ->
                val cen = pts[c.centerId] ?: return@forEach
                pair(0, "CIRCLE"); pair(8, "CONTOUR")
                pair(10, "%.4f".format(cen.x)); pair(20, "%.4f".format(cen.y)); pair(30, "0.0")
                pair(40, "%.4f".format(c.radiusMm))
            }
            // 尺寸注释
            target.constraints.filter { it.kind == ConstraintKind.DISTANCE && it.value != null }.forEach { cs ->
                val ln = target.lines().firstOrNull { it.id in cs.targetIds } ?: return@forEach
                val a = pts[ln.startId] ?: return@forEach
                val b = pts[ln.endId] ?: return@forEach
                val mx = (a.x + b.x) * 0.5
                val my = (a.y + b.y) * 0.5
                pair(0, "TEXT"); pair(8, "DIMENSION")
                pair(10, "%.4f".format(mx)); pair(20, "%.4f".format(my + 3.0)); pair(30, "0.0")
                pair(40, "3.5"); pair(1, project.unitSystem.format(cs.value ?: 0.0))
            }
        }
        // 图纸单位与比例摘要文字
        pair(0, "TEXT"); pair(8, "INFO")
        pair(10, "0.0"); pair(20, "-80.0"); pair(30, "0.0")
        pair(40, "4.0"); pair(1, "${project.name} | UNIT=MM | DISPLAY=${project.unitSystem.symbol} | SCALE=1:1")
        pair(0, "ENDSEC")
        pair(0, "EOF")
        return sb.toString().toByteArray(Charsets.UTF_8)
    }

    /**
     * 二进制 STL 导出（IEEE 754 小端，mm 单位）
     */
    fun exportStlBytes(project: ProjectDocument, meshes: List<CadMesh>): ByteArray {
        val tris = meshes.flatMap { it.triangles }
        val buf = ByteBuffer.allocate(80 + 4 + tris.size * 50).order(ByteOrder.LITTLE_ENDIAN)
        val header = "StructDraftCAD UNIT=MM SCALE=1:1 ${project.name}".toByteArray(Charsets.US_ASCII)
        val header80 = ByteArray(80)
        System.arraycopy(header, 0, header80, 0, min(header.size, 80))
        buf.put(header80)
        buf.putInt(tris.size)
        for (t in tris) {
            buf.putFloat(t.normal.x.toFloat()); buf.putFloat(t.normal.y.toFloat()); buf.putFloat(t.normal.z.toFloat())
            buf.putFloat(t.a.x.toFloat()); buf.putFloat(t.a.y.toFloat()); buf.putFloat(t.a.z.toFloat())
            buf.putFloat(t.b.x.toFloat()); buf.putFloat(t.b.y.toFloat()); buf.putFloat(t.b.z.toFloat())
            buf.putFloat(t.c.x.toFloat()); buf.putFloat(t.c.y.toFloat()); buf.putFloat(t.c.z.toFloat())
            buf.putShort(0)
        }
        return buf.array()
    }

    /**
     * 二进制 GLB (glTF 2.0) 导出：按特征层级组织 node/mesh，内置材质颜色，单位 mm→m (scale=0.001)
     */
    fun exportGlbBytes(project: ProjectDocument, meshes: List<CadMesh>): ByteArray {
        val binStream = ByteArrayOutputStream()
        val bufferViews = StringBuilder("[")
        val accessors = StringBuilder("[")
        val gltfMeshes = StringBuilder("[")
        val nodes = StringBuilder("[")
        val materials = StringBuilder("[")
        var bvIdx = 0
        var accIdx = 0
        val scale = 0.001f // glTF 标准单位为米 (m)

        meshes.forEachIndexed { idx, mesh ->
            if (mesh.triangles.isEmpty()) return@forEachIndexed
            if (idx > 0) {
                bufferViews.append(","); accessors.append(","); gltfMeshes.append(",")
                nodes.append(","); materials.append(",")
            }
            val posCount = mesh.triangles.size * 3
            val posBytes = ByteBuffer.allocate(posCount * 12).order(ByteOrder.LITTLE_ENDIAN)
            val normBytes = ByteBuffer.allocate(posCount * 12).order(ByteOrder.LITTLE_ENDIAN)
            var minX = Float.MAX_VALUE; var minY = Float.MAX_VALUE; var minZ = Float.MAX_VALUE
            var maxX = -Float.MAX_VALUE; var maxY = -Float.MAX_VALUE; var maxZ = -Float.MAX_VALUE

            for (t in mesh.triangles) {
                for (v in listOf(t.a, t.b, t.c)) {
                    val x = (v.x * scale).toFloat()
                    val y = (v.z * scale).toFloat() // Y-up in glTF
                    val z = (-v.y * scale).toFloat()
                    posBytes.putFloat(x); posBytes.putFloat(y); posBytes.putFloat(z)
                    normBytes.putFloat(t.normal.x.toFloat())
                    normBytes.putFloat(t.normal.z.toFloat())
                    normBytes.putFloat((-t.normal.y).toFloat())
                    if (x < minX) minX = x; if (y < minY) minY = y; if (z < minZ) minZ = z
                    if (x > maxX) maxX = x; if (y > maxY) maxY = y; if (z > maxZ) maxZ = z
                }
            }
            val posOffset = binStream.size()
            binStream.write(posBytes.array())
            val normOffset = binStream.size()
            binStream.write(normBytes.array())

            val posBv = bvIdx++
            val normBv = bvIdx++
            bufferViews.append("""{"buffer":0,"byteOffset":$posOffset,"byteLength":${posCount * 12},"target":34962},""")
            bufferViews.append("""{"buffer":0,"byteOffset":$normOffset,"byteLength":${posCount * 12},"target":34962}""")

            val posAcc = accIdx++
            val normAcc = accIdx++
            accessors.append("""{"bufferView":$posBv,"componentType":5126,"count":$posCount,"type":"VEC3","min":[$minX,$minY,$minZ],"max":[$maxX,$maxY,$maxZ]},""")
            accessors.append("""{"bufferView":$normBv,"componentType":5126,"count":$posCount,"type":"VEC3"}""")

            val r = ((mesh.materialColorHex shr 16) and 0xFF) / 255.0
            val g = ((mesh.materialColorHex shr 8) and 0xFF) / 255.0
            val b = (mesh.materialColorHex and 0xFF) / 255.0
            materials.append("""{"name":"mat_${mesh.featureId}","pbrMetallicRoughness":{"baseColorFactor":[${"%.3f".format(r)},${"%.3f".format(g)},${"%.3f".format(b)},1.0],"metallicFactor":0.35,"roughnessFactor":0.55}}""")
            gltfMeshes.append("""{"name":"${mesh.featureId}","primitives":[{"attributes":{"POSITION":$posAcc,"NORMAL":$normAcc},"material":$idx}]}""")
            nodes.append("""{"name":"${mesh.featureId}","mesh":$idx}""")
        }
        bufferViews.append("]"); accessors.append("]"); gltfMeshes.append("]"); nodes.append("]"); materials.append("]")

        val nodeIndices = (meshes.indices).joinToString(",")
        val rawBin = binStream.toByteArray()
        val binPad = (4 - (rawBin.size % 4)) % 4
        val paddedBin = rawBin + ByteArray(binPad)

        val jsonStr = """{"asset":{"version":"2.0","generator":"StructDraftCAD (1 unit = 1 m, converted from mm)"},"scene":0,"scenes":[{"name":"${project.name}","nodes":[$nodeIndices]}],"nodes":$nodes,"meshes":$gltfMeshes,"materials":$materials,"accessors":$accessors,"bufferViews":$bufferViews,"buffers":[{"byteLength":${paddedBin.size}}]}"""
        val rawJson = jsonStr.toByteArray(Charsets.UTF_8)
        val jsonPad = (4 - (rawJson.size % 4)) % 4
        val paddedJson = rawJson + ByteArray(jsonPad) { 0x20 }

        val totalLen = 12 + 8 + paddedJson.size + 8 + paddedBin.size
        val out = ByteBuffer.allocate(totalLen).order(ByteOrder.LITTLE_ENDIAN)
        out.putInt(0x46546C67) // magic "glTF"
        out.putInt(2)          // version 2
        out.putInt(totalLen)
        out.putInt(paddedJson.size)
        out.putInt(0x4E4F534A) // chunkType "JSON"
        out.put(paddedJson)
        out.putInt(paddedBin.size)
        out.putInt(0x004E4942) // chunkType "BIN\0"
        out.put(paddedBin)
        return out.array()
    }

    /**
     * A4 横版矢量 PDF 工程图纸（三视图 + 比例尺 + 标题栏图签 + BOM 表）
     */
    fun exportPdfBytes(
        project: ProjectDocument,
        meshes: List<CadMesh>,
        bom: List<BomEntry>,
    ): ByteArray {
        val doc = PdfDocument()
        val pageInfo = PdfDocument.PageInfo.Builder(842, 595, 1).create() // A4 Landscape pt
        val page = doc.startPage(pageInfo)
        val c = page.canvas

        c.drawColor(Color.WHITE)
        val borderPaint = Paint().apply {
            color = Color.rgb(15, 58, 104); style = Paint.Style.STROKE; strokeWidth = 1.6f; isAntiAlias = true
        }
        val linePaint = Paint().apply {
            color = Color.rgb(20, 42, 70); style = Paint.Style.STROKE; strokeWidth = 0.8f; isAntiAlias = true
        }
        val gridPaint = Paint().apply {
            color = Color.rgb(225, 232, 240); style = Paint.Style.STROKE; strokeWidth = 0.5f
        }
        val textPaint = Paint().apply {
            color = Color.rgb(15, 30, 46); textSize = 10f; isAntiAlias = true
        }
        val titlePaint = Paint().apply {
            color = Color.rgb(15, 58, 104); textSize = 14f; isFakeBoldText = true; isAntiAlias = true
        }

        // 外框与内框
        c.drawRect(24f, 24f, 818f, 571f, borderPaint)
        for (gx in 48..792 step 24) c.drawLine(gx.toFloat(), 24f, gx.toFloat(), 480f, gridPaint)
        for (gy in 48..480 step 24) c.drawLine(24f, gy.toFloat(), 818f, gy.toFloat(), gridPaint)

        // 绘制三视图 + 等轴测投影框
        val views = listOf(
            Quad("顶视图 (TOP / XY)", RectF(44f, 48f, 412f, 250f), 0),
            Quad("前视图 (FRONT / XZ)", RectF(44f, 266f, 412f, 468f), 1),
            Quad("等轴测图 (ISO)", RectF(430f, 48f, 798f, 468f), 2),
        )
        views.forEach { (label, rect, mode) ->
            c.drawRect(rect, borderPaint)
            c.drawText(label, rect.left + 8f, rect.top + 16f, titlePaint.apply { textSize = 10.5f })
            drawProjectedEdges(c, rect, meshes, mode, linePaint)
        }

        // 标题栏与 BOM 摘要
        c.drawLine(24f, 480f, 818f, 480f, borderPaint)
        c.drawLine(510f, 480f, 510f, 571f, borderPaint)

        c.drawText("工程名称：${project.name}", 36f, 502f, titlePaint.apply { textSize = 12f })
        c.drawText("基准单位：mm (内部) / 显示单位：${project.unitSystem.labelZh}   |   图纸比例：1:1 (自动适配视框)", 36f, 522f, textPaint)
        c.drawText("特征节点数：${project.features.size}   |   导出标准：矩构CAD 矢量工程图", 36f, 540f, textPaint)

        // 比例尺图形
        c.drawLine(36f, 556f, 136f, 556f, borderPaint)
        c.drawLine(36f, 551f, 36f, 560f, borderPaint)
        c.drawLine(86f, 553f, 86f, 560f, borderPaint)
        c.drawLine(136f, 551f, 136f, 560f, borderPaint)
        c.drawText("0", 34f, 568f, textPaint.apply { textSize = 8f })
        c.drawText("50 mm", 76f, 568f, textPaint)
        c.drawText("100 mm", 122f, 568f, textPaint)

        // 右下角 BOM 清单简表
        textPaint.textSize = 9.5f
        c.drawText("BOM 材料清单摘要", 522f, 498f, titlePaint.apply { textSize = 10.5f })
        bom.take(4).forEachIndexed { idx, entry ->
            val y = 514f + idx * 14f
            c.drawText("${entry.partName} | ${entry.materialName} | ${"%.2f".format(entry.weightKg)} kg", 522f, y, textPaint)
        }

        doc.finishPage(page)
        val out = ByteArrayOutputStream()
        doc.writeTo(out)
        doc.close()
        return out.toByteArray()
    }

    /**
     * 带尺寸水印与单位比例尺的 PNG 高清快照
     */
    fun exportAnnotatedPngBytes(
        project: ProjectDocument,
        meshes: List<CadMesh>,
        viewLabel: String,
    ): ByteArray {
        val w = 1280
        val h = 720
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        c.drawColor(Color.rgb(14, 19, 25))

        val gridP = Paint().apply { color = Color.rgb(28, 39, 52); strokeWidth = 1f }
        for (x in 0..w step 48) c.drawLine(x.toFloat(), 0f, x.toFloat(), h.toFloat(), gridP)
        for (y in 0..h step 48) c.drawLine(0f, y.toFloat(), w.toFloat(), y.toFloat(), gridP)

        val edgeP = Paint().apply { color = Color.rgb(56, 189, 248); strokeWidth = 2.4f; style = Paint.Style.STROKE; isAntiAlias = true }
        val area = RectF(100f, 90f, w - 100f, h - 110f)
        drawProjectedEdges(c, area, meshes, 2, edgeP)

        val badgeBg = Paint().apply { color = Color.argb(215, 21, 28, 37) }
        c.drawRoundRect(32f, 28f, w - 32f, 84f, 12f, 12f, badgeBg)
        val tp = Paint().apply { color = Color.rgb(230, 237, 246); textSize = 24f; isFakeBoldText = true; isAntiAlias = true }
        val sub = Paint().apply { color = Color.rgb(148, 163, 184); textSize = 16f; isAntiAlias = true }
        c.drawText("矩构CAD  ·  ${project.name}", 52f, 64f, tp)
        c.drawText("视图: $viewLabel  |  单位: ${project.unitSystem.symbol} (内核 mm)  |  三角面: ${meshes.sumOf { it.triangleCount }}", w - 580f, 63f, sub)

        // 底部比例尺水印
        val dash = Paint().apply {
            color = Color.rgb(245, 158, 11); strokeWidth = 2.5f
            pathEffect = DashPathEffect(floatArrayOf(10f, 6f), 0f)
        }
        c.drawLine(48f, h - 46f, 248f, h - 46f, dash)
        c.drawText("SCALE 1:1 (${project.unitSystem.symbol})", 264f, h - 40f, sub)

        val out = ByteArrayOutputStream()
        bmp.compress(Bitmap.CompressFormat.PNG, 95, out)
        bmp.recycle()
        return out.toByteArray()
    }

    private data class Quad(val label: String, val rect: RectF, val mode: Int)

    private fun drawProjectedEdges(c: Canvas, rect: RectF, meshes: List<CadMesh>, mode: Int, paint: Paint) {
        val edges = meshes.flatMap { it.creaseEdges }
        if (edges.isEmpty()) return
        fun proj(v: Vec3): Pair<Double, Double> = when (mode) {
            0 -> v.x to -v.y // Top XY
            1 -> v.x to -v.z // Front XZ
            else -> {
                val yaw = Math.toRadians(38.0)
                val pitch = Math.toRadians(28.0)
                val rx = v.x * cos(yaw) - v.y * sin(yaw)
                val ry = v.x * sin(yaw) + v.y * cos(yaw)
                rx to -(v.z * cos(pitch) - ry * sin(pitch))
            }
        }

        var minX = Double.MAX_VALUE; var maxX = -Double.MAX_VALUE
        var minY = Double.MAX_VALUE; var maxY = -Double.MAX_VALUE
        edges.forEach { (a, b, _) ->
            listOf(proj(a), proj(b)).forEach { (px, py) ->
                if (px < minX) minX = px; if (px > maxX) maxX = px
                if (py < minY) minY = py; if (py > maxY) maxY = py
            }
        }
        val spanX = (maxX - minX).coerceAtLeast(1.0)
        val spanY = (maxY - minY).coerceAtLeast(1.0)
        val pad = 28f
        val scale = min((rect.width() - pad * 2) / spanX, (rect.height() - pad * 2) / spanY)
        val cx = rect.centerX()
        val cy = rect.centerY()
        val mx = (minX + maxX) * 0.5
        val my = (minY + maxY) * 0.5

        edges.forEach { (a, b, _) ->
            val p1 = proj(a); val p2 = proj(b)
            c.drawLine(
                (cx + (p1.first - mx) * scale).toFloat(),
                (cy + (p1.second - my) * scale).toFloat(),
                (cx + (p2.first - mx) * scale).toFloat(),
                (cy + (p2.second - my) * scale).toFloat(),
                paint,
            )
        }
    }
}
