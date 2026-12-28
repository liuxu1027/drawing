package com.example.kernel

/**
 * 工程模板库：内置矩形方管、圆管材、L 型角钢支架与多特征门式钢架示例
 */
enum class CadTemplateId(val titleZh: String, val subtitleZh: String, val specBadge: String) {
    RECT_TUBE("矩形方管", "空心方矩管 80×40×4 拉伸", "80×40×4 mm"),
    ROUND_PIPE("圆管材", "无缝圆管 Ø60×3.5 拉伸", "Ø60×3.5 mm"),
    L_BRACKET("角钢支架", "带安装孔与圆角的 L 型钢件", "120×80×8 mm"),
    PORTAL_DEMO("底板钢构示例", "完整 DAG 特征树演示（含开孔/圆角/BOM）", "200×120×14 mm"),
    BLANK("空白工程", "从 XY 基准面新建空白 2D 草图", "MM 1:1"),
}

object ProjectTemplates {

    fun createFromTemplate(templateId: CadTemplateId, customName: String? = null): ProjectDocument =
        when (templateId) {
            CadTemplateId.RECT_TUBE -> createRectTube(customName ?: "矩形方管 80×40")
            CadTemplateId.ROUND_PIPE -> createRoundPipe(customName ?: "圆管材 Ø60")
            CadTemplateId.L_BRACKET -> createLBracket(customName ?: "L型角钢支架")
            CadTemplateId.PORTAL_DEMO -> createFeaturedDemo(customName ?: "钢构底板支架")
            CadTemplateId.BLANK -> createBlank(customName ?: "未命名工程")
        }

    fun createBlank(name: String): ProjectDocument {
        val skId = "sk_01"
        val sketch = SketchDoc(id = skId, name = "草图 01 (XY)")
        return ProjectDocument(
            projectId = newId("proj"),
            name = name,
            description = "空白参数化工程",
            unitSystem = UnitSystem.MM,
            sketches = listOf(sketch),
            features = listOf(
                FeatureNode(
                    id = "ft_sk01",
                    name = "基准草图 01",
                    kind = FeatureKind.SKETCH,
                    params = FeatureParams.SketchParams(skId),
                )
            ),
            activeSketchId = skId,
        )
    }

    fun createRectTube(name: String): ProjectDocument {
        val skId = "sk_rect_tube"
        val p1 = Point2D("pt_1", -40.0, -20.0, fixed = true)
        val p2 = Point2D("pt_2", 40.0, -20.0)
        val p3 = Point2D("pt_3", 40.0, 20.0)
        val p4 = Point2D("pt_4", -40.0, 20.0)
        val l1 = Line2D("ln_1", p1.id, p2.id)
        val l2 = Line2D("ln_2", p2.id, p3.id)
        val l3 = Line2D("ln_3", p3.id, p4.id)
        val l4 = Line2D("ln_4", p4.id, p1.id)
        val sketch = SketchDoc(
            id = skId,
            name = "方管截面 80×40",
            attachment = SketchAttachment(BasePlane.XY),
            entities = listOf(p1, p2, p3, p4, l1, l2, l3, l4),
            constraints = listOf(
                SketchConstraint("cs_h1", ConstraintKind.HORIZONTAL, listOf(l1.id)),
                SketchConstraint("cs_v1", ConstraintKind.VERTICAL, listOf(l2.id)),
                SketchConstraint("cs_h2", ConstraintKind.HORIZONTAL, listOf(l3.id)),
                SketchConstraint("cs_v2", ConstraintKind.VERTICAL, listOf(l4.id)),
                SketchConstraint("cs_w", ConstraintKind.DISTANCE, listOf(l1.id), 80.0),
                SketchConstraint("cs_h", ConstraintKind.DISTANCE, listOf(l2.id), 40.0),
            ),
        )
        return ProjectDocument(
            projectId = newId("proj"),
            name = name,
            description = "GB/T 6728 空心矩形方管 80×40×4mm",
            unitSystem = UnitSystem.MM,
            sketches = listOf(sketch),
            features = listOf(
                FeatureNode("ft_sk_tube", "方管截面草图", FeatureKind.SKETCH, params = FeatureParams.SketchParams(skId)),
                FeatureNode(
                    id = "ft_ext_tube",
                    name = "方管拉伸 L=220",
                    kind = FeatureKind.EXTRUDE,
                    dependencies = listOf("ft_sk_tube"),
                    params = FeatureParams.ExtrudeParams(
                        sketchId = skId,
                        depthMm = 220.0,
                        symmetric = true,
                        wallThicknessMm = 4.0,
                    ),
                    materialId = "mat_q235",
                    note = "Q235B 矩形冷弯空心型钢，壁厚 4mm",
                ),
            ),
            activeSketchId = skId,
        )
    }

    fun createRoundPipe(name: String): ProjectDocument {
        val skId = "sk_round_pipe"
        val c = Point2D("pt_c", 0.0, 0.0, fixed = true)
        val circle = Circle2D("cir_outer", c.id, 30.0)
        val sketch = SketchDoc(
            id = skId,
            name = "圆管截面 Ø60",
            attachment = SketchAttachment(BasePlane.XY),
            entities = listOf(c, circle),
            constraints = listOf(
                SketchConstraint("cs_r", ConstraintKind.RADIUS, listOf(circle.id), 30.0),
            ),
        )
        return ProjectDocument(
            projectId = newId("proj"),
            name = name,
            description = "无缝结构圆管 Ø60×3.5mm",
            unitSystem = UnitSystem.MM,
            sketches = listOf(sketch),
            features = listOf(
                FeatureNode("ft_sk_pipe", "圆管截面草图", FeatureKind.SKETCH, params = FeatureParams.SketchParams(skId)),
                FeatureNode(
                    id = "ft_ext_pipe",
                    name = "圆管拉伸 L=260",
                    kind = FeatureKind.EXTRUDE,
                    dependencies = listOf("ft_sk_pipe"),
                    params = FeatureParams.ExtrudeParams(
                        sketchId = skId,
                        depthMm = 260.0,
                        symmetric = true,
                        wallThicknessMm = 3.5,
                    ),
                    materialId = "mat_304",
                    note = "304 不锈钢无缝管 Ø60×3.5",
                ),
            ),
            activeSketchId = skId,
        )
    }

    fun createLBracket(name: String): ProjectDocument {
        val skId = "sk_lbracket"
        val pts = listOf(
            Point2D("pt_a", -60.0, -40.0, fixed = true),
            Point2D("pt_b", 60.0, -40.0),
            Point2D("pt_c", 60.0, -24.0),
            Point2D("pt_d", -44.0, -24.0),
            Point2D("pt_e", -44.0, 40.0),
            Point2D("pt_f", -60.0, 40.0),
        )
        val lines = pts.indices.map { i -> Line2D("ln_${i + 1}", pts[i].id, pts[(i + 1) % pts.size].id) }
        val sketch = SketchDoc(
            id = skId,
            name = "L型截面草图",
            attachment = SketchAttachment(BasePlane.XY),
            entities = pts + lines,
            constraints = listOf(
                SketchConstraint("cs_base", ConstraintKind.DISTANCE, listOf(lines[0].id), 120.0),
                SketchConstraint("cs_h1", ConstraintKind.HORIZONTAL, listOf(lines[0].id)),
                SketchConstraint("cs_v1", ConstraintKind.VERTICAL, listOf(lines[1].id)),
                SketchConstraint("cs_v2", ConstraintKind.VERTICAL, listOf(lines[5].id)),
            ),
        )
        return ProjectDocument(
            projectId = newId("proj"),
            name = name,
            description = "L 型结构角钢支架，厚 16mm",
            unitSystem = UnitSystem.MM,
            sketches = listOf(sketch),
            features = listOf(
                FeatureNode("ft_sk_l", "L型截面草图", FeatureKind.SKETCH, params = FeatureParams.SketchParams(skId)),
                FeatureNode(
                    id = "ft_ext_l",
                    name = "支架主体拉伸",
                    kind = FeatureKind.EXTRUDE,
                    dependencies = listOf("ft_sk_l"),
                    params = FeatureParams.ExtrudeParams(sketchId = skId, depthMm = 68.0, symmetric = true),
                    materialId = "mat_6061",
                    note = "6061-T6 铝合金CNC铣削件",
                ),
                FeatureNode(
                    id = "ft_bevel_l",
                    name = "外棱倒角 C3",
                    kind = FeatureKind.CHAMFER,
                    dependencies = listOf("ft_ext_l"),
                    params = FeatureParams.BevelParams("ft_ext_l", "ft_ext_l:edge_top_ln_1", 3.0, isFillet = false),
                    materialId = "mat_6061",
                ),
            ),
            activeSketchId = skId,
        )
    }

    fun createFeaturedDemo(name: String): ProjectDocument {
        val skId = "sk_baseplate"
        val p1 = Point2D("pt_b1", -90.0, -55.0, fixed = true)
        val p2 = Point2D("pt_b2", 90.0, -55.0)
        val p3 = Point2D("pt_b3", 90.0, 55.0)
        val p4 = Point2D("pt_b4", -90.0, 55.0)
        val l1 = Line2D("ln_b1", p1.id, p2.id)
        val l2 = Line2D("ln_b2", p2.id, p3.id)
        val l3 = Line2D("ln_b3", p3.id, p4.id)
        val l4 = Line2D("ln_b4", p4.id, p1.id)
        val skBase = SketchDoc(
            id = skId,
            name = "底板草图 180×110",
            attachment = SketchAttachment(BasePlane.XY),
            entities = listOf(p1, p2, p3, p4, l1, l2, l3, l4),
            constraints = listOf(
                SketchConstraint("cs_bh1", ConstraintKind.HORIZONTAL, listOf(l1.id)),
                SketchConstraint("cs_bv1", ConstraintKind.VERTICAL, listOf(l2.id)),
                SketchConstraint("cs_bh2", ConstraintKind.HORIZONTAL, listOf(l3.id)),
                SketchConstraint("cs_bv2", ConstraintKind.VERTICAL, listOf(l4.id)),
                SketchConstraint("cs_bw", ConstraintKind.DISTANCE, listOf(l1.id), 180.0),
                SketchConstraint("cs_bh", ConstraintKind.DISTANCE, listOf(l2.id), 110.0),
            ),
        )

        val skColId = "sk_column"
        val c1 = Point2D("pt_c1", -35.0, -25.0, fixed = true)
        val c2 = Point2D("pt_c2", 35.0, -25.0)
        val c3 = Point2D("pt_c3", 35.0, 25.0)
        val c4 = Point2D("pt_c4", -35.0, 25.0)
        val cl1 = Line2D("ln_c1", c1.id, c2.id)
        val cl2 = Line2D("ln_c2", c2.id, c3.id)
        val cl3 = Line2D("ln_c3", c3.id, c4.id)
        val cl4 = Line2D("ln_c4", c4.id, c1.id)
        val skCol = SketchDoc(
            id = skColId,
            name = "方管立柱截面 70×50",
            attachment = SketchAttachment(BasePlane.XY, offsetMm = 18.0, faceRef = FaceRef("ft_base_ext", "ft_base_ext:cap_top")),
            entities = listOf(c1, c2, c3, c4, cl1, cl2, cl3, cl4),
            constraints = listOf(
                SketchConstraint("cs_cw", ConstraintKind.DISTANCE, listOf(cl1.id), 70.0),
                SketchConstraint("cs_ch", ConstraintKind.DISTANCE, listOf(cl2.id), 50.0),
            ),
        )

        return ProjectDocument(
            projectId = newId("proj"),
            name = name,
            description = "带方管立柱、螺栓孔与圆角的钢结构柱脚示例",
            unitSystem = UnitSystem.MM,
            sketches = listOf(skBase, skCol),
            features = listOf(
                FeatureNode("ft_base_sk", "底板草图 180×110", FeatureKind.SKETCH, params = FeatureParams.SketchParams(skId)),
                FeatureNode(
                    id = "ft_base_ext",
                    name = "柱脚底板 18mm",
                    kind = FeatureKind.EXTRUDE,
                    dependencies = listOf("ft_base_sk"),
                    params = FeatureParams.ExtrudeParams(sketchId = skId, depthMm = 18.0),
                    materialId = "mat_q235",
                    note = "Q235B 钢底板 t=18mm",
                    referencedFaces = listOf(FaceRef("ft_base_ext", "ft_base_ext:cap_top")),
                ),
                FeatureNode(
                    id = "ft_hole_1",
                    name = "锚栓孔 Ø18 (左前)",
                    kind = FeatureKind.CUT_EXTRUDE,
                    dependencies = listOf("ft_base_ext"),
                    params = FeatureParams.CutExtrudeParams("ft_base_ext", FaceRef("ft_base_ext", "ft_base_ext:cap_top"), CutShape.CIRCLE, -64.0, -32.0, 9.0, 18.0, 22.0),
                    materialId = "mat_q235",
                ),
                FeatureNode(
                    id = "ft_hole_2",
                    name = "锚栓孔 Ø18 (右前)",
                    kind = FeatureKind.CUT_EXTRUDE,
                    dependencies = listOf("ft_base_ext"),
                    params = FeatureParams.CutExtrudeParams("ft_base_ext", FaceRef("ft_base_ext", "ft_base_ext:cap_top"), CutShape.CIRCLE, 64.0, -32.0, 9.0, 18.0, 22.0),
                    materialId = "mat_q235",
                ),
                FeatureNode(
                    id = "ft_col_sk",
                    name = "立柱截面草图 (顶面)",
                    kind = FeatureKind.SKETCH,
                    dependencies = listOf("ft_base_ext"),
                    params = FeatureParams.SketchParams(skColId),
                    referencedFaces = listOf(FaceRef("ft_base_ext", "ft_base_ext:cap_top")),
                ),
                FeatureNode(
                    id = "ft_col_ext",
                    name = "方管立柱 70×50×4",
                    kind = FeatureKind.EXTRUDE,
                    dependencies = listOf("ft_col_sk", "ft_base_ext"),
                    params = FeatureParams.ExtrudeParams(sketchId = skColId, depthMm = 120.0, wallThicknessMm = 4.0),
                    materialId = "mat_q235",
                    note = "空心矩形管立柱，焊脚高度 6mm",
                ),
                FeatureNode(
                    id = "ft_base_fillet",
                    name = "底板顶边圆角 R3",
                    kind = FeatureKind.FILLET,
                    dependencies = listOf("ft_base_ext"),
                    params = FeatureParams.BevelParams("ft_base_ext", "ft_base_ext:edge_top_ln_b1", 3.0, isFillet = true),
                    materialId = "mat_q235",
                ),
            ),
            activeSketchId = skId,
        )
    }
}
