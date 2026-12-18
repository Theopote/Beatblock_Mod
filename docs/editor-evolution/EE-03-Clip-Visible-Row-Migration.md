# EE.2.4 — Clip 绘制与交互迁移（Visible Row / Track ID）

**Status:** EE.2.4 code complete — unified lane path + interaction parity tests; **in-client** drag/trim/drop QA pending.  
**Baseline:** `482ce8cb` (EE.2.3)  
**Resolves:** EE-209 — 扩展轨道仅有表头、无 Clip 内容路径

## 目标

使 **超过 `LEGACY_CLIP_CONTENT_SLOTS`（32）** 的动态动画轨道与槽位内轨道一样，具备：

- 动画事件条绘制  
- 预设/资源拖放写入  
- 点击命中、拖动、修剪、框选  
- 与 Mute / Lock / UI 可见性语义一致  

**不扩大** `TimelineTrackMeta.MAX_DYNAMIC_ANIMATION_ROWS` 或固定 `CONTENT_ROW_COUNT` 来“假装”有更多槽位。

## 原则

| 原则 | 说明 |
|------|------|
| Track ID 权威 | Clip / Event 读写仍以 `timeline.getTrack(trackId)` 为准 |
| 几何来自 Visible Row | 无 `legacyRowIndex` 的行用 `TimelineVisibleRowModel` + `TimelineLayout` 的 visible 索引算 Y/H |
| Legacy 桥接保留 | 前 32 条动态轨继续走 legacy 槽位，减少 EE.2.4 回归面 |
| 分阶段 | 本阶段 **仅动态动画 document 轨**；音频特征轨、建造层、相机等仍走 legacy |

## 工作项

### 1. 绘制（P0）

- `TimelineRenderer`：对 `legacyRowIndex < 0` 且 `trackId` 为动态动画轨的行调用内容绘制。  
- `TimelineRowContentRenderer`：按 `trackId` 绘制 `timeline.getAnimationEvents(trackId)`，clip rect 使用传入的 screenY/height（非 `layout.getRowScreenY(legacy)`）。  
- `TimelineAudioDropHandler`：拖放目标支持 **screen Y + 稳定 ImGui id**（`rowId`），`resolveTrackId` 可直接用 `trackId`。

### 2. 交互槽位（P0）

- 扩展 `TimelineInteractiveTrackSlots.InteractiveTrackSlot`：`legacyRowIndex` + 可选 `visibleRowIndex`。  
- `buildForLayout(Timeline, TimelineLayout)`：在 legacy 槽位列表之外，为扩展动态轨追加槽位。  
- `TimelineLayout`：统一解析槽位 `screenY` / `height` / 是否可见（含 `visibleByRowId`）。

### 3. 手势（P0）

- `TimelineContentInteraction.handleLeftClick`：遍历 `buildForLayout`，用统一几何做 `HitTestSystem.hitTestTrackContent`。  
- `TimelineBoxSelectHandler`：同上。  
- `TimelineRowHoverHighlighter`：内容区 hover 优先 `findVisibleRowAtScreenY`。

### 4. 限制与产品说明（P1）

- 文档更新：`EE-02`、`EE-Roadmap`；工具栏过渡文案在 EE.2.4 完成后可弱化。  
- 仍 **不在本阶段** 迁移：相机 Clip 全可见行路径、全局事件轨、音频子轨。

### 5. 测试（P0）

- `Ee24ExtensionTrackClipPathTest`：≥33 条动态轨、事件 hit-test 几何、槽位列表含扩展 trackId、`buildForLayout` 与 layout 一致。  
- 回归：`Ee221*`、`Ee23*`、既有 interaction 测试。

## EE-212 — persist on project switch

- Outgoing project saved when `hash(state) != lastSuccessfullyPersistedHash`, not only when `dirty`.
- `writeStateToProjectKey` returns success; failed writes retain dirty for retry.
- Tests: `Ee212UiStatePersistReliabilityTest`.

## EE.2.4 consistency (current)

- `TimelineRenderer` + `renderDynamicAnimationTrackLane` — one draw/drop/hit path for all dynamic document tracks (legacy slot or extension row).
- `Ee24DynamicTrackEditMatrixTest` — ordinals 1 / 32 / 33 / 64.

## Tests (EE.2.4)

- `Ee24DynamicTrackEditMatrixTest` — ordinals 1/32/33/64 hit + hide.
- `Ee24DynamicTrackInteractionParityTest` — drag, box select, lock, delete+swap, persist order.
- `Ee24ExtensionTrackClipPathTest`, `Ee212*`, `Ee231*`.

## 停止条件

- 自动化：上述 + CI green.  
- **Product:** in-client matrix (拖放/拖动/修剪) on 1 & 33 — EE.2.4 正式签收.  
- **不** 启动 EE.3 全轨 Clip NLE.

## 下一相位

[EE-05-Performance-Regression.md](EE-05-Performance-Regression.md) — layout stress + legacy hit-test migration.