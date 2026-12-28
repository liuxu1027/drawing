package com.example.data

import com.example.kernel.Arc2D
import com.example.kernel.BasePlane
import com.example.kernel.BooleanOp
import com.example.kernel.Circle2D
import com.example.kernel.ConstraintKind
import com.example.kernel.CutShape
import com.example.kernel.FaceRef
import com.example.kernel.FeatureKind
import com.example.kernel.FeatureNode
import com.example.kernel.FeatureParams
import com.example.kernel.Line2D
import com.example.kernel.Point2D
import com.example.kernel.Polyline2D
import com.example.kernel.ProjectDocument
import com.example.kernel.SCHEMA_VERSION
import com.example.kernel.SketchAttachment
import com.example.kernel.SketchConstraint
import com.example.kernel.SketchDoc
import com.example.kernel.SketchEntity
import com.example.kernel.UnderlayConfig
import com.example.kernel.UnitSystem
import com.example.kernel.Vec2
import org.json.JSONArray
import org.json.JSONObject

/**
 * 确定性原生工程包（.gscad）与 Room 快照序列化器。
 * 显式保存 unitSystem、engineCoordUnit="MM"、schemaVersion 与 activeRollbackIndex。
 */
object CadJson {

    fun encodeProject(doc: ProjectDocument): String {
        val root = JSONObject()
        root.put("projectId", doc.projectId)
        root.put("name", doc.name)
        root.put("description", doc.description)
        root.put("unitSystem", doc.unitSystem.name)
        root.put("engineCoordUnit", doc.engineCoordUnit)
        root.put("schemaVersion", doc.schemaVersion)
        root.put("activeRollbackIndex", doc.activeRollbackIndex)
        root.put("activeSketchId", doc.activeSketchId ?: JSONObject.NULL)
        root.put("gridSpacingMm", doc.gridSpacingMm)
        root.put("updatedAtMs", doc.updatedAtMs)
        root.put("underlay", encodeUnderlay(doc.underlay))

        val skArr = JSONArray()
        doc.sketches.forEach { skArr.put(encodeSketch(it)) }
        root.put("sketches", skArr)

        val ftArr = JSONArray()
        doc.features.forEach { ftArr.put(encodeFeature(it)) }
        root.put("features", ftArr)
        return root.toString()
    }

    fun decodeProject(json: String): ProjectDocument {
        val root = JSONObject(json)
        val sketches = mutableListOf<SketchDoc>()
        val skArr = root.optJSONArray("sketches") ?: JSONArray()
        for (i in 0 until skArr.length()) sketches.add(decodeSketch(skArr.getJSONObject(i)))

        val features = mutableListOf<FeatureNode>()
        val ftArr = root.optJSONArray("features") ?: JSONArray()
        for (i in 0 until ftArr.length()) features.add(decodeFeature(ftArr.getJSONObject(i)))

        val unitStr = root.optString("unitSystem", "MM")
        val unit = runCatching { UnitSystem.valueOf(unitStr) }.getOrDefault(UnitSystem.MM)
        val activeSk = if (root.isNull("activeSketchId")) null else root.optString("activeSketchId")

        return ProjectDocument(
            projectId = root.getString("projectId"),
            name = root.optString("name", "未命名工程"),
            description = root.optString("description", ""),
            unitSystem = unit,
            engineCoordUnit = root.optString("engineCoordUnit", "MM"),
            schemaVersion = root.optInt("schemaVersion", SCHEMA_VERSION),
            activeRollbackIndex = root.optInt("activeRollbackIndex", -1),
            sketches = sketches,
            features = features,
            activeSketchId = activeSk,
            underlay = root.optJSONObject("underlay")?.let(::decodeUnderlay) ?: UnderlayConfig(),
            gridSpacingMm = root.optDouble("gridSpacingMm", 10.0),
            updatedAtMs = root.optLong("updatedAtMs", System.currentTimeMillis()),
        )
    }

    private fun encodeUnderlay(u: UnderlayConfig) = JSONObject().apply {
        put("imageUri", u.imageUri ?: JSONObject.NULL)
        put("opacity", u.opacity.toDouble())
        put("visible", u.visible)
        put("calibrated", u.calibrated)
        put("mmPerPixel", u.mmPerPixel)
        put("realDistanceMm", u.realDistanceMm)
        put("offsetX", u.offsetX)
        put("offsetY", u.offsetY)
        u.pointA?.let { put("pointAX", it.x); put("pointAY", it.y) }
        u.pointB?.let { put("pointBX", it.x); put("pointBY", it.y) }
    }

    private fun decodeUnderlay(o: JSONObject): UnderlayConfig {
        val pa = if (o.has("pointAX") && o.has("pointAY")) Vec2(o.getDouble("pointAX"), o.getDouble("pointAY")) else null
        val pb = if (o.has("pointBX") && o.has("pointBY")) Vec2(o.getDouble("pointBX"), o.getDouble("pointBY")) else null
        return UnderlayConfig(
            imageUri = if (o.isNull("imageUri")) null else o.optString("imageUri"),
            opacity = o.optDouble("opacity", 0.45).toFloat(),
            visible = o.optBoolean("visible", true),
            calibrated = o.optBoolean("calibrated", false),
            mmPerPixel = o.optDouble("mmPerPixel", 1.0),
            pointA = pa,
            pointB = pb,
            realDistanceMm = o.optDouble("realDistanceMm", 100.0),
            offsetX = o.optDouble("offsetX", 0.0),
            offsetY = o.optDouble("offsetY", 0.0),
        )
    }

    private fun encodeSketch(sk: SketchDoc) = JSONObject().apply {
        put("id", sk.id)
        put("name", sk.name)
        put("attachment", JSONObject().apply {
            put("basePlane", sk.attachment.basePlane.name)
            put("offsetMm", sk.attachment.offsetMm)
            sk.attachment.faceRef?.let {
                put("faceFeatureId", it.featureId)
                put("faceTag", it.semanticTag)
            }
        })
        put("entities", JSONArray().apply { sk.entities.forEach { put(encodeEntity(it)) } })
        put("constraints", JSONArray().apply { sk.constraints.forEach { put(encodeConstraint(it)) } })
    }

    private fun decodeSketch(o: JSONObject): SketchDoc {
        val attObj = o.optJSONObject("attachment")
        val faceRef = if (attObj != null && attObj.has("faceFeatureId") && attObj.has("faceTag")) {
            FaceRef(attObj.getString("faceFeatureId"), attObj.getString("faceTag"))
        } else null
        val att = SketchAttachment(
            basePlane = attObj?.optString("basePlane")?.let { runCatching { BasePlane.valueOf(it) }.getOrNull() } ?: BasePlane.XY,
            offsetMm = attObj?.optDouble("offsetMm", 0.0) ?: 0.0,
            faceRef = faceRef,
        )
        val entities = mutableListOf<SketchEntity>()
        val ea = o.optJSONArray("entities") ?: JSONArray()
        for (i in 0 until ea.length()) entities.add(decodeEntity(ea.getJSONObject(i)))

        val constraints = mutableListOf<SketchConstraint>()
        val ca = o.optJSONArray("constraints") ?: JSONArray()
        for (i in 0 until ca.length()) constraints.add(decodeConstraint(ca.getJSONObject(i)))
        return SketchDoc(o.getString("id"), o.optString("name", "草图"), att, entities, constraints)
    }

    private fun encodeEntity(e: SketchEntity) = JSONObject().apply {
        put("id", e.id)
        put("construction", e.isConstruction)
        when (e) {
            is Point2D -> { put("type", "POINT"); put("x", e.x); put("y", e.y); put("fixed", e.fixed) }
            is Line2D -> { put("type", "LINE"); put("startId", e.startId); put("endId", e.endId) }
            is Circle2D -> { put("type", "CIRCLE"); put("centerId", e.centerId); put("radiusMm", e.radiusMm) }
            is Arc2D -> {
                put("type", "ARC"); put("centerId", e.centerId); put("startId", e.startId)
                put("endId", e.endId); put("radiusMm", e.radiusMm); put("ccw", e.ccw)
            }
            is Polyline2D -> {
                put("type", "POLY"); put("closed", e.closed)
                put("pointIds", JSONArray(e.pointIds))
            }
        }
    }

    private fun decodeEntity(o: JSONObject): SketchEntity {
        val id = o.getString("id")
        val cons = o.optBoolean("construction", false)
        return when (o.getString("type")) {
            "POINT" -> Point2D(id, o.getDouble("x"), o.getDouble("y"), o.optBoolean("fixed", false), cons)
            "LINE" -> Line2D(id, o.getString("startId"), o.getString("endId"), cons)
            "CIRCLE" -> Circle2D(id, o.getString("centerId"), o.getDouble("radiusMm"), cons)
            "ARC" -> Arc2D(id, o.getString("centerId"), o.getString("startId"), o.getString("endId"), o.getDouble("radiusMm"), o.optBoolean("ccw", true), cons)
            "POLY" -> {
                val arr = o.optJSONArray("pointIds") ?: JSONArray()
                val ids = (0 until arr.length()).map { arr.getString(it) }
                Polyline2D(id, ids, o.optBoolean("closed", false), cons)
            }
            else -> Point2D(id, 0.0, 0.0, false, cons)
        }
    }

    private fun encodeConstraint(c: SketchConstraint) = JSONObject().apply {
        put("id", c.id)
        put("kind", c.kind.name)
        put("targets", JSONArray(c.targetIds))
        c.value?.let { put("value", it) }
        put("driving", c.driving)
    }

    private fun decodeConstraint(o: JSONObject): SketchConstraint {
        val arr = o.optJSONArray("targets") ?: JSONArray()
        val ids = (0 until arr.length()).map { arr.getString(it) }
        return SketchConstraint(
            id = o.getString("id"),
            kind = ConstraintKind.valueOf(o.getString("kind")),
            targetIds = ids,
            value = if (o.has("value") && !o.isNull("value")) o.getDouble("value") else null,
            driving = o.optBoolean("driving", true),
        )
    }

    private fun encodeFeature(f: FeatureNode) = JSONObject().apply {
        put("id", f.id)
        put("name", f.name)
        put("kind", f.kind.name)
        put("deps", JSONArray(f.dependencies))
        put("enabled", f.enabled)
        put("suppressed", f.suppressed)
        put("visible", f.visible)
        put("materialId", f.materialId)
        put("note", f.note)
        put("refs", JSONArray().apply {
            f.referencedFaces.forEach { put(JSONObject().put("fid", it.featureId).put("tag", it.semanticTag)) }
        })
        put("params", JSONObject().apply {
            when (val p = f.params) {
                is FeatureParams.SketchParams -> put("sketchId", p.sketchId)
                is FeatureParams.ExtrudeParams -> {
                    put("sketchId", p.sketchId); put("depthMm", p.depthMm)
                    put("symmetric", p.symmetric); put("reverse", p.reverse)
                    put("profileLoopIndex", p.profileLoopIndex); put("wallThicknessMm", p.wallThicknessMm)
                }
                is FeatureParams.CutExtrudeParams -> {
                    put("targetFeatureId", p.targetFeatureId); put("shape", p.shape.name)
                    put("centerU", p.centerU); put("centerV", p.centerV)
                    put("radiusOrWidthMm", p.radiusOrWidthMm); put("heightMm", p.heightMm); put("depthMm", p.depthMm)
                    p.targetFaceRef?.let { put("refFid", it.featureId); put("refTag", it.semanticTag) }
                }
                is FeatureParams.RevolveParams -> {
                    put("sketchId", p.sketchId); put("angleDeg", p.angleDeg)
                    put("axisOffsetXMm", p.axisOffsetXMm); put("segments", p.segments)
                }
                is FeatureParams.BevelParams -> {
                    put("targetFeatureId", p.targetFeatureId)
                    put("targetEdgeTag", p.targetEdgeTag ?: JSONObject.NULL)
                    put("radiusMm", p.radiusMm); put("isFillet", p.isFillet)
                }
                is FeatureParams.BooleanParams -> {
                    put("baseFeatureId", p.baseFeatureId); put("toolFeatureId", p.toolFeatureId)
                    put("operation", p.operation.name)
                }
            }
        })
    }

    private fun decodeFeature(o: JSONObject): FeatureNode {
        val kind = FeatureKind.valueOf(o.getString("kind"))
        val pObj = o.optJSONObject("params") ?: JSONObject()
        val params = when (kind) {
            FeatureKind.SKETCH -> FeatureParams.SketchParams(pObj.optString("sketchId"))
            FeatureKind.EXTRUDE -> FeatureParams.ExtrudeParams(
                sketchId = pObj.optString("sketchId"),
                depthMm = pObj.optDouble("depthMm", 60.0),
                symmetric = pObj.optBoolean("symmetric", false),
                reverse = pObj.optBoolean("reverse", false),
                profileLoopIndex = pObj.optInt("profileLoopIndex", 0),
                wallThicknessMm = pObj.optDouble("wallThicknessMm", 0.0),
            )
            FeatureKind.CUT_EXTRUDE -> FeatureParams.CutExtrudeParams(
                targetFeatureId = pObj.optString("targetFeatureId"),
                targetFaceRef = if (pObj.has("refFid") && pObj.has("refTag")) FaceRef(pObj.getString("refFid"), pObj.getString("refTag")) else null,
                shape = runCatching { CutShape.valueOf(pObj.optString("shape", "CIRCLE")) }.getOrDefault(CutShape.CIRCLE),
                centerU = pObj.optDouble("centerU", 0.0),
                centerV = pObj.optDouble("centerV", 0.0),
                radiusOrWidthMm = pObj.optDouble("radiusOrWidthMm", 10.0),
                heightMm = pObj.optDouble("heightMm", 20.0),
                depthMm = pObj.optDouble("depthMm", 30.0),
            )
            FeatureKind.REVOLVE -> FeatureParams.RevolveParams(
                sketchId = pObj.optString("sketchId"),
                angleDeg = pObj.optDouble("angleDeg", 360.0),
                axisOffsetXMm = pObj.optDouble("axisOffsetXMm", 0.0),
                segments = pObj.optInt("segments", 28),
            )
            FeatureKind.FILLET, FeatureKind.CHAMFER -> FeatureParams.BevelParams(
                targetFeatureId = pObj.optString("targetFeatureId"),
                targetEdgeTag = if (pObj.isNull("targetEdgeTag")) null else pObj.optString("targetEdgeTag"),
                radiusMm = pObj.optDouble("radiusMm", 3.0),
                isFillet = pObj.optBoolean("isFillet", kind == FeatureKind.FILLET),
            )
            FeatureKind.BOOLEAN -> FeatureParams.BooleanParams(
                baseFeatureId = pObj.optString("baseFeatureId"),
                toolFeatureId = pObj.optString("toolFeatureId"),
                operation = runCatching { BooleanOp.valueOf(pObj.optString("operation", "SUBTRACT")) }.getOrDefault(BooleanOp.SUBTRACT),
            )
        }
        val depsArr = o.optJSONArray("deps") ?: JSONArray()
        val deps = (0 until depsArr.length()).map { depsArr.getString(it) }
        val refsArr = o.optJSONArray("refs") ?: JSONArray()
        val refs = (0 until refsArr.length()).map {
            val r = refsArr.getJSONObject(it)
            FaceRef(r.getString("fid"), r.getString("tag"))
        }
        return FeatureNode(
            id = o.getString("id"),
            name = o.optString("name", kind.labelZh),
            kind = kind,
            dependencies = deps,
            params = params,
            enabled = o.optBoolean("enabled", true),
            suppressed = o.optBoolean("suppressed", false),
            visible = o.optBoolean("visible", true),
            materialId = o.optString("materialId", "mat_q235"),
            note = o.optString("note", ""),
            referencedFaces = refs,
        )
    }
}
