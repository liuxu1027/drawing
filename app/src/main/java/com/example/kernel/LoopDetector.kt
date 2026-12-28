package com.example.kernel

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

object LoopDetector {
    private const val MERGE_TOL_MM = 0.75

    data class DetectionResult(
        val loops: List<ClosedLoop>,
        val gaps: List<OpenGap>,
    )

    private data class Segment(
        val edgeId: String,
        val start: Vec2,
        val end: Vec2,
        val startPtId: String,
        val endPtId: String,
        val samples: List<Vec2>, // 含 start 与 end
    )

    fun detect(sketch: SketchDoc): DetectionResult {
        val pts = sketch.points().associateBy { it.id }
        val loops = mutableListOf<ClosedLoop>()
        val openSegments = mutableListOf<Segment>()

        // 1. 独立圆直接构成闭合环
        sketch.circles().filter { !it.isConstruction }.forEach { c ->
            val center = pts[c.centerId] ?: return@forEach
            if (c.radiusMm <= KERNEL_EPS) return@forEach
            val n = 32
            val verts = (0 until n).map { i ->
                val a = 2.0 * PI * i / n
                Vec2(center.x + cos(a) * c.radiusMm, center.y + sin(a) * c.radiusMm)
            }
            val area = signedArea(verts)
            loops.add(ClosedLoop("loop_${c.id}", verts, List(n) { c.id }, area))
        }

        // 2. 闭合多段线直接成环，开放多段线拆线段
        sketch.polylines().filter { !it.isConstruction }.forEach { pl ->
            val coords = pl.pointIds.mapNotNull { id -> pts[id]?.toVec2() }
            if (coords.size >= 3 && pl.closed) {
                loops.add(ClosedLoop("loop_${pl.id}", coords, List(coords.size) { pl.id }, signedArea(coords)))
            } else if (coords.size >= 2) {
                for (i in 0 until coords.lastIndex) {
                    openSegments.add(
                        Segment(
                            edgeId = "${pl.id}_$i",
                            start = coords[i],
                            end = coords[i + 1],
                            startPtId = pl.pointIds[i],
                            endPtId = pl.pointIds[i + 1],
                            samples = listOf(coords[i], coords[i + 1]),
                        )
                    )
                }
            }
        }

        // 3. 直线段
        sketch.lines().filter { !it.isConstruction }.forEach { ln ->
            val a = pts[ln.startId] ?: return@forEach
            val b = pts[ln.endId] ?: return@forEach
            if (a.toVec2().distanceTo(b.toVec2()) > KERNEL_EPS) {
                openSegments.add(
                    Segment(ln.id, a.toVec2(), b.toVec2(), a.id, b.id, listOf(a.toVec2(), b.toVec2()))
                )
            }
        }

        // 4. 圆弧离散化为有序采样段
        sketch.arcs().filter { !it.isConstruction }.forEach { arc ->
            val c = pts[arc.centerId] ?: return@forEach
            val s = pts[arc.startId] ?: return@forEach
            val e = pts[arc.endId] ?: return@forEach
            val sa = pointAngleRad(c.toVec2(), s.toVec2())
            val ea = pointAngleRad(c.toVec2(), e.toVec2())
            val samples = sampleArcPoints(c.toVec2(), arc.radiusMm, sa, ea, arc.ccw, steps = 16)
            openSegments.add(Segment(arc.id, s.toVec2(), e.toVec2(), s.id, e.id, samples))
        }

        // 5. 贪心串联端点寻找闭合环
        val used = BooleanArray(openSegments.size)
        val danglingEnds = mutableListOf<Triple<String, Vec2, Int>>() // ptId, pos, segIdx

        for (i in openSegments.indices) {
            if (used[i]) continue
            used[i] = true
            val first = openSegments[i]
            val verts = mutableListOf<Vec2>()
            val edgeIds = mutableListOf<String>()
            var curPos = first.end
            var curEndId = first.endPtId
            val startPos = first.start
            val startId = first.startPtId
            verts.addAll(first.samples.dropLast(1))
            repeat((first.samples.size - 1).coerceAtLeast(1)) { edgeIds.add(first.edgeId) }

            val chainIndices = mutableListOf(i)
            var closed = false
            while (true) {
                if (chainIndices.size >= 2 && curPos.distanceTo(startPos) <= MERGE_TOL_MM) {
                    closed = true
                    break
                }
                var nextIdx = -1
                var flip = false
                var bestDist = MERGE_TOL_MM
                for (j in openSegments.indices) {
                    if (used[j]) continue
                    val cand = openSegments[j]
                    val dStart = curPos.distanceTo(cand.start)
                    val dEnd = curPos.distanceTo(cand.end)
                    if (dStart <= bestDist) {
                        bestDist = dStart
                        nextIdx = j
                        flip = false
                    }
                    if (dEnd <= bestDist) {
                        bestDist = dEnd
                        nextIdx = j
                        flip = true
                    }
                }
                if (nextIdx == -1) break
                used[nextIdx] = true
                chainIndices.add(nextIdx)
                val seg = openSegments[nextIdx]
                val ordered = if (flip) seg.samples.reversed() else seg.samples
                verts.addAll(ordered.dropLast(1))
                repeat((ordered.size - 1).coerceAtLeast(1)) { edgeIds.add(seg.edgeId) }
                curPos = ordered.last()
                curEndId = if (flip) seg.startPtId else seg.endPtId
            }

            if (closed && verts.size >= 3) {
                val area = signedArea(verts)
                if (abs(area) > 1e-2) {
                    val normVerts = if (area < 0) verts.reversed() else verts
                    val normEdges = if (area < 0) edgeIds.reversed() else edgeIds
                    loops.add(
                        ClosedLoop(
                            id = "loop_${first.edgeId}",
                            vertices = normVerts,
                            edgeIds = normEdges,
                            signedAreaMm2 = abs(area),
                        )
                    )
                }
            } else {
                // 未闭合：记录开放链两端用于断口提示
                danglingEnds.add(Triple(startId, startPos, i))
                danglingEnds.add(Triple(curEndId, curPos, chainIndices.last()))
            }
        }

        // 6. 识别断口（距离大于 MERGE_TOL 且小于 80mm 的悬空端点配对）
        val gaps = mutableListOf<OpenGap>()
        val paired = BooleanArray(danglingEnds.size)
        for (i in danglingEnds.indices) {
            if (paired[i]) continue
            var bestJ = -1
            var bestDist = 80.0
            for (j in i + 1 until danglingEnds.size) {
                if (paired[j]) continue
                val d = danglingEnds[i].second.distanceTo(danglingEnds[j].second)
                if (d > MERGE_TOL_MM && d < bestDist) {
                    bestDist = d
                    bestJ = j
                }
            }
            if (bestJ != -1) {
                paired[i] = true
                paired[bestJ] = true
                gaps.add(
                    OpenGap(
                        pointA = danglingEnds[i].second,
                        pointB = danglingEnds[bestJ].second,
                        pointAId = danglingEnds[i].first,
                        pointBId = danglingEnds[bestJ].first,
                        distanceMm = bestDist,
                    )
                )
            }
        }

        // 7. 标记内孔环（若某环中心位于更大环内部）
        val sorted = loops.sortedByDescending { it.areaMm2 }
        val tagged = sorted.mapIndexed { idx, loop ->
            val c = loop.centroid()
            val insideOuter = sorted.take(idx).any { outer -> pointInPolygon(c, outer.vertices) }
            loop.copy(isHole = insideOuter)
        }
        return DetectionResult(tagged, gaps)
    }

    fun signedArea(verts: List<Vec2>): Double {
        if (verts.size < 3) return 0.0
        var sum = 0.0
        for (i in verts.indices) {
            val a = verts[i]
            val b = verts[(i + 1) % verts.size]
            sum += a.x * b.y - b.x * a.y
        }
        return sum * 0.5
    }

    fun pointInPolygon(p: Vec2, poly: List<Vec2>): Boolean {
        var inside = false
        var j = poly.lastIndex
        for (i in poly.indices) {
            val pi = poly[i]
            val pj = poly[j]
            val intersect = ((pi.y > p.y) != (pj.y > p.y)) &&
                (p.x < (pj.x - pi.x) * (p.y - pi.y) / ((pj.y - pi.y).takeIf { abs(it) > 1e-12 } ?: 1e-12) + pi.x)
            if (intersect) inside = !inside
            j = i
        }
        return inside
    }
}
