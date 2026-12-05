# 工程格式（.osc）

`.osc` 是 JSON 轻量工程文件，保存时间线、图层、编舞与元数据。

## 当前稳定 Schema

```json
{
  "format": "beatblock.osc",
  "schemaVersion": 5,
  "projectId": "...",
  "projectPath": "...",
  "timelineName": "...",
  "audioPath": "...",
  "durationSeconds": 60.0,
  "bpm": 120.0,
  "markers": [],
  "stageObjects": [],
  "buildLayers": [],
  "buildLayerGroups": [],
  "animationTracks": [],
  "choreography": { }
}
```

- **新保存**只写 `schemaVersion`（当前为 `5`），不再写 legacy `version`
- **加载**时由 `OscProjectMigration` 链式升级旧工程

## 两套版本命名空间

| 字段 | 状态 | 说明 |
|------|------|------|
| `version` | **已冻结**（1–4） | 预 Creator Alpha 时期的 legacy 格式；仅用于读取旧工程 |
| `schemaVersion` | **长期演进** | Creator 稳定格式；当前稳定版本 = **5** |

**常见疑问：** 为什么 legacy `version: 4` 会先迁移成 `schemaVersion: 3`？

两者属于**不同命名空间**。跨命名空间步骤 `LegacyFormatV4ToCreatorSchemaV3Migration` 写入 `format` + `schemaVersion` 并移除 legacy `version`；随后依次执行 `CreatorSchemaV3ToV4Migration` 与 `CreatorSchemaV4ToV5Migration` 升级到当前版本。schema 5 将全部 `StageObject`（含图层持有与独立对象）统一收纳至顶层 `stageObjects[]`，`buildLayers[]` 仅保存 `stageObjectId` 引用及含压缩 BlockEntity NBT 的 `capturedStates`，彻底消除重复方块数据。

## 迁移链（legacy `version` 已冻结 + `schemaVersion` 演进）

| 类名 | 步骤 | 变更 |
|------|------|------|
| `LegacyFormatV1ToV2Migration` | 1 → 2 | 引入 `buildLayers` |
| `LegacyFormatV2ToV3Migration` | 2 → 3 | `markers`、`animationTracks`、`durationSeconds`、`bpm` |
| `LegacyFormatV3ToV4Migration` | 3 → 4 | 可选 `choreography` |
| `LegacyFormatV4ToCreatorSchemaV3Migration` | legacy 4 → **schema 3** | `format` + `schemaVersion`，移除 legacy `version` |
| `CreatorSchemaV3ToV4Migration` | schema 3 → **schema 4** | 新增可选 `stageObjects[]`（独立 StageObject 持久化） |
| `CreatorSchemaV4ToV5Migration` | schema 4 → **schema 5** | 将 `buildLayers[].blocks` 提升合并至顶层 `stageObjects[]`，消除重复方块存储 |

今后新增格式变更只增加 `schemaVersion` 迁移，**不再**扩展 legacy `version`。

## 主要段落

| 字段 | 说明 |
|------|------|
| `animationTracks` | 动画 / 摄像机 / 全局 / feature / 建造轨 |
| `buildLayers` | 图层方块快照、可见性、绑定 clip、压缩的 BlockEntity NBT 快照 |
| `choreography` | `ChoreographyPlan` + `AutoMapConfig` |

## 读写入口

- `com.beatblock.timeline.project.OscProjectStore`
- `com.beatblock.timeline.project.migration.OscProjectMigration`
- `com.beatblock.timeline.project.migration.OscSchemaVersions`

## 回归测试

- 单元：`OscProjectMigrationTest`、`OscProjectStoreTest`
- 作品级：`src/test/resources/projects/*.osc`（Golden Project）

## 相关文档

- [creator-workflow.md](creator-workflow.md) — 保存与备份建议
- [timeline-model.md](timeline-model.md) — 轨道与事件语义
