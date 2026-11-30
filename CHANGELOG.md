# Changelog

本文件记录 BeatBlock 面向用户与集成方的**显著变更**。日常开发细节见 Git 提交历史。

格式基于 [Keep a Changelog](https://keepachangelog.com/zh-CN/1.0.0/)。

## [Unreleased]

### Added

- `.osc` 链式迁移框架（legacy `version` 1–4 → `schemaVersion` 4）
- 官方 Golden Project 作品级回归（`src/test/resources/projects/`）
- 视频导出帧级同步回归（`VideoExportFrameClock` / `VideoExportFrameSampler`）
- 隐藏图层写入确认对话框，展示维度、图层、方块/区块数量和边界
- 字体与嵌套依赖许可、第三方通知及 LGPL/OFL 对应来源材料
- JSON、音频、Python 分析配置与子进程输出的资源上限保护

### Changed

- 文档重组：核心设计文档集中于 `docs/`，历史审计材料移至 `docs/archive/2026-06/`
- 视频导出改为基于编译快照驱动舞台状态，与镜头/VFX 对齐
- Python 分析依赖、Demucs 模型及模型下载固定版本、大小与 SHA-256

### Fixed

- 保存路径不再信任工程内嵌元数据；隐藏图层写入世界前要求明确确认
- BUILD / PLACE / CLEAR 统一回滚未加载区块并保存容器 NBT；工程切换先恢复旧世界状态
- 所有舞台动作消费编译期冻结目标、顺序和状态；非零播放头与显式前向/后向 seek 只重建有效状态，不补发历史瞬态事件
- 舞台重建按时间结算活跃 BUILD 后再应用后续 CLEAR/PLACE，保持与顺序播放一致
- 编译期拒绝非有限舞台事件时间，播放游标拒绝 NaN/Infinity
- Smart AutoMap BUILD 正常编译，生成/回滚为单一撤销事务，并保护手工内容与摄像机元数据；clip 级编辑的所有权变更可随 undo 恢复
- 分段音频的 toolbar loop 使用全局时间轴时间，循环回绕请求世界态重建
- 工程切换清空缺失的可选状态，document generation 单调递增，导出任务与回调按身份隔离
- ImGui 帧启动失败时跳过渲染，关屏/失焦统一清理输入、快捷键和拖拽状态
- 音频异步准备与有界缓存避免客户端阻塞和重复 PCM 复制；音频/stem 拒绝越界、UNC 与符号链接逃逸
- ffmpeg 与 Python 分析支持可中断读取、截止时间和进程树清理，取消/超时后不再触发成功回调
- JSON 解析在分配 DOM 前检查字节、UTF-8、深度、节点和集合上限；诊断文本剥离终端控制序列
- Golden Project 测试不再改写受版本控制的回归素材，Schema/STEP/线程契约文档与实现对齐

### Verification

- NullAway 与干净发布门禁通过：1,848 tests（3 个环境相关 symlink 测试跳过）、SpotBugs 0 bugs / 0 new、嵌套依赖许可与发布 JAR 指纹检查通过

## [0.1.0] - 2026-06

### Added

- ImGui 时间轴编辑器、建造图层、方块动画引擎
- Python 音频分析、Smart Auto Map 初稿生成
- `.osc` 工程持久化、摄像机轨、全局 VFX 轨
- `TimelineCompiler` 与 `CompiledTimelineSnapshot` 正式播放路径

[Unreleased]: https://github.com/beatblock/beatblock/compare/v0.1.0...HEAD
[0.1.0]: https://github.com/beatblock/beatblock/releases/tag/v0.1.0
