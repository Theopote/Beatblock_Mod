# AE.1.3 — Impact Authoring UI Report

**Baseline SHA:** `dec47eccb4db84690611c308c147ba562f92f426`  
**Scope:** BB-349 / BB-350, Impact properties, timeline marker, Musical beat snap, Motion panel, edit regressions (Phase A–F). Stops before AE.1.4.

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
| RhythmDrop | Drop height (`meteorHeight`), Bounce, Energy | Damping, Contact compression |
| Pulse | Style (Soft/Punch/Elastic), Energy | — |

Runtime keys: `dropBounceAmount`, `dropDamping`, `dropContactCompression`, `pulseMotionStyle`.

---

## 6. Phase F — Tests & analysis

| Suite | Role |
|-------|------|
| `WeightedDropMotionAe13Test` | BB-349 / BB-350 |
| `ImpactAnchorEventParamsEditorTest` | Property edit contract |
| `ImpactMarkerEditTest` | Marker offset keeps Start/End |
| `MusicalImpactSnapTest` / `DragControllerMusicalSnapTest` | Snap math + DragController |
| AE.1.1 / AE.1.2 impact packages | Regression (CI) |

- **SpotBugs** (`spotbugsMain`): PASS locally.
- Copy/Paste / Duplicate / Locked-track full ImGui matrix: **NOT_EXECUTED**.
- In-game screenshots / manual Minecraft UI: **NOT_EXECUTED**.

---

## 7. CI

- Delivery commit: `6c6b731d29f0976f2b94c2f1cd67577e8d1b14e9`
- First Actions run [49208615697](https://github.com/Theopote/Beatblock_Mod/actions/runs/49208615697): native smoke + NullAway green; **build** failed on SpotBugs (+8 new).
- SpotBugs fixes: immutable `MergeResult` maps, remove duplicate branch, drop dead local in Musical snap.
- Follow-up push records CI URL below when green.