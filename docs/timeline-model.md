# 时间轴模型

BeatBlock 的**权威编辑层**是 `Timeline`：轨道（Track）、片段（Clip）、事件（Event）与元数据。播放器不直接读取可编辑文档。

## Clip / Track / Event 契约（Phase 1.2）

| 主题 | 契约 |
|------|------|
| Clip 时间窗 | 半开区间 `[start, end)`；相邻 `A.end == B.start` 时归属 **B** |
| Split | 左 `[start, split)`，右 `[split, end)`；`time >= split` 的事件归右 |
| Move | 保持 duration；`start = max(0, newStart)` 后再算 `end`；事件随 start 平移 |
| Trim（左缘） | start 增大且 end 不变 → `clipAudioSourceStartSeconds` 增加同等 delta |
| Trim（右缘） / Slip 文档 | 右缘不改 source start；Slip（只改媒体入点）由属性/元数据表达，生产路径以 trim/split/move/copy 为准 |
| Identity | Track / Clip / Event ID 非空且时间线内唯一（`TimelineValidator`） |
| 音频重叠 | 主音频轨半开区间重叠 → `audio_clip_overlap` **错误**（无混音） |
| 其它轨重叠 | Animation / BUILD / VFX / Camera 重叠允许 |
| 静音间隙（BB-101） | 间隙 = 静音区，时间线语义上继续走；Pause-on-gap 行为改到 Phase 1.4 |

### 音频片段元数据

| Key | 含义 |
|-----|------|
| `clipAudioPath_{id}` | 媒体路径 |
| `clipAudioAssetId_{id}` / `clipAudioKey_{id}` | 运行时资产身份 |
| `clipAudioPathExplicitImport_{id}` | 显式导入特权 |
| `clipAudioSourceStartSeconds_{id}` | 媒体入点（秒），默认 `0`；写入 `.osc` `clipMetadata` 白名单；无 Schema bump |
| `clipLabel_{id}` | 显示标签 |

本地媒体时间：`sourceStart + (timelineTime - clipStart)`；逆映射 `t_timeline = clipStart + t_source - sourceStart`（`TimelineAudioBindingSupport`）。

### 音频资源边界与特征回填（Phase 1.2.1）

| 主题 | 契约 |
|------|------|
| Persist | `clipAudioSourceStartSeconds_` 随 `.osc` 保存/加载；缺省 `0` |
| Undo / merge | `ClipDragStateSnapshot.sourceStartByClipId` 存绝对值；禁止 delta 二次叠加 |
| Asset bounds | `AudioAsset.getDurationSeconds() > 0` 时强制 `0 ≤ sourceStart` 且 `sourceStart + clipDuration ≤ assetDuration`；未知时长仍禁止负入点左扩 |
| Feature map | 仅映射源窗 `[sourceStart, sourceStart + duration)`；多片段独立贡献；重分析替换片段窗内旧填入 |
| Export audio | 编辑过的 source 范围（`sourceStart > 0` / 多 path 绑定 / 非整段素材）在 Include Audio 时 **blocking**；Phase 1.3 冻结 `CompiledAudioClip`，Phase 7 做 splice |
| Clipboard | 空音频片段（无事件）禁用 copy/cut/duplicate，避免空剪贴板污染 |

## 轨道类型

| 轨道 ID / 类型 | 内容 |
|----------------|------|
| `audio` | 参考波形与时长（不驱动方块）；片段半开不重叠 |
| `animation_block` / `animation_auto` | 舞台事件（`TimelineAnimationEvent`） |
| `animation_block_feature_*` | 按频段分的 feature 轨 |
| `build_layer_*` | 建造还原 BUILD 片段 |
| `camera` | 摄像机关键帧与路径段 |
| `global` | 全局 VFX / 灯光 / 天气 |

## StageEvent（`TimelineAnimationEvent`）

核心字段：

- `timeSeconds` / `durationSeconds`
- `targetObjectId` → `RuntimeStageObject`
- `animationTypeId` → `BlockInfluencePreset`
- `parameters`：动作模式、STEP/BUILD 扩展、播放语义等

动作模式（`TimelineAnimationActionMode`）：

- `ANIMATE` — 影响维度动画（可 TRANSIENT 或 STATEFUL）
- `BUILD` — 按图层还原方块
- `PLACE` / 控制类 — 状态写入

**Preset + Target + Time = StageEvent**。无目标时可先 UNBOUND，后补绑定。

## CameraEvent

摄像机轨上的 `Clip` + `TimelineEvent`：

- `CAMERA_KEYFRAME` — 位置、yaw/pitch
- `CAMERA_SEGMENT` — `CameraSegmentKind`（PATH / DOLLY / ORBIT / CRANE / SHAKE）

编译后进入 `CompiledCameraTrack`（见 [playback-compiler.md](playback-compiler.md)）。

## GlobalEvent

全局轨事件，编译为 `CompiledGlobalEvent` + 强类型 `GlobalEventPayload`：

- 环境光、屏幕色调、闪屏、天气、粒子等
- 部分为 STATEFUL（导出帧合成时持续生效）

## 方块影响维度

三种演出共用同一求值器（`BlockInfluenceEvaluator`）：

| 维度 | 含义 |
|------|------|
| EXISTENCE | 方块出现/消失 |
| TRANSFORM | 位移、旋转、缩放 |
| APPEARANCE | 颜色、材质脉冲 |
| VFX | 粒子等独立效果 |

历史细节见 [archive/2026-06/block-influence-dimensions.md](archive/2026-06/block-influence-dimensions.md)。

## STEP 序列

- **推荐**：工具栏「烘焙 STEP」→ 展开为多个带绝对时间的 BURST 事件，便于继续编辑
- **播放**：保留 `dispatchModel=STEP` 时，`TimelineCompiler` 在编译期冻结为多个 `CompiledStageEvent`；播放器只消费冻结结果，不在首次调度时展开

规划器：`StepSequencePlanner`、`PacingStrategy`、`DistancePacing`。

## 持久化

`.osc` 中 `animationTracks` 保存轨道 JSON；详见 [project-format.md](project-format.md)。

## 相关代码

- `com.beatblock.timeline.Timeline`
- `com.beatblock.timeline.TimelineOperations`
- `com.beatblock.timeline.project.TimelineAnimationPersistence`
