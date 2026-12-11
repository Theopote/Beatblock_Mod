# Phase 1.6.6 — End-to-End Execution Consistency

基准提交：`03e2278`（Phase 1.6.5 Final Closeout）。本阶段冻结 Timeline / Playback / Presentation 权威，只修执行遗漏并补真实路径回归。

## Wave A 修复映射

| 编号 | 生产入口 | 验证方式 |
|------|----------|----------|
| BB-285 | `PresentationStateCoordinator.applyAudioMixOwnership` | `Phase166WaveARegressionTest`：无 AudioMix 不改用户 Master；释放仅恢复 owned 通道 |
| BB-286 | `StemMixer.recoverOpenAlBackend` / `refreshAllEffectiveGains` | `StemMixerTest.backendRebuildPreservesMasterGainAndUsesEffectiveProduct` |
| BB-287 | `StemMixer.resourceGeneration` + `PresentationBaseline.audioIdentityMatches` | 失败 load 不 bump；OpenAL rebuild 不 bump；实例 identityHashCode |
| BB-288 | `BuildWorldProgressSampler.resolveUnfinishedCell(LAYER_REVEAL)` | 未完成区 = session baseline；缺证据 UNVERIFIED |
| BB-289 | `ExportStageStateApplier.VerificationFailure` + `ApplyVerification.isStructuralFailure` | 删除 `mismatchDetail.startsWith` 门禁 |

## Reference Show v1

可编程 fixture：`src/test/java/com/beatblock/phase166/ReferenceShowV1.java`（30s，固定 seed / 15s 核验点）。

覆盖：PLACE_BUILD、BUILD→DISSOLVE、LAYER_REVEAL、Master/Bass AudioMix、Lighting、Weather、Tint、Flash、ParticleBurst、EnvironmentReset。

## 路径一致性（已自动验证）

生产解析入口（非仅 Getter）：

| 路径 | 测试 | 断言 |
|------|------|------|
| Preview scrub ≡ Export synthesize | `Phase166ReferenceShowConsistencyTest.scrubResolveMatchesExportSynthesizeAtVerifyPoint` | stageLabels / buildProgress / mutation 并集 |
| Forward / Backward seek | `forwardAndBackwardSeekAgreeAtVerifyPoint` | 同点 ResolvedStageState |
| Loop 后重播 | `loopRestartThenSeekToVerifyPointMatchesFreshResolve` | 同点一致 |
| VFX 确定性 | `vfxResolveAtVerifyPointIsDeterministic` | fingerprint / lighting / weather |
| Stop / discard 生命周期 | `presentationLifecycleStopAndDiscardDoesNotForceUserMasterWithoutOwnership` | 无事件不劫持；释放回 baseline |

## 人工验收清单（无法在纯单元环境覆盖）

- 真实 Minecraft 权威世界全区域 BlockState 与 Export `prepareFrameFromState` READY 门禁
- OpenAL 设备失效后的可听音量（Master×Stem）与设备重连
- GPU 画面：Camera / Flash / Tint / Weather 视觉
- IMPULSE ParticleBurst 触发次数与时间窗（Seek 不要求历史粒子复现）
- Export Cancel / Failure 后 journal 恢复与用户世界不被污染

## 已验证 / 未验证 / 剩余限制

**已验证**：BB-285～289 代码路径；Reference Show 逻辑态在 scrub/export/seek/loop 同点一致；AudioMix 所有权与 Master 恢复契约。

**未验证**：真实世界写入端到端、真实 OpenAL 设备恢复听感、完整视频编码器帧链。

**剩余限制**：不实现 Phase 2.2 任意 BUILD 合成；不新增第二套权威系统。Phase 1.6.6 结束后停止，不自动进入 Phase 2。
