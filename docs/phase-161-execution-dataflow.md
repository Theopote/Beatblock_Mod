# Phase 1.6.1 — 执行数据流审计（BB-230 收尾 / Task E）

生产调用链（权威路径）：

```
Timeline Document
  → TimelineCompiler.compileForPlayback(document, engine, layerManager)
  → CompiledTimelineSnapshot (+ CompileDependencyStamp / fingerprint)
  → Preview / Formal Playback / Export 消费同一快照语义
```

## 三种模式是否共用编译快照语义

| 模式 | 入口 | 编译 | 求值 |
|------|------|------|------|
| Preview（Scrub） | `StagePlaybackCoordinator.syncPreview` | `compileForPlayback`；依赖戳变化或回退时重编 | `PlaybackEngine` + `dispatchStageEvent(previewOnly)` |
| Formal（正式播放） | `StagePlaybackCoordinator.syncFormal` / `compileAndLoadFormal` | 同一 `compileForPlayback`；热重载经 `pendingFormalProgram` | `PlaybackEngine.advance` / reconstruct seek |
| Export | `VideoExportFrameSampler.sample` | 导出前冻结的 `CompiledTimelineSnapshot` | `StageStateResolver.resolve` → digest / camera / VFX |

三者均以 `CompiledTimelineSnapshot` 为逻辑态权威；Preview / Formal 另有世界写入侧效应，Export 采样侧不读 live `Timeline`。

## 依赖修订是否完整（CompileDependencyStamp）

`CompileDependencyStamp.capture` 覆盖：

- `documentRevision`（Timeline documentGeneration）
- `stageObjectRevision` / `buildLayerRevision` / `presetCatalogRevision`
- `audioBindingRevision`（音频 clip 日程折叠）
- `compilerVersion` / `projectId`

Camera / Global VFX 变更通过 document / stageEvents generation 或 stamp 字段间接失效 Preview 缓存。正式程序热替换仍受世界 restore 门控（`pendingFormalProgram`）。

## 实际重复求值 / 旁路清单（不是仅按类名）

| 位置 | 行为 | 风险 / 备注 |
|------|------|-------------|
| `PlaybackStateDigest.playTo` 与 `reconstructAt` | 同一冻结快照上两种引擎路径求 Expected | 应用作交叉校验；二者都不是 Applied |
| `StageStateResolver.resolve` | 内部再调 `PlaybackStateDigest.reconstructAt` + `BuildProgressDigest.fromProgram` | Preview scrub / Export 共用；正确重复求值入口 |
| `ExportStageStateApplier.verifyDigestAlignment` | 舞台标签 + Applied digests / `MutationReceipt` | BB-250：Batch Success 与 Build Alignment 分离；`BuildAlignment`=`VERIFIED\|MISMATCH\|UNVERIFIED`；有 Expected BUILD 时必须有 Applied digests，receipt/NO_OP 不能冒充 |
| `StagePlaybackCoordinator.syncFormal` 在 `formalProgram == null` | 现场 `compileForPlayback(live Timeline, …)` | 正式驱动开始前的冷启动；一旦绑定应保持冻结程序 |
| `TimelineCompiler.compile(Timeline)` 无 engine | 可能残留 unresolved STEP | 仅检查/静态；`PlaybackEngine.load` / `compileForPlayback` 拒绝 STEP |
| Live Timeline 编辑路径 | UI / Command 写文档 | **不是**播放执行旁路；播放必须经编译快照 |

## 文档修改后预览失效

`syncPreview` 用 `CompileDependencyStamp.matches(lastPreviewDependencyStamp)` 与 `stageEventsGeneration` 判定失效；不匹配则丢弃 `previewProgram` 并重编。

## 导出冻结

导出管线持有启动时编译的 snapshot；`VideoExportFrameSampler` / `PresentationFrameProbe` / `StageStateResolver` 只读该快照，不回读可变 Timeline。

## Expected / Submitted / Applied / Rendered

- **Expected**：`PlaybackStateDigest` / `BuildProgressDigest.fromProgram` / `StageStateResolver`（编译程序理论态）
- **Submitted**：`BuildSequencer.snapshotSubmittedProgress()`（placedCount digest；**不得单独 VERIFIED**；BB-278 已删除 `snapshotAppliedProgress` 别名）
- **Applied**：世界 mutation 结算后 `BuildWorldProgressSampler` 读回权威 `BlockState` + **全区域核验**（BB-272/284）+ `MutationReceipt`（须 `hasConservedCounts`；BB-277 `NO_OP` 仅全零）+ `appliedFormalStageLabels`；前缀 digests 降为诊断
- **Rendered**：最终呈现（相机采样、VFX 包络、画面）；导出权威路径以全区域核验 + receipt 共决，标签对齐不等于世界写入成功

### BUILD 全区域 Applied 核验（BB-272 / BB-279 / BB-280 / BB-284）

`ExportPlaybackBridge.prepareFrameFromState`：journal restore 成功后、`tickExportReconstruction` 前捕获 `Map<BlockPos,BlockState>` baseline；有权威世界且 expects BUILD 时：

- **权威**：`BuildWorldProgressSampler.verifyFullRegion` + `MutationReceipt.isStrictSuccess` 共决 `VERIFIED`
- **诊断**：前缀 digests 不对齐只打 warn，**不再**单独否决（BB-284）
- Expected / Applied 统一 `BuildProgressDigest.progressKey`；核验按 Expected `eventId` 定位编译事件（BB-279；空白 target → `event:{stableSequence}`）
- 已完成前缀：`actual == desired`（PLACE_BUILD / DISSOLVE / LAYER_REVEAL）
- 未完成后缀：PLACE_BUILD → session baseline；**DISSOLVE → 前序已完成 PLACE_BUILD 材质**（缺则回退 baseline；BB-280）；**禁止**默认假设 AIR
- 不可读 / 缺 unfinished 证据 → `UNVERIFIED`；提前施工 / 错误材质 → `MISMATCH`

## Global VFX 消费链（BB-270/271 → BB-273～276）

```
ActiveGlobalEffectState.resolve(compiled.globalEvents, t)
  → CONTINUOUS / FINITE_ENVELOPE / IMPULSE（GlobalEffectActiveWindow）
  → audioMixByChannel：每通道独立 last-writer（BB-273）
  → Preview/Formal/Export overlays：PresentationStateCoordinator.applyResolved
       · Lighting（含 legacy Lighting→EnvironmentLighting）/ Tint / Flash
       · Weather：编辑器打开期间由 EditorWeatherIsolation 接管视觉天气；时间轴事件覆盖默认晴天；关闭 UI 后恢复原生梯度
       · AudioMix（BB-281/282）：baseline + 全通道合成一次 `StemMixer.applyResolvedGains`
            effective = clamp(masterGain × stem.gain)；master 是总线增益，不是茎覆盖
       · IMPULSE（ParticleBurst）不 reconstruct
  → Export 采样：ExportVfxState.resolve（fingerprint = eventId + payload + 全通道稳定排序）
  → Export 会话恢复：ExportPresentationSnapshot 拥有 weather/stemGains；
       restoreExportVfxOverlays 仅 overlays（不双写天气）
```

生命周期（BB-283）：Stop / UI Close / Project Switch / Export End·Cancel（isolation 释放后）调用 `clearAfterIsolationReleased` + `discardBaseline`。`PresentationBaseline` 绑定 `StemMixer.stemGeneration()` 与 world identity；stem 批次替换 / clear 使 audio baseline 失效并重捕。`ProjectRuntimeResetService` 经 `BeatBlockClientDriver.clearPresentationAfterProjectReset` 统一清理。导出失败时 isolation 门控保留 journal 恢复责任。
## BUILD 可见集 vs 预加载集（BB-252）

- `ResolvedStageState.requiredBuildBlockPositions`：time T **仍可见**的方块
- `ResolvedStageState.requiredMutationPositions`：已发生 BUILD/DISSOLVE/PLACE/CLEAR 触及的并集（含已消隐）
- `ExportChunkPreloader` / `ExportStageStateApplier.ApplyPlan` 只消费 mutation 并集做 chunk preload

## BUILD 操作类型（BB-253/254）

`BuildOpKind`：`PLACE_BUILD` / `DISSOLVE` / `LAYER_REVEAL`（有 layer 时优先 Reveal）。Digest 与 `BuildSequencer.schedule` 共用。支持：单 BUILD；完整 BUILD 后完整 DISSOLVE。重叠组合由 `BuildCompositionValidator` 警告（完整世界合成 → Phase 2.2）。

## Camera Anchor（BB-259/262–264）

正式驱动 / 导出启动捕获 `FrozenCameraAnchor`；`ExportRun.cameraAnchor` 持有不可变副本，`scheduleNextFrame` 禁止读 live player。求值统一走 `CompiledCameraTrack`。`sampleAtExportTime`：若已绑定 compiled playback，null sample = gap/释权，**不回退** preview/live 文档。预览缓存键 = `identityHashCode(timeline) + documentGeneration`；UI close / project switch / export end 清缓存。

## 结论（1.6.1 → 1.6.5 Final Closeout / BB-279～284）

Preview / Playback / Export 在逻辑态上对齐同一编译快照语义。导出 BUILD：Submitted ≠ Applied；**全区域核验 + MutationReceipt 共决** `VERIFIED`（前缀 digests 仅诊断）；DISSOLVE 未完成区绑前序 PLACE 材质；缺证据 / 不可读 → `UNVERIFIED`；unsupported composition → `UNVERIFIED`；receipt `NO_OP` 仅全零、须守恒。Camera：ExportRun 冻结 Anchor + Compiled 求值。VFX：多通道 AudioMix（Master×Stem 一次合成）+ PresentationBaseline（mixer generation / world identity）；统一 `applyResolved`；IMPULSE 不 reconstruct。

## Phase 1.6.6 续（BB-285～289）

执行遗漏与端到端一致性专项，见 [phase-166-e2e-matrix.md](phase-166-e2e-matrix.md)。要点：无 AudioMix 不接管混音器；OpenAL 恢复保留 Master×Stem；Baseline 绑 Mixer 实例 + `resourceGeneration`；LAYER_REVEAL 未完成区用 session baseline；导出门禁用 `VerificationFailure` 结构化原因。完成后停止，不自动进入 Phase 2。
