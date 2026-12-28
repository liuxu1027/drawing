package com.example.kernel

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.sin

/**
 * 局部迭代式 2D 约束求解器（Gauss-Seidel 投影松弛）。
 * 控制移动端单次求解迭代预算，超限或残差过大时精确标记冲突约束 ID。
 */
object ConstraintSolver {
    private const val MAX_ITERATIONS = 48
    private const val TOLERANCE_MM = 0.05
    private const val CONFLICT_TOL_MM = 0.5

    data class SolveOutput(
        val sketch: SketchDoc,
        val cache: SketchSolveCache,
    )

    fun solve(sketch: SketchDoc, maxIterations: Int = MAX_ITERATIONS): SolveOutput {
        val mutablePts = sketch.points().associate {
            it.id to doubleArrayOf(it.x, it.y, if (it.fixed) 1.0 else 0.0)
        }.toMutableMap()
        val lines = sketch.lines().associateBy { it.id }
        val circles = sketch.circles().associateBy { it.id }.toMutableMap()
        val arcs = sketch.arcs().associateBy { it.id }.toMutableMap()

        val residuals = mutableMapOf<String, Double>()
        var iterations = 0
        var maxResidual = 0.0

        val activeConstraints = sketch.constraints.filter { it.driving }
        if (activeConstraints.isNotEmpty()) {
            for (iter in 1..maxIterations) {
                iterations = iter
                maxResidual = 0.0
                for (c in activeConstraints) {
                    val err = applyConstraint(c, mutablePts, lines, circles, arcs)
                    residuals[c.id] = err
                    if (err > maxResidual) maxResidual = err
                }
                if (maxResidual <= TOLERANCE_MM) break
            }
        }

        // 写回求解后的坐标与半径
        val newEntities = sketch.entities.map { entity ->
            when (entity) {
                is Point2D -> {
                    val arr = mutablePts[entity.id]
                    if (arr != null) entity.copy(x = arr[0], y = arr[1]) else entity
                }
                is Circle2D -> circles[entity.id] ?: entity
                is Arc2D -> arcs[entity.id] ?: entity
                else -> entity
            }
        }
        val solvedSketch = sketch.copy(entities = newEntities)

        val conflicted = residuals.filter { it.value > CONFLICT_TOL_MM }.keys.toList()
        val freePtsCount = sketch.points().count { !it.fixed }
        val totalDof = (freePtsCount * 2) - activeConstraints.size
        val status = when {
            conflicted.isNotEmpty() -> SolverStatus.CONFLICTED
            activeConstraints.isNotEmpty() && totalDof <= 3 -> SolverStatus.SOLVED
            else -> SolverStatus.UNDER_CONSTRAINED
        }

        val loopResult = LoopDetector.detect(solvedSketch)
        return SolveOutput(
            sketch = solvedSketch,
            cache = SketchSolveCache(
                status = status,
                conflictedConstraintIds = conflicted,
                residualMaxMm = maxResidual,
                iterationsUsed = iterations,
                dofEstimate = max(0, totalDof),
                closedLoops = loopResult.loops,
                openGaps = loopResult.gaps,
            ),
        )
    }

    private fun applyConstraint(
        c: SketchConstraint,
        pts: MutableMap<String, DoubleArray>,
        lines: Map<String, Line2D>,
        circles: MutableMap<String, Circle2D>,
        arcs: MutableMap<String, Arc2D>,
    ): Double {
        return when (c.kind) {
            ConstraintKind.COINCIDENT -> {
                if (c.targetIds.size < 2) return 0.0
                val a = pts[c.targetIds[0]] ?: return 0.0
                val b = pts[c.targetIds[1]] ?: return 0.0
                val dx = b[0] - a[0]
                val dy = b[1] - a[1]
                val dist = kotlin.math.hypot(dx, dy)
                movePair(a, b, dx, dy, 1.0)
                dist
            }

            ConstraintKind.HORIZONTAL -> {
                val (a, b) = lineEndpoints(c.targetIds, pts, lines) ?: return 0.0
                val dy = b[1] - a[1]
                movePair(a, b, 0.0, dy, 1.0)
                abs(dy)
            }

            ConstraintKind.VERTICAL -> {
                val (a, b) = lineEndpoints(c.targetIds, pts, lines) ?: return 0.0
                val dx = b[0] - a[0]
                movePair(a, b, dx, 0.0, 1.0)
                abs(dx)
            }

            ConstraintKind.DISTANCE -> {
                val target = c.value ?: return 0.0
                val (a, b) = lineEndpoints(c.targetIds, pts, lines) ?: return 0.0
                val dx = b[0] - a[0]
                val dy = b[1] - a[1]
                val cur = kotlin.math.hypot(dx, dy)
                if (cur < KERNEL_EPS) {
                    movePair(a, b, -target, 0.0, 1.0)
                    return target
                }
                val diff = cur - target
                val nx = dx / cur
                val ny = dy / cur
                movePair(a, b, nx * diff, ny * diff, 0.9)
                abs(diff)
            }

            ConstraintKind.RADIUS -> {
                val target = (c.value ?: return 0.0).coerceAtLeast(0.5)
                val id = c.targetIds.firstOrNull() ?: return 0.0
                circles[id]?.let { cir ->
                    val err = abs(cir.radiusMm - target)
                    circles[id] = cir.copy(radiusMm = target)
                    return err
                }
                arcs[id]?.let { arc ->
                    val err = abs(arc.radiusMm - target)
                    arcs[id] = arc.copy(radiusMm = target)
                    return err
                }
                0.0
            }

            ConstraintKind.EQUAL_LEN -> {
                if (c.targetIds.size < 2) return 0.0
                val l1 = lines[c.targetIds[0]] ?: return 0.0
                val l2 = lines[c.targetIds[1]] ?: return 0.0
                val a1 = pts[l1.startId] ?: return 0.0
                val b1 = pts[l1.endId] ?: return 0.0
                val a2 = pts[l2.startId] ?: return 0.0
                val b2 = pts[l2.endId] ?: return 0.0
                val d1 = kotlin.math.hypot(b1[0] - a1[0], b1[1] - a1[1])
                val d2 = kotlin.math.hypot(b2[0] - a2[0], b2[1] - a2[1])
                val avg = (d1 + d2) * 0.5
                if (d1 > KERNEL_EPS) {
                    val diff = d1 - avg
                    movePair(a1, b1, (b1[0] - a1[0]) / d1 * diff, (b1[1] - a1[1]) / d1 * diff, 0.6)
                }
                if (d2 > KERNEL_EPS) {
                    val diff = d2 - avg
                    movePair(a2, b2, (b2[0] - a2[0]) / d2 * diff, (b2[1] - a2[1]) / d2 * diff, 0.6)
                }
                abs(d1 - d2)
            }

            ConstraintKind.PARALLEL -> {
                if (c.targetIds.size < 2) return 0.0
                val l1 = lines[c.targetIds[0]] ?: return 0.0
                val l2 = lines[c.targetIds[1]] ?: return 0.0
                val a1 = pts[l1.startId] ?: return 0.0
                val b1 = pts[l1.endId] ?: return 0.0
                val a2 = pts[l2.startId] ?: return 0.0
                val b2 = pts[l2.endId] ?: return 0.0
                val v1 = Vec2(b1[0] - a1[0], b1[1] - a1[1])
                val v2 = Vec2(b2[0] - a2[0], b2[1] - a2[1])
                val len2 = v2.length()
                if (v1.length() < KERNEL_EPS || len2 < KERNEL_EPS) return 0.0
                val dir = v1.normalized()
                val sign = if (dir.dot(v2) >= 0) 1.0 else -1.0
                val desiredEndX = a2[0] + dir.x * sign * len2
                val desiredEndY = a2[1] + dir.y * sign * len2
                val err = kotlin.math.hypot(desiredEndX - b2[0], desiredEndY - b2[1])
                if (b2[2] < 0.5) {
                    b2[0] += (desiredEndX - b2[0]) * 0.5
                    b2[1] += (desiredEndY - b2[1]) * 0.5
                }
                err
            }

            ConstraintKind.PERPENDICULAR -> {
                if (c.targetIds.size < 2) return 0.0
                val l1 = lines[c.targetIds[0]] ?: return 0.0
                val l2 = lines[c.targetIds[1]] ?: return 0.0
                val a1 = pts[l1.startId] ?: return 0.0
                val b1 = pts[l1.endId] ?: return 0.0
                val a2 = pts[l2.startId] ?: return 0.0
                val b2 = pts[l2.endId] ?: return 0.0
                val v1 = Vec2(b1[0] - a1[0], b1[1] - a1[1])
                val v2 = Vec2(b2[0] - a2[0], b2[1] - a2[1])
                val len2 = v2.length()
                if (v1.length() < KERNEL_EPS || len2 < KERNEL_EPS) return 0.0
                val perp = v1.normalized().perpLeft()
                val sign = if (perp.dot(v2) >= 0) 1.0 else -1.0
                val desiredEndX = a2[0] + perp.x * sign * len2
                val desiredEndY = a2[1] + perp.y * sign * len2
                val err = kotlin.math.hypot(desiredEndX - b2[0], desiredEndY - b2[1])
                if (b2[2] < 0.5) {
                    b2[0] += (desiredEndX - b2[0]) * 0.5
                    b2[1] += (desiredEndY - b2[1]) * 0.5
                }
                err
            }

            ConstraintKind.TANGENT -> {
                if (c.targetIds.size < 2) return 0.0
                val cir = circles[c.targetIds[0]] ?: return 0.0
                val ln = lines[c.targetIds[1]] ?: return 0.0
                val cen = pts[cir.centerId] ?: return 0.0
                val a = pts[ln.startId] ?: return 0.0
                val b = pts[ln.endId] ?: return 0.0
                val dir = Vec2(b[0] - a[0], b[1] - a[1]).normalized()
                val n = dir.perpLeft()
                val signedDist = (Vec2(cen[0] - a[0], cen[1] - a[1])).dot(n)
                val targetDist = if (signedDist >= 0) cir.radiusMm else -cir.radiusMm
                val diff = signedDist - targetDist
                if (cen[2] < 0.5) {
                    cen[0] -= n.x * diff * 0.5
                    cen[1] -= n.y * diff * 0.5
                }
                abs(diff)
            }

            ConstraintKind.ANGLE -> {
                val targetDeg = c.value ?: return 0.0
                if (c.targetIds.size < 2) return 0.0
                val l1 = lines[c.targetIds[0]] ?: return 0.0
                val l2 = lines[c.targetIds[1]] ?: return 0.0
                val a1 = pts[l1.startId] ?: return 0.0
                val b1 = pts[l1.endId] ?: return 0.0
                val a2 = pts[l2.startId] ?: return 0.0
                val b2 = pts[l2.endId] ?: return 0.0
                val v1 = Vec2(b1[0] - a1[0], b1[1] - a1[1])
                val v2 = Vec2(b2[0] - a2[0], b2[1] - a2[1])
                val len2 = v2.length()
                if (v1.length() < KERNEL_EPS || len2 < KERNEL_EPS) return 0.0
                val baseAng = kotlin.math.atan2(v1.y, v1.x)
                val curAng = kotlin.math.atan2(v2.y, v2.x)
                val diffSign = if (v1.cross(v2) >= 0) 1.0 else -1.0
                val desired = baseAng + diffSign * targetDeg * PI / 180.0
                val desiredEndX = a2[0] + cos(desired) * len2
                val desiredEndY = a2[1] + sin(desired) * len2
                val err = kotlin.math.hypot(desiredEndX - b2[0], desiredEndY - b2[1])
                if (b2[2] < 0.5 && abs(curAng - desired) > 1e-4) {
                    b2[0] += (desiredEndX - b2[0]) * 0.45
                    b2[1] += (desiredEndY - b2[1]) * 0.45
                }
                err
            }
        }
    }

    private fun lineEndpoints(
        ids: List<String>,
        pts: Map<String, DoubleArray>,
        lines: Map<String, Line2D>,
    ): Pair<DoubleArray, DoubleArray>? {
        if (ids.isEmpty()) return null
        if (ids.size >= 2) {
            val a = pts[ids[0]]
            val b = pts[ids[1]]
            if (a != null && b != null) return a to b
        }
        val ln = lines[ids[0]] ?: return null
        val a = pts[ln.startId] ?: return null
        val b = pts[ln.endId] ?: return null
        return a to b
    }

    private fun movePair(a: DoubleArray, b: DoubleArray, dx: Double, dy: Double, gain: Double) {
        val fa = a[2] > 0.5
        val fb = b[2] > 0.5
        when {
            fa && fb -> return
            fa -> {
                b[0] -= dx * gain
                b[1] -= dy * gain
            }
            fb -> {
                a[0] += dx * gain
                a[1] += dy * gain
            }
            else -> {
                a[0] += dx * 0.5 * gain
                a[1] += dy * 0.5 * gain
                b[0] -= dx * 0.5 * gain
                b[1] -= dy * 0.5 * gain
            }
        }
    }
}
