# Smart Auto Map

Smart Auto Map 在**编辑时**根据音乐结构与舞台资源生成时间轴**初稿**，经 `TimelineDraftWriter` 写入并可 Undo。属于创作辅助，不是播放路径。

## 流程

```
Beatmap + StageObject / BuildLayer
        ↓
MusicStructure（Bar / Phrase / Section / Repeat）
        ↓
ChoreographyPlan（含 musicalStructure 段）
        ↓
SmartAutoMapEngine / AnimationBindingEngine
        ↓
Timeline 动画轨 / 摄像机轨 / 全局事件初稿
```

## 核心类型

| 类型 | 作用 |
|------|------|
| `ChoreographyPlan` | 段落计划、动作/镜头短语、密度曲线 |
| `ChoreographyPlan.MusicalStructure` | Bar / MusicalPhrase / RepeatGroup（structure v2） |
| `MusicalStructureMapper` | `MusicStructure` 分析结果 → 编舞计划音乐层 |
| `AutoMapConfig` | 特征 → 舞台目标映射 |
| `AutoMapRule` | 频段阈值、动画类型、强度 |
| `CameraShot` | 带主体的镜头（subject / framing / movement） |
| `CameraDirector` | 由段落与舞台对象生成 `CameraShot` 列表 |

## 编舞持久化

`ChoreographyPlanPersistence` 将计划写入 `.osc` 的 `choreography` 段（见 [project-format.md](project-format.md)）。

Beatmap 导入时，`ChoreographyPlanSeeder` 会写入段落与小节结构；若已有动作/镜头短语则仅刷新结构层。

## Spatial Pattern 冻结（Creator Alpha）

Alpha 阶段冻结现有 `SpatialMotifId` 集合，**不再增加**新的空间 pattern。作品质量优先依赖 Phrase Instance 决策、Budget、Conflict、连续性与 Showcase 审美回归（见 [creator-alpha-showcase.md](creator-alpha-showcase.md)）。

## 与播放器边界

- 自动映射只在用户触发或导入时运行一次
- 生成结果为普通 `TimelineAnimationEvent` / 摄像机事件
- 正式播放仅编译第 2 层已有事件

## 相关代码

- `com.beatblock.automap.engine.SmartAutoMapEngine`
- `com.beatblock.automap.choreography.*`（含 `ChoreographyQualityEvaluator` 编舞质量量化评估器）
- `com.beatblock.automap.camera.CameraDirector`
- `com.beatblock.timeline.generation.TimelineDraftWriter`
