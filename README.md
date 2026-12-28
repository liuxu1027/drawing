# 矩构CAD (StructDraftCAD)

[![Android CI](https://github.com/liuxu1027/drawing/actions/workflows/android-ci.yml/badge.svg)](https://github.com/liuxu1027/drawing/actions/workflows/android-ci.yml)

移动端 2D/3D 参数化工程结构与空间制图 Android 应用（Kotlin + Jetpack Compose）。

## 核心特性

- **双精度 2D 草图内核（`mm` 基准）**：稳定 ID 图元、端点/中点/交点/圆心/正交/网格吸附、放大镜 Loupe、偏移/修剪/延伸、几何与尺寸约束求解、闭合环检测与断口提示
- **3D 特征树 DAG 与拓扑命名**：闭合/空心管材拉伸、旋转、切除开孔、圆角/倒角、受控布尔运算、单平面剖切、增量重算与 `BROKEN_REF` 保护、历史回退游标（Rollback Bar）
- **混合撤销与崩溃恢复**：Command Delta + 连续手势合并 + 宏事务 + 80 步预算 + Room 本地持久化 + WAL 追加写日志
- **底图与 BOM**：免权限系统照片选择器底图双点比例尺标定、材料密度自动算重与备注编辑
- **多格式导出**：`.gscad` 原生工程包、DXF（显式 `mm` 单位头）、A4 矢量 PDF 三视图图纸、glTF 2.0 GLB、二进制 STL（导出前流形与水密校验）、带标注 PNG 快照

## 本地构建与测试

```bash
# 运行核心内核单元测试
./gradlew :app:testDebugUnitTest

# 构建 Debug APK
./gradlew :app:assembleDebug
```

## GitHub Actions 工作流

- **`Android CI` (`.github/workflows/android-ci.yml`)**：在推送到 `main` / `master` 或提 PR 时自动运行单元测试、编译 Debug APK 并上传可下载的 APK 构建产物（也支持在 Actions 页面手动触发）。
- **`Android Release` (`.github/workflows/android-release.yml`)**：推送 `v*` 标签（如 `v1.0.0`）时自动构建签名 Release APK / AAB 并发布到 GitHub Release。需在仓库 `Settings → Secrets and variables → Actions` 中配置：
  - `KEYSTORE_BASE64`（签名 `.jks` 文件的 Base64 字符串，密钥别名 `upload`）
  - `STORE_PASSWORD`
  - `KEY_PASSWORD`
