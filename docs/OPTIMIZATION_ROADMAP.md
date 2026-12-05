# BeatBlock 项目全面优化与完善路线图

> **编制日期**：2026-12-04  
> **适用基线**：BeatBlock（Minecraft 1.21.11 / Fabric Loader ≥ 0.18.4 / Java 21 / ImGui 1.86.11 / Python 3.10–3.12）  
> **目标**：在坚守「三层单向数据流」与「确定性编译快照」核心架构不变的前提下，系统性消除隐藏缺陷、提升大舞台渲染与导出吞吐、补齐创作者工作流短板、拆解巨型类并拉齐静态检查与测试护城河，推动项目迈向 **Release 1.0** 品质标准。

---

## 一、项目健康度体检总览

### 1.1 代码规模与模块分布

| 模块 | 主代码文件数 | 代码行数（LOC） | 测试文件数 | 测试/主文件比 | 最大单文件（LOC） |
|---|---:|---:|---:|---:|---|
| `timeline` | 322 | 33,672 | 178 | 0.55 | `StageObjectReferenceService.java` (937) / `TimelineInteraction.java` (887) |
| `ui` | 145 | 23,577 | 41 | **0.28** | `EventPropertiesPresenter.java` (1,283) |
| `automap` | 147 | 13,444 | 77 | 0.52 | `ChoreographyPlanEditor.java` (1,023) |
| `audio` | 91 | 9,487 | 37 | 0.41 | `PythonEnvironmentDiagnostics.java` (825) |
| `client` | 54 | 8,547 | 33 | 0.61 | `VideoExportCoordinator.java` (677) / `BeatBlockClientDriver.java` (655) |
| `engine` | 49 | 5,146 | 41 | 0.84 | `BuildLayerManager.java` (1,079) |
| `selection` | 38 | 2,168 | 16 | 0.42 | `BeatBlockSelectionManager.java` (587) |
| `creator` | 4 | 710 | 4 | 1.00 | `CreatorTimelineProjection.java` (275) |
| `video` | 6 | 517 | 2 | **0.33** | — |
| 其他（`util`/`mixin`/`runtime`/`stage`/`item`/`animation`/入口） | 18 | 1,355 | 2 | — | — |
| **合计（Java）** | **874** | **~98,600** | **437** | **0.50** | — |
| **Python 分析器** | 1（`analyze.py`） | 908 | 1 套件 | — | `analyze.py` (908) |

### 1.2 核心优势（必须守住的资产）

- **架构边界清晰**：三层单向流（音频参考轨 → 时间轴权威层 → 编译快照驱动播放器）、`TimelineCompiler` 编译冻结与 Golden Playback Contract（`A==B==C==D`）已经成型。
- **工程化基础扎实**：Gradle Wrapper + 依赖锁（`gradle.lockfile`）+ 嵌套依赖 SHA-256 校验 + SpotBugs 0 缺陷基线 + 1,848+ 单元测试 + 作品级 Golden Project 回归。
- **国际化键完整对齐**：`zh_cn.json` 与 `en_us.json` 均为 2,013 个键，0 重复、0 缺失。

### 1.3 体检发现的核心问题归类

1. **真实缺陷与边界遗漏（P0）**
   - `StageObjectReferenceService` 遗漏 `GlobalEventPayload.ParticleBurst`（`followSubjectKind / followSubjectRef`），删除或合并 `StageObject` 时会留下悬空 VFX 锚点引用。
   - `AudioAnalysisAssetDetailControls.java:236,244,259` 通过 `result.contains("未初始化") || result.contains("无效")` 硬编码中文字符串判断错误状态，英文环境下错误提示失效；`EnvironmentSetupPresenter.java:130,202` 与 `MusicPlayer.java:255,270` 存在未国际化的硬编码中文报错。
   - `MusicPlayer.setPlaybackSpeed(double)` 仅对无后端的静默回退 `tick()` 生效，加载真实音频后在 OpenAL / JavaSound / Stream 后端下倍速播放不生效或产生时钟偏差。
   - `AudioFilePicker.choose()` 在客户端/ImGui 渲染线程上同步调用 `EventQueue.invokeAndWait`，打开系统文件框时会阻塞 Minecraft 渲染循环，且在 macOS GLFW 线程模型下存在死锁风险。
   - 仓库根目录残留被 Git 追踪的临时草稿文件 `_p2_extract.txt`；GitHub Actions `native-smoke` 仍引用已逐步退役的 `macos-13`。
2. **大舞台性能与内存瓶颈（P1）**
   - `BeatBlockAnimatedBlocksRenderer` 硬编码 `MAX_DRAW_BLOCKS = 1024`，超过上限后按 `BlockPos.asLong()` 静默截断，无视锥剔除（Frustum Culling）与距离优先级；且每帧对每个方块重复分配 `ArrayList<BlockModelPart>`、`Random.create`、`new Vec3d` 并全量 `O(N log N)` 排序，GC 压力显著。
   - `OpenAlMusicBackend` + `PreparedAudio` 全量常驻堆内 `byte[]` 与堆外 `ByteBuffer.allocateDirect`，5 分钟曲目单轨约占 100MB+，Demucs 4 轨 `StemMixer` 峰值可达 400MB+。
   - 视频导出逐帧在主线程同步完成 `glReadPixels`、CPU 合成与 ffmpeg 管道写入，高分辨率 60fps 导出吞吐受限。
3. **创作者工作流与功能短板（P1 / P2）**
   - 视频导出 Range UX 仅支持手填 `start/end` 秒数，尚未实现 `docs/video-export.md` 规划的 `Entire Timeline / Current Loop / Between Markers / Custom` 模式切换；缺少导出目录浏览与导出后一键打开输出目录。
   - `VideoExportCoordinator` 仍通过 Driver 按 `timelineTime` seek 间接应用舞台状态，尚未消费 `VideoExportFrameState.stageState()` digest。
   - 编舞系统（`automap`）已冻结 `SpatialMotifId` 数量，需聚焦「决策质量」与 Creator Alpha Showcase 人工审美评分闭环。
   - 多人专用服权威世界写入尚未建立网络同步协议（当前仅支持单人整合服）。
4. **代码可维护性与质量门禁缺口（P1 / P2）**
   - **巨型类集中**：20+ 个类超过 500 行，其中 3 个突破 1,000 行（`EventPropertiesPresenter` 1,283 行、`BuildLayerManager` 1,079 行、`ChoreographyPlanEditor` 1,023 行）。
   - **历史遗留未清理**：`src/main` 存在 **72 处 `@Deprecated`** API（如旧 `GlobalEventPayload.Lighting`、`BlockAnimationEngine.tick(double, World)`、`QuickStartGenerateCommand` 等）。
   - **NullAway 覆盖率过低**：全项目 85 个 Java 包中仅 **15 个包（17.6%）** 标注了 `@NullMarked`，82.4% 代码未受 NullAway 保护；`config/spotbugs/exclude.xml` 长达 507 行，部分包级 `NP_NULL_*` 与并发告警被宽泛屏蔽。
   - **测试与 CI 盲区**：`ui` 模块测试/主文件比仅 0.28、`video` 仅 0.33；CI 未执行 `scripts/check_lang_keys.py` 与 `pytest`（Python 分析器契约回归）。
   - **静态上下文耦合**：`BeatBlock.getContext()` 在全仓出现 42 处静态调用，增加单元测试隔离成本。

---

## 二、总体分期规划

```mermaid
flowchart LR
    P0["Phase 0\n止血与快速修复\n(缺陷/i18n/CI/卫生)"] --> P1["Phase 1\n渲染与引擎核心\n(大舞台/性能/BuildLayer)"]
    P1 --> P2["Phase 2\n时间轴与持久化\n(引用完整/交互拆解/Schema)"]
    P2 --> P3["Phase 3\n音频与Python分析\n(倍速/流式内存/诊断拆分)"]
    P3 --> P4["Phase 4\nSmart AutoMap与镜头VFX\n(编舞质量/镜头质感)"]
    P4 --> P5["Phase 5\n视频导出升级\n(Range UX/吞吐/Digest对齐)"]
    P5 --> P6["Phase 6\nUI编辑器与体验\n(异步文件框/Presenter瘦身)"]
    P6 --> P7["Phase 7\n工程护城河与生态\n(NullAway/弃用清理/联机协议)"]
```

| 阶段 | 主题 | 核心目标 | 优先级 | 预计周期 |
|---|---|---|---|---|
| **Phase 0** | 快速止血与仓库治理 | 修复已确认 P0 缺陷、补全 i18n、加固 CI、清理临时文件 | **P0** | 1–2 个迭代单元 |
| **Phase 1** | 引擎与世界渲染优化（`engine` / `client.render` / `selection`） | 解除 1024 方块渲染天花板、零分配渲染循环、拆解 `BuildLayerManager` | **P0/P1** | 2–3 个迭代单元 |
| **Phase 2** | 时间轴模型、编译器与持久化（`timeline`） | 补齐 VFX 引用追踪、拆解 `TimelineInteraction` 与 `StageObjectReferenceService`、演进 Schema v5 | **P1** | 2–3 个迭代单元 |
| **Phase 3** | 音频播放与 Python 分析管线（`audio` / `analyzer`） | 修复倍速播放同步、优化大音频/Stem 内存占用、拆分 `PythonEnvironmentDiagnostics` | **P1** | 2 个迭代单元 |
| **Phase 4** | Smart Auto Map、摄像机与 VFX（`automap` / `client.camera`） | 提升编舞审美决策质量、拆解 `ChoreographyPlanEditor`、打磨镜头与环境转场 | **P1/P2** | 2–3 个迭代单元 |
| **Phase 5** | 视频导出管线升级（`client.export` / `video`） | 落地 Range 模式选择、异步编码队列与 PBO 回读优化、补全视频导出测试 | **P1** | 1–2 个迭代单元 |
| **Phase 6** | ImGui 编辑器与交互体验（`ui` / `creator`） | 异步跨平台文件选择器、拆解 `EventPropertiesPresenter` / `QuickStartWizard`、提升 `ui` 测试覆盖 | **P1/P2** | 2–3 个迭代单元 |
| **Phase 7** | 静态分析、债务清零与长期演进（基础设施） | `@NullMarked` 覆盖率 ≥ 85%、清理 72 处 `@Deprecated`、收紧 SpotBugs 排除、探索多人服协议 | **P2** | 持续推进 |

---

## 三、逐模块详细优化完善清单

### 模块 0：快速止血与基础设施治理（Phase 0）

| 编号 | 优先级 | 现状与问题位置 | 优化方案 | 验收标准 | 工作量 |
|---|---|---|---|---|---|
| **M0-1** | **P0** | `StageObjectReferenceService.java:194-237` 未扫描 `GlobalEventPayload.ParticleBurst` 中的 `followSubjectKind / followSubjectRef` | 新增 `ReferenceType.GLOBAL_VFX_PARTICLE`，在 `find` / `findAllReferences` / `mutate` / `restore` 中完整支持扫描、重映射（merge）、清除（回退到固定锚点或 `ALL_STAGE_OBJECTS`）与 Undo 恢复 | 删除/合并被 ParticleBurst 引用的 StageObject 时正确触发引用拦截与清除/重映射；新增单元测试覆盖 | S |
| **M0-2** | **P0** | `AudioAnalysisAssetDetailControls.java:236,244,259` 用中文子串判断错误态；`EnvironmentSetupPresenter.java:130,202` 与 `MusicPlayer.java:255,270` 硬编码中文字符串 | 将返回类型改为结构化 `PresenterResult`（含 `success/error` 布尔位），消除基于文案子串的状态判断；所有用户可见提示统一走 `BBTexts.get(...)` 并同步 `zh_cn.json` / `en_us.json` | 切换英文语言环境所有错误高亮正常；`ui/` 与 `audio/` 非日志硬编码中文清零；`check_lang_keys.py` 通过 | S |
| **M0-3** | **P0** | 根目录跟踪了草稿文件 `_p2_extract.txt`；`.github/workflows/build.yml` 缺失 i18n 与 Python 契约测试，且使用 `macos-13` | 归档或移除 `_p2_extract.txt`；CI 增加 `python scripts/check_lang_keys.py` 与 `pytest src/test/python` 任务；将 `macos-13` 升级为 `macos-14` / `macos-15` | CI 全绿且在 PR 阶段自动拦截中英文键缺失与 `analyze.py` 契约破坏 | S |

---

### 模块 1：核心动画引擎与世界渲染（`engine` / `client.render` / `selection`）

| 编号 | 优先级 | 现状与问题位置 | 优化方案 | 验收标准 | 工作量 |
|---|---|---|---|---|---|
| **M1-1** | **P0** | `BeatBlockAnimatedBlocksRenderer.java:32-166` 硬编码 `MAX_DRAW_BLOCKS = 1024`，无视锥剔除与距离排序；每帧分配 `ArrayList`、`Random`、`Vec3d` 并对全量条目排序 | 1. 接入 Minecraft `Frustum` 视锥剔除（在模型查找前剔除不可见方块）<br>2. 将上限变为可配置预算（`PerformancePreferences`），超预算时优先渲染距相机近或变换幅度大的方块，并在 `PerformanceMonitorPanel` 显示截断告警<br>3. 复用线程本地/类级 `ArrayList<BlockModelPart>` 与 `Random`，`isRedundantWithWorldBlock` 改为纯标量坐标差值计算（零 `Vec3d` 分配） | 2,048+ 动画方块舞台帧率提升 ≥ 30%，单帧渲染路径 heap 分配下降 ≥ 70%；视锥外方块跳过 `drm.renderBlock`；补齐渲染裁剪与冗余判定单元测试 | M |
| **M1-2** | **P1** | `BuildLayerManager.java` 高达 1,079 行，身兼图层注册表、分组管理、选区协同、世界快照与绑定协调多职，且有 277 处调用点 | 按职责拆分为：`BuildLayerRegistry`（纯内存 CRUD 与索引）、`BuildLayerGroupCoordinator`（分组树操作）、`BuildLayerWorldSyncService`（隐藏/显示与快照回滚），`BuildLayerManager` 保留轻量门面以兼容 277 处调用方 | `BuildLayerManager` 降至 ≤ 450 行；现有 41 个 `engine` 测试与 Golden 回归 100% 通过 | M |
| **M1-3** | **P1** | `BlockInfluenceOrchestrator.java` 与 `BlockAnimationEngine.java` 保留多处 `@Deprecated` 直接写客户端世界重载，且每帧新建 `InfluenceFrame` 与临时 `HashSet` | 清理已废弃的 `tick(double, World)` 与 `applyControlMutations(World, List)`；优化高频每帧集合复用；针对半透明/发光外观覆盖评估批量渲染排序稳定性 | 渲染层与世界写入边界彻底收口至 `WorldMutationSink`；无客户端世界非法直写 | M |
| **M1-4** | **P2** | `selection` 模块（`BeatBlockSelectionManager.java` 587 行）测试比 0.42；大选区（10万+方块）在笔刷/魔棒/切片连续拖拽时主线程易卡顿 | 对魔棒连通搜索（BFS/FloodFill）与大框选增加可配置方块数上限与进度提示；利用已有 `SelectionVoxelGreedyMesher` 做增量脏块更新，减少拖拽期间全量重网格 | 选区拖拽帧时间稳定 < 4ms；补齐笔刷/魔棒/平面切片边界单测 | M |

---

### 模块 2：时间轴、编译器与工程持久化（`timeline`）

| 编号 | 优先级 | 现状与问题位置 | 优化方案 | 验收标准 | 工作量 |
|---|---|---|---|---|---|
| **M2-1** | **P1** | `TimelineInteraction.java`（887 行）集中了拖拽、框选、吸附、播放头擦洗、缩放、片段裁剪与右键上下文处理 | 按交互状态机拆分为独立 Handler：`ClipDragInteraction`、`MarqueeSelectInteraction`、`PlayheadScrubInteraction`、`SectionBoundaryInteraction`，由 `TimelineInteraction` 统一路由事件 | 单文件 ≤ 350 行；所有拖拽/吸附/Undo 交互单测通过，且新增边界状态机测试（如拖拽中失焦/按 Esc 取消） | M |
| **M2-2** | **P1** | `StageObjectReferenceService.java`（937 行）为超大静态类，扫描与修改逻辑高度重复 | 抽象 `StageObjectReferenceContributor` 策略接口（Animation / Binding / Plan / Config / Camera / GlobalVfx / AutoMapSettings 各一实现），服务类仅负责聚合编排与事务回滚 | 后续新增引用类型只需注册 Contributor，杜绝类似 VFX 遗漏；单文件 ≤ 300 行 | M |
| **M2-3** | **P1** | `TimelineCompiler.java`（619 行）与 `Timeline.java`（677 行）体积偏大；长工程反复微调参数时全量重编译开销上升 | 拆出 `StageEventCompiler`、`CameraTrackCompiler`、`GlobalTrackCompiler` 三个阶段子编译器；为 `CompiledTimelineSnapshot` 缓存机制补充脏轨道追踪或 `documentGeneration` 命中统计，方便性能面板观测 | 编译逻辑模块化、可读性提升；`GoldenProjectRegressionTest` 与 `CompiledProgramFingerprint` 完全一致 | M |
| **M2-4** | **P2** | `.osc` schemaVersion 4 中 `BuildLayer` 仍内嵌完整 `StageObject` 与方块列表，而独立 `StageObject` 位于顶层 `stageObjects[]`，存在双源语义割裂（见 `docs/project-format.md`） | 设计并演进 **schemaVersion 5**：确立顶层 `stageObjects[]` 为唯一实体真源，`buildLayers[]` 仅保存 `stageObjectId` 引用 + `capturedStates` / NBT 快照；提供 `CreatorSchemaV4ToV5Migration` 链式无损迁移与旧版 Golden 兼容回归 | 新保存 `.osc` 体积显著减小（消除重复方块数据）；v1→v5 全链路迁移与加载/保存指纹测试全绿 | L |

---

### 模块 3：音频子系统与 Python 分析器（`audio` / `analyzer`）

| 编号 | 优先级 | 现状与问题位置 | 优化方案 | 验收标准 | 工作量 |
|---|---|---|---|---|---|
| **M3-1** | **P0** | `MusicPlayer.setPlaybackSpeed()` 仅影响静默时钟，OpenAL / Stream / Clip 真实音频后端未应用倍速；导致 0.5x 慢放对拍与 2x 快审时音画彻底脱节 | 1. 在 `OpenAlMusicBackend` 通过 `AL10.AL_PITCH` 应用 `playbackSpeed`（含 `StemMixer` 多轨同步），并同步校正播放时钟读取<br>2. 在 `StreamMusicBackend` 支持倍速重采样或明确优先走 OpenAL 后端<br>3. 若需不变调慢放，规划后续可选时间拉伸（WSOLA/Phase Vocoder）或明确 UI 提示 | 0.5x / 0.75x / 1.5x / 2.0x 下音频与播放头、方块动作严格同步；补充 `MusicPlayerPlaybackSpeedTest` | M |
| **M3-2** | **P1** | `OpenAlMusicBackend` 与 `StemMixer` 将整首未压缩 PCM 同时保留在堆内 `byte[]` 与堆外 `DirectByteBuffer`，4 轨 Demucs 内存占用可达 400MB+ | 1. 为 `OpenAlMusicBackend` 引入环形缓冲流式播放（`alSourceQueueBuffers` + 4×64KB 缓冲块），避免整曲一次性分配堆外直内存<br>2. 对 `PreparedAudio` 缓存实施字节预算 LRU（如默认上限 128MB）并在切换工程/卸载音频时显式释放 DirectBuffer | 5 分钟曲目 4 轨 Stem 加载时 DirectMemory 峰值从 >400MB 降至 <32MB；Seek 响应延迟 < 30ms | L |
| **M3-3** | **P1** | `PythonEnvironmentDiagnostics.java`（825 行）与 `AudioAssetManager.java`（544 行）职责过重 | 拆分 `PythonEnvironmentDiagnostics` 为：`PythonExecutableLocator`、`PythonPackageProbe`、`FfmpegProbe`、`EnvironmentReportFormatter`；将 `AudioAssetManager` 的队列调度与持久化索引分离 | 各子模块独立可测；诊断面板启动检测非阻塞且结果缓存合理 | M |
| **M3-4** | **P2** | `analyze.py`（908 行）为单文件脚本，且缺少针对极端音频（超短音频 <1s、纯静音、高采样率 96kHz、非 ASCII 路径、损坏头）的完备异常与边界测试 | 将 `analyze.py` 内部模块化（保留单文件或清晰包结构以便 `AnalyzerInstaller` 解压校验）；补充 `pytest` 边界用例并接入 GitHub Actions | `pytest src/test/python` 覆盖静音、超短、变拍、非 ASCII 路径等场景并纳入 CI | M |

---

### 模块 4：Smart Auto Map、摄像机与 VFX（`automap` / `client.camera`）

| 编号 | 优先级 | 现状与问题位置 | 优化方案 | 验收标准 | 工作量 |
|---|---|---|---|---|---|
| **M4-1** | **P1** | `docs/creator-alpha-showcase.md` 明确冻结 `SpatialMotifId` 数量，当前重点是**编舞决策质量**（留白控制、重复惩罚、HeroScore 稀缺性、段落过渡连续性），尚缺自动化审美指标断言辅助人工评审 | 构建 **Choreography Quality Metrics 评估器**（量化留白占比、连续重复 motif 率、Hero 密度分布、能量曲线相关度、镜头最小停留时长），在 `CreatorAlphaShowcaseRegressionTest` 中作为软/硬门槛持续观测，并据此迭代 `ChoreographyBudgetEnforcer` 与 `PerformancePlanShaper` | Showcase 自动化质量报表可量化输出；人工评分表 7 项指标全面达标（节奏≥9、其余≥7–8） | L |
| **M4-2** | **P1** | `ChoreographyPlanEditor.java`（1,023 行）与 `ChoreographyPlanPersistence.java`（726 行）体积过大，段落编辑、语法短语、空间 motif 与序列化高度耦合 | 将 `ChoreographyPlanEditor` 拆分为 `SectionPlanMutator`、`PhraseOverrideEditor`、`SpatialMotifEditService`；将 `ChoreographyPlanPersistence` 按子结构拆出独立 Gson Codec | 单文件 ≤ 350 行；所有编舞编辑与持久化测试 100% 绿灯 | M |
| **M4-3** | **P2** | `TimelineCameraEvaluator.java`（586 行）与 `CameraCollisionAdjuster`：复杂路径段衔接处可能出现角速度突变或穿墙抖动，且 `TimelineCameraController` 缺少独立单元测试 | 1. 强化相邻 `CameraShot` 切镜/缓动过渡平滑性（四元数/最短角插值、避免 ±180° Yaw 翻转跳变）<br>2. 为 `CameraCollisionAdjuster` 增加平滑回退阻尼避免撞墙闪跳<br>3. 为 `TimelineCameraController` 提取与 `MinecraftClient` 解耦的状态机并补齐单元测试 | ±180° 跨越无反转抖动；碰撞避让无帧间跳变；`client.camera` 关键路径单测全覆盖 | M |
| **M4-4** | **P2** | `EnvironmentLightingRuntime` 仅提供柔和屏幕叠层，复杂演出对氛围对比（如夜间聚光、渐进过渡曲线）有更高诉求 | 校验 `EnvironmentLighting.transitionSeconds` 在 Runtime 与 Export 端渐变曲线一致性；确保 `GlobalVisualEffectOverlay` 与 `GlobalVisualEffectFrameCompositor` 在所有预设（Night / Storm / Warm Sunset / Concert Flash）下像素级一致 | `GlobalScreenEffectAppearanceParityTest` 覆盖所有 `EnvironmentPreset` 过渡中点帧 | S |

---

### 模块 5：视频导出管线（`client.export` / `video`）

| 编号 | 优先级 | 现状与问题位置 | 优化方案 | 验收标准 | 工作量 |
|---|---|---|---|---|---|
| **M5-1** | **P1** | `VideoExportDialog.java:192` 遗留文档化 P2：Range 仅支持手填 `start/end` 秒数；无目录选择按钮，无导出完成「打开文件夹」快捷操作 | 1. 实现 **Export Range 模式选择**：`Entire Timeline` / `Current Loop` / `Between Markers`（下拉选起止 Marker）/ `Custom Range`<br>2. 增加异步文件保存框（复用 M6-1）选择输出 `.mp4` 路径<br>3. 导出成功后提供「打开所在文件夹」按钮 | 高频「导出当前 Loop」与「两枚 Marker 间导出」1 键完成；半开区间 `[start, end)` 与帧时钟完全对齐；补全 `VideoExportPanelPresenter` 单测 | M |
| **M5-2** | **P1** | `VideoExportCoordinator.java`（677 行）在客户端渲染线程同步完成帧捕获、VFX CPU 合成与 ffmpeg pipe 写入，高分辨率 60fps 导出耗时长 | 1. 引入有界生产者-消费者编码队列（如容量 4–8 帧的 RGBA 缓冲池）：渲染线程仅负责读帧并入队，后台专用线程完成 `GlobalVisualEffectFrameCompositor` 合成与 `FfmpegVideoEncoder` 管道写入<br>2. 评估 OpenGL PBO（Pixel Buffer Object）双缓冲异步回读以降低 `glReadPixels` 管线停顿<br>3. 增加剩余时间（ETA）与实时导出速度（fps / x 实时倍率）显示 | 1080p 60fps 导出吞吐提升 ≥ 35%；内存占用受有界队列严格封顶；取消导出 1 秒内干净中止并清理临时文件 | L |
| **M5-3** | **P2** | `docs/video-export.md:62` 记录 P2：舞台世界 apply 仍通过 `Driver.prepareExportFrameFromSnapshot(program, time)` 间接 seek，未直接消费 `VideoExportFrameState.stageState()`；且 `video` 模块仅 2 个测试文件 | 让导出舞台状态应用直接对齐 `VideoExportFrameState` 权威产物，彻底消除双份状态解析风险；补充 `VideoExportService`、`VideoExportPresets`、`VideoExportAudioSource` 单元测试 | `VideoExportSyncRegressionTest` 零偏差；`video` 模块测试覆盖率 ≥ 75% | M |

---

### 模块 6：UI 编辑器与创作者体验（`ui` / `creator`）

| 编号 | 优先级 | 现状与问题位置 | 优化方案 | 验收标准 | 工作量 |
|---|---|---|---|---|---|
| **M6-1** | **P0** | `AudioFilePicker.java` 同步阻塞渲染线程打开 AWT/Swing 对话框（存在跨平台死锁与卡死风控）；工程打开/保存与视频导出缺少统一文件选择体验 | 重构为统一的 **异步非阻塞跨平台 `NativeFileDialogs` 服务**（优先调研 Minecraft 已自带的 LWJGL `tinyfd` / 后台线程 + 回调回客户端线程，彻底避免在主线程调用 `EventQueue.invokeAndWait`），并统一接入音频导入、`.osc` 打开/保存、视频导出路径选择 | 打开系统文件框时 Minecraft 渲染线程持续运行不卡死，macOS/Windows/Linux 三平台安全可用 | M |
| **M6-2** | **P1** | UI 巨型类聚集：`EventPropertiesPresenter` (1,283)、`QuickStartWizardPresenter` (963)、`LayerPanel` (706)、`AnimationPropertyEditor` (568)、`QuickStartWizardPanel` (561)、`MenuBarPanel` (540)；`MenuBarPanel` 构造函数竟有 **14 个参数** | 1. 拆分 `EventPropertiesPresenter` 为按对象类型专职的 Presenter：`AnimationEventPropertiesPresenter`、`CameraEventPropertiesPresenter`、`GlobalEventPropertiesPresenter`、`ClipTimingPropertiesPresenter`<br>2. 将 `MenuBarPanel` 的 12 个 `Runnable` 回调收拢为 `EditorNavigationCallbacks` 聚合接口<br>3. 拆分 `QuickStartWizardPresenter` 的步骤状态机与生成执行器 | 核心 UI Presenter 均控制在 ≤ 450 行；构造参数 ≤ 6 个；大幅降低跨面板修改回归风险 | L |
| **M6-3** | **P1** | `ui` 模块 145 个主文件仅 41 个测试（占比 0.28），`LayerPanel` / `EventPropertiesPresenter` 等高频编辑入口缺乏 Presenter 级回归保护 | 严格执行 MVP 分离（ImGui 仅做薄视图渲染，所有校验/状态/表单转换留在纯 Java Presenter），为高频 Presenter（`EventPropertiesPresenter` 拆分后各子模块、`VideoExportPanelPresenter`、`QuickStartWizardPresenter`、`MenuBarPresenter`、`EnvironmentSetupPresenter`）补齐单元测试 | `ui` 模块测试/主文件比提升至 ≥ 0.45，核心 Presenter 行覆盖率 ≥ 75% | M |
| **M6-4** | **P2** | 编辑器易用性打磨：长工程多轨编辑、高频操作流与新用户上手仍有提效空间 | 1. 补全并统一**全局快捷键速查表**（帮助菜单可查看，支持基础键位冲突检测）<br>2. 为时间线补充**波形/节拍缩放平滑度优化**与**空工程/错误诊断一键跳转修复**（点击 Validator 告警直接定位并选中对应轨道与事件）<br>3. 检查撤销历史面板（`UndoHistoryPanel`）中所有复合命令（AutoMap、预设应用、删除图层、烘焙 STEP）均具备清晰可本地化名称 | Validator 告警支持一键聚焦定位；所有用户编辑操作 100% 可单步 Undo/Redo 且名称准确 | M |

---

### 模块 7：静态分析、技术债务清零与长期架构（基础设施与演进）

| 编号 | 优先级 | 现状与问题位置 | 优化方案 | 验收标准 | 工作量 |
|---|---|---|---|---|---|
| **M7-1** | **P1** | NullAway 仅覆盖 15 / 85 个包（17.6%）；`config/spotbugs/exclude.xml` 长达 507 行，存在包级 `NP_NULL_ON_SOME_PATH_FROM_RETURN_VALUE` 与 `client.*` 并发告警屏蔽 | 分批为剩余 70 个包添加 `package-info.java` + `@NullMarked`（顺序：`engine` → `timeline.playback/project` → `audio` → `automap` → `client` → `ui`），同步消除显式空指针隐患；逐条审视并收紧 `exclude.xml` 中宽泛的包级 `NP_*` / `AT_*` 排除规则 | `@NullMarked` 包覆盖率 ≥ 85%（核心后端 100%）；`./gradlew compileJava -PenableNullaway=true` 与 `spotbugsCheck` 保持 0 缺陷 | L |
| **M7-2** | **P1** | `src/main` 存在 **72 处 `@Deprecated`** 遗留类/方法；`BeatBlock.getContext()` 在全仓有 42 处静态单例直调 | 1. 盘点 72 处 `@Deprecated`：仅保留 `.osc` 反序列化必须的旧数据迁移兼容层，其余内部已替换方法（如 `AnimationPlayer`、`BuildSequencer` 旧 tick、`CameraPlanningContext`、`BPMDetector` 旧方法、`QuickStartGenerateCommand` 等）迁移调用方后分批移除<br>2. 将非入口类中的 `BeatBlock.getContext()` 逐步改为构造函数/工厂注入 `BeatBlockContext` | 内部 `@Deprecated` 数量下降 ≥ 70%；核心服务静态上下文耦合清零 | M |
| **M7-3** | **P2** | 文档与代码持续对齐：部分 README 描述滞后（如 README 快速上手仍写「填写本地 WAV 绝对路径」，而项目已有 `AudioFilePicker`），历史统计数据需刷新 | 随各模块优化同步更新 `README.md` 与 `docs/*.md`；在 CI 或构建脚本中增加文档死链检查 | 所有用户文档与最新 UI/功能 100% 一致，无过时操作说明 | S |
| **M7-4** | **P2（远期 1.1+）** | `BeatBlockAuthoritativeWorldMutator` 仅支持单人整合服，专用多人服务器无法同步演出方块变更与相机演出 | 设计 `WorldMutationTransport` 抽象与基于 Fabric Networking API 的 C2S/S2C 同步协议（含权限校验、批量块变更压缩与客户端状态回滚），使 BeatBlock 支持小型协作建造/多人观演服务器 | 专用服客户端可安全触发/观看经服务端授权的演出回放，单人模式零性能回退 | XL |

---

## 四、推荐逐模块推进节奏与每步门禁

接下来我们将按 **「单模块闭环、小步快跑、每步过门禁」** 的方式逐个推进：

### 推荐执行顺序

1. **第 1 站：Phase 0（M0-1 + M0-2 + M0-3）** — 先花最小成本修掉 VFX 悬空引用 Bug、i18n 判定 Bug、CI 盲区与仓库临时文件，立即可见收益。
2. **第 2 站：核心渲染与引擎（M1-1 → M1-2 → M1-3）** — 优化大舞台 1024 方块渲染瓶颈并拆解 `BuildLayerManager`。
3. **第 3 站：音频与倍速同步（M3-1 → M3-2 → M3-3）** — 修复倍速音画同步与大音频/Stem 内存占用。
4. **第 4 站：时间轴与引用架构（M2-1 → M2-2 → M2-3）** — 拆解交互与引用服务，重构编译器子模块。
5. **第 5 站：视频导出升级（M5-1 → M5-2 → M5-3）** — 补齐创作者最高频的 Range 模式与异步编码吞吐优化。
6. **第 6 站：UI 体验与 Presenter 瘦身（M6-1 → M6-2 → M6-3 → M6-4）** — 异步文件选择器与巨型 UI 类拆解。
7. **第 7 站：AutoMap 编舞质量与镜头打磨（M4-1 → M4-2 → M4-3 → M4-4）** — 冲刺 Creator Alpha Showcase 审美满分。
8. **第 8 站：Schema v5、NullAway 全面覆盖与技术债务清零（M2-4 + M7-1 + M7-2 + M7-3）** — 达成 Release 1.0 级代码品质。

### 每个模块完成前的标准验收门禁（Definition of Done）

```bash
# 1. 编译 + 单元测试 + SpotBugs 基线检查 + 嵌套依赖校验
./gradlew check

# 2. NullAway 空安全编译检查
./gradlew compileJava -PenableNullaway=true

# 3. 国际化键一致性校验
python scripts/check_lang_keys.py

# 4. Python 分析器契约测试（涉及 audio/analyzer 时必跑）
pytest src/test/python
```

---

## 五、进度追踪看板

| 编号 | 模块任务 | 状态 | 备注 |
|---|---|---|---|
| M0-1 | `StageObjectReferenceService` 补齐 VFX `ParticleBurst` 引用 | `[x]` 已完成 | P0；新增 `GLOBAL_VFX_PARTICLE` + `GlobalEventPatch` + UI 标签 + 单测 |
| M0-2 | 消除硬编码中文错误判定与未国际化提示 | `[x]` 已完成 | P0；结构化 `ReanalyzeResult`/`PresenterResult` + `EnvironmentSetup`/`MusicPlayer` 全量 i18n |
| M0-3 | 清理 `_p2_extract.txt` 与加固 CI（i18n + py_compile + macOS-14） | `[x]` 已完成 | P0；已删草稿、升级 `macos-14`、CI 接入 `check_lang_keys.py` 与 `py_compile` |
| M1-1 | `BeatBlockAnimatedBlocksRenderer` 视锥剔除、零分配与预算优化 | `[x]` 已完成 | P0；新增 `AnimatedBlockRenderPlanner`、可配置预算(256–16384)、性能面板截断告警与单测 |
| M1-2 | 拆解 `BuildLayerManager`（1,178 → 526 LOC） | `[x]` 已完成 | P1；拆出 `BuildLayerSelectionState` / `BuildLayerGroupCoordinator` / `BuildLayerWorldSyncService`，零破坏兼容 |
| M1-3 | 清理引擎旧直写 API 与高频帧对象复用 | `[x]` 已完成 | P1；移除两处不安全客户端世界直写重载；`BlockInfluenceOrchestrator` 零分配空闲快路径 + 复写集合 |
| M1-4 | `selection` 大选区性能与测试补强 | `[x]` 已完成 | P2；新增 `SelectionGreedyMeshCache`（128 位指纹缓存消除每帧重建 + 稀疏大包围盒 OOM 防护）并接入 `SelectionVoxelGreedyMesher`；修复 `BeatBlockSelectionManager.mergeBlockListIntoSelection` 未按 `maxBlocks` 封顶的隐患；新增 `SelectionGreedyMeshCacheTest` 与 `SelectionBoundarySafetyTest`（77 项全绿） |
| M2-1 | 拆解 `TimelineInteraction`（962 → 315 LOC）交互状态机 | `[x]` 已完成 | P1；拆出 `PlayheadScrubInteraction` / `SectionBoundaryInteraction` / `TimelineContentInteraction`，消除标尺重复逻辑并补齐段落边界 Esc/失焦撤销恢复与状态机单测 |
| M2-2 | 插件化重构 `StageObjectReferenceService`（1,088 → 306 LOC） | `[x]` 已完成 | P1；新增 `@NullMarked` `timeline.reference` 包与 7 个 `StageObjectReferenceContributor` 实现，单测强校验全部 `ReferenceType` 一一归属 |
| M2-3 | 拆分 `TimelineCompiler`（658 → 226 LOC）子编译器与编译缓存指标 | `[x]` 已完成 | P1；拆出 `StageEventCompiler` / `CameraTrackCompiler` / `GlobalTrackCompiler` + `TimelineCompileStats`，修复预览反向擦洗重复编译并接入性能面板展示 |
| M2-4 | `.osc` Schema v5 统一 `StageObject` 真源与迁移 | `[x]` 已完成 | P2；升级 `OscSchemaVersions.CURRENT = 5`，新增 `CreatorSchemaV4ToV5Migration` 与完整 legacy→v5 链式迁移；顶层 `stageObjects[]` 统一存储全部舞台对象，`buildLayers[]` 仅保存 `stageObjectId` 引用 + `capturedStates`，233 项持久化和全套 Golden 回归全绿 |
| M3-1 | 修复 `MusicPlayer` / `StemMixer` 倍速播放音画同步 | `[x]` 已完成 | P0；新增 `PcmSpeedResampler`、OpenAL `AL_PITCH`、Clip 热迁移、`StemMixer`/`PlaybackSession` 倍速传播与单测 |
| M3-2 | OpenAL 流式环形缓冲与 PCM 内存预算控制 | `[x]` 已完成 | P1；新增 `OpenAlRingStream`（4×64 KB 环形块 + `MemoryUtil.memFree` 确定性释放）全量接入 `OpenAlMusicBackend`/`StemMixer`（4 轨 DirectMemory 峰值降至 ~1.3 MB）；`AudioPreparationService` 收紧为 128 MB LRU 预算并支持 `clearCache()` |
| M3-3 | 拆分 `PythonEnvironmentDiagnostics`（911 → 384 LOC）与 `AudioAssetManager`（624 → 295 LOC） | `[x]` 已完成 | P1；拆出 `PythonExecutableLocator`/`PythonPackageProbe`/`FfmpegProbe`/`EnvironmentReportFormatter` 与 `AudioAssetQueueCoordinator`/`AudioAssetStepMapper`/`AudioAssetPathNormalizer` 及子模块单测 |
| M3-4 | `analyze.py` 极端音频边界测试与结构清理 | `[x]` 已完成 | P2；加固 `analyze.py` 静音/超短(<10ms)/空节拍/NumPy2 BPM/96kHz/损坏头防护；新增 `src/test/python/test_analyze_contract.py`（6 项契约测试）并接入 GitHub Actions CI |
| M4-1 | 编舞质量量化评估器与 Showcase 审美回归提升 | `[x]` 已完成 | P1；新增 `ChoreographyQualityEvaluator`（留白占比/连续 Motif 重复率/Hero 稀缺度/能量加权密度相关度/镜头最短停留时长 + 0–100 综合评分与阈值门禁），已接入 `CreatorAlphaShowcaseRegressionTest` 与 `ChoreographyQualityEvaluatorTest` |
| M4-2 | 拆解 `ChoreographyPlanEditor`（1,105 → 245 LOC）与 `ChoreographyPlanPersistence`（771 → 142 LOC） | `[x]` 已完成 | P1；拆出 `SectionPlanMutator`/`PhraseOverrideEditor`/`SpatialMotifEditService` 与 `MusicalStructureJsonCodec`/`ChoreographyPhrasesJsonCodec`，零破坏兼容，`automap.*` + `timeline.project.*` 全绿 |
| M4-3 | 摄像机过渡平滑性、防抖与控制器单测 | `[x]` 已完成 | P2；`TimelineCameraEvaluator` 规范化 ±180° 最短角并修复 `timeSeconds == clipStart` 首帧闪跳；`CameraCollisionAdjuster` 引入非对称指数阻尼平滑避障；`TimelineCameraController` 抽离 `CameraTargetSink` 并新增 3 套单测（25 项全绿） |
| M4-4 | 环境光照与预设在 Runtime / Export 过渡一致性 | `[x]` 已完成 | P2；将 `EnvironmentLighting` 与 `transitionSeconds` 平滑曲线收口至共享 `GlobalScreenEffectAppearance`，同步接入 `GlobalVisualEffectOverlay`、`ExportVfxState` 与 `GlobalVisualEffectFrameCompositor`，`GlobalScreenEffectAppearanceParityTest` 覆盖全部 5 套 `EnvironmentPreset` 过渡中点与稳态像素级一致 |
| M5-1 | 视频导出 Range 模式（Entire/Loop/Markers/Custom）与文件夹快捷操作 | `[x]` 已完成 | P1；新增 `VideoExportRangeMode`/`VideoExportRangeResolver`、导出浏览按钮与完成打开目录 |
| M5-2 | 导出有界异步编码队列、PBO 评估与 ETA/fps 展示 | `[x]` 已完成 | P1；新增 `AsyncVideoFramePipeline`（有界队列 4 帧封顶 + 后台 VFX 合成/pipe 写入 + 快速取消）与 `ExportThroughputTracker`（实时 fps / ETA 显示） |
| M5-3 | 导出舞台状态直连 `VideoExportFrameState` 与 `video` 单测补全 | `[x]` 已完成 | P2；新增 `ExportStageStateApplier`（复用 `ResolvedStageState` 零二次解析 + digest 对齐核验）、`prepareExportFrameFromState` 及 `video` 全套单测（5/8 测试文件覆盖核心类） |
| M6-1 | 统一异步非阻塞跨平台文件选择器 | `[x]` 已完成 | P0；新增 `NativeFileDialogs`（LWJGL `tinyfd` + 后台线程 + 单飞互斥），全量接入音频/工程/导出 |
| M6-2 | 拆解 `EventPropertiesPresenter`（1,369 → 334 LOC）/ `QuickStartWizardPresenter`（1,079 → 616 LOC）/ `MenuBarPanel` | `[x]` 已完成 | P1；拆出 `EditorNavigationCallbacks`（13 参构造降至 2 参）、5 个属性子 Presenter（`EventPropertiesCommitter`/`Global`/`ClipTiming`/`Camera`/`Animation`）与 `QuickStartGenerationExecutor`，零破坏兼容 |
| M6-3 | 提升 `ui` 模块 Presenter 单元测试覆盖率（0.28 → **0.451**） | `[x]` 已完成 | P1；新增 27 个单测文件（`ui` 测试文件 42 → 69 / 153 主文件，403 项 UI 用例全绿），全面覆盖未测 Presenter、M6-2 拆分出的 5 个属性子 Presenter / `QuickStartGenerationExecutor` / `EditorNavigationCallbacks` 及偏好/快捷键/Toast/性能监控/模板存储/属性适配器 |
| M6-4 | Validator 一键跳转定位、快捷键总览与 Undo 文案审计 | `[x]` 已完成 | P2；`PerformanceCheckController`/`TimelineTransportPresenter` 升级为全轨道事件/片段/轨道联动定位选中；帮助菜单新增「快捷键总览」弹窗（`ShortcutOverviewBuilder` + 冲突高亮 + 跳转偏好）；补全 `CommandDescriptions` 7 类缺失命令与 `CompositeCommand` 自定义标签，新增 3 套单测 |
| M7-1 | 扩展 `@NullMarked`（17.6% → **86.0%**）并收紧 SpotBugs `exclude.xml` | `[x]` 已完成 | P1；`@NullMarked` 覆盖扩展至 **74 / 86 包（86.0% ≥ 85%）**，补齐全部 `@Nullable` 注解与空保护后 `compileJava -PenableNullaway=true` 0 报错；永久移除 `config/spotbugs/exclude.xml` 中 `timeline.interaction`（`URF_UNREAD_FIELD`）、`audio.python.*` 与 `automap.choreography(\.grammar)?` 3 条包级豁免规则并修复暴露出的 10 处空安全/冗余判空问题，`spotbugsCheck` 维持 `0 bugs / 0 new` |
| M7-2 | 清理 `@Deprecated` 债务与削减静态 `BeatBlock.getContext()` 耦合 | `[x]` 已完成 | P1；移除 23 处内部死/旧 `@Deprecated` 类与方法（全仓 `@Deprecated` 由路线图基线 72 处降至 **12 处，下降 83.3%**，仅保留 `.osc` 反序列化兼容与必要回退）；新增零异常 `BeatBlock.getContextOrNull()`，为 `GlobalPropertyEditor` 注入 `Supplier<BeatBlockContext>`，消除 `automap.*` / `timeline.*` / `ui.presenter` / `ui.properties.editors` 全部裸 `BeatBlock.getContext()` 与异常控制流（42 → **18**） |
| M7-3 | 同步更新 README 与 `docs/` 文档 | `[x]` 已完成 | P2；同步更新 `README.md`、`docs/project-format.md`（Schema v5 与 `CreatorSchemaV4ToV5Migration`）与 `docs/automap.md`（`SmartAutoMapEngine` 路径与 `ChoreographyQualityEvaluator`）；新增 `scripts/check_docs_links.py` 校验 17 份活跃 Markdown 文档相对路径与标题锚点（0 死链）并接入 `.github/workflows/build.yml` CI |
| M7-4 | 专用多人服务器网络同步协议（1.1+ 规划） | `[x]` 已完成 | P2；新增 `@NullMarked` 包 `com.beatblock.network`：`WorldMutationTransport` 抽象与 `WorldMutationTransportRegistry`（单人走本地集成服务端零开销快路径，接入 `BeatBlockAuthoritativeWorldMutator.currentTransportMode()`）、`WorldMutationBatchCodec`（调色板去重 + ZigZag VarInt 锚点差值 + 自适应 GZIP + 256 KB 解压炸弹防护）、`ServerMutationPermissionPolicy`（OP/创造模式/单批/单会话/速率滑动窗口校验）与 `ServerMutationSessionHandler`（单调 `batchId` 防重放、first-write-wins 原始快照与断线自动回滚）；新增 `docs/multiplayer-sync-protocol.md` 与 2 套单测全绿 |
