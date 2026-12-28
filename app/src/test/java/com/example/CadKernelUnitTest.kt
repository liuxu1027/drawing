package com.example

import com.example.export.CadExporters
import com.example.export.ExportFormat
import com.example.history.UndoHistoryManager
import com.example.kernel.CadTemplateId
import com.example.kernel.ConstraintKind
import com.example.kernel.ConstraintSolver
import com.example.kernel.FaceRef
import com.example.kernel.FeatureKind
import com.example.kernel.FeatureNode
import com.example.kernel.FeatureParams
import com.example.kernel.FeatureStatus
import com.example.kernel.FeatureTreeEngine
import com.example.kernel.Line2D
import com.example.kernel.LoopDetector
import com.example.kernel.MeshKernel
import com.example.kernel.Point2D
import com.example.kernel.ProjectTemplates
import com.example.kernel.SketchAttachment
import com.example.kernel.SketchConstraint
import com.example.kernel.SketchDoc
import com.example.kernel.SolverStatus
import com.example.kernel.UnitSystem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class CadKernelUnitTest {

    @Test
    fun constraintSolver_solvesRectangleDistance() {
        val p1 = Point2D("p1", 0.0, 0.0, fixed = true)
        val p2 = Point2D("p2", 50.0, 5.0)
        val l1 = Line2D("l1", "p1", "p2")
        val sk = SketchDoc(
            id = "sk_t",
            name = "test",
            entities = listOf(p1, p2, l1),
            constraints = listOf(
                SketchConstraint("c1", ConstraintKind.HORIZONTAL, listOf("l1")),
                SketchConstraint("c2", ConstraintKind.DISTANCE, listOf("l1"), 120.0),
            ),
        )
        val out = ConstraintSolver.solve(sk)
        val p2Solved = out.sketch.pointById("p2")!!
        assertEquals(0.0, p2Solved.y, 0.2)
        assertEquals(120.0, p2Solved.x, 0.2)
    }

    @Test
    fun constraintSolver_detectsConflictingConstraints() {
        val p1 = Point2D("p1", 0.0, 0.0, fixed = true)
        val p2 = Point2D("p2", 100.0, 0.0, fixed = true)
        val l1 = Line2D("l1", "p1", "p2")
        val sk = SketchDoc(
            id = "sk_conf",
            name = "conflict",
            entities = listOf(p1, p2, l1),
            constraints = listOf(
                SketchConstraint("c_bad", ConstraintKind.DISTANCE, listOf("l1"), 45.0),
            ),
        )
        val out = ConstraintSolver.solve(sk)
        assertEquals(SolverStatus.CONFLICTED, out.cache.status)
        assertTrue(out.cache.conflictedConstraintIds.contains("c_bad"))
    }

    @Test
    fun loopDetector_detectsClosedLoopAndOpenGap() {
        // Open triangle with 10mm gap
        val p1 = Point2D("p1", 0.0, 0.0)
        val p2 = Point2D("p2", 50.0, 0.0)
        val p3 = Point2D("p3", 25.0, 40.0)
        val p4 = Point2D("p4", 10.0, 0.0) // gap 10mm from p1
        val sk = SketchDoc(
            id = "sk_gap",
            name = "gap",
            entities = listOf(
                p1, p2, p3, p4,
                Line2D("l1", "p1", "p2"),
                Line2D("l2", "p2", "p3"),
                Line2D("l3", "p3", "p4"),
            ),
        )
        val res = LoopDetector.detect(sk)
        assertTrue(res.loops.isEmpty())
        assertEquals(1, res.gaps.size)
        assertTrue(abs(res.gaps.first().distanceMm - 10.0) < 0.2)
    }

    @Test
    fun featureTree_rebuildsRectTubeAndDetectsBrokenRef() {
        val doc = ProjectTemplates.createFromTemplate(CadTemplateId.RECT_TUBE)
        val out = FeatureTreeEngine.rebuild(doc)
        assertEquals(1, out.renderMeshes.size)
        assertTrue(out.renderMeshes.first().triangleCount > 20)
        assertTrue(out.bomEntries.first().weightKg > 0.0)

        // Append a sketch referencing a non-existent semantic face tag -> must report BROKEN_REF
        val badSk = SketchDoc(
            id = "sk_bad",
            name = "bad",
            attachment = SketchAttachment(faceRef = FaceRef("ft_ext_tube", "ft_ext_tube:missing_face")),
        )
        val badDoc = doc.copy(
            sketches = doc.sketches + badSk,
            features = doc.features + FeatureNode(
                id = "ft_bad_ext",
                name = "bad",
                kind = FeatureKind.EXTRUDE,
                dependencies = listOf("ft_ext_tube"),
                params = FeatureParams.ExtrudeParams("sk_bad", 20.0),
            ),
        )
        val out2 = FeatureTreeEngine.rebuild(badDoc)
        assertEquals(FeatureStatus.BROKEN_REF, out2.featureStates["ft_bad_ext"]?.status)
    }

    @Test
    fun undoHistory_coalescesAndMacrosCorrectly() {
        val doc0 = ProjectTemplates.createFromTemplate(CadTemplateId.BLANK)
        val doc1 = doc0.copy(name = "A")
        val doc2 = doc0.copy(name = "B")
        val mgr = UndoHistoryManager(maxSteps = 50)
        mgr.record("drag1", doc0, doc1, coalesceKey = "drag")
        mgr.record("drag2", doc1, doc2, coalesceKey = "drag")
        assertEquals(1, mgr.undoCount)
        assertEquals("未命名工程", mgr.undo()?.name)
        assertEquals("B", mgr.redo()?.name)

        mgr.beginMacro("batch", doc2)
        mgr.record("sub", doc2, doc2.copy(unitSystem = UnitSystem.CM))
        mgr.endMacro(doc2.copy(unitSystem = UnitSystem.M))
        assertEquals(2, mgr.undoCount)
    }

    @Test
    fun exporters_generateValidDxfStlGlbWithUnitFilename() {
        val doc = ProjectTemplates.createFromTemplate(CadTemplateId.ROUND_PIPE)
        val out = FeatureTreeEngine.rebuild(doc)
        val fileName = CadExporters.buildFileName(doc, ExportFormat.DXF)
        assertTrue(fileName.contains("_mm_1to1.dxf"))

        val dxf = String(CadExporters.exportDxfBytes(doc, doc.activeSketch()))
        assertTrue(dxf.contains("\$INSUNITS"))
        assertTrue(dxf.contains("CIRCLE"))

        val stl = CadExporters.exportStlBytes(doc, out.renderMeshes)
        assertTrue(stl.size > 84)

        val glb = CadExporters.exportGlbBytes(doc, out.renderMeshes)
        assertTrue(glb.size > 28)
        // magic "glTF"
        assertEquals('g'.code.toByte(), glb[0])
        assertEquals('l'.code.toByte(), glb[1])
        assertEquals('T'.code.toByte(), glb[2])
        assertEquals('F'.code.toByte(), glb[3])

        val report = MeshKernel.checkManifold(out.renderMeshes)
        assertNotNull(report)
        assertTrue(report.totalTriangles > 0)
        assertFalse(report.summaryZh.isBlank())
    }
}
