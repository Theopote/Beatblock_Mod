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
| `ExportStageStateApplier.verifyDigestAlignment` | 舞台标签 + 可选 Applied digests / `MutationReceipt` | Phase 1.6.3：已移除理论自比；`buildProgressAppliedVerified` 标记是否完成 Applied 核验（BB-239） |
| `StagePlaybackCoordinator.syncFormal` 在 `formalProgram == null` | 现场 `compileForPlayback(live Timeline, …)` | 正式驱动开始前的冷启动；一旦绑定应保持冻结程序 |
| `TimelineCompiler.compile(Timeline)` 无 engine | 可能残留 unresolved STEP | 仅检查/静态；`PlaybackEngine.load` / `compileForPlayback` 拒绝 STEP |
| Live Timeline 编辑路径 | UI / Command 写文档 | **不是**播放执行旁路；播放必须经编译快照 |

## 文档修改后预览失效

`syncPreview` 用 `CompileDependencyStamp.matches(lastPreviewDependencyStamp)` 与 `stageEventsGeneration` 判定失效；不匹配则丢弃 `previewProgram` 并重编。

## 导出冻结

导出管线持有启动时编译的 snapshot；`VideoExportFrameSampler` / `PresentationFrameProbe` / `StageStateResolver` 只读该快照，不回读可变 Timeline。

## Expected / Applied / Rendered

- **Expected**：`PlaybackStateDigest` / `BuildProgressDigest.fromProgram` / `StageStateResolver`（编译程序理论态）
- **Applied**：正式播放派发后的 `appliedFormalStageLabels`、`MutationReceipt`、可选 Applied `BuildProgressDigest`（Phase 1.6.3 / BB-239）
- **Rendered**：最终呈现（相机采样、VFX 包络、画面）；导出权威路径以 receipt / Applied digests 核验，标签对齐不等于世界写入成功

## BUILD / DISSOLVE 多事件（BB-248 / 1.6.3）

`BuildProgressDigest.fromProgram` 按 target 保留**最后**覆盖事件；`StageStateResolver.collectRequiredBuildBlocks` 只消费该 `eventId` 对应事件的方块序，并用 `visibleBlocks` 区分 BUILD 前缀与 DISSOLVE 剩余后缀。

## 结论（1.6.1 → 1.6.3）

Preview / Playback / Export 在逻辑态上对齐同一编译快照语义。导出 BUILD 核验不得再做 `fromProgram` 自比；无 Applied 证据时 `buildProgressAppliedVerified=false`，权威路径以 `MutationReceipt`（及可选 Applied digests）门禁。
