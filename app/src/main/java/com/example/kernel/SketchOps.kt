package com.example.kernel

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.round
import kotlin.math.sin

enum class SnapKind(val labelZh: String, val symbol: String) {
    NONE("", ""),
    ENDPOINT("端点", "□"),
    MIDPOINT("中点", "△"),
    INTERSECTION("交点", "×"),
    CENTER("圆心", "⊙"),
    ORTHO("正交", "⊥"),
    GRID("网格", "+"),
}

data class SnapResult(
    val point: Vec2,
    val kind: SnapKind,
    val snappedEntityId: String? = null,
)

object SketchOps {

    /**
     * 几何吸附引擎：优先级 端点 > 圆心 > 交点 > 中点 > 正交 > 网格
     */
    fun findSnap(
        rawWorld: Vec2,
        sketch: SketchDoc,
        gridSpacingMm: Double,
        snapRadiusMm: Double,
        anchorWorld: Vec2? = null,
        enableGrid: Boolean = true,
        enableOrtho: Boolean = true,
    ): SnapResult {
        val pts = sketch.points().associateBy { it.id }

        // 1. 端点
        var bestPt: SnapResult? = null
        var bestDist = snapRadiusMm
        for (p in sketch.points()) {
            val d = rawWorld.distanceTo(p.toVec2())
            if (d <= bestDist) {
                bestDist = d
                bestPt = SnapResult(p.toVec2(), SnapKind.ENDPOINT, p.id)
            }
        }
        if (bestPt != null) return bestPt

        // 2. 圆心
        for (c in sketch.circles()) {
            val center = pts[c.centerId]?.toVec2() ?: continue
            val d = rawWorld.distanceTo(center)
            if (d <= snapRadiusMm) return SnapResult(center, SnapKind.CENTER, c.id)
        }

        // 3. 直线交点
        val lines = sketch.lines()
        for (i in lines.indices) {
            val a1 = pts[lines[i].startId]?.toVec2() ?: continue
            val a2 = pts[lines[i].endId]?.toVec2() ?: continue
            for (j in i + 1 until lines.size) {
                val b1 = pts[lines[j].startId]?.toVec2() ?: continue
                val b2 = pts[lines[j].endId]?.toVec2() ?: continue
                val inter = segmentIntersection(a1, a2, b1, b2) ?: continue
                val d = rawWorld.distanceTo(inter)
                if (d <= snapRadiusMm) return SnapResult(inter, SnapKind.INTERSECTION, lines[i].id)
            }
        }

        // 4. 线段中点
        for (ln in lines) {
            val a = pts[ln.startId]?.toVec2() ?: continue
            val b = pts[ln.endId]?.toVec2() ?: continue
            val mid = Vec2((a.x + b.x) * 0.5, (a.y + b.y) * 0.5)
            val d = rawWorld.distanceTo(mid)
            if (d <= snapRadiusMm) return SnapResult(mid, SnapKind.MIDPOINT, ln.id)
        }

        // 5. 正交捕捉（相对起点 0°/90°）
        if (enableOrtho && anchorWorld != null) {
            val dx = abs(rawWorld.x - anchorWorld.x)
            val dy = abs(rawWorld.y - anchorWorld.y)
            if (dy <= snapRadiusMm * 0.9 && dx > snapRadiusMm) {
                val sx = if (enableGrid) round(rawWorld.x / gridSpacingMm) * gridSpacingMm else rawWorld.x
                return SnapResult(Vec2(sx, anchorWorld.y), SnapKind.ORTHO)
            }
            if (dx <= snapRadiusMm * 0.9 && dy > snapRadiusMm) {
                val sy = if (enableGrid) round(rawWorld.y / gridSpacingMm) * gridSpacingMm else rawWorld.y
                return SnapResult(Vec2(anchorWorld.x, sy), SnapKind.ORTHO)
            }
        }

        // 6. 网格捕捉
        if (enableGrid && gridSpacingMm > KERNEL_EPS) {
            val gx = round(rawWorld.x / gridSpacingMm) * gridSpacingMm
            val gy = round(rawWorld.y / gridSpacingMm) * gridSpacingMm
            if (rawWorld.distanceTo(Vec2(gx, gy)) <= snapRadiusMm * 1.4) {
                return SnapResult(Vec2(gx, gy), SnapKind.GRID)
            }
        }

        return SnapResult(rawWorld, SnapKind.NONE)
    }

    fun segmentIntersection(a1: Vec2, a2: Vec2, b1: Vec2, b2: Vec2): Vec2? {
        val r = a2 - a1
        val s = b2 - b1
        val rxs = r.cross(s)
        if (abs(rxs) < 1e-9) return null
        val t = (b1 - a1).cross(s) / rxs
        val u = (b1 - a1).cross(r) / rxs
        return if (t in 0.001..0.999 && u in 0.001..0.999) a1 + r * t else null
    }

    fun lineLineIntersection(a1: Vec2, a2: Vec2, b1: Vec2, b2: Vec2): Vec2? {
        val r = a2 - a1
        val s = b2 - b1
        val rxs = r.cross(s)
        if (abs(rxs) < 1e-9) return null
        val t = (b1 - a1).cross(s) / rxs
        return a1 + r * t
    }

    fun distancePointToSegment(p: Vec2, a: Vec2, b: Vec2): Double {
        val ab = b - a
        val lenSq = ab.dot(ab)
        if (lenSq < 1e-12) return p.distanceTo(a)
        val t = ((p - a).dot(ab) / lenSq).coerceIn(0.0, 1.0)
        return p.distanceTo(a + ab * t)
    }

    /**
     * 快速生成带约束矩形（4 点 + 4 线 + 水平/垂直约束 + 长宽尺寸）
     */
    fun addRectangle(sketch: SketchDoc, a: Vec2, b: Vec2): SketchDoc {
        val minX = minOf(a.x, b.x)
        val maxX = maxOf(a.x, b.x)
        val minY = minOf(a.y, b.y)
        val maxY = maxOf(a.y, b.y)
        if (maxX - minX < 0.5 || maxY - minY < 0.5) return sketch

        val p1 = Point2D(newId("pt"), minX, minY)
        val p2 = Point2D(newId("pt"), maxX, minY)
        val p3 = Point2D(newId("pt"), maxX, maxY)
        val p4 = Point2D(newId("pt"), minX, maxY)

        val l1 = Line2D(newId("ln"), p1.id, p2.id)
        val l2 = Line2D(newId("ln"), p2.id, p3.id)
        val l3 = Line2D(newId("ln"), p3.id, p4.id)
        val l4 = Line2D(newId("ln"), p4.id, p1.id)

        val cs = listOf(
            SketchConstraint(newId("cs"), ConstraintKind.HORIZONTAL, listOf(l1.id)),
            SketchConstraint(newId("cs"), ConstraintKind.VERTICAL, listOf(l2.id)),
            SketchConstraint(newId("cs"), ConstraintKind.HORIZONTAL, listOf(l3.id)),
            SketchConstraint(newId("cs"), ConstraintKind.VERTICAL, listOf(l4.id)),
            SketchConstraint(newId("cs"), ConstraintKind.DISTANCE, listOf(l1.id), maxX - minX),
            SketchConstraint(newId("cs"), ConstraintKind.DISTANCE, listOf(l2.id), maxY - minY),
        )
        return sketch.copy(
            entities = sketch.entities + listOf(p1, p2, p3, p4, l1, l2, l3, l4),
            constraints = sketch.constraints + cs,
        )
    }

    /**
     * 生成正多边形（如六角螺栓头/多边管材截面）
     */
    fun addRegularPolygon(sketch: SketchDoc, center: Vec2, radiusMm: Double, sides: Int = 6): SketchDoc {
        val n = sides.coerceIn(3, 16)
        if (radiusMm < 1.0) return sketch
        val pts = (0 until n).map { i ->
            val a = 2.0 * PI * i / n - PI / 2.0
            Point2D(newId("pt"), center.x + cos(a) * radiusMm, center.y + sin(a) * radiusMm)
        }
        val lines = pts.indices.map { i ->
            Line2D(newId("ln"), pts[i].id, pts[(i + 1) % n].id)
        }
        val equalConstraints = (1 until lines.size).map { i ->
            SketchConstraint(newId("cs"), ConstraintKind.EQUAL_LEN, listOf(lines[0].id, lines[i].id))
        }
        return sketch.copy(
            entities = sketch.entities + pts + lines,
            constraints = sketch.constraints + equalConstraints,
        )
    }

    /**
     * 偏移（Offset）：支持对选中直线向法向偏移，或对整个闭合轮廓向内外等距偏移
     */
    fun offsetLine(sketch: SketchDoc, lineId: String, offsetMm: Double): SketchDoc {
        val pts = sketch.points().associateBy { it.id }
        val ln = sketch.lineById(lineId) ?: return sketch
        val a = pts[ln.startId]?.toVec2() ?: return sketch
        val b = pts[ln.endId]?.toVec2() ?: return sketch
        val n = (b - a).normalized().perpLeft()
        val p1 = Point2D(newId("pt"), a.x + n.x * offsetMm, a.y + n.y * offsetMm)
        val p2 = Point2D(newId("pt"), b.x + n.x * offsetMm, b.y + n.y * offsetMm)
        val nl = Line2D(newId("ln"), p1.id, p2.id)
        return sketch.copy(
            entities = sketch.entities + listOf(p1, p2, nl),
            constraints = sketch.constraints + SketchConstraint(newId("cs"), ConstraintKind.PARALLEL, listOf(ln.id, nl.id)),
        )
    }

    fun offsetClosedLoop(sketch: SketchDoc, loop: ClosedLoop, offsetMm: Double): SketchDoc {
        val n = loop.vertices.size
        if (n < 3) return sketch
        val offsetVerts = (0 until n).map { i ->
            val prev = loop.vertices[(i - 1 + n) % n]
            val cur = loop.vertices[i]
            val next = loop.vertices[(i + 1) % n]
            val e1 = (cur - prev).normalized()
            val e2 = (next - cur).normalized()
            val n1 = e1.perpLeft()
            val n2 = e2.perpLeft()
            var bisector = n1 + n2
            if (bisector.length() < 1e-4) bisector = n1 else bisector = bisector.normalized()
            val denom = bisector.dot(n1).coerceAtLeast(0.25)
            cur + bisector * (offsetMm / denom)
        }
        val pts = offsetVerts.map { Point2D(newId("pt"), it.x, it.y) }
        val lines = pts.indices.map { i -> Line2D(newId("ln"), pts[i].id, pts[(i + 1) % n].id) }
        return sketch.copy(entities = sketch.entities + pts + lines)
    }

    /**
     * 修剪（Trim）：点击直线靠近被其他直线交点截断的一端，将其裁剪到交点
     */
    fun trimLineAtNearestIntersection(sketch: SketchDoc, lineId: String, clickWorld: Vec2): SketchDoc {
        val pts = sketch.points().associateBy { it.id }
        val ln = sketch.lineById(lineId) ?: return sketch
        val a = pts[ln.startId]?.toVec2() ?: return sketch
        val b = pts[ln.endId]?.toVec2() ?: return sketch

        val hits = sketch.lines()
            .filter { it.id != lineId }
            .mapNotNull { other ->
                val o1 = pts[other.startId]?.toVec2() ?: return@mapNotNull null
                val o2 = pts[other.endId]?.toVec2() ?: return@mapNotNull null
                segmentIntersection(a, b, o1, o2)
            }
        if (hits.isEmpty()) return sketch
        val ab = b - a
        val lenSq = ab.dot(ab).coerceAtLeast(1e-9)
        val clickT = ((clickWorld - a).dot(ab) / lenSq).coerceIn(0.0, 1.0)
        val sorted = hits.map { it to ((it - a).dot(ab) / lenSq) }.sortedBy { it.second }

        return if (clickT < 0.5) {
            val cut = sorted.first().first
            sketch.withReplacedPoint(ln.startId, cut.x, cut.y)
        } else {
            val cut = sorted.last().first
            sketch.withReplacedPoint(ln.endId, cut.x, cut.y)
        }
    }

    /**
     * 延伸（Extend）：向点击端点方向延伸至最近的相交直线
     */
    fun extendLineToNearest(sketch: SketchDoc, lineId: String, clickWorld: Vec2): SketchDoc {
        val pts = sketch.points().associateBy { it.id }
        val ln = sketch.lineById(lineId) ?: return sketch
        val a = pts[ln.startId]?.toVec2() ?: return sketch
        val b = pts[ln.endId]?.toVec2() ?: return sketch
        val extendEnd = clickWorld.distanceTo(b) <= clickWorld.distanceTo(a)
        val origin = if (extendEnd) b else a
        val dir = if (extendEnd) (b - a).normalized() else (a - b).normalized()

        var bestHit: Vec2? = null
        var bestDist = Double.MAX_VALUE
        for (other in sketch.lines()) {
            if (other.id == lineId) continue
            val o1 = pts[other.startId]?.toVec2() ?: continue
            val o2 = pts[other.endId]?.toVec2() ?: continue
            val hit = lineLineIntersection(a, b, o1, o2) ?: continue
            val proj = (hit - origin).dot(dir)
            if (proj > 0.5 && proj < bestDist) {
                val segLen = (o2 - o1).length().coerceAtLeast(1e-6)
                val u = (hit - o1).dot(o2 - o1) / (segLen * segLen)
                if (u in -0.05..1.05) {
                    bestDist = proj
                    bestHit = hit
                }
            }
        }
        val target = bestHit ?: return sketch
        return if (extendEnd) sketch.withReplacedPoint(ln.endId, target.x, target.y)
        else sketch.withReplacedPoint(ln.startId, target.x, target.y)
    }

    /**
     * 计算实体点击命中（返回 Entity ID）
     */
    fun hitTestEntity(sketch: SketchDoc, world: Vec2, toleranceMm: Double): String? {
        val pts = sketch.points().associateBy { it.id }
        // 优先圆/圆弧边界
        sketch.circles().forEach { c ->
            val cen = pts[c.centerId]?.toVec2() ?: return@forEach
            val dist = abs(world.distanceTo(cen) - c.radiusMm)
            if (dist <= toleranceMm) return c.id
        }
        sketch.lines().forEach { ln ->
            val a = pts[ln.startId]?.toVec2() ?: return@forEach
            val b = pts[ln.endId]?.toVec2() ?: return@forEach
            if (distancePointToSegment(world, a, b) <= toleranceMm) return ln.id
        }
        sketch.arcs().forEach { arc ->
            val cen = pts[arc.centerId]?.toVec2() ?: return@forEach
            if (abs(world.distanceTo(cen) - arc.radiusMm) <= toleranceMm) return arc.id
        }
        sketch.points().forEach { p ->
            if (world.distanceTo(p.toVec2()) <= toleranceMm * 1.1) return p.id
        }
        return null
    }
}
