package com.example.render

import androidx.compose.ui.geometry.Offset
import com.example.kernel.Vec3
import kotlin.math.cos
import kotlin.math.sin

enum class CameraPreset(val labelZh: String, val shortZh: String, val yawDeg: Double, val pitchDeg: Double) {
    TOP("顶视图 (XY)", "顶", 0.0, 89.5),
    FRONT("前视图 (XZ)", "前", 0.0, 0.0),
    RIGHT("侧视图 (YZ)", "侧", 90.0, 0.0),
    ISO("等轴测", "轴", 38.0, 28.0),
}

data class Camera3DState(
    val yawDeg: Double = 38.0,
    val pitchDeg: Double = 28.0,
    val zoom: Float = 2.1f,
    val panX: Float = 0f,
    val panY: Float = 0f,
    val target: Vec3 = Vec3(0.0, 0.0, 35.0),
    val orthographic: Boolean = false,
    val activePresetLabel: String = "等轴测",
) {
    fun withPreset(preset: CameraPreset): Camera3DState = copy(
        yawDeg = preset.yawDeg,
        pitchDeg = preset.pitchDeg,
        panX = 0f,
        panY = 0f,
        activePresetLabel = preset.labelZh,
    )

    data class ProjectedPoint(val x: Float, val y: Float, val depth: Double)

    fun project(world: Vec3, width: Float, height: Float, density: Float): ProjectedPoint {
        val d = world - target
        val yaw = Math.toRadians(yawDeg)
        val pitch = Math.toRadians(pitchDeg)

        val cy = cos(yaw); val sy = sin(yaw)
        val cp = cos(pitch); val sp = sin(pitch)

        val x1 = d.x * cy - d.y * sy
        val y1 = d.x * sy + d.y * cy
        val z1 = d.z

        // Camera space: right = x1, up = z1*cp - y1*sp, depth = z1*sp + y1*cp
        val up = z1 * cp - y1 * sp
        val depth = z1 * sp + y1 * cp

        val baseScale = zoom * density * 0.72f
        val perspectiveFactor = if (orthographic) 1.0
        else {
            val camDist = 680.0
            (camDist / (camDist - depth).coerceAtLeast(120.0))
        }
        val sx = width * 0.5f + panX + (x1 * baseScale * perspectiveFactor).toFloat()
        val syScreen = height * 0.5f + panY - (up * baseScale * perspectiveFactor).toFloat()
        return ProjectedPoint(sx, syScreen, depth)
    }

    fun screenToWorld2D(screen: Offset, width: Float, height: Float, scalePxPerMm: Float, pan: Offset): Offset {
        val wx = (screen.x - width * 0.5f - pan.x) / scalePxPerMm
        val wy = -(screen.y - height * 0.5f - pan.y) / scalePxPerMm
        return Offset(wx, wy)
    }

    fun worldToScreen2D(wx: Double, wy: Double, width: Float, height: Float, scalePxPerMm: Float, pan: Offset): Offset =
        Offset(
            width * 0.5f + pan.x + (wx * scalePxPerMm).toFloat(),
            height * 0.5f + pan.y - (wy * scalePxPerMm).toFloat(),
        )
}
