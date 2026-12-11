# Phase 1.6.6 — End-to-End Execution Consistency

基准提交：`7c5cffe`（Wave A）。本阶段冻结 Timeline / Playback / Presentation 权威，Wave B 补真实执行路径与恢复契约。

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

## Reference Show v1

可编程 fixture：`src/test/java/com/beatblock/phase166/ReferenceShowV1.java`（30s）。

- Camera：`TRACK_ID_CAMERA` PATH clips + keyframes；gap 6–9s release；固定 `CAMERA_ANCHOR`
- 音频：`src/test/resources/phase166/{bass,high}.wav`（`RANDOM_SEED` 派生 PCM）；Master + bass + high AudioMix
- LAYER_REVEAL：captured = emerald；`baselineWorld` 供 Loop / Export 恢复
- 核验点：15s

## 路径一致性入口

| 路径 | 测试 | 类 | 生产入口 |
|------|------|----|----------|
| Forward continuous advance | `Phase166ExecutionPathConsistencyTest.forwardSeekAndBackwardReconstructAgreeAtVerifyPoint` | B | `PlaybackEngine.advance` → schedule → `contributeExistenceMutations` |
| Jump seek reconstruct | 同上 / `seekReconstructTo` | B | `PlaybackEngine.seek(RECONSTRUCT_STATE)` |
| Backward reconstruct | `advanceThenBackwardReconstruct` | B | baseline restore + reconstruct |
| Real Loop ≥3 | `realLoopThreeRoundsMatchAtVerifyPoint` | B | duration → restore baseline → reload → replay |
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

## 人工验收清单（类 C — 无法在纯单元环境覆盖）

- 真实 Minecraft 权威世界全区域 BlockState 与 Export `prepareFrameFromState` READY 门禁
- 原生 OpenAL 设备失效后的可听音量（Master×Stem）与设备重连
- GPU 画面：Camera / Flash / Tint / Weather 视觉
- IMPULSE ParticleBurst 粒子可见性（Seek 不要求历史粒子；B 类只计触发次数）
- Export Cancel / Failure 后 journal 恢复与用户世界不被污染

## 已验证 / 未验证 / 剩余限制

**已验证（A/B）**：BB-285～296 代码路径；Reference Show 在内存执行 forward/seek/loop 同点世界与有状态 VFX/音频一致；导出门禁分场景；OpenAL 恢复与释放失败契约。

**未验证（C）**：真机权威世界端到端、原生 OpenAL 听感、完整视频编码器帧链。

**剩余限制**：不实现 Phase 2.2 任意 BUILD 合成；不新增第二套 Playback·World 系统。Wave B 完成后停止，等 Final / 人工验收，不自动进入 Phase 2。
