# AE.1.3 — Impact Authoring UI Report

**Baseline SHA (R1):** `5eb5cdcc2089f4fffe9739c38e825c92422066cd`  
**Prior AE.1.3 baseline:** `dec47eccb4db84690611c308c147ba562f92f426`  
**Scope:** BB-349 / BB-350 + Impact authoring UI (Phases A–F), then **R1 closure BB-351–356**. Stops before AE.1.4.

---

## 1. Phase A — BB-349 / BB-350

| ID | Delivery |
|----|----------|
| BB-349 | `BlockInfluenceOrchestrator` keeps **double** `musicalProgress` / `musicalUImpact` until `WeightedDropMotion.evaluate` / `PulseMotionStyle.scale` output. |
| BB-350 | `WeightedDropMotion`: damping clamp 0.5–20, denser bounce peak sample, bounce cap at declared fraction, compression **peak-fraction** semantics. Tests: `WeightedDropMotionAe13Test`. |

Legacy evaluation path unchanged when `impactAnchorMode` is absent or `LEGACY_START`.

---

## 2. Phase B — Impact properties

- `ImpactAnchorEventParamsEditor` + `MotionQualityEventParamsEditor` (merge/read).
- `ImpactAnchorSection` / `MotionQualitySection` on **BASIC** tab (`EventPropertySectionRegistry`).
- `AnimationEventPropertiesPresenter.applyAnimationEvent`: after `clearManagedParameters`, **rewrites** `impactAnchorMode` / `impactOffsetSeconds` and motion keys.
- Edit rules: Impact Time → translate; Anticipation → move start; Release → move end; True Zero Release rejected.

---

## 3. Phase C — Timeline Impact marker

- `EventRenderer.renderMusicalImpactOverlay`: Anticipation (blue) / Release (green) bands + gold Impact diamond + tooltip.
- `AnimationEventBarHitTest` + `HitType.IMPACT_MARKER`.
- `ImpactMarkerDragHandler` + `DRAG_IMPACT_MARKER`: preview drag, `UpdateAnimationEventCommand` on commit, Escape / cancel reverts via `TimelineGestureLifecycle`.

---

## 4. Phase D — Musical beat snap

- `MusicalImpactSnap.resolveStartFromSnappedImpact`: `newStart = snappedImpact − offset`.
- `DragController.computeMusicalAwareEventDragTime` for Musical Pulse/RhythmDrop event drag (refuses snap that would push start &lt; 0).
- Impact marker drag snaps **Impact Time** via existing `SnapSystem` / toolbar settings.
- Tests: `MusicalImpactSnapTest`, `DragControllerMusicalSnapTest`.

---

## 5. Phase E — Motion properties

| Preset | Default UI | Advanced |
|--------|------------|----------|
| RhythmDrop | Drop height (`meteorHeight`), Bounce | Damping, Contact compression |
| Pulse | Style (Soft/Punch/Elastic) | — |

Energy is authored once in Event Timing (0–1). Runtime keys: `dropBounceAmount`, `dropDamping`, `dropContactCompression`, `pulseMotionStyle`.

---

## 6. Phase F — Tests & analysis

| Suite | Role |
|-------|------|
| `WeightedDropMotionAe13Test` | BB-349 / BB-350 |
| `ImpactAnchorEventParamsEditorTest` | Property edit contract |
| `ImpactMarkerEditTest` | Marker offset keeps Start/End |
| `MusicalImpactSnapTest` / `DragControllerMusicalSnapTest` | Snap math + DragController |
| AE.1.1 / AE.1.2 impact packages | Regression (CI) |

- **SpotBugs** (`spotbugsMain`): PASS locally (pre-R1).
- Copy/Paste / Duplicate / Locked-track full ImGui matrix: **NOT_EXECUTED**.
- In-game screenshots / manual Minecraft UI: **NOT_EXECUTED**.

---

## 7. R1 — Authoring Interaction Closure (BB-351–356)

| ID | Delivery | Evidence |
|----|----------|----------|
| BB-351 | `ImpactEditIntent` + precision-preserving merge; Legacy→Musical always applies `defaultMusicalOffset` | `ImpactAnchorEventParamsEditor` / `detectIntent`; `Ae13R1AuthoringClosureTest` + `ImpactAnchorEventParamsEditorTest` |
| BB-352 | Same `UpdateAnimationEventCommand` writes payload `durationSeconds` with clip/event times | Presenter merge path; stageEvents duration assert in `Ae13R1AuthoringClosureTest` |
| BB-353 | Marker drag preview-only (no live `setParameters`); `TimelineEventEditActions.execute` honors `wasApplied()`; Escape clears preview | `ImpactMarkerDragHandler` / `InteractionState` preview; EventRenderer overlay from preview |
| BB-354 | Musical bar move + L/R trim; hit priority edge→marker→body; guides only for accepted snaps | `MusicalAnimationBarTrim` / `MusicalAnimationBarTrimHandler` / `AnimationEventBarHitTest`; DragController refuse clears guides |
| BB-355 | Single Energy (Event Timing); Musical-only Bounce/Damping/Compression/Pulse Style; `meteorHeight` owned by Motion for Musical RhythmDrop; finite checks; Energy 0–1 | `MotionQualityEventParamsEditor` / `MotionQualitySection` / `WorldTrajectorySection` |
| BB-356 | Rebind on `documentGeneration` when selection unchanged and no active ImGui item; Apply preview seeks committed start | `AnimationPropertyEditor` |

Forced suite: `Ae13R1AuthoringClosureTest` (Presenter / Interaction / CommandManager).

Minecraft UI / full Copy-Paste-Duplicate matrix: **NOT_EXECUTED**.

---

## 8. CI

- Pre-R1 delivery SHA: `5eb5cdcc2089f4fffe9739c38e825c92422066cd` (Actions run 49209676608 — 6/6 PASS).
- R1 delivery SHA: `cc129943e37aea6ce52fb0acded10a537e7613c8`
- Actions: https://github.com/Theopote/Beatblock_Mod/actions/runs/49305911058 — **6/6 PASS** (build Java 21/25, NullAway, native smoke ubuntu/windows/macos).
