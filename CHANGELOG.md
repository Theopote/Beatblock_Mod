# Changelog

本文件记录 BeatBlock 面向用户与集成方的**显著变更**。日常开发细节见 Git 提交历史。

格式基于 [Keep a Changelog](https://keepachangelog.com/zh-CN/1.0.0/)。

## [Unreleased]

### Added

- `.osc` Creator Schema **v5** 与链式迁移（legacy → schema 3→4→5）；图层方块数据统一至顶层 `stageObjects[]`
- Phase 0.1–0.5 基础设施：音频路径/身份安全、跨平台 CI 门禁、世界变更 Journal 恢复隔离、`WorldMutationCapability` 联机施工降级
- Phase 1.1 时间语义文档：`docs/TIME_SEMANTICS.md`；`TimeUtils` 有限值 / 半开区间 / 导出帧数辅助
- 官方 Golden Project 作品级回归（`src/test/resources/projects/`）
- 视频导出帧级同步与 Range 模式、导出后打开目录等创作者向能力
- 隐藏图层写入确认对话框；字体与嵌套依赖许可材料
- 质量基线文档：`docs/QUALITY_BASELINE.md`、产品主线 `docs/CREATOR_MATURITY_ROADMAP.md`

### Changed

- 文档分工：`OPTIMIZATION_ROADMAP` 保留历史优化记录；未来开发以 Creator Maturity 路线图为准
- Clip / 连续效果有效区间统一为半开 `[start, end)`；瞬时事件按 `eventTime ≤ t` 到期（`EVENT_EPSILON` 仅用于回退检测）
- 单人整合服为权威施工核心支持；多人协议包明确为未接线脚手架（Phase 9）
- M7-4 状态改为「脚手架完成 / 未接线」，避免误读为完整多人同步已完成
- `fabric.mod.json` 联系地址更正为 `Theopote/Beatblock_Mod`

### Fixed

- Marker 与音频分析帧的非有限时间/能量不再进入排序与编译：统一归一化为 0（审计 A12 及同类值对象）
- 视频导出 drain 有界超时，阻塞的编码管道不再占死 finalizer，超时不发布半成品（审计 A18）
- 工程打开/新建双重失败（提交与恢复均失败）时明确提示文档可能不一致（审计 A13）
- 命令 pending 事务类型不可被晚到回调改写（审计 A14）；播放器/混音/音频资产非有限值统一归一化
- 干净缓存下 SpotBugs 依赖校验补齐 log4j module 校验和，构建门禁可复现
- 视频导出设置在领域入口拒绝 null 输出路径与非正尺寸，避免非法参数进入编码（审计 A22）
- 文档链接检查递归覆盖 `docs/` 子目录、语言键检查新增空值与占位符一致性门禁（审计 A29/A32）
- `gradlew` 恢复可执行位，Linux/macOS 可直接 `./gradlew` 构建
- TimelineClock 负数 duration 不再污染播放头；非有限时间输入拒绝且不改内部状态（BB-088/089）
- 相邻音频 Clip 边界唯一归属；Seek 与分段播放共用半开查询（BB-090）
- 视频导出接近整数帧的浮点误差不再多出一帧；帧索引校验上限（BB-092/093）
- 世界 Journal 隔离重入、粘性 `MUST_RESTORE`、Barrier 跟踪与播放期 Future 回收
- 恢复期间禁止旧施工重试；BuildLayer 区块加载隐藏写入受恢复门禁约束
- 联机/无整合服不再虚报 `APPLIED`；导出前增加权威施工能力预检
- 音频路径拒绝越界、UNC 与符号链接逃逸；ffmpeg/Python 子进程可中断与超时清理

### Verification

- 以 `docs/QUALITY_BASELINE.md` 中**实测**数字与 CI 工件为准（勿沿用历史估算）

## [0.1.0] - 2026-06

### Added

- ImGui 时间轴编辑器、建造图层、方块动画引擎
- Python 音频分析、Smart Auto Map 初稿生成
- `.osc` 工程持久化、摄像机轨、全局 VFX 轨
- `TimelineCompiler` 与 `CompiledTimelineSnapshot` 正式播放路径

[Unreleased]: https://github.com/Theopote/Beatblock_Mod/compare/v0.1.0...HEAD
[0.1.0]: https://github.com/Theopote/Beatblock_Mod/releases/tag/v0.1.0
