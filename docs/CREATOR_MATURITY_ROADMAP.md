# BeatBlock Creator Maturity Roadmap v2.0

**产品开发主线**（Phase 0 基础设施收口之后）。历史重构与已完成优化记录见 [OPTIMIZATION_ROADMAP.md](OPTIMIZATION_ROADMAP.md)；版本/测试/构建数字见 [QUALITY_BASELINE.md](QUALITY_BASELINE.md)。

> **EE 优先于 AE.4：** AE.0～AE.3 艺术/空间主线收口后，编辑器自由创作能力（动态轨道、多轨时间线、片段/关键帧、对象多轨混合）以 **Editor Evolution (EE)** 推进，优先级高于 Lighting / Morph / GPU。见 [editor-evolution/EE-Roadmap.md](editor-evolution/EE-Roadmap.md)。本文件保留历史 Phase 0–1.x 记录，不作为 EE 任务板。

## 阶段总览

| 阶段 | 主题 | 状态 |
|---|---|---|
| Phase 0.1 | 音频身份与路径安全 | 主体完成 |
| Phase 0.2 | 跨平台构建与发布门禁 | 通过 |
| Phase 0.3 | 世界变更与恢复安全 | 主体开发结束 |
| Phase 0.4 | 网络安全边界与能力降级 | 主体通过 |
| Phase 0.5 | 质量基线与文档收口 | 主体开发结束 |
| **Phase 1** | **时间轴核心系统** | **进行中** |
| Phase 1.1 | 时间单位、精度与边界语义 | 通过（`9cefd85`，CI [47668272432](https://github.com/Theopote/Beatblock_Mod/actions/runs/47668272432) 6/6） |
| Phase 1.2 | Clip / Track / Event 数据关系 | 通过（`7e1cbc5`，CI [47672611105](https://github.com/Theopote/Beatblock_Mod/actions/runs/47672611105) 6/6） |
| Phase 1.2.1 | Audio Asset Lifecycle Closeout | 通过（`d454eff`，CI [47678121153](https://github.com/Theopote/Beatblock_Mod/actions/runs/47678121153) 6/6） |
| Phase 1.3 | 编译快照、依赖版本与缓存失效 | 通过（`84af1c2`，CI [47743684054](https://github.com/Theopote/Beatblock_Mod/actions/runs/47743684054) 6/6） |
| Phase 1.4 | 播放状态机、时间权威与音频同步 | 通过（`f74dbbf`，CI [47854139275](https://github.com/Theopote/Beatblock_Mod/actions/runs/47854139275) 6/6） |
| Phase 1.4.1 | 播放事务与时钟权威收口 | 通过（`9d6510b`，CI [47862613836](https://github.com/Theopote/Beatblock_Mod/actions/runs/47862613836) 6/6） |
| Phase 1.4 Final | reconstruct 收口与生产调用链 | 通过（`d443b02`，CI [47878989712](https://github.com/Theopote/Beatblock_Mod/actions/runs/47878989712) 6/6） |
| Phase 1.4 Prod Fix | 生产调用链重入与 settle 收口 | 通过（`e2d8c83`，CI [47888228164](https://github.com/Theopote/Beatblock_Mod/actions/runs/47888228164) 6/6） |
| Phase 1.5.1 | CommandManager 与编辑事务（含 1.4 settle 收口） | 通过（`6dfa816`，CI [47897437671](https://github.com/Theopote/Beatblock_Mod/actions/runs/47897437671) 6/6） |
| Phase 1.5.2 | Clip editing | 通过（`afe44e8`，CI [48087060975](https://github.com/Theopote/Beatblock_Mod/actions/runs/48087060975) 6/6） |
| Phase 1.5.3 | Event 多选与批量编辑（含 Clip 剪贴板收口） | 通过（`d86ed8a`，CI [48107717920](https://github.com/Theopote/Beatblock_Mod/actions/runs/48107717920) 6/6） |
| Phase 1.5.4 | Camera 关键帧与路径编辑 | 通过（`b615d39`，CI [48121681001](https://github.com/Theopote/Beatblock_Mod/actions/runs/48121681001) 6/6） |
| Phase 1.5.5 | BuildLayer / StageObject 引用完整性 | 进行中 |
| Phase 2 | 动画引擎及空间表现 | 待开始 |
| Phase 3 | 音乐分析及音频系统 | 待开始 |
| Phase 4 | 创作工作流与 UI | 待开始 |
| Phase 5 | 智能自动编舞 | 待开始 |
| Phase 6 | 摄像机及视觉效果 | 待开始 |
| Phase 7 | 视频导出系统 | 待开始 |
| Phase 8 | 官方演出案例与发布 | 待开始 |
| Phase 9 | 可选多人服务器支持 | 暂缓 |

## Phase 1 切入点

Phase 0.5 / 1.1 / 1.2 / 1.2.1 / 1.3 / 1.4 / 1.4.1 / 1.4 Final / 1.4 Prod Fix / 1.5.1 / 1.5.2 / 1.5.3 / 1.5.4 已收口。当前 **Phase 1.5.5**：BuildLayer / StageObject 引用完整性（含 Camera 分割采样与音频投影事务收尾 BB-192–199）→ 1.5.6 自动编舞撤销 → 1.6 预览 / 正式播放 / 导出一致性。编辑事务与 Clip 剪贴板 / 拖动契约见 [edit-transactions.md](edit-transactions.md)；Clip / Track / Event 契约见 [timeline-model.md](timeline-model.md)；时间语义见 [TIME_SEMANTICS.md](TIME_SEMANTICS.md)；编译快照与播放状态机见 [playback-compiler.md](playback-compiler.md)。

## 明确延期（勿在 Phase 0 继续扩大）

| 编号 | 内容 | 目标阶段 |
|---|---|---|
| BB-069 | 恢复期间真实音频输出暂停（设备级） | Phase 1.4 已收口；深化混音冻结属 Phase 3.1 |
| BB-070 / BB-061 | BuildLayer 独立施工所有权与 hide 回执确认 | Phase 2.4 |
| BB-081 | 事件级施工回执闭环（SUBMITTED→APPLIED/…） | Phase 1.6 |
| BB-074–078 | 多人网络启用前阻断项 | Phase 9 |
| — | 视频导出实际世界核验与非阻塞编码打磨 | Phase 7 |

## 产品策略（现行）

- **核心支持**：单人整合服权威施工（BUILD / PLACE / CLEAR / BuildLayer / 依赖施工的导出）。
- **联机 / 专用服**：权威世界写入 `UNSUPPORTED`；本地编辑与预览可保留。
- **`com.beatblock.network`**：协议脚手架，未接线；禁止在阻断项解决前启用远程施工。
- **恢复**：同进程生命周期；不保证 JVM 崩溃后的恢复。
