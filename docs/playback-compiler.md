# 播放编译器（Playback Compiler）

编辑层 `Timeline` 在**正式播放**与**视频导出**前编译为不可变 `CompiledTimelineSnapshot`。播放器与导出帧采样只消费该快照。

## 数据流

```
Timeline (+ BuildLayerManager + BlockAnimationEngine + AudioClip schedule)
        ↓
CompileDependencyStamp.capture   (轻量修订号，每 tick 可算)
        ↓
TimelineValidator
        ↓
TimelineCompiler  (COMPILER_VERSION = 2)
        ↓
CompiledTimelineSnapshot
        ├── stageEvents / compiledStageEvents
        │     (target blocks/center/sorting/stagger, orderedBlocks, frozen preset channels)
        ├── cameraTrack
        ├── buildLayers
        ├── markers
        ├── globalEvents
        ├── audio reference + CompiledAudioClip[] schedule
        ├── referenceBeatTimes / bpm / duration
        ├── CompiledProgramMetadata
        │     (projectId, sourceRevision, sourceFingerprint, dependencyStamp)
        └── validationReport
```

## 编译 API

```java
TimelineCompiler.compile(timeline);                          // 静态检查 / 无舞台上下文
TimelineCompiler.compile(timeline, engine, layerManager);    // 通用编译（无 engine 时可能残留 STEP）
TimelineCompiler.compileForPlayback(timeline, engine, layers); // Preview / Play / Export
```

`StagePlaybackCoordinator` 与导出路径使用 `compileForPlayback`；`PlaybackEngine.load` 拒绝仍含 unresolved STEP 的快照。

## 依赖戳 vs 指纹 vs projectId

| 机制 | 用途 | 内容 |
|------|------|------|
| `CompileDependencyStamp` | Preview / Export **freshness**（`isSnapshotCurrent`） | projectId + document/stage/layer/preset/audio 修订号 + compilerVersion；**禁止**每帧全量 SHA |
| `CompiledProgramFingerprint` | 可执行内容身份（回归 / 缓存诊断） | stage target / orderedBlocks / preset channels / camera / global / markers / layers / **per-clip audio schedule** |
| `projectId` | 工程身份 | 不能单独充当 freshness；换工程不得复用旧快照 |

Preview（`StagePlaybackCoordinator.syncPreview`）与 Export（`VideoExportPreflight.isSnapshotCurrent(..., engine, layers)`）共用同一套 stamp 比较。

## 校验策略

`TimelineValidator` 规则示例：

| 规则 | 严重性 |
|------|--------|
| 重复 event id | ERROR |
| 未知 animation preset | ERROR |
| 事件超出时间线 | WARNING |
| BUILD 引用缺失图层 | WARNING |
| 音频文件不存在 | WARNING |

`CompilePolicy.STRICT` 遇 ERROR 失败；`SKIP_INVALID_EVENTS` 可跳过部分事件（不绕过 fatal）。

## Metadata 与缓存失效

`Timeline.setMetadata`：

- **same-value**：写入与现值相等 → 不 bump `documentGeneration`
- **runtime / UI**（不 bump）：`activeAudioClipId`、`awaitingAnalyzedBeatmap`、`clipLabel_*`
- **content**：其余键 bump，使 stamp / 导出预检失效

导出预检 `Request.cacheKey` 对时间范围使用 `Double.doubleToLongBits`（亚毫秒可区分）。

## 播放语义

- `PlaybackEngine.advance` / `seek(RECONSTRUCT_STATE)` 派发已编译事件
- `PlaybackStateDigest` 用于回归：playTo 与 reconstructAt 在探针时刻应一致
- `CompiledProgramFingerprint` 标识可执行内容哈希
- `CompiledAudioClip` 冻结 clip 时间表（含 `explicitImport` / containment root）；静音间隙由区间推导，无 leading/trailing silence 字段；mux 仍为单文件直至 Phase 7 splice

## Phase 1.4 播放状态机与时间权威

- **时间权威**：Timeline / `PlaybackSession` 时钟连续推进；音频仅在有声区间作为高精度同步源
- **静音间隙**：`PLAYING_SILENT` — 不 `clock.pause()`，不跳过 BUILD/Camera/VFX；正式驱动绑定快照 `audio().clips()`，不中途回读 live `clipAudioPath_*`
- **相位**：`STOPPED → PREPARING → PLAYING_AUDIO | PLAYING_SILENT → PAUSED | RECONSTRUCTING → FAILED`（概念态，复用现有类型）
- **异步音频身份**：desired clip/path/root + generation；欲望变化必须再进 `requestLoad`（A→B→A 取消 B）；同资产相邻 clip 复用 backend 只 seek source
- **Seek / Loop**：显式 Seek/Loop 始终 `requestWorldReconstruct`；tick 抖动另有稳定性 epsilon；Loop wrap 先 restore 再 replay
- **Restore**：进入 RESTORING/FAILED 时暂停真实设备输出（不仅跳过 `MusicPlayer.tick`）；FAILED 不自动 resume
- **Hot reload**：compile → pause/freeze → restore → switch snapshot → reconstruct → sync audio → resume；compile/restore 失败保留旧 program

## Phase 1.4.1 播放事务与时钟权威收口

- **唯一时钟驱动**：`BeatBlockClientDriver` 在 REALTIME 下调用 `PlaybackSession.tick(delta)`；`PLAYING_SILENT` 用 `TimelineClock.update`，UI 不承担推进
- **间隙不跳时**：clip 结束后 clamp 到 end 再进静音；禁止把 playhead 跳到 `next.start`
- **异步 seek 冻结**：`MusicPlayer.PendingLoad` 持有 `seekSeconds` / `playWhenReady`；pending 期间旧 backend `tick` 不得覆盖目标
- **Stop**：`resetPlayhead`，不再走会重新加载的普通 `seek(0)`
- **Restore 事务**：Freeze → Restore → Reconstruct → `syncPlayhead` → `completeTransportAfterReconstruct`（只认最新 `userWantsPlaying`）
- **Hot reload 原子提交**：`pendingFormalProgram` 直至 CONFIRMED；RESTORING 不替换 `formalProgram`；失败保留旧快照；paused 不得因 driving 自动 play
- **正式绑定**：`bindFormalProgram(snapshot)`；已绑定空 schedule ≠ 未绑定；禁止 live metadata 回退

## Phase 1.4 Final Closure checklist

- **统一 reconstruct 收口**：`finishFormalReconstruct` → barrier settle → `completeTransportAfterReconstruct`；首播 / Seek / Loop / HotReload / FAILED retry 共用，不再仅 Hot Reload 恢复运输
- **RECONSTRUCTING 意图冻结**：Seek 只更新 playhead + intent；Play/Pause 只翻 `userWantsPlaying`；退出相位仅经 `completeTransportAfterReconstruct`
- **Settle 屏障（BB-147）**：`mutationBarrier.poll().canProceed()` 前不 resume；未 settle 时 latch `pendingTransportResumeTarget`，后续 `syncFormal` 再完成
- **异步音频终态（BB-144/145）**：pending seek 不按旧 duration clamp；`play`+pending 静音旧 backend；PREPARING 失败不自旋
- **单一时钟权威（BB-146）**：formal-bound `syncClockDuration` 用冻结时长；`renderRulerOnly` / UI 不得在 formal driving 时 `syncFromAudio`
- **静音边界（BB-148）**：`PLAYING_SILENT` tick 将步进 clamp 到 delta 窗内下一有声 clip start

## Phase 1.4 Production Integration Fix

- **不可重入（BB-149）**：`driving=true` 在 `reconstructFormalAt` 之前；重建 resume 走 `resumeTransportAfterReconstruct`，不调用 `DriveControl.startDriving`
- **Settle 三态（BB-150/151）**：`ReconstructSettle.WAITING|READY|FAILED`；禁止把 `BarrierResult.canProceed` 当成功；`engine.tick` 冲刷目标 BUILD 后再 resume
- **最新意图（BB-152）**：新 Seek 提升 reconstruct generation，作废旧 `pendingTransportResumeTarget`
- **异步意图清除（BB-153）**：Pause/Restore/Stop 无条件 `MusicPlayer.pause()` 清 `playWhenReady`
- **Loop 统一（BB-154）**：有声 / 静音 Loop 均走 `seek(loopIn)`

## 隔离与不可变

- 编译后修改 live `Timeline` / StageObject / BuildLayer / 预设目录 **不会**改变已加载快照
- `BlockInfluencePreset` / `ChannelSpec` 为不可变拷贝；`AnimationLibrary.register` 以新实例替换，不就地改通道
- 摄像机正式路径只读 `CompiledCameraTrack`，不采样 live 文档
- 未烘焙 `dispatchModel=STEP` 在编译期展开为 BURST
- 视频导出通过 `prepareExportFrameFromSnapshot` 冻结同一快照

## 线程模型

| 子系统 | 线程 |
|--------|------|
| Timeline 结构变更 | Client game/render 线程（`ClientThreadGuard`）；共享结构使用快照，复合命令须串行 |
| 编译 / 加载快照 | Client（播放开始前） |
| 世界方块写入 | Server 逻辑线程 |
| 分析 / ffmpeg | Worker → 回调切回 Client |

完整 2026-06 笔记见 [archive/2026-06/THREADING_CONTRACT.md](archive/2026-06/THREADING_CONTRACT.md)。

## 相关代码

- `com.beatblock.timeline.playback.TimelineCompiler`
- `com.beatblock.timeline.playback.CompileDependencyStamp`
- `com.beatblock.timeline.playback.CompiledProgramFingerprint`
- `com.beatblock.timeline.playback.CompiledAudioClip`
- `com.beatblock.timeline.playback.PlaybackEngine`
- `com.beatblock.client.StagePlaybackCoordinator`
- `com.beatblock.client.export.VideoExportPreflight`

## 历史阶段笔记

- [timeline-compiler-2-phase-a.md](archive/2026-06/timeline-compiler-2-phase-a.md)
- [timeline-compiler-2-phase-b.md](archive/2026-06/timeline-compiler-2-phase-b.md)
- [timeline-compiler-2-phase-c.md](archive/2026-06/timeline-compiler-2-phase-c.md)
