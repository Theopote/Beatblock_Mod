# BeatBlock Quality Baseline

可重复生成的质量与安全基线。数字均来自本机工具输出或 CI 工件，**禁止估算填空**。  
产品主线见 [CREATOR_MATURITY_ROADMAP.md](CREATOR_MATURITY_ROADMAP.md)；历史优化见 [OPTIMIZATION_ROADMAP.md](OPTIMIZATION_ROADMAP.md)。

## 版本与提交

| 项目 | 值 | 来源 |
|---|---|---|
| Mod version | `1.0.0` | `gradle.properties` `mod_version` |
| Minecraft | `1.21.11` | `gradle.properties` |
| Yarn | `1.21.11+build.4` | `gradle.properties` |
| Fabric Loader | `0.18.4` | `gradle.properties` |
| Fabric API | `0.141.3+1.21.11` | `gradle.properties` |
| Loom | `1.15.5` | `gradle.properties` |
| JaCoCo tool | `0.8.14` | `build.gradle` |
| SpotBugs | `4.10.2` | `build.gradle` |
| Baseline SHA (Phase 0.4) | `51a8c5f983a041451ae52575be2dc2dfd06cc9f8` | git |
| Delivery SHA (Phase 0.5) | `c0da62f87baf86669189c8962374c5a33808cfa4` | git（功能收口） |

## 当前快照（2027-01-02）

测量环境：Linux x86_64、Temurin JDK 21.0.13.1、Gradle 9.3.0（Wrapper 同版本）、`--max-workers=2`。
代码基线：`d0525d75`（本文件更新前）。以下代码规模、单元测试与 JaCoCo 数字均为该日实测；
SpotBugs / NullAway 本日未复测，表中保留上次测量并注明。历史 Phase 0.4/0.5 数字见文末 CI 节。

## 代码规模（统计口径）

| 指标 | 数量 | 口径 |
|---|---|---|
| `src/main/java/**/*.java` | **1111** | 含 `package-info.java` 与全部主源 |
| `src/test/java/**/*.java` | **621** | 测试源文件数，**不是**用例数 |
| `package-info.java`（main） | **76** | 包声明文件数 |
| 含 `@NullMarked` 的 `package-info` | **74** | 对上述 76 个声明文件的文本扫描 |

测量命令：`python` 遍历 `src/main/java` / `src/test/java` 的 `*.java`。

## 单元测试（本机 `./gradlew test`）

| 指标 | 数量 |
|---|---|
| JUnit `tests` 属性合计 | **3126** |
| 失败 | **0** |
| 错误 | **0** |
| 跳过 | **5** |
| 通过 | **3121** |

来源：`build/test-results/test/TEST-*.xml` 汇总。

## 静态分析 / 覆盖率（本机）

| 门禁 | 结果 | 来源 |
|---|---|---|
| SpotBugs | `0 bugs` / `0 new` / phase `release-1.0` 0/20（上次测量，2027-01-02 未复测） | `build/reports/spotbugs/spotbugs-check-result.txt` |
| NullAway | `compileJava -PenableNullaway=true` 通过（上次测量，2027-01-02 未复测；CI 任务同名） | Gradle |
| JaCoCo LINE | covered **44097** / missed **28039**（约 **61.1%**） | `build/reports/jacoco/test/jacocoTestReport.xml` |
| JaCoCo INSTRUCTION | covered **203924** / missed **126204**（约 **61.8%**） | 同上 |

## CI

- 工作流：`.github/workflows/build.yml`
- 门禁：Java 21/25 构建、NullAway、三平台 Native Smoke、lang/docs/Python 契约
- 测试报告：`build/reports/tests/` 与 `build/test-results/` 在 **成功与失败** 时均上传（`if: always()`）
- Phase 0.4 参考运行：`51a8c5f` → 6/6 success（Actions run `47658180642`）
- Phase 0.5 交付运行：`59a7862` → 6/6 success（Actions run `47661175095`；含基线文档编码修复；功能 SHA `c0da62f`）

## 已知安全与恢复限制

- 权威施工仅 **单人整合服**（`WorldMutationCapability.INTEGRATED_LOCAL`）
- 联机 / 专用服客户端：权威写入 `UNSUPPORTED`；本地预览可保留
- `com.beatblock.network`：**未接线**；启用前须完成 BB-074–078
- 世界恢复：**同进程**隔离/重入；**不保证** JVM 崩溃后恢复
- Barrier：`canProceed` = pending==0；`waitSucceeded` ≠ 全部 mutation APPLIED（BB-083）

## 延期事项

见 [CREATOR_MATURITY_ROADMAP.md](CREATOR_MATURITY_ROADMAP.md)（BB-069、070/061、081、074–078、导出打磨）。

## 真机 / 存档工作流清单

以下在独立 Minecraft 测试存档中验证；**本阶段未执行则标为待验证，禁止声明真机全部通过。**

| # | 场景 | 状态 |
|---|---|---|
| 1 | BUILD / PLACE / CLEAR 正常播放、停止及恢复 | 待验证 |
| 2 | 快速 Seek、Loop 和工程切换 | 待验证 |
| 3 | 退出原存档后进入其他存档 | 待验证 |
| 4 | 重新进入原存档后的恢复 | 待验证 |
| 5 | BlockEntity NBT 恢复 | 待验证 |
| 6 | Persistent 工程视频导出取消 | 待验证 |
| 7 | BuildLayer 跨区块显示与隐藏 | 待验证 |
| 8 | 多人服务器不支持的权威施工安全拒绝 | 待验证 |
