# Phase 1.6.6 — End-to-End Execution Consistency

基准提交：`0ca0b11d`（Final 计划基线）。本阶段冻结 Timeline / Playback / World / Presentation 权威；Final 收尾 BB-297～303 后停止 1.6.6 代码重构，进入人工验收。不进入 Phase 2。

## 分类约定（不得把 A 标成 C）

| 类 | 含义 | 允许声明 |
|----|------|----------|
| **A** | 解析确定性：`StageStateResolver` / `ActiveGlobalEffectState` / digest 对齐 | Resolver Determinism |
| **B** | 内存执行：`PlaybackEngine` + `BuildSequencer` + HashMap 世界 + Presentation / Export sampler | In-memory Execution |
| **C** | 真机：Minecraft 权威世界、原生 OpenAL 设备、GPU 画面 | Device / Client |

## Wave A 修复映射

| 编号 | 生产入口 | 验证方式 | 类 |
|------|----------|----------|----|
| BB-285 | `PresentationStateCoordinator.applyAudioMixOwnership` | `Phase166WaveARegressionTest` | B |
| BB-286 | `StemMixer.recoverOpenAlBackend` → `restoreLogicalMixAfterBackendRebuild` | `StemMixerTest` | B |
| BB-287 | `StemMixer.resourceGeneration` + baseline identity | `StemMixerTest` / Wave A | B |
| BB-288 | `BuildWorldProgressSampler.resolveUnfinishedCell(LAYER_REVEAL)` | `Phase166WaveARegressionTest` | B |
| BB-289 | `ExportStageStateApplier.VerificationFailure` | `Phase166WaveARegressionTest` | A/B |

## Wave B 修复 / 验证映射

| 编号 | 生产入口 | 测试 | 类 |
|------|----------|------|----|
| BB-290/291 | `PlaybackEngine.advance` / `seek(RECONSTRUCT_STATE)` + `BuildSequencer` + HashMap Host | `Phase166ExecutionPathConsistencyTest` | **B** |
| BB-290/291（对照） | `StageStateResolver.resolve` only | `Phase166ReferenceShowConsistencyTest`（Resolver Determinism） | **A** |
| BB-292 | `ReferenceShowV1` Camera / stems / baseline | fixture + execution tests | B |
| BB-293 | 多时间点矩阵 + 事件边界 ε | `Phase166ExecutionPathConsistencyTest.timeMatrix*` / `eventBoundary*` | B |
| BB-294 | 精确目标 / 导出门禁分场景 | `Phase166ReferenceShowConsistencyTest.exportGate*` | A |
| BB-295 | `StemMixer.restoreLogicalMixAfterBackendRebuild`（生产与测试共用） | `StemMixerTest.offlineStemsMuteUnmuteAndRebuildKeepLogicalEffectiveProduct` | B |
| BB-296 | `PresentationStateCoordinator.releaseOwnedAudioChannels` 失败保留 baseline | `Phase166AudioReleaseRegressionTest` | B |

## Final（BB-297～303）

| 编号 | 主题 | 生产入口 | 测试 / 证据 | 类 | 状态 |
|------|------|----------|-------------|----|------|
| BB-297 | AudioMix 恢复生命周期 | `clearPresentationSurfaces` 保留 `pendingAudioRelease`；Stop 后 `retryPendingAudioRelease` | `Phase166AudioReleaseRegressionTest` | B | 已验证 |
| BB-298 | Loop 断言真实性 | Harness：`engine.clear` 后 `assertFalse(hasActiveInstances)`（禁止静默 clear） | `ReferenceShowExecutionHarness` / `realLoopThreeRounds*` | **B**（≠ C 客户端 Loop 控制器） | 已验证（B） |
| BB-299/300 | Expected vs Observed | `ObservedExecutionState` 字段语义；音频 agree；camera gap 6–9 null；`ParticleBurst==1`；FOV 无字段 → C | `Phase166ExecutionPathConsistencyTest` | B（FOV→C） | 已验证（B） |
| BB-301 | Smart Auto-Map 原子性 | UI：`SmartAutoMapGenerateCommand` 外层快照；段落边界：`commitBoundaryRecompile`（失败 abort plan/marker/tracks） | `SmartAutoMapGenerateCommandTest` + `sectionBoundaryCompileFailureRestoresPreCompileDocument`（含部分写入探针） | B | 已验证（B）；presenter `commands==null` 已拒绝裸写 |
| BB-302 | 缓存指纹 | `Locale.ROOT` + `path\|size\|mtimeMs`；Python `st_mtime_ns // 1_000_000` | 硬编码 golden + `analyze.py` 本体 helper exec；python 缺失时 skip | B | 契约已锁定；跨语言需本机 python |
| BB-303 | Command 异常安全 | `CommandRollbackFailedException` 显式信号；拒绝路径回滚失败亦 corrupt；incidental suppressed 不 corrupt | `CommandManagerTest` R3-02/R3-03 用例 | B | 已验证 |

## Reference Show v1

可编程 fixture：`src/test/java/com/beatblock/phase166/ReferenceShowV1.java`（30s）。

- Camera：`TRACK_ID_CAMERA` PATH clips + keyframes；gap 6–9s release；固定 `CAMERA_ANCHOR`
- 音频：`src/test/resources/phase166/{bass,high}.wav`（`RANDOM_SEED` 派生 PCM）；Master + bass + high AudioMix
- LAYER_REVEAL：captured = emerald；`baselineWorld` 供 Loop / Export 恢复
- 核验点：15s
- 搭建步骤：见 `docs/creator-alpha-showcase.md`（真机 C 项用 Showcase / Reference 工程）

## 路径一致性入口

| 路径 | 测试 | 类 | 生产入口 |
|------|------|----|----------|
| Forward continuous advance | `Phase166ExecutionPathConsistencyTest.forwardSeekAndBackwardReconstructAgreeAtVerifyPoint` | B | `PlaybackEngine.advance` → schedule → `contributeExistenceMutations` |
| Jump seek reconstruct | 同上 / `seekReconstructTo` | B | `PlaybackEngine.seek(RECONSTRUCT_STATE)` |
| Backward reconstruct | `advanceThenBackwardReconstruct` | B | baseline restore + reconstruct |
| Real Loop ≥3 | `realLoopThreeRoundsMatchAtVerifyPoint` | **B** | duration → restore baseline → `engine.clear` → reload → replay（**不是** C 类客户端 Loop UI） |
| Resolver-only Seek/Loop | `resolverDeterminism*` | A | `StageStateResolver.resolve` |
| Scrub ≡ Export synthesize | `scrubResolveMatchesExportSynthesizeAtVerifyPoint` | A | `StageStateResolver` / `ExportStageStateApplier.synthesizeFrameState` |
| Export gates | `exportGateVerified*` / `Unverified*` / `Mismatch*` / `MutationFailed*` / `Unsupported*` | A | `verifyDigestAlignment` |
| Full-region verify | execution harness `verifyFullRegion` | B | `BuildWorldProgressSampler.verifyFullRegion(world, baseline)` |

## 失败注入

| 场景 | 注入点 | 期望 |
|------|--------|------|
| AudioMix 释放 apply 失败 | `StemMixer.forceApplyGainsFailureForTest` | 保留 baseline / `pendingAudioRelease`；重试后恢复 |
| 资源替换 | `StemMixer.clearStems`（bump `resourceGeneration`） | 丢弃旧 baseline，不写回旧增益 |
| OpenAL 后端重建 | `restoreMixAfterBackendRebuildForTest` → 共用 `restoreLogicalMixAfterBackendRebuild` | `resourceGeneration` 不变；Master×Stem 逻辑增益保留 |
| Mutation 非严格成功 | `MutationReceipt` 失败计数 | `VerificationFailure.MUTATION_FAILED` |
| Smart Auto-Map 中途失败 | plan-save / `armCompileAllFailureAfterAnimationsForTest` | 文档回到 before；历史不入栈 |
| Composite 中途失败 + 子 undo 成功 | `ThrowingExecuteCommand` | 文档一致、历史不 corrupt |
| Composite 回滚失败 / 拒绝+回滚失败 | `CommandRollbackFailedException` | `markHistoryCorrupt` |
| execute 带 incidental suppressed | `ThrowingExecuteWithSuppressedCommand` | 历史不 corrupt（R3-03） |
| 项目切换 discardBaseline | `restoreLogicalGainsIgnoringBackend` | 逻辑增益先还原再丢弃 pending（R3-07） |

## 人工验收清单（类 C — 未跑真机不得标通过）

### 播放 / Loop
- [ ] 客户端 Loop / Stop / Seek 控制器真实顺序（≠ B harness `engine.clear` 复播）
- [ ] Loop ≥3 轮后世界与音频听感一致

### 建造 / 世界
- [ ] 真实 Minecraft 权威世界全区域 BlockState 与 Export `prepareFrameFromState` READY 门禁
- [ ] LAYER_REVEAL / BUILD 在真机区块加载下的进度与残留清理

### 相机 / 画面
- [ ] GPU 画面：Camera 位姿 / FOV（B 类 `CameraSample` 无 FOV 字段）
- [ ] Flash / Tint / Weather 视觉
- [ ] IMPULSE ParticleBurst 粒子可见性（Seek 不要求历史粒子；B 类只计触发次数）

### 音频
- [ ] 原生 OpenAL 设备失效后的可听音量（Master×Stem）与设备重连
- [ ] Stop 后 pending AudioMix 释放失败 → 设备恢复后 retry 听感正确（BB-297 C 对照）

### 导出 / 项目
- [ ] Export Cancel / Failure 后 journal 恢复与用户世界不被污染
- [ ] 完整视频编码器帧链
- [ ] 项目切换 / 关闭丢弃 Audio baseline（`discardBaseline`）无串台

## 已验证 / 未验证 / 剩余限制

**已验证（A/B）**：BB-285～303 代码路径；Reference Show 内存 forward/seek/loop；导出门禁；AudioMix pending 生命周期；Smart Auto-Map / 段落边界快照回滚；指纹跨语言契约；Composite 异常/corrupt 契约。

**未验证（C）**：上表人工清单全部保持待验；**未跑真机不得标通过**。

**剩余限制**：不实现 Phase 2；不新建第二套事务 / Playback·World 系统；1.6.6 Final 代码重构停止，进入人工验收。
