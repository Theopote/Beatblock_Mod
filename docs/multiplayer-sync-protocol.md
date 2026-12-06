# 多人服务器同步协议（1.1+ 演进设计）

本文档定义 BeatBlock 面向小型协作建造 / 多人观演专用服务器的权威世界同步协议与架构边界（对应路线图 **M7-4**）。

> **Phase 0.4 现状（重要）：`com.beatblock.network` 是协议基础设施 / 离线单测脚手架，尚未接入 Fabric Networking，也未启用远程权威写入。**
> 生产路径仍仅支持单人整合服（`WorldMutationCapability.INTEGRATED_LOCAL`）。在下列阻断项解决前，**禁止** `registerRemoteTransport` 或注册 C2S/S2C 接收器用于真实施工。

## 启用网络前必须解决的阻断项（BB-074–078）

1. **回滚不得先删后恢复**：`ServerMutationSessionHandler.restoreAndRemoveSession` 当前在恢复前 `sessions.remove`；部分失败后原始快照不可再试。必须先恢复成功再移除，或保留失败会话。
2. **BlockEntity NBT**：会话目前只存 `BlockState` 字符串；箱子/告示牌等需复用单人 `OriginalState` + NBT 契约。
3. **ACK 对齐 `MutationReceipt`**：部分成功不得统一 `ACCEPTED`；需 `APPLIED` / `PARTIAL` / `DEFERRED` / `CANCELLED` / `REJECTED` / `FAILED`。
4. **空间所有权**：禁止两个活跃会话同时控制同一世界坐标（避免恢复互相覆盖）。
5. **资源预算**：全局活跃会话数、每玩家会话数、恢复数据内存上限、空间范围授权。
6. **编解码校验 + 握手**：坐标/维度/`BlockState` 合法性、协议版本协商、断线清理、`batchId` 防重放与会话生命周期。
7. **完整 Fabric 接线**：`PayloadTypeRegistry`、客户端发送、服务端接收、ACK 回传；无接线不得宣称多人权威施工可用。

## 设计原则

1. **单人零性能回退**：单人模式（本地集成服务端存在）继续走 `BeatBlockAuthoritativeWorldMutator` 内存调度快路径（`WorldMutationTransport.Mode.INTEGRATED_LOCAL`），零网络序列化与压缩开销。
2. **服务端绝对权威**：专用服客户端不得本地直写永久方块；所有 BUILD / PLACE / CLEAR 变更均经 C2S 协议提交至服务端，由服务端完成权限校验、预算/限流、原始快照记录与 `ServerWorld` 写入。
3. **可确定性回滚**：演出结束、取消或触发者断线时，服务端按「首次写入优先（first-write-wins）」记录的原始方块状态逆序恢复，确保多人世界不被半途演出破坏。

---

## 核心抽象与代码位置

| 类 | 职责 |
|---|---|
| `com.beatblock.network.WorldMutationTransport` | 传输层抽象（`INTEGRATED_LOCAL` / `DEDICATED_CLIENT` / `UNAVAILABLE`）与无 Minecraft 依赖的 `WorldMutationRecord` DTO |
| `com.beatblock.network.WorldMutationTransportRegistry` | 客户端活跃传输注册表，单人模式零开销回退本地集成服务端 |
| `com.beatblock.network.WorldMutationBatchCodec` | 调色板去重 + 相对首方块锚点 ZigZag VarInt 差值 + 自适应 GZIP（≥ 128B）编解码器，含 256 KB 解压炸弹上限与 4,096 块/批封顶 |
| `com.beatblock.network.ServerMutationPermissionPolicy` | 服务端权限等级（默认 OP ≥ 2）、创造模式检查、单批/单会话上限（4,096 / 65,536）与每玩家滑动窗口速率限制（16,384 blocks/s） |
| `com.beatblock.network.ServerMutationSessionHandler` | 服务端会话协调器：单调 `batchId` 防重放、first-write-wins 原始快照捕获、回滚与断线自动恢复 |

---

## Fabric Networking 通道规划

| 通道 ID | 方向 | 负载 |
|---|---|---|
| `beatblock:world_mutation_batch_c2s` | C2S | `WorldMutationBatchCodec.encodeBatch(BatchPacket)` |
| `beatblock:world_mutation_rollback_c2s` | C2S | `sessionId`（UTF-8） |
| `beatblock:world_mutation_ack_s2c` | S2C | `WorldMutationBatchCodec.encodeAck(AckPacket)` |

### 帧格式（`PROTOCOL_VERSION = 1`）

```text
[1B protocolVersion] [1B flag: 0=RAW, 1=GZIP] [4B payloadLength] [payloadBytes...]
```

解压后 `rawBody`：

```text
dimensionId (UTF) | sessionId (UTF) | batchId (int64)
paletteSize (int32) | palette[0..paletteSize-1] (UTF BlockStateSpec)
mutationCount (int32)
[if count > 0]:
  anchorX (int32) | anchorY (int32) | anchorZ (int32)
  repeat count:
    dx (ZigZag VarInt) | dy (ZigZag VarInt) | dz (ZigZag VarInt) | paletteIdx (ZigZag VarInt)
```

---

## 安全与回滚语义

- **权限校验**：默认要求玩家 OP 等级 ≥ 2 且处于创造模式；跨会话修改他人 `sessionId` 直接返回 `REJECTED_PERMISSION`。
- **防重放**：同一 `sessionId` 内 `batchId` 必须严格递增，否则返回 `REJECTED_INVALID_BATCH`。
- **断线保护**：`ServerMutationSessionHandler.onPlayerDisconnect(playerUuid)` 自动逆序回滚该玩家名下所有活跃会话并清理限流窗口。

## 相关文档

- [architecture.md](architecture.md) — 三层架构与 `WorldMutationSink` 边界
- [playback-compiler.md](playback-compiler.md) — 编译与正式播放生命周期
