# BeatBlock 项目检查与修改优化清单

检查日期：2026-12-26。代码基线：`fe625211`。本报告对应本次工作区修改，后续状态以复验结果更新。

## 结论与范围

项目已有确定性时间轴编译、事务式工程加载、原子工程保存、有界视频编码队列、依赖锁定和静态检查等基础。本轮应优先完善异常路径与生命周期，再补齐真机性能证据和编辑器验收；继续遵循 [EE 主线](editor-evolution/EE-Roadmap.md)，不提前扩展 Lighting / Morph / GPU 或远程施工。

本次进行了全仓文件规模统计，审阅构建与 CI、架构和现行路线图，借助 CodeGraph 检查核心调用关系与重点源码，并执行自动化检查。重点涉及工程读写、Marker、命令历史、编译、运行时上下文、播放驱动、世界写入能力、渲染规划、音频进程、异步文件框与视频导出。**这是系统性检查与重点代码审阅，不是对全部 1,111 个 Java 源文件逐行审计。**

未启动 Minecraft 客户端，未测量真实帧时间、GPU 回读或音频设备表现，未连接远程服务器，也未检查线上 CI 运行结果。未进行外部依赖漏洞数据库审计；本地 checksum 与依赖锁检查不能替代该项。

状态定义：

- **已修复**：本轮已改代码，最终验证见下方记录。
- **待修复**：源码存在明确风险路径，但本轮尚未修改；不代表已经完成端到端复现。
- **待测量 / 待验证**：优化或验收任务，不能当作已证实的性能缺陷。
- 优先级 **P0**：阻止发布的数据破坏或核心不可用；**P1**：可靠性与当前创作主线；**P2**：性能、维护性和工程治理；**P3**：后续扩展。本轮未新增确认的 P0 发布阻断项。

## 检查基线

| 项目 | 本次观测 | 口径与限制 |
|---|---|---|
| Java 主源 | 1,111 文件 | `src/main/java/**/*.java`，含 package-info |
| Java 测试源（修改前） | 616 文件 | 文件数，不是用例数；本轮扩展已有测试文件 |
| 主要模块文件数 | timeline 418、automap 184、ui 174、audio 108、client 80、engine 58、selection 41、video 9 | 按包目录统计，含 package-info |
| 初始工作区 | 无已有修改 | `git status --short` |
| 本地环境 | Windows、Temurin 25.0.2、Python 3.12.9 | Java 编译目标仍为 21；本机结果不替代 Java 21 / 三平台 CI |
| 修改前 `check --offline` | 通过，SpotBugs 0 / 新增 0 | 初次 test 命中缓存，不作为本次全量重跑证据 |
| 修改前已有 JUnit 报告 | 3,097 用例、0 failures、0 errors、9 skipped | 缓存报告，仅作为对照 |
| 修改前已有 JaCoCo 报告 | LINE 43,967 / 71,979，约 61.1%；BRANCH 22,196 / 48,006，约 46.2% | 缓存报告，不能当作本轮新增覆盖率 |
| 国际化 | 中英文各 2,157 键，0 重复、0 缺失 | 键一致不等于文案翻译和运行显示均正确 |
| 文档链接 | 25 文件检查通过 | 当前脚本只枚举 docs 顶层，未覆盖 EE / AE 子目录全文 |
| Python 契约 | 6 用例通过 | 不是全量 librosa / Demucs 真音频集成验证 |

## 第一批：已修改的可靠性问题

| 编号 | 优先级 | 问题、影响与证据 | 修改与验收 |
|---|---|---|---|
| A01 | P1 | `OscProjectStore.parseMarkers` 在整个数组外捕获异常；一个 null / 非对象 / 非数字时间使后续有效 Marker 丢失 | 将容错边界移到单个 Marker；保留后续有效条目及排序；损坏项记录索引。回归覆盖有效项前后夹杂损坏项 |
| A02 | P1 | Marker 加载直接接受 `NaN` / Infinity；非法时刻会进入标记列表 | 加载时要求有限值，跳过非法 Marker；测试 `"NaN"` 和数值溢出 `1e309`，保留后续有效项 |
| A03 | P1 | `VideoExportService.onCompleted` 调用监听器后无条件清空 activeProgress；监听器启动新任务后，新任务状态被旧任务清空 | 只清理由本次终态快照持有的 activeProgress；分别验证进度监听器和完成监听器启动下一任务 |
| A04 | P1 | 导出进度 / 完成监听器抛 RuntimeException，会阻断提交或后续收尾 | 独立捕获并记录监听器异常；finally 完成所属任务状态清理；测试提交不中断、完成通知继续、状态能清理 |
| A05 | P1 | client executor 拒绝任务时，服务已经进入 STARTING，随后异常逸出 | 捕获 RejectedExecutionException，生成 FAILED 结果、清理状态并返回 false；错误复用现有国际化键；测试拒绝后可重试 |

修改位置：

- [工程读写实现](../src/main/java/com/beatblock/timeline/project/OscProjectStore.java)
- [导出服务实现](../src/main/java/com/beatblock/video/VideoExportService.java)
- [工程读写回归](../src/test/java/com/beatblock/timeline/project/OscProjectStoreTest.java)
- [导出服务回归](../src/test/java/com/beatblock/video/VideoExportServiceTest.java)

新增 7 个回归用例在修改生产代码前全部失败，确认能够发现上述问题。保留既有测试，不修改工程 schema、编译语义或世界写入策略。

## 后续完整执行清单

以下清单覆盖可靠性、性能、编辑器工作流与交付；每项都需要满足验收条件才能关闭。S / M / L 表示相对工作量，不是工期承诺。

### 音频与外部进程

| 编号 | 优先级 / 状态 | 依据与建议 | 验收条件 | 工作量 |
|---|---|---|---|---|
| A06 | P1 / 已修复 | `FfmpegTranscoder` 复用 `ProcessIo`，实时解析进度。输出读取与退出等待共用 30 分钟期限，单行上限 64 KiB，总输出上限 1 MiB，保留最近 16 Ki 个字符供诊断 | 模拟超长行、连续输出、静默挂起、启动时取消和线程中断 | M |
| A07 | P1 / 已修复 | `AudioConversionService.shutdown` 中断当前任务并取消排队 Future。服务关闭后跳过晚到的主线程回调 | 排队任务取消、重复关闭安全、后续提交被拒绝、旧回调不执行 | M |
| A08 | P1 / 已修复 | 在目标目录创建唯一临时 MP3。进程正常退出且文件非空后移动到最终路径，遇到同名冲突保留原文件。失败时清理临时文件 | 模拟启动失败、非零退出、空输出、取消、超时、同名文件和成功发布 | M |
| A09 | P2 / 待测量 | `PreparedAudio` 构造 / pcm() 防御性复制、withResolvedPath 再构造、toDecodedAudio 全量 float[] 都有明确内存成本；先统计长曲 / 多 stem 的峰值，再评估共享只读 PCM 或流式分析 | 记录 5 / 15 分钟单轨及四 stem 的 heap / direct memory 峰值；优化后保持数据不可变与缓存正确性 | M |
| A10 | P2 / 待验证 | 当前 Python 测试只有 6 个，不能覆盖真实依赖、空音频、低采样率、多声道与模型下载失败 | 用用户授权或自行生成的测试音频覆盖格式、异常、缓存与取消；基础分析和可选 Demucs 分开验收 | M |
| A11 | P2 / 待验证 | 异步文件框已存在；`NativeFileDialogs` 在 native 返回后先释放 in-flight 再派发回调，工程切换期间的旧选择结果需专项验证 | 打开文件框后切换工程 / 退出编辑器，旧回调不写入新工程；dispatcher 拒绝时有可追踪结果 | M |

### 持久化、事务与运行时

| 编号 | 优先级 / 状态 | 依据与建议 | 验收条件 | 工作量 |
|---|---|---|---|---|
| A12 | P1 / 已修复（2027-01-02） | `TimelineMarker` 构造器与 withFields 只 Math.max(0, time)，仍可接受 NaN；A02 只覆盖工程输入。梳理其他创建入口，再明确统一拒绝还是归一化策略 | UI、命令、生成器与持久化对非法时间行为一致；无 NaN 进入排序或编译 | S |
| A13 | P1 / 部分完成（2027-01-02） | `ProjectDocumentLoader` 已有 scratch apply 和 backup restore；restoreLive 将恢复失败记入 suppressed。需检查上层是否把双重失败明确展示并阻止继续编辑 | 故障注入覆盖预检失败、提交失败、恢复失败；最后一种状态有可诊断的不可继续编辑门禁 | M |
| A14 | P1 / 部分完成（2027-01-02） | `CommandManager` 已有 pending ownership 与 corrupt gate。继续覆盖快速 undo / redo、工程切换和晚到回调，不再另建一套事务状态 | 旧事务不能清空新 pending；失败命令不进入历史；真实修改、撤销和重做各只通知一次 | M |
| A15 | P1 / 部分完成（2027-01-02） | `.osc` 保存已有唯一同目录临时文件与原子替换回退。区分应用级原子性和断电持久性，增加磁盘满 / 只读目标 / 另存为失败验证 | 失败时旧工程文件与当前工程身份不变；不承诺未经验证的断电恢复 | M |
| A16 | P1 / 待验证 | `WorldMutationCapability` 明确仅 INTEGRATED_LOCAL 能施工；质量基线仍列出待做真机恢复场景 | 独立测试存档完成 BUILD / PLACE / CLEAR、seek / loop、换存档、跨区块与 BlockEntity NBT 恢复，保存结果证据 | L |
| A17 | P1 / 待验证 | `TimelineCompiler.compileForPlayback` 已冻结 STEP 并拒绝 unresolved STEP。继续维持 Preview / Play / Export 一致性 | 同一作品在顺播、反复 seek、循环和逐帧导出中比较确定性采样与实际世界结果 | M |

### 导出、渲染与性能

| 编号 | 优先级 / 状态 | 依据与建议 | 验收条件 | 工作量 |
|---|---|---|---|---|
| A18 | P1 / 部分完成（2027-01-02） | `AsyncVideoFramePipeline` 有界队列已实现；首次 drainAndClose 仍使用无限 join。需验证 sink 永久阻塞时 coordinator 的取消 / 超时路径能否保证收敛 | 阻塞 sink、取消、ffmpeg 提前退出和队列满均不会永久占用 finalizer；失败不发布半成品 | M |
| A19 | P2 / 待测量 | `AnimatedBlockRenderPlanner.planFrame` 已视锥剔除、复用 Candidate、按距离排序；仍对全部存活项排序。只有数据证明瓶颈时才替换为 top-K | 在 2K / 8K / 16K 舞台记录 p50 / p95 / p99 与分配量；保持距离相同按位置排序的确定性 | M |
| A20 | P1 / 待测量 | EE 路线图明确客户端 frame time 尚未测量。优先补证据，不从 JVM 单测推断 Minecraft 帧率 | 固定硬件、分辨率、数据集和操作轨迹；记录多轨滚动、折叠、拖动、选中时帧时间与渲染计数 | M |
| A21 | P2 / 待测量 | 编码队列是 4 帧，不能据此推断 4K 峰值内存仅为 4 帧；还存在当前采集帧、worker 帧和 GPU 资源 | 1080p / 4K、30 / 60fps 的峰值内存、队列深度、取消耗时有记录；据数据评估可配置预算 | M |
| A22 | P2 / 已修复（2027-01-02） | `VideoExportSettings` 目前验证有限时间和 fps，但不直接验证路径 / 分辨率。先检查 preflight 调用边界，再决定在领域入口补约束 | 通过服务 API 传入非法尺寸 / 路径时受控失败，不进入 GPU 分配或编码；保留 UI 可用错误信息 | S |

### 编辑器、编舞与维护性

| 编号 | 优先级 / 状态 | 依据与建议 | 验收条件 | 工作量 |
|---|---|---|---|---|
| A23 | P1 / 待验证 | 当前 [EE 路线图](editor-evolution/EE-Roadmap.md) 标记 EE.3.1 进行中，并要求先做 Owner 真机验收 | 按 EE.3.1 合同验证音频 / 相机 / 动画 split + undo，Dolly / Orbit 拒绝提示；验收前不扩 EE.3.2 | M |
| A24 | P1 / 规划 | EE.4 参数关键帧、EE.5 多轨绑定混合、EE.6 AutoMap 锁定编辑与 EE.7 空工程创作是已有产品主线 | 沿现有路线图逐项交付；新内容都进入同一 Timeline、命令历史和 `.osc`，能保存重开与确定性回放 | L |
| A25 | P2 / 待验证 | `BeatBlockClientDriver` 1,611 行，已经委托多种 coordinator；`BuildLayerManager` 1,326 行，亦已有拆分。按剩余职责和调用方向渐进整理，避免重复拆分已完成部分 | 每批只移动一个职责；既有播放 / 世界恢复契约与错误路径不变；减少嵌套 Host 样板 | L |
| A26 | P2 / 待验证 | `TimelinePerfSampler` 1,420 行、`TimelineUiStateStore` 1,206 行、`PlaybackSession` 1,234 行。先核对状态所有权和 reset 生命周期，再拆分 | 项目切换释放状态；性能探针默认开销有数据；拆分不新增隐藏全局状态 | L |
| A27 | P2 / 待验证 | `ChoreographyPlanCompiler` 1,191 行；沿当前音乐语义与空间编译流程补生成内容和人工编辑共存验收 | 锁定 / USER_EDITED 内容保留；重生成可一次 Undo；同输入和 seed 输出稳定；不扩展未验收的新视觉主线 | M |
| A28 | P2 / 待验证 | 缓存 JaCoCo 中 ui/panels 约 1.0%、ui 约 0.8%、client/input 约 8.1%。原生绘制单测覆盖低不等于业务都缺测试，优先提取有决策价值的 presenter / 输入状态逻辑 | 补焦点争抢、快捷键冲突、拖动取消、工程切换和异常提示行为测试；配合真机验收，不追求行数指标本身 | M |

### 检查工具、文档与发布

| 编号 | 优先级 / 状态 | 依据与建议 | 验收条件 | 工作量 |
|---|---|---|---|---|
| A29 | P2 / 已修复（2027-01-02） | `scripts/check_docs_links.py` 使用 docs/*.md，遗漏现行 EE / AE 子目录。改为递归扫描并显式排除 archive，补脚本测试 | 人工植入 EE 子目录死链时 CI 必须失败；正确处理围栏代码、URL 编码、重复标题与内部锚点 | M |
| A30 | P2 / 部分完成（2027-01-02） | `QUALITY_BASELINE.md` 仍记 994 / 494 文件、2,109 测试；旧 OPTIMIZATION_ROADMAP 含 ImGui 1.86.11 等历史数字。保留历史事实，增加本轮报告入口，后续由脚本生成带 commit 的测量快照 | 当前与历史基线可区分；测试数量、跳过数、工具链与覆盖率都注明来源和日期 | S |
| A31 | P2 / 待验证 | build CI 有 Java 21 门禁、Java 25 实验通道、NullAway 与三平台 native smoke；本机仅 Java 25 | 本轮变更在 CI Java 21 + 三平台通过；发布任务保留依赖打包、license、版本/ref 和 checksum 门禁 | M |
| A32 | P2 / 部分完成（2027-01-02） | 中英文键相等不能发现中文硬编码或翻译语义差异；工程 / ffmpeg 错误仍有中文字符串 | 按用户可见路径整理结构化错误码与国际化映射；中英文真实触发同一失败时错误态与操作一致 | M |
| A33 | P3 / 暂缓 | 网络协议脚手架未接线，当前能力门禁刻意拒绝专用服施工 | 保持拒绝；未来完成现有多人协议阻断项、服务端授权与错误回执验收后另行启用 | L |

## 建议执行顺序

1. **本轮**：A01–A05 可靠性修复，补复现测试并完成现有质量门禁。
2. **第二批** A06–A08 外部进程限制、服务关闭与临时文件清理。使用独立 Java 子进程模拟编码器。
3. **创作主线验收**：A16、A17、A20、A23；先补真实客户端证据，再决定性能改动和 EE 下一阶段。
4. **支撑改进**：A29、A30 文档检查和质量快照；A12–A15、A18、A22 统一边界行为。
5. **按数据推进**：A09、A19、A21 内存和性能；A25–A28 按职责分批维护，不做一次性大重构。

## 第一批验证记录

| 检查 | 结果 |
|---|---|
| 修复前新增回归 | 7 / 7 按预期失败，覆盖 Marker、重入、监听器异常与任务拒绝 |
| 修复后工程 / 导出定向测试 | 通过；最终全量报告中两个测试类共 39 用例全部通过 |
| 最终全量 `check --offline` | 通过，实际执行 test；3,104 用例，0 failures、0 errors、9 skipped，3,095 通过；SpotBugs 0 / 新增 0，verifyBundledDependencies 通过 |
| 最终 JaCoCo | LINE 43,917 / 71,999，约 61.0%；BRANCH 22,180 / 48,012，约 46.2%；全量 test 后生成，不以覆盖率数字代替真机验证 |
| NullAway | 通过；实际重新执行 `compileJava -PenableNullaway=true --offline`，显式使用本机已缓存的 Gradle user home |
| Python 契约 / 语言键 / 文档链接 | 最终复验通过：6 个 Python 用例；中英文各 2,157 键，0 缺失 / 重复；26 个文档，0 断链 |
| Git diff 格式检查 | 通过，无空白错误 |

实际游戏、Java 21 / 三平台 CI、真音频设备、真实编码吞吐与世界恢复均未在本轮本机验证；待办不能由单元测试成功自动关闭。

## 第二批验证记录

在 `615accbd` 基础上完成 A06–A08。启用 NullAway 的离线 Gradle `test check` 通过。JUnit 共 3,109 个用例，3,100 个通过，9 个跳过，0 个失败或错误。两个音频转换测试类共 13 个用例，含新增 5 个，全部通过。SpotBugs 为 0，打包依赖校验通过。

本次使用 Java 子进程模拟编码器，验证进程退出、输出上限、回调、文件清理及冲突处理。未运行真实 ffmpeg 编码。30 分钟和 1 MiB 总输出是本次选定的默认值，长音频或日志量特别大的转换可能触发限制。

## 2027-01-02 跟进记录

接管首日（基线 `092c1209`）关闭/推进以下项，均为小步提交并带回归测试：

- **A12 已修复**：`TimelineMarker` 构造器与 `withFields` 将非有限时间（NaN / ±Infinity）归一化为 0，与负数钳制一致；工程加载层跳过非法 Marker 的行为不变。`TimelineMarkerTest` 覆盖构造、`withTimeSeconds` 与音频分析入口。
- **A22 已修复**：`VideoExportSettings` 拒绝 null 输出路径与非正宽高；`VideoExportSummary` 作为 UI 层先钳制尺寸。非法参数在领域入口受控失败，不进入编码。
- **A29 已修复**：`check_docs_links.py` 递归扫描 `docs/**/*.md` 并排除 `archive/`（27 → 66 个文件，0 断链）；新增 `src/test/python/test_check_docs_links.py`，子目录死链可被检出。
- **A30 部分完成**：`QUALITY_BASELINE.md` 已按 2027-01-02 实测刷新（1111 主源 / 621 测试文件 / 3126 用例 / JaCoCo LINE 约 61.1%），并注明 SpotBugs、NullAway 未复测；脚本自动生成快照仍待做。
- **A32 部分完成**：`check_lang_keys.py` 新增空值、非字符串与 printf 占位符一致性检查（当前 2162 键、0 错误）及脚本测试；中文硬编码与错误码国际化仍待做。
- 同批附带：`gradlew` 可执行位；音频子进程测试改用 `java.home` 的 java（不再依赖 PATH）；`DecodedAudio` / `AudioFeatureTimeline` / `DetectedBeat` / `EnergyFrame` / `FrequencyBands` 非有限值归一化。
- 验证：全量 `./gradlew test` 3126 用例、0 失败、5 跳过（Linux / Temurin JDK 21）。真机与 Minecraft 客户端验收未执行，EE.3.1 仍待 Owner 验收。

## 2027-01-02 晚间跟进记录

- **SpotBugs / NullAway 复测**：SpotBugs `0 bugs / 0 new / release-1.0 0/20`；NullAway 全量重编译 0 报错。复测中发现干净缓存下 `spotbugs` 配置解析 log4j 2.26.0 的 `.module` 元数据时 strict 依赖校验失败，已补齐 `gradle/verification-metadata.xml` 两项校验和。
- **A13 部分完成**：工程打开/新建的 commit/reset 与 backup restore 双重失败时，顶层错误明确标注恢复失败与文档可能不一致（此前只埋在 suppressed）；故障注入测试覆盖。会话层「不可继续编辑」硬门禁仍待做。
- **A14 部分完成**：`CommandManager.beginPending` 拒绝同命令异 kind 改写（晚到回调不能翻转事务类型），同 kind 重入保持幂等。快速 undo/redo 与工程切换的更多覆盖仍待做。
- **A15 部分完成**：新增另存失败保留工程身份/原文件、目标为目录受控失败的测试。磁盘满与断电持久性未验证、不承诺。
- **A18 部分完成**：`AsyncVideoFramePipeline.drainAndClose` 整体 30s 有界超时，阻塞 sink 不再占死 finalizer，超时转 Failure 不发布半成品；忽略中断的阻塞 sink 测试覆盖。ffmpeg 提前退出与队列满的组合场景仍待真机/集成验证。
- **播放路径 NaN 入口续清**：`MusicPlayer` 时长/tick、`StemMixer` 增益/seek、`AudioAsset` 时长/BPM、`BeatEvent` 能量、`MusicStructure` 时长/beatTimes/PhraseSpan 非有限值统一归一化。
- 验证：全量 `test` 3136 用例、0 失败、5 跳过（Linux / Temurin JDK 21）。真机与 EE.3.1 Owner 验收未执行。
