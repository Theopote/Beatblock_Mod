# BeatBlock 项目代码审查报告

- 审查日期：2026-11-29
- 修复复核日期：2026-11-30
- 审查分支：`master`
- 审查基线提交：`6508887`（修复保留为工作区变更，未创建提交）
- 基线规模：864 个主 Java 文件、423 个测试 Java 文件；主代码约 107,528 行，测试约 40,788 行
- 修复后规模：874 个主 Java 文件、437 个测试 Java 文件；主代码约 111,802 行，测试约 43,986 行
- 审查方式：源码静态审查、调用链核验、Gradle 测试与静态门禁、新构建 JAR 内容检查
- 原始审查结论：**当时 `master` 不建议直接作为 1.0.0 发布候选。**
- 修复后结论：**原始 P0/P1 已处置，自动发布门禁全绿；完成交互式 Minecraft 验收后可进入 1.0.0 发布候选。** 原始发现、证据与建议保留在第 1–10 节作为审查记录。

## 1. 执行摘要

BeatBlock 的架构基础较好：播放器已经消费不可变编译快照，STEP 在编译期冻结，正式播放拒绝 unresolved STEP，音频参考轨、权威时间轴和播放器之间具有清晰的分层。构建侧还具备 Gradle Wrapper 校验、依赖锁、严格依赖校验、多 OS/JDK CI、NullAway、SpotBugs 和 JaCoCo 等基础设施。

但当前版本存在几类发布阻断问题：

1. **不可信工程可导致文件覆盖和世界破坏。** 普通 Save 会信任工程内嵌的 `projectPath`；打开工程会把隐藏图层坐标直接写成空气；BUILD 世界修改没有完整回滚。
2. **数据完整性保护不完整。** 隐藏容器只保存 `BlockState`，会丢 NBT；未加载区块的恢复会被跳过并丢失；工程切换不会恢复旧隐藏图层。
3. **核心播放仍有正确性缺口。** 非 ANIMATE 动作绕过冻结目标；非零播放头启动会补发历史瞬态事件；Smart AutoMap 的 BUILD 编译入口恒常跳过。
4. **发布合规不完整。** JAR 中字体和多个嵌套依赖缺少许可全文/通知；Python 环境与模型下载缺少版本和摘要约束。
5. **质量门禁当前为红。** `test` 9 项失败，SpotBugs 新增 45 个 fingerprint，NullAway 9 个错误；其中一个普通测试还会改写版本控制中的 Golden Project 资源。

本报告共记录 **6 项 P0、17 项 P1、15 项 P2**。P0 是发布/数据安全阻断项，P1 是重要功能、安全或健壮性问题，P2 是可维护性、性能与工程卫生问题。

## 2. 审查基线与实测结果

### 2.1 自动化门禁

| 检查 | 结果 | 关键数据 |
|---|---|---|
| `./gradlew test` | 失败 | 410 个测试类，1720 tests，9 failures，0 errors，0 skipped |
| `./gradlew jacocoTestReport -x test` | 成功 | Instruction 52.83%，Branch 38.65%，Line 52.28%，Complexity 34.43%，Method 65.78%，Class 82.27% |
| `./gradlew spotbugsCheck` | 失败 | 143 unique fingerprints，baseline 99，新增 45；153 bug instances，其中 priority 1 为 2 |
| `./gradlew compileJava -PenableNullaway=true` | 失败 | 9 个错误 |
| `./gradlew remapJar` | 成功 | 53 秒；JAR 21,877,431 bytes，1463 entries |
| 语言 key 检查 | 通过 | zh_cn/en_us 各 2000 keys，0 duplicate，0 missing |
| Python 源码 AST 检查 | 通过 | `analyze.py` 语法有效 |
| `git diff --check` | 通过 | 审查前无 tracked diff |

说明：本地 JDK 为 25，项目目标字节码为 Java 21。NullAway 结果是在本地 JDK 25 下得到；CI 使用相同命令，但仍应在 CI 的 JDK 21 环境复核。

### 2.2 测试失败分类

9 项失败主要属于测试与产品契约漂移，不宜全部解释为业务逻辑回归：

- **Creator 视图锁定轨测试漂移（3 项）**
  - `TimelineEditCommandsRegressionTest.java:280-304`：`cutSkipsLockedTrackContentInClipboard()`
  - `TimelineEditCommandsRegressionTest.java:424-440`：`duplicateSkipsLockedTrackContent()`
  - `TimelineEventDragHandlerTest.java:45-64`
  - `UiPreferences.java:39` 默认开启 Creator 视图；`TimelineInteractiveTrackSlots.java:31-34` 将 `ANIMATION_AUTO` 映射到 `ROW_ANIM_BLOCK`，测试仍按经典视图锁 `ROW_ANIM_AUTO`。
- **行标签测试漂移（4 项）**
  - `TimelineRowLabelResolverTest.java:35-68` 预期中文经典标签，实际为 Creator 分组 key。
  - `CreatorTimelineProjection.java:144-158` 在 Creator 模式优先返回分组标签。
  - `BBTexts.java:14-19` 直接调用 Minecraft I18n，单测未初始化时可能返回 key。
- **Schema 契约漂移（1 项）**
  - `OscSchemaVersions.java:20` 当前为 4。
  - `OscProjectMigrationTest.java:86-99` 仍断言 schema 3 原样通过。
- **属性页签测试漂移（1 项）**
  - `EventPropertySectionRegistryTest.java:28-38` 预期 BASIC 至少 4 项，实际 3 项。
  - `EventPropertySectionRegistry.java:26-41` 将 Binding 归 ADVANCED、Vfx 归 SPATIAL。

### 2.3 SpotBugs 与 NullAway

SpotBugs 新增类型分布：

- `USO_UNSAFE_METHOD_SYNCHRONIZATION` 16
- `EI_EXPOSE_REP2` 8
- `NP_NULL_ON_SOME_PATH_FROM_RETURN_VALUE` 7
- `EI_EXPOSE_REP` 4
- `AT_STALE_THREAD_WRITE_OF_PRIMITIVE` 2
- `MS_MUTABLE_ARRAY` 2
- 其他类型各 1–2

虽然当前 phase 为 `creator-alpha`，143/180 仍低于上限，但新增 45 已明显削弱门禁效果，不能仅用“未超 cap”作为发布依据。

NullAway 错误位置：

- `BeatmapFeatureTimelineAdapter.java:80`
- `MusicAnalysisAssetResolver.java:37`
- `ProjectSessionController.java:85`
- `OscProjectStore.java:218`
- `BuildProgressDigest.java:97`
- `StageStateResolver.java:69,121`
- `TimelineCompiler.java:300`

`.github/workflows/build.yml` 已包含独立 NullAway job，因此这不是仅在本地成立的检查。

## 3. 做得较好的方面

1. **播放快照边界方向正确。** `CompiledTimelineSnapshot`、`CompiledStageEvent`、`CompiledStageTarget` 将编辑模型与播放模型分离；`PlaybackEngine.load()` 调用 `TimelineCompiler.requireNoUnresolvedStep()`。
2. **导出复用冻结程序。** `VideoExportCoordinator` 在 preflight 快照仍新鲜时复用同一程序，避免边导出边受实时编辑影响。
3. **输出写入具有基础原子性。** 工程保存和视频导出使用临时文件后替换，失败时会清理临时输出。
4. **构建与供应链基础较完善。** Wrapper SHA-256、依赖锁、严格依赖校验、多 OS/JDK CI 均已存在。
5. **测试数量与契约覆盖面较大。** 423 个测试类、1720 个测试，覆盖编译、迁移、回放、导出、自动映射等多个领域。
6. **未发现明显的硬编码密钥、`ObjectInputStream`/pickle 使用、直接 shell 拼接或 Zip Slip。** Python 子进程使用参数列表。
7. **未发现 `@Disabled` 测试。** 语言 key 两份资源完全对齐。

## 4. P0：发布与数据安全阻断项

### P0-01 不可信 `projectPath` 可导致任意文件覆盖

**证据**

- `src/main/java/com/beatblock/timeline/project/OscProjectStore.java:170,195` 从工程读取并写回 `projectPath`。
- `src/main/java/com/beatblock/timeline/project/ProjectSessionController.java:108-128` 默认保存路径优先取 Timeline metadata。
- `src/main/java/com/beatblock/timeline/project/ProjectSessionController.java:134-153` 普通 Save 直接调用 `saveAs(path)`，没有与实际打开路径绑定或信任确认。

**影响**

打开第三方 `.osc` 后，仅执行一次普通 Save，就可能覆盖工程内嵌路径指向的任意可写文件。这是本地文件写入攻击，不需要远程服务。

**建议**

- 将“实际打开路径”保存在会话状态中，不信任工程 metadata。
- 普通 Save 只允许写入当前会话已确认的路径。
- 工程内嵌路径与会话路径不一致时，强制 Save As 或明确确认。
- 校验 canonical/real path、扩展名和目标类型，避免目录、链接和特殊文件。

### P0-02 打开工程可对世界执行无范围限制的隐藏写入

**证据**

- `src/main/java/com/beatblock/timeline/project/ProjectSessionController.java:226-231` 打开成功后自动调用 `applyPersistedWorldState`。
- `src/main/java/com/beatblock/engine/layer/BuildLayerManager.java:767-808` 对 `FREE_HIDDEN`/`BOUND_TO_TRACK` 中任意已加载区块坐标写入 AIR。

**影响**

恶意工程可通过隐藏图层坐标，把玩家当前世界中任意已加载区块的非空气方块删除。没有维度、区域、数量或用户确认约束。即使是合法工程，跨维度或错误坐标也可能造成大范围破坏。

**建议**

- 打开工程时默认只加载定义，不自动写世界。
- 应用前展示受影响维度、区块、方块数量和区域预览。
- 设置数量上限、允许区域和维度绑定；拒绝异常坐标。
- 对权威世界写入采用可等待、可回滚的事务。

### P0-03 BUILD 世界修改没有进入回滚快照

**证据**

- `src/main/java/com/beatblock/client/StageEventDispatcher.java:74-84` BUILD 分支 schedule 后直接返回，绕过 `107-113` 的原状捕获。
- `src/main/java/com/beatblock/engine/BuildSequencer.java:255-264` BUILD mutation 进入统一 influence frame。
- `src/main/java/com/beatblock/client/BeatBlockClientDriver.java:629-666` 快照捕获/恢复主要覆盖 PLACE/CLEAR。
- `src/main/java/com/beatblock/client/BeatBlockAuthoritativeWorldMutator.java:165-173` 未加载区块直接跳过，不保留 pending。

**影响**

停止、回退、热重载或导出结束后，BUILD 方块可能残留；未加载区块随后被加载时，原世界状态已无法恢复。

**建议**

建立统一世界 mutation journal，覆盖 ANIMATE/BUILD/PLACE/CLEAR：

- 记录坐标、from/to、世界维度、必要的 BlockEntity NBT。
- 未加载区块保留 pending，加载后继续处理。
- 恢复完成前不得清空 journal。
- 增加 stop/seek/loop/hot-reload/export 的世界回滚测试。

### P0-04 隐藏容器丢 NBT，工程切换不恢复旧隐藏图层

**证据**

- `src/main/java/com/beatblock/engine/layer/BuildLayerManager.java:469-505` 只保存/恢复 `BlockState`。
- 隐藏时写 AIR 会销毁方块实体，show 时无法恢复箱子等容器内容。
- `src/main/java/com/beatblock/engine/layer/BuildLayerManager.java:549-553,718-734` purge/dissolve 不恢复隐藏方块。
- `src/main/java/com/beatblock/timeline/project/ProjectRuntimeResetService.java:39-74` 只做播放和表现层清理，没有旧图层世界恢复 barrier。

**影响**

正常隐藏/显示容器会丢物品和自定义 NBT；切换工程后，旧工程的隐藏位置可能永久保持空气，且新工程立即覆盖同一坐标时难以恢复。

**建议**

- 隐藏前保存完整 BlockEntity snapshot/NBT，或改为不删除方块的渲染隐藏。
- 工程切换必须先恢复旧世界状态并等待完成，再提交新工程。
- 将恢复也纳入统一可回滚事务，而不是仅保存 BlockState。

### P0-05 字体与嵌套依赖缺少分发许可

**证据**

新 `build/libs/beatblock-1.0.0.jar` 中：

- `BeatBlock.ttf`：121,400 bytes，无明确版权/许可来源。
- `NotoSansSC-Regular.ttf`：13,366,032 bytes，元数据为 SIL OFL 1.1，但仓库无 OFL 全文。
- `SimHei.ttf`：9,751,960 bytes，元数据含 `All rights reserved`，未发现分发许可。
- 根 `LICENSE` 只覆盖项目 MIT。
- `gson-2.10.1.jar`、`jlayer-1.0.1.4.jar`、`jspecify-1.0.0.jar`、`mp3spi-1.9.5-1.jar`、`tritonus-share-0.3.7-2.jar` 无 license/notice 条目。
- `build.gradle:125-153` 的 `verifyBundledDependencies` 只检查依赖存在，不检查许可。

**影响**

1.0.0 公开发布存在明确合规风险，尤其是 SimHei 和来源不明的 BeatBlock.ttf。

**建议**

- 移除或替换无授权字体；为保留字体补齐 OFL/授权文本和通知。
- 为所有嵌套 JAR 生成 third-party notices。
- 在 `verifyBundledDependencies` 中增加许可条目检查。
- 发布 CI 增加 JAR 内容白名单/黑名单检查。

### P0-06 当前质量门禁为红

**证据**

- `test`：9 failures。
- `spotbugsCheck`：新增 45 fingerprints。
- `compileJava -PenableNullaway=true`：9 errors。
- `GoldenProjectResourceGeneratorTest.java:28-44` 是普通 `@Test`，会写入版本控制中的 `src/test/resources/projects`。

**影响**

当前 `./gradlew build` 无法形成可信的绿色发布基线。Golden 测试还会污染工作区，本次审查运行后曾改写 8 个 `.osc`，需精确 restore 才能恢复。

**建议**

- 先修复或明确迁移失败契约，再让三条门禁通过。
- 不要仅通过扩大 baseline/cap 掩盖新增问题。
- Golden 生成器改用 `@TempDir`，测试只比较生成结果，不写 tracked resources。

## 5. P1：重要功能、安全与健壮性问题

### P1-01 音频与 stem 路径缺少目录和网络安全边界

**证据**

- `src/main/java/com/beatblock/timeline/project/ProjectSessionController.java:224,270-295` 自动加载工程音频；`isLoadableLocalAudioPath` 只过滤 `://` scheme。
- `src/main/java/com/beatblock/audio/WavDecoder.java:28-39` 使用 `Paths.get`/`AudioSystem` 读取路径。
- `src/main/java/com/beatblock/timeline/rendering/TimelineRenderer.java:389-403` 对 `meta.stems` 使用 `beatmapDir.resolve(relativePath).normalize()`，没有 `startsWith(beatmapDir)` 检查。

**影响**

UNC 路径可在 Windows 上触发网络认证；绝对路径和 `../` stem 可越界读取本地音频；符号链接/junction 可绕过词法 normalize。

**建议**

使用 real path 校验目录 containment，拒绝 UNC/SMB 和未授权 scheme；音频/stem 加载采用允许根目录与显式用户确认。

### P1-02 JSON 与 Python 子进程缺少资源上限

**证据**

- `src/main/java/com/beatblock/timeline/project/OscProjectStore.java:139-150` 全量 `readString` 和深拷贝，无大小/深度/数量限制。
- `src/main/java/com/beatblock/audio/beatmap/BeatmapReader.java:48,135-189` 全量读取并按数组大小预分配。
- `src/main/java/com/beatblock/audio/python/PythonAudioAnalyzer.java:213-225` 只有取消轮询，无总体超时。
- `src/main/java/com/beatblock/audio/process/ProcessIo.java:56-60` 输出 StringBuilder 无字节上限。

**影响**

恶意或损坏工程可造成内存耗尽、深递归、长时间 CPU 占用或子进程输出爆炸。

**建议**

增加文件大小、JSON 深度、集合数量、单行/总输出字节和分析总时长限制；优先流式解析；取消时终止进程树。

### P1-03 视频导出 finalizer 使用共享可变字段，存在取消/重开竞态

**证据**

- `src/main/java/com/beatblock/client/export/VideoExportCoordinator.java:40-54` 使用共享可变单例字段。
- `src/main/java/com/beatblock/client/export/VideoExportCoordinator.java:254-276` 后台线程直接读取 `encoder`、`tempOutputPath`、`outputPath`、`service`。
- `cleanup()` 在 `331-349` 清空这些字段。

**影响**

取消后快速重开，旧 finalizer 可能操作新任务、提升错误输出或清理新任务临时文件。

**建议**

为每次导出创建不可变 task context，包含 encoder、路径、service 和 generation；所有回调核验 generation；取消时 join/关闭旧任务后再允许重开。

### P1-04 冻结 target 只对 ANIMATE 生效，BUILD/PLACE/CLEAR 仍读 live 状态

**证据**

- `src/main/java/com/beatblock/client/StageEventDispatcher.java:62-84` 只有 ANIMATE 使用 `compiledHint`。
- BUILD 通过 live `BuildLayerManager` schedule；PLACE/CLEAR 通过 live `planControl`。
- `src/main/java/com/beatblock/timeline/playback/CompiledStageTarget.java:16-33` 已提供不可变 target，但未覆盖这些动作。

**影响**

正式播放/导出期间编辑图层或舞台对象，BUILD/PLACE/CLEAR 会偏离冻结快照，造成预览、播放和导出不一致。

**建议**

让所有 action mode 消费编译期冻结 target、layer captured states 和 block ordering；无法冻结时应在编译期拒绝。

### P1-05 非零播放头启动会补发全部过往瞬态事件

**证据**

- `src/main/java/com/beatblock/client/BeatBlockClientDriver.java:419-425` 启动仅 compile/load。
- `src/main/java/com/beatblock/client/StagePlaybackCoordinator.java:93-104` load 后游标从 0 开始。
- `src/main/java/com/beatblock/timeline/playback/PlaybackEngine.java:96-150` advance 会补发所有 `time <= currentTime` 的事件。
- `PlaybackSessionTest.java:134-152` 还明确固化了 forward seek 不请求 reconstruct。

**影响**

从 10 秒处开始播放，会重新触发 0–10 秒的瞬态粒子、声音和 impulse，状态类事件也可能被重复调度。

**建议**

启动时按当前播放头执行 `RECONSTRUCT_STATE`：只重建仍有效的状态，不重放 TRANSIENT/IMPULSE。为 forward seek 建立明确语义测试。

### P1-06 Smart AutoMap 的 BUILD 编译恒常返回 0

**证据**

- `src/main/java/com/beatblock/automap/choreography/ChoreographyPlanCompiler.java:400` 向 `BuildSequenceCompiler.compile` 传入 `null` manager。
- `src/main/java/com/beatblock/automap/choreography/BuildSequenceCompiler.java:62-67` manager 为 null 时直接返回 0。

**影响**

BUILD_REVEAL 等包含 `BuildSequencePlan` 的 Smart AutoMap 不会生成 BUILD；已有生成项也不会按新计划清理。现有 `SmartAutoMapEngineTest` 未断言 buildEvents。

**建议**

将实际 `BuildLayerManager` 传入统一编译入口；增加 BUILD_REVEAL 端到端测试，覆盖生成、替换、清理和手工内容保护。

### P1-07 Smart AutoMap 提交/回滚与文档通知不完整

**证据**

- `src/main/java/com/beatblock/timeline/command/SmartAutoMapGenerateCommand.java:54-58` 直接在 live timeline 上生成，异常发生在 after snapshot 前，无 rollback。
- `src/main/java/com/beatblock/timeline/command/CommandManager.java:20-38` 只维护 undo stack，不发送文档提交通知。
- `src/main/java/com/beatblock/timeline/editing/TimelineDocumentChangeNotifier.java:17-20,49-72` 负责 dirty、hot-reload 和 generation 通知。
- `runAndCapture` 虽接收 `layerManager`，但 `SmartAutoMapEngine.generate` 只接收 timeline。

**影响**

生成异常可能留下半生成文档且无法 undo；成功生成也可能不触发 dirty/hot-reload。当前测试只覆盖成功路径。

**建议**

在 scratch 文档上事务生成，成功后一次性提交；execute/undo/redo 统一发送文档通知；把 layerManager 纳入生成上下文。

### P1-08 打开缺少可选字段的工程会残留旧状态

**证据**

- `src/main/java/com/beatblock/timeline/project/OscProjectStore.java:178-209` 仅在字段存在时加载 buildLayers、clipMetadata、choreography。
- `ChoreographyPlanPersistence.java:49-56` 即使 element 为空也不会主动清空旧 plan/config。
- 当前 schema 迁移不会为所有旧工程补齐这些可选字段。

**影响**

从有图层/编舞计划的工程切换到缺少这些字段的工程时，旧图层、plan/config 或 clip metadata 可能残留。测试多使用 fresh 对象，未覆盖 live reuse。

**建议**

applyRoot 先清空目标，再把“缺失字段”视为空；scratch dry-run 也应复制 live 初始状态，以复现真实切换。

### P1-09 混合所有权 clip 可能整体删除手工内容

**证据**

- `src/main/java/com/beatblock/timeline/TimelineClipOrigin.java:85-135` 所有权主要取首个相关事件。
- 粘贴或单事件编辑可形成同一 clip 内 GENERATED 与 USER_EDITED/MANUAL 混合。
- 现有 `TimelineClipOriginTest` 只覆盖独立 clip。

**影响**

重新生成时，首个事件为自动内容就可能删除整个 clip，连同后续手工编辑事件一起丢失。

**建议**

改为事件级替换；若保留 clip 级策略，则任一事件受保护就保留整个 clip，并增加混合 clip 回归测试。

### P1-10 文档 generation 复位导致跨工程快照误判新鲜

**证据**

- `src/main/java/com/beatblock/timeline/Timeline.java:712-727` `resetToEmptyProject()` 执行 `documentGeneration.set(0)`。
- `src/main/java/com/beatblock/timeline/project/ProjectDocumentLoader.java:88-98` 新建工程随后设置 metadata，通常最终 generation 为 1。
- `src/main/java/com/beatblock/client/export/VideoExportPreflight.java:224-231` 只比较 generation，不比较 projectId 或内容指纹。

**影响**

不同工程可能拥有相同 generation，旧 preflight 快照可能被误判为 current，导致导出错误程序。

**建议**

generation 在会话内单调递增，不因 reset 归零；freshness 同时绑定 projectId、generation 和内容摘要。

### P1-11 ImGui `beginFrame()` 失败后仍继续渲染

**证据**

- `src/main/java/com/beatblock/client/imgui/ImGuiRenderer.java:160-170` `beginFrame()` 为 void，失败只记录日志并清 `frameInProgress`。
- `src/main/java/com/beatblock/client/BeatBlockUIScreen.java:89-98` 不检查成功与否，仍调用 `uiManager.render()`。

**影响**

没有 `NewFrame()` 却提交 draw data，可能触发 ImGui 断言或原生崩溃，尤其在窗口最小化、上下文丢失或 GL 状态异常时。

**建议**

`beginFrame()` 返回明确结果；失败时跳过本帧 UI 与 render，必要时进入安全禁用状态并提示用户。

### P1-12 输入焦点状态在关屏/失焦后可能卡键或持续拖拽

**证据**

- `src/main/java/com/beatblock/mixin/client/KeyboardMixin.java:28-45` ImGui 捕获时取消事件，且只在未捕获时同步 KeyBinding。
- `src/main/java/com/beatblock/mixin/client/MouseMixin.java:29-73` `middleDragging` 只在鼠标按钮事件中切换。
- `src/main/java/com/beatblock/client/BeatBlockUIScreen.java:105-117` removed 清理未重置这些 Mixin 状态。
- `src/main/java/com/beatblock/ui/preferences/ShortcutChord.java:100-114` 原生按下集合依赖快捷键轮询清理。

**影响**

关 UI 前按住键或中键，重开后可能持续移动视角、卡住移动键或误触 shortcut。

**建议**

在 Screen removed、焦点丢失、窗口失焦时统一重置所有 Mixin/shortcut 状态，并主动同步 KeyBinding 释放。

### P1-13 音频加载/解码可能阻塞客户端线程

**证据**

- `src/main/java/com/beatblock/audio/MusicPlayer.java:437,516-526` 同步解码/读取上限可达 256 MiB。
- `src/main/java/com/beatblock/timeline/playback/PlaybackSession.java:363-393,413-420` 在播放/绑定路径调用 loadAudio。

**影响**

大文件或慢磁盘会造成明显客户端卡顿；播放 tick 中同步切分段音频风险更高。

**建议**

异步预加载、缓存解码结果、限制单次读取大小，并在客户端线程只提交就绪资源。

### P1-14 Python 依赖与模型供应链缺少可复现性

**证据**

- `src/main/java/com/beatblock/audio/python/PythonEnvironmentDiagnostics.java:570-606` 自动执行 pip install。
- `src/main/resources/beatblock/analyzer/requirements-demucs.txt` 只有未固定版本的 `demucs`、`torch`；`src/main/resources/beatblock/analyzer/requirements.txt` 使用范围版本。
- `analyze.py:452-458` 自动下载 `htdemucs`，无摘要校验。

**影响**

同一提交在不同时间可能得到不同分析结果；自动安装和模型下载扩大供应链与意外网络行为面。

**建议**

用户显式确认后才安装；锁定版本与 hashes；模型文件校验 SHA-256；使用隔离虚拟环境并缓存。

### P1-15 Golden Project 测试会改写 tracked 资源

**证据**

- `src/test/java/com/beatblock/timeline/project/golden/GoldenProjectResourceGeneratorTest.java:28-44` 使用普通 `@Test`，无条件写 `src/test/resources/projects`，未使用 `@TempDir`。

**影响**

测试不是纯函数，会污染工作区、产生大 diff，并可能在无意中提交生成噪声。本次运行改写了 8 个 `.osc`。

**建议**

输出到临时目录，再与 tracked golden 比较；或拆成显式更新命令/任务，普通测试禁止写仓库。

### P1-16 客户端线程契约允许 game/render 两线程，但共享状态未同步

**证据**

- `src/main/java/com/beatblock/client/ClientThreadGuard.java:39-48` 同时放行 Minecraft game thread 和 RenderSystem render thread。
- `src/main/java/com/beatblock/timeline/Timeline.java:46-63` 缓存 List/Map 与普通 `int stageEventsGeneration` 没有相应同步。
- SpotBugs 报告包含 unsafe synchronization 与 stale thread write。

**影响**

一旦 Minecraft/ImGui 回调实际分布在不同线程，可能发生缓存撕裂、CME、过期 generation 或随机 UI/播放状态。当前未动态复现，但线程合约本身留下了风险。

**建议**

明确单线程 confinement，或对共享状态使用不可变快照/同步；在测试中 Assert 实际线程，不用模糊双放行。

### P1-17 世界加载阶段的 binding reconcile 可能早于工程加载

**证据**

- `src/main/java/com/beatblock/engine/layer/BuildLayerBindingSupport.java:80-83` timeline 为 null 或默认空时间线时解绑 `BOUND_TO_TRACK`。
- `src/main/java/com/beatblock/client/layer/BuildLayerWorldStore.java:187-195` 世界加载阶段调用 reconcile。

**影响**

启动时世界层先于 `.osc` 工程加载，可能把有效绑定错误解绑，导致隐藏状态和 BUILD 轨关系丢失。

**建议**

引入“工程就绪”状态；未就绪时只加载定义，不执行解绑；工程加载完成后再统一 reconcile。

## 6. P2：性能、可维护性与工程卫生

### P2-01 分段音频绕过 loop，末段可能产生时钟漂移

`src/main/java/com/beatblock/timeline/playback/PlaybackSession.java:230-232,338-399` 在分段路径提前返回，toolbar loop 完全不执行；末段无下一 clip 时仍把 clock 推到 clip 末端之外。应统一分段音频、loop、间隙和结束语义，并补测试。

### P2-02 非有限 stage 时间可进入播放

`src/main/java/com/beatblock/timeline/playback/StageEventValidator.java:29-60` 检查 duration，却不检查 `Double.isFinite(time)`；NaN 不触发任何诊断。`PlaybackEngine.advance()` 对 NaN 的比较为 false，事件可能立即分发。应拒绝 NaN/Infinity，并在 advance 入口增加 finite guard。

### P2-03 世界层持久化不是完整原子事务

`src/main/java/com/beatblock/engine/layer/BuildLayerWorldPersistence.java:58-68,102-104` 使用固定 `.tmp`，先 purge 再 load；合法 JSON 的应用失败没有回退。应使用唯一临时文件、scratch manager 和完整应用后替换。

### P2-04 分析缓存碰撞与链接逃逸

`src/main/java/com/beatblock/audio/cache/BeatmapAnalysisCache.java:51-60` 使用 32-bit `String.hashCode()`；`124-129` 只做词法 containment，无法防 junction/symlink 逃逸。应使用 SHA-256 和 real path containment。

### P2-05 音频轨缓存身份不完整，加载失败可能被吞掉

- `src/main/java/com/beatblock/timeline/rendering/TimelineFrameTrackSnapshot.java:126-151` 的 AudioCacheKey 只有 waveform/stem boolean 和 feature keys，不包含 stem 身份/内容。
- `src/main/java/com/beatblock/audio/AudioLoader.java:74-79` 忽略 `loadAudio()` 返回值，可能仍标记成功。

应把 stem 路径、修改时间/摘要纳入缓存 key，并检查加载结果。

### P2-06 选区渲染按包围盒分配，稀疏远距选区可能 OOM

`src/main/java/com/beatblock/client/render/SelectionVoxelGreedyMesher.java:42-85,127-139` 按选区包围盒分配完整 `boolean[][]`；`BeatBlockLassoSelector.java:71-149` 在客户端 tick 做大量射线、体素遍历和投影。应改为稀疏体素集合、分帧预算和上限保护。

### P2-07 射线缓存 key 不完整

`src/main/java/com/beatblock/client/input/BeatBlockInputSystem.java:52-75` 暂停时直接返回缓存；key 只含相机位置和鼠标坐标，不含旋转、FOV 和世界变化。应加入完整相机/世界 revision，或暂停时也重新计算。

### P2-08 天气和 stem 音量残留

`src/main/java/com/beatblock/client/PresentationStateCoordinator.java:45-52` clear 只清 overlay/lighting；`178-186,228-231` 修改天气和 stem volume，却不保存/恢复原值。关闭 UI 后可能留下错误天气或音量。

### P2-09 资源生命周期不完整

- `src/main/java/com/beatblock/runtime/BeatBlockContext.java:170-190` 对 MusicPlayer 只调用 `stop()`；`MusicPlayer.java:131-148` 的 stop 不关闭 Clip/backend。
- `src/main/java/com/beatblock/client/imgui/ImGuiRenderer.java:222-236` 有 dispose，但全项目未发现调用者。

应增加明确 close/dispose 生命周期和退出钩子。

### P2-10 Preview 每 tick 从 0 重建，复杂时间线可能成为 CPU 热点

`src/main/java/com/beatblock/client/StagePlaybackCoordinator.java:275-311` 每 tick `seek(..., RECONSTRUCT_STATE)`；`PlaybackEngine.java:171-212` 从索引 0 扫描所有历史 stage/global events。应使用增量游标或按时间分块索引，避免每 tick O(n)。

### P2-11 可变公共数组与暴露内部表示的静态告警

`src/main/java/com/beatblock/creator/CreationPreset.java:22-35` 的 public static final 数组仍可被外部修改，是 SpotBugs 两条 priority 1。应改为私有数组 + 不可变访问器/defensive copy。其余 EI_EXPOSE_REP 等告警应按实际 API 边界处理。

### P2-12 构建 JAR 包含 Python 缓存文件

`build.gradle:98-104` 的 processResources 未排除 `__pycache__`/`*.pyc`。新 JAR 仍包含 `beatblock/analyzer/__pycache__/analyze.cpython-312.pyc`。应排除缓存并增加 JAR 内容测试，提升可复现性和发布卫生。

### P2-13 文档与发布元数据漂移

- `docs/project-format.md:10,33-47` 仍写 schema 3，代码已为 4。
- `docs/timeline-model.md:64-65` 仍写未烘焙 STEP 首次调度展开，与编译期冻结不一致。
- `README.md:163` 写 SpotBugs baseline 252；`config/spotbugs/README.md:20` 写 120；实际 99。
- `gradle.properties:18` 为 1.0.0；`CHANGELOG.md:24` 最新仍是 0.1.0。
- `config/spotbugs/milestones.properties` 仍为 creator-alpha，而已有 release cap。

应把 schema、冻结契约、baseline 和版本状态纳入发布检查。

### P2-14 覆盖率与静态分析配置缺少有效发布门禁

JaCoCo 总体 Line 52.28%，`ui/panels` 为 0%，`ui/properties/editors` 4.22%，`client/input`、`client/layer`、`client/vfx`、`mixin/client` 等为 0%。`qodana.yaml:35-45` 的 failureConditions 全部注释，且仓库没有独立 Qodana workflow。应设置关键模块最低覆盖率和实际执行的分析任务。

### P2-15 可维护性与静默错误处理

- 最大类 `EventPropertiesPresenter.java` 1370 行、`ChoreographyPlanEditor.java` 1106 行、`QuickStartWizardPresenter.java` 1080 行、`TimelineInteraction.java` 963 行。
- `KeyboardMixin.java:41-45` 捕获 `Throwable` 后完全忽略；`GlobalPropertyEditor.java:418-443`、`CameraPathWorldRenderer.java:224-232` 也有静默 catch。
- `AudioDecoder.java:31-36` 总是先尝试 WAV；`WavDecoder.java:37-39` 对预期不支持格式打印完整堆栈。
- `scripts/sync_icons_from_demo.py:19-22` 硬编码 `C:\Users\OOPS\Desktop\...`。
- `docs/archive/2026-06/` 有 6 个失效相对链接。

建议优先拆分高复杂度 presenter，记录可诊断错误，按扩展名选择 decoder，清理机器相关脚本和归档链接。

## 7. 建议修复顺序

### 第一阶段：发布阻断

1. 修复 Save 路径信任模型。
2. 为工程隐藏图层增加范围/确认/事务保护。
3. 建立统一世界 mutation journal，覆盖 BUILD 和未加载区块。
4. 保存/恢复容器 NBT，工程切换先恢复旧世界。
5. 清理字体与嵌套依赖许可，增加发布许可检查。
6. 修复 9 项失败测试、45 个新增 SpotBugs fingerprint 和 9 个 NullAway 错误。

### 第二阶段：核心正确性

1. 所有 action mode 消费冻结 target。
2. 非零播放头启动执行 RECONSTRUCT_STATE。
3. 修复 Smart AutoMap BUILD 编译与事务通知。
4. 打开工程先清空再加载，处理可选字段缺失。
5. 改为事件级所有权保护。
6. freshness 绑定 projectId + 单调 generation + 内容摘要。
7. 修复导出 finalizer 竞态。

### 第三阶段：健壮性与性能

1. 修复 ImGui 帧失败和输入焦点状态。
2. 音频异步加载、分段 loop 语义、资源释放。
3. JSON/Python 资源上限与路径边界。
4. Preview 增量重建、选区稀疏化、射线缓存完善。
5. 明确线程 confinement 和 binding reconcile 时序。

### 第四阶段：发布卫生

1. Golden 测试改为临时目录。
2. 排除 `.pyc`，固定 Python 依赖和模型摘要。
3. 更新 schema/播放契约/baseline/版本文档。
4. 增加关键模块覆盖率、Qodana 和 JAR 内容检查。

## 8. 建议补充的回归测试

1. **恶意工程路径**：内嵌 `projectPath`、UNC 音频、绝对/`../` stem、symlink 逃逸。
2. **世界回滚**：BUILD/PLACE/CLEAR × play/stop/seek/loop/hot-reload/export。
3. **未加载区块**：先调度、后加载，验证原状态最终恢复。
4. **容器 NBT**：箱子/潜影盒等隐藏→显示→工程切换，内容完全一致。
5. **冻结一致性**：编译后修改 live target/layer，正式播放和导出仍使用编译期数据。
6. **非零启动**：历史 TRANSIENT 不重放，STATEFUL 正确重建。
7. **工程切换**：有状态工程→缺少可选字段工程，不残留 layer/plan/clip metadata。
8. **混合 clip 所有权**：GENERATED + USER_EDITED 共存时重新生成不删手工事件。
9. **Smart AutoMap BUILD_REVEAL**：真实 manager 下生成、替换、清理、undo/redo。
10. **导出竞态**：取消后立即重开，旧 finalizer 不得影响新任务。
11. **输入焦点**：ImGui 捕获时按键/中键，然后失焦或关屏，重开后无残留。
12. **分段音频 loop**：循环区跨 clip、clip 间隙、最后一段结束。
13. **非有限时间**：NaN/Infinity stage time 在 STRICT 下必须拒绝。
14. **发布 JAR**：无 `.pyc`，字体和嵌套依赖许可齐全。

## 9. 审查限制

- 未启动交互式 Minecraft 客户端验证 UI、输入和原生渲染行为。
- 未执行动态安全利用；路径与文件问题基于源码调用链判断。
- 未进行 JMH、帧时间、内存峰值或长时间稳定性实测。
- 未进行在线 CVE 扫描，也未审计所有第三方版本漏洞。
- 未做完整凭据内容审计；只检查了明显 tracked secret 模式。
- 字体/许可结论是工程合规风险判断，不是法律意见。
- 部分线程问题需要实际 Minecraft/ImGui 线程模型进一步复现。

## 10. 最终结论

项目在编译快照、播放器分层和构建基础设施上已经具备较好的 1.0 工程化基础，但当前 `master` 仍存在文件覆盖、世界破坏、回滚不完整和发布许可等阻断项。建议先完成第一阶段的 P0 修复并恢复三条质量门禁，再处理核心播放与导出一致性问题；在这些工作完成前，不建议将当前版本标记为 1.0.0 发布候选。

## 11. 修复后复核（2026-11-30）

本节描述当前工作区在原始审查基线之上的实际修复。原始发现与证据仍保留在第 1–10 节，不应再把那些代码位置当作当前实现。

### 11.1 P0 / P1 处置总览

| 编号 | 状态 | 当前实现与核验要点 |
|---|---|---|
| P0-01 | 已修复 | 会话保存路径与 Timeline metadata 解耦；无已确认路径时返回 `NEEDS_SAVE_AS`，Save As 成功后才更新路径和 dirty 状态。 |
| P0-02 | 已修复 | 隐藏图层世界写入前展示确认信息；写入计划限制为 10 万方块、1,024 区块，并校验维度、边界、允许区域与实际作用域。 |
| P0-03 | 已修复 | 建立统一服务器线程 mutation journal，覆盖 BUILD/PLACE/CLEAR；未加载区块保留意图并在加载后重试，恢复不完整时阻止离线导出收尾。 |
| P0-04 | 已修复 | 隐藏前捕获完整 BlockEntity NBT，压缩后有大小上限；merge/undo/redo 保留快照；工程切换等待旧世界恢复完成后再提交新工程。 |
| P0-05 | 已修复 | 移除无明确分发许可的 SimHei；补齐字体来源、OFL/Apache/LGPL 全文、第三方通知与对应来源材料；发布任务检查嵌套依赖许可条目。 |
| P0-06 | 已修复 | 失败契约、Golden 临时目录、NullAway 与 SpotBugs 问题已处理；最终干净门禁数据见 11.4。 |
| P1-01 | 已修复 | 音频/stem 统一经过本地路径策略；拒绝 UNC/SMB、越界相对路径和解析到目录外的符号链接/junction，显式导入与工程内嵌音频使用不同信任边界。 |
| P1-02 | 已修复 | JSON 在 DOM 分配前检查字节、UTF-8、深度、节点和集合预算；Python 配置、子进程输出、分析截止时间与进程树清理均有上限。 |
| P1-03 | 已修复 | 每次导出使用独立 `ExportRun` 上下文和终态锁；路径、service、encoder 与回调按任务身份隔离，旧任务不再清理或提升新任务错误。 |
| P1-04 | 已修复 | BUILD/PLACE/CLEAR 与 ANIMATE 一样消费不可变编译目标、冻结状态和顺序；缺少冻结目标时在严格编译阶段拒绝。 |
| P1-05 | 已修复 | 非零播放头启动与显式前向/后向 seek 均执行 `RECONSTRUCT_STATE`，只重建仍有效的 STATEFUL/全局 VFX，不补发历史 TRANSIENT/IMPULSE；重建 BUILD 时先结算到后续事件时间，再应用 CLEAR/PLACE。 |
| P1-06 | 已修复 | Smart AutoMap 通过真实图层管理上下文编译 BUILD，并传递动画替换策略；已有生成内容可按新计划替换和清理。 |
| P1-07 | 已修复 | 生成在事务作用域内完成，失败回滚且不通知；一次生成对应一个撤销步骤，execute/undo/redo 统一发送文档变更通知。 |
| P1-08 | 已修复 | 工程加载采用 scratch 校验和内存 live backup；缺失的可选图层、clip metadata、choreography 字段会清空旧状态，回调失败时恢复旧文档。 |
| P1-09 | 已修复 | clip 所有权保护考虑 CAMERA_SEGMENT/CAMERA_KEYFRAME；混合 clip 只删除匹配且未受保护的事件，不整体删除手工内容；clip 级属性编辑会提升生成事件所有权，undo 恢复原所有权。 |
| P1-10 | 已修复 | `resetToEmptyProject()` 不再复位 document generation；导出新鲜度同时核验工程身份和代次，避免跨工程误用旧快照。 |
| P1-11 | 已修复 | ImGui `beginFrame()` 返回明确结果；帧启动失败时跳过本帧 UI 渲染和 draw-data 提交。 |
| P1-12 | 已修复 | 关屏、失焦和窗口失焦统一重置 Mixin、中键拖拽与快捷键边沿状态，并主动释放 KeyBinding。 |
| P1-13 | 已修复 | 音频在有界后台工作队列中解码，客户端线程只提交就绪结果；缓存避免重复全尺寸 PCM 复制，ffmpeg 阻塞读取可中断。 |
| P1-14 | 已修复 | Python 依赖固定精确版本；Demucs 模型固定 revision、大小和 SHA-256，临时下载先校验再以 safetensors 加载。 |
| P1-15 | 已修复 | Golden 资源生成器改用临时目录，普通测试不再写入版本控制中的 `.osc`。 |
| P1-16 | 已修复 | Timeline 根结构和子对象改用私有锁、volatile、不可变快照与 copy-on-write 结构编辑；客户端线程契约文档同步更新。 |
| P1-17 | 已修复 | 增加工程就绪状态；世界加载阶段只装载定义，工程成功打开/新建并回滚协调完成后才执行 binding reconcile。 |

### 11.2 本轮补充的回归与边界

- 音频与路径：路径大小写缓存键、JavaSound 中断、嵌入式音频空根目录、pending seek 时钟、stem 越界 API 移除。
- 解析与子进程：多字节 UTF-8 超限、流式增长超限、深度/成员数超限、requirements 字节与行数上限、终端控制序列剥离。
- 播放与 AutoMap：冻结顺序/NBT/控制目标、非零播放头、显式前向 seek、BUILD 重建与后续 CLEAR 顺序、非有限事件时间拒绝、混合 clip、clip 级摄像机编辑所有权、摄像机元数据、调用方事件 ID、单次生成单次撤销。
- 工程与导出：不可信保存路径、可选字段清空、工程切换恢复 barrier、导出任务身份隔离、Golden 资源与选区预设测试均不再改写受版本控制的文件。
- UI 与运行时：ImGui 失败帧、关屏/失焦输入清理、线程安全集合与不可变发布。

### 11.3 仍需人工验证的事项

- 未启动交互式 Minecraft 客户端，因此 ImGui 原生渲染、实际键鼠焦点、世界写入确认和恢复流程尚无端到端人工验证。
- 未执行 JMH、帧时间/内存峰值、长时间稳定性或在线 CVE 扫描。
- 本地门禁使用 JDK 25 编译 Java 21 目标字节码；仍应在 CI 的 JDK 21 环境复核。
- 少数符号链接逃逸、探测取消和导出/分析回调竞态缺少独立集成用例，当前主要由实现审查与相邻单元回归覆盖。

### 11.4 最终自动门禁

执行命令：

```bash
./gradlew clean test spotbugsCheck verifyBundledDependencies fingerprintReleaseJar -PenableNullaway=true --console=plain
```

结果：`BUILD SUCCESSFUL in 3m 13s`。

| 检查 | 最终结果 |
|---|---|
| Java 21 目标编译 + NullAway | 通过 |
| JUnit | 424 个测试类，1,848 tests，0 failures，0 errors，3 skipped |
| SpotBugs | 0 bugs，0 new；`release-1.0` milestone 0/20 |
| `verifyBundledDependencies` | 通过 |
| `fingerprintReleaseJar` | 通过 |
| 发布 JAR | `beatblock-1.0.0.jar`，17,327,043 bytes，1,519 entries |
| JAR Python 缓存 | 0 个 `.pyc` / `__pycache__` 条目 |
| 发布 JAR SHA-256 | `df1d1f7272da0357ad4a8f636c6cec6ae4f77afa6f665c9cfa35e5126934461e` |
| 语言资源 | zh_cn/en_us 各 2,013 keys，0 duplicate，0 missing |
| Python AST | `config` 与打包资源中的 `analyze.py` 均通过 |
| `git diff --check` | 通过 |

3 个 skipped 均为符号链接回归测试；当前 Windows 环境无法创建测试所需 symlink，测试通过 JUnit `Assumptions` 明确跳过，而不是失败或禁用。

### 11.5 P2 处置状态

| 编号 | 状态 | 说明 |
|---|---|---|
| P2-01 | 已修复 | 分段音频在转换为全局时间轴时间后应用 toolbar loop；回绕或 clamp 会请求世界态重建。 |
| P2-02 | 已修复 | 编译验证拒绝 NaN/Infinity 事件时间，`PlaybackEngine.advance()` 拒绝非有限游标时间。 |
| P2-03 | 待修复 | 世界层持久化仍使用固定 `.tmp`、先 purge 后 load，缺少 scratch manager 的完整应用/回滚。 |
| P2-04 | 待修复 | beatmap 分析缓存仍使用 32-bit `String.hashCode()`，存在碰撞风险。 |
| P2-05 | 部分修复 | `AudioLoader` 已检查加载结果；`AudioCacheKey` 仍未包含 stem 身份与内容。 |
| P2-06 | 待修复 | 选区 mesher 仍按包围盒分配稠密掩码，lasso 仍在客户端 tick 同步执行。 |
| P2-07 | 待修复 | 暂停射线缓存 key 仍未包含旋转、FOV 和世界 revision。 |
| P2-08 | 待修复 | 正常 `clear()` 仍未恢复天气和 stem 增益。 |
| P2-09 | 待修复 | 关闭上下文仍未关闭音频 backend，客户端退出仍未调用 `ImGuiRenderer.dispose()`。 |
| P2-10 | 待修复 | Preview 仍每 tick 从索引 0 重建，复杂时间线存在 CPU 热点风险。 |
| P2-11 | 已修复 | `CreationPreset` 公共集合已改为不可变列表，相关暴露内部表示的告警已处理。 |
| P2-12 | 已修复 | 打包排除 Python 缓存，发布门禁验证 JAR 中无 `.pyc` / `__pycache__`。 |
| P2-13 | 已修复 | schema、STEP 冻结契约、SpotBugs baseline 与版本文档已同步。 |
| P2-14 | 待修复 | JaCoCo 仍为报告-only，Qodana failure conditions 未启用且缺少 workflow。 |
| P2-15 | 待修复 | 大型 presenter、静默 catch、WAV-first decoder、机器相关脚本路径和归档失效链接仍存在。 |


