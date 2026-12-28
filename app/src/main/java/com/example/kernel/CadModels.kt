package com.example.kernel

import java.util.UUID
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin
import kotlin.math.sqrt

const val KERNEL_EPS = 1e-6
const val SNAP_DEFAULT_MM = 1.0
const val SCHEMA_VERSION = 1

fun newId(prefix: String): String = "${prefix}_${UUID.randomUUID().toString().take(8)}"

enum class UnitSystem(val symbol: String, val toMmFactor: Double, val labelZh: String, val decimals: Int) {
    MM("mm", 1.0, "毫米 (mm)", 1),
    CM("cm", 10.0, "厘米 (cm)", 2),
    M("m", 1000.0, "米 (m)", 3);

    fun fromMm(mm: Double): Double = mm / toMmFactor
    fun toMm(value: Double): Double = value * toMmFactor

    fun format(mm: Double, includeUnit: Boolean = true): String {
        val v = fromMm(mm)
        val clean = if (abs(v) < 1e-9) 0.0 else v
        val s = "%.${decimals}f".format(clean).trimEnd('0').trimEnd('.')
        return if (includeUnit) "$s $symbol" else s
    }
}

enum class BasePlane(val labelZh: String) {
    XY("XY 顶面"),
    XZ("XZ 前面"),
    YZ("YZ 侧面"),
}

data class Vec2(val x: Double, val y: Double) {
    operator fun plus(o: Vec2) = Vec2(x + o.x, y + o.y)
    operator fun minus(o: Vec2) = Vec2(x - o.x, y - o.y)
    operator fun times(s: Double) = Vec2(x * s, y * s)
    fun length(): Double = hypot(x, y)
    fun dot(o: Vec2): Double = x * o.x + y * o.y
    fun cross(o: Vec2): Double = x * o.y - y * o.x
    fun distanceTo(o: Vec2): Double = hypot(x - o.x, y - o.y)
    fun normalized(): Vec2 {
        val l = length()
        return if (l > KERNEL_EPS) Vec2(x / l, y / l) else Vec2(1.0, 0.0)
    }
    fun perpLeft(): Vec2 = Vec2(-y, x)
}

data class Vec3(val x: Double, val y: Double, val z: Double) {
    operator fun plus(o: Vec3) = Vec3(x + o.x, y + o.y, z + o.z)
    operator fun minus(o: Vec3) = Vec3(x - o.x, y - o.y, z - o.z)
    operator fun times(s: Double) = Vec3(x * s, y * s, z * s)
    fun dot(o: Vec3): Double = x * o.x + y * o.y + z * o.z
    fun cross(o: Vec3): Vec3 = Vec3(
        y * o.z - z * o.y,
        z * o.x - x * o.z,
        x * o.y - y * o.x,
    )
    fun length(): Double = sqrt(x * x + y * y + z * z)
    fun normalized(): Vec3 {
        val l = length()
        return if (l > KERNEL_EPS) Vec3(x / l, y / l, z / l) else Vec3(0.0, 0.0, 1.0)
    }
    fun distanceTo(o: Vec3): Double = (this - o).length()
}

data class PlaneFrame(
    val origin: Vec3 = Vec3(0.0, 0.0, 0.0),
    val uAxis: Vec3 = Vec3(1.0, 0.0, 0.0),
    val vAxis: Vec3 = Vec3(0.0, 1.0, 0.0),
    val normal: Vec3 = Vec3(0.0, 0.0, 1.0),
) {
    fun toWorld(p: Vec2): Vec3 = origin + uAxis * p.x + vAxis * p.y
    fun toLocal(p: Vec3): Vec2 {
        val d = p - origin
        return Vec2(d.dot(uAxis), d.dot(vAxis))
    }

    companion object {
        fun fromBase(plane: BasePlane, offset: Double = 0.0): PlaneFrame = when (plane) {
            BasePlane.XY -> PlaneFrame(
                origin = Vec3(0.0, 0.0, offset),
                uAxis = Vec3(1.0, 0.0, 0.0),
                vAxis = Vec3(0.0, 1.0, 0.0),
                normal = Vec3(0.0, 0.0, 1.0),
            )
            BasePlane.XZ -> PlaneFrame(
                origin = Vec3(0.0, offset, 0.0),
                uAxis = Vec3(1.0, 0.0, 0.0),
                vAxis = Vec3(0.0, 0.0, 1.0),
                normal = Vec3(0.0, -1.0, 0.0),
            )
            BasePlane.YZ -> PlaneFrame(
                origin = Vec3(offset, 0.0, 0.0),
                uAxis = Vec3(0.0, 1.0, 0.0),
                vAxis = Vec3(0.0, 0.0, 1.0),
                normal = Vec3(1.0, 0.0, 0.0),
            )
        }
    }
}

/**
 * 拓扑引用（Topological Naming）：
 * 永远通过 featureId + 语义标签引用面或边，禁止使用易变的数组下标。
 */
data class FaceRef(
    val featureId: String,
    val semanticTag: String, // 例如 ext_01:cap_top, ext_01:side_of_ln_a1b2c3d4
)

data class SketchAttachment(
    val basePlane: BasePlane = BasePlane.XY,
    val offsetMm: Double = 0.0,
    val faceRef: FaceRef? = null,
)

// ==================== 2D 草图图元（稳定 ID） ====================

sealed class SketchEntity {
    abstract val id: String
    abstract val isConstruction: Boolean
}

data class Point2D(
    override val id: String,
    val x: Double,
    val y: Double,
    val fixed: Boolean = false,
    override val isConstruction: Boolean = false,
) : SketchEntity() {
    fun toVec2(): Vec2 = Vec2(x, y)
}

data class Line2D(
    override val id: String,
    val startId: String,
    val endId: String,
    override val isConstruction: Boolean = false,
) : SketchEntity()

data class Circle2D(
    override val id: String,
    val centerId: String,
    val radiusMm: Double,
    override val isConstruction: Boolean = false,
) : SketchEntity()

data class Arc2D(
    override val id: String,
    val centerId: String,
    val startId: String,
    val endId: String,
    val radiusMm: Double,
    val ccw: Boolean = true,
    override val isConstruction: Boolean = false,
) : SketchEntity()

data class Polyline2D(
    override val id: String,
    val pointIds: List<String>,
    val closed: Boolean = false,
    override val isConstruction: Boolean = false,
) : SketchEntity()

// ==================== 约束图 ====================

enum class ConstraintKind(val labelZh: String, val badge: String) {
    COINCIDENT("重合", "CO"),
    HORIZONTAL("水平", "H"),
    VERTICAL("垂直", "V"),
    PARALLEL("平行", "∥"),
    PERPENDICULAR("垂直正交", "⊥"),
    TANGENT("相切", "T"),
    EQUAL_LEN("等长", "="),
    DISTANCE("距离尺寸", "D"),
    RADIUS("半径尺寸", "R"),
    ANGLE("角度尺寸", "∠"),
}

data class SketchConstraint(
    val id: String,
    val kind: ConstraintKind,
    val targetIds: List<String>, // 引用 Point/Line/Circle/Arc 稳定 ID
    val value: Double? = null,   // DISTANCE/RADIUS 使用 mm，ANGLE 使用度(°)
    val driving: Boolean = true,
)

enum class SolverStatus(val labelZh: String) {
    SOLVED("已完全约束"),
    UNDER_CONSTRAINED("欠约束"),
    CONFLICTED("约束冲突"),
}

data class ClosedLoop(
    val id: String,
    val vertices: List<Vec2>,
    val edgeIds: List<String>,
    val signedAreaMm2: Double,
    val isHole: Boolean = false,
) {
    val areaMm2: Double get() = abs(signedAreaMm2)
    fun centroid(): Vec2 {
        if (vertices.isEmpty()) return Vec2(0.0, 0.0)
        var sx = 0.0
        var sy = 0.0
        vertices.forEach { sx += it.x; sy += it.y }
        return Vec2(sx / vertices.size, sy / vertices.size)
    }
}

data class OpenGap(
    val pointA: Vec2,
    val pointB: Vec2,
    val pointAId: String,
    val pointBId: String,
    val distanceMm: Double,
)

data class SketchSolveCache(
    val status: SolverStatus = SolverStatus.UNDER_CONSTRAINED,
    val conflictedConstraintIds: List<String> = emptyList(),
    val residualMaxMm: Double = 0.0,
    val iterationsUsed: Int = 0,
    val dofEstimate: Int = 0,
    val closedLoops: List<ClosedLoop> = emptyList(),
    val openGaps: List<OpenGap> = emptyList(),
)

data class SketchDoc(
    val id: String,
    val name: String,
    val attachment: SketchAttachment = SketchAttachment(),
    val entities: List<SketchEntity> = emptyList(),
    val constraints: List<SketchConstraint> = emptyList(),
) {
    fun pointById(id: String): Point2D? = entities.firstOrNull { it is Point2D && it.id == id } as? Point2D
    fun lineById(id: String): Line2D? = entities.firstOrNull { it is Line2D && it.id == id } as? Line2D
    fun circleById(id: String): Circle2D? = entities.firstOrNull { it is Circle2D && it.id == id } as? Circle2D
    fun arcById(id: String): Arc2D? = entities.firstOrNull { it is Arc2D && it.id == id } as? Arc2D
    fun points(): List<Point2D> = entities.filterIsInstance<Point2D>()
    fun lines(): List<Line2D> = entities.filterIsInstance<Line2D>()
    fun circles(): List<Circle2D> = entities.filterIsInstance<Circle2D>()
    fun arcs(): List<Arc2D> = entities.filterIsInstance<Arc2D>()
    fun polylines(): List<Polyline2D> = entities.filterIsInstance<Polyline2D>()

    fun withReplacedPoint(id: String, x: Double, y: Double): SketchDoc =
        copy(entities = entities.map { if (it is Point2D && it.id == id) it.copy(x = x, y = y) else it })
}

// ==================== 3D 特征树 DAG ====================

enum class FeatureKind(val labelZh: String) {
    SKETCH("草图"),
    EXTRUDE("拉伸实体"),
    CUT_EXTRUDE("拉伸切除"),
    REVOLVE("旋转体"),
    FILLET("圆角"),
    CHAMFER("倒角"),
    BOOLEAN("布尔运算"),
}

enum class FeatureStatus(val labelZh: String) {
    VALID("正常"),
    DIRTY("待重算"),
    BROKEN_REF("拓扑断链"),
    FAILED("构建失败"),
}

enum class BooleanOp(val labelZh: String) {
    UNION("并集"),
    SUBTRACT("差集"),
    INTERSECT("交集"),
}

sealed class FeatureParams {
    data class SketchParams(val sketchId: String) : FeatureParams()
    data class ExtrudeParams(
        val sketchId: String,
        val depthMm: Double = 60.0,
        val symmetric: Boolean = false,
        val reverse: Boolean = false,
        val profileLoopIndex: Int = 0, // 0 表示主轮廓，内孔会自动识别
        val wallThicknessMm: Double = 0.0, // >0 时自动生成空心管材壁厚
    ) : FeatureParams()

    data class CutExtrudeParams(
        val targetFeatureId: String,
        val targetFaceRef: FaceRef? = null,
        val shape: CutShape = CutShape.CIRCLE,
        val centerU: Double = 0.0,
        val centerV: Double = 0.0,
        val radiusOrWidthMm: Double = 10.0,
        val heightMm: Double = 20.0,
        val depthMm: Double = 80.0,
    ) : FeatureParams()

    data class RevolveParams(
        val sketchId: String,
        val angleDeg: Double = 360.0,
        val axisOffsetXMm: Double = 0.0,
        val segments: Int = 28,
    ) : FeatureParams()

    data class BevelParams(
        val targetFeatureId: String,
        val targetEdgeTag: String? = null,
        val radiusMm: Double = 3.0,
        val isFillet: Boolean = true,
    ) : FeatureParams()

    data class BooleanParams(
        val baseFeatureId: String,
        val toolFeatureId: String,
        val operation: BooleanOp = BooleanOp.SUBTRACT,
    ) : FeatureParams()
}

enum class CutShape(val labelZh: String) {
    CIRCLE("圆孔"),
    RECT("矩形槽"),
}

data class FeatureNode(
    val id: String,
    val name: String,
    val kind: FeatureKind,
    val dependencies: List<String> = emptyList(),
    val params: FeatureParams,
    val enabled: Boolean = true,
    val suppressed: Boolean = false,
    val visible: Boolean = true,
    val materialId: String = "mat_q235",
    val note: String = "",
    val referencedFaces: List<FaceRef> = emptyList(),
)

// ==================== 材料库 / BOM / 照片底图 ====================

data class MaterialSpec(
    val id: String,
    val name: String,
    val densityKgPerM3: Double,
    val colorHex: Long,
    val specNote: String,
)

val DefaultMaterials = listOf(
    MaterialSpec("mat_q235", "Q235 碳钢", 7850.0, 0xFF6088AD, "GB/T 700 结构钢"),
    MaterialSpec("mat_6061", "6061-T6 铝合金", 2700.0, 0xFF94A8BE, "GB/T 3190 航空铝"),
    MaterialSpec("mat_304", "304 不锈钢", 7930.0, 0xFFAAB8C5, "GB/T 20878 耐蚀钢"),
    MaterialSpec("mat_pvc", "PVC-U 工程管材", 1420.0, 0xFF56A3A6, "排水/穿线硬管"),
    MaterialSpec("mat_c30", "C30 混凝土", 2400.0, 0xFF8B8E92, "建筑基础构件"),
    MaterialSpec("mat_timber", "松木结构材", 550.0, 0xFFA67B5B, "轻型木构架"),
)

data class BomEntry(
    val featureId: String,
    val partName: String,
    val materialName: String,
    val bboxDesc: String,
    val volumeCm3: Double,
    val weightKg: Double,
    val note: String,
)

data class UnderlayConfig(
    val imageUri: String? = null,
    val opacity: Float = 0.45f,
    val visible: Boolean = true,
    val calibrated: Boolean = false,
    val mmPerPixel: Double = 1.0,
    val pointA: Vec2? = null,
    val pointB: Vec2? = null,
    val realDistanceMm: Double = 100.0,
    val offsetX: Double = 0.0,
    val offsetY: Double = 0.0,
)

data class ProjectDocument(
    val projectId: String,
    val name: String,
    val description: String = "",
    val unitSystem: UnitSystem = UnitSystem.MM,
    val engineCoordUnit: String = "MM",
    val schemaVersion: Int = SCHEMA_VERSION,
    val activeRollbackIndex: Int = -1, // -1 表示全部特征生效
    val sketches: List<SketchDoc> = emptyList(),
    val features: List<FeatureNode> = emptyList(),
    val activeSketchId: String? = null,
    val underlay: UnderlayConfig = UnderlayConfig(),
    val gridSpacingMm: Double = 10.0,
    val updatedAtMs: Long = System.currentTimeMillis(),
) {
    fun effectiveRollbackIndex(): Int =
        if (activeRollbackIndex < 0 || activeRollbackIndex >= features.size) features.lastIndex else activeRollbackIndex

    fun activeSketch(): SketchDoc? =
        sketches.firstOrNull { it.id == activeSketchId } ?: sketches.firstOrNull()
}

fun angleBetweenDeg(a: Vec2, b: Vec2): Double {
    val la = a.length()
    val lb = b.length()
    if (la < KERNEL_EPS || lb < KERNEL_EPS) return 0.0
    val cosT = (a.dot(b) / (la * lb)).coerceIn(-1.0, 1.0)
    return Math.toDegrees(kotlin.math.acos(cosT))
}

fun normalizeAngleRad(a: Double): Double {
    var r = a % (2.0 * PI)
    if (r < 0) r += 2.0 * PI
    return r
}

fun pointAngleRad(center: Vec2, p: Vec2): Double = atan2(p.y - center.y, p.x - center.x)

fun sampleArcPoints(center: Vec2, radius: Double, startRad: Double, endRad: Double, ccw: Boolean, steps: Int = 16): List<Vec2> {
    var s = normalizeAngleRad(startRad)
    var e = normalizeAngleRad(endRad)
    val sweep = if (ccw) {
        if (e <= s) e += 2.0 * PI
        e - s
    } else {
        if (s <= e) s += 2.0 * PI
        -(s - e)
    }
    return (0..steps).map { i ->
        val t = i.toDouble() / steps
        val a = s + sweep * t
        Vec2(center.x + cos(a) * radius, center.y + sin(a) * radius)
    }
}
