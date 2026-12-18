# EE.2.4.1 — Final Reliability & Interaction Closure

**Baseline:** `e83ca7f` → EE-214…219 fixes in this slice.  
**Scope:** UI state persistence identity and safety; interaction test depth. **Not** EE.3 / AE.4.

---

## Issues closed (automation)

| ID | Fix |
|----|-----|
| **EE-214** | Outgoing project UI snapshot retained in `pendingSnapshots` when disk write fails; switching projects still allowed; reopen restores pending before disk. |
| **EE-215** | `ui.json` written via temp file + atomic replace (fallback copy); corrupt JSON backed up as `ui.json.corrupt.<ts>`; parse errors handled; write retry backoff 5s. |
| **EE-216** | `resolveProjectKey`: `projectId` → `projectPath` → stable `uiSessionKey` for unsaved docs. **Audio path removed** as identity. |
| **EE-217** | (bundled) `TimelineRenderer` builds `trackId → custom color` index once per frame. |
| **EE-219** | `Ee24DynamicTrackInteractionParityTest`: ordinals 1/32/33/64 drag begin; drag commit + undo on 33/64; OSC save/load order round-trip. |

---

## Regression tests

| Test class | Covers |
|------------|--------|
| `Ee241FinalReliabilityTest` | EE-214 A→B→C pending, EE-216 keys, corrupt backup, atomic write |
| `Ee212UiStatePersistReliabilityTest` | EE-212 direct write + outgoing key |
| `Ee231ProjectUiStateIsolationTest` | Per-project UI buckets |
| `Ee24DynamicTrackInteractionParityTest` | EE-213/219 interaction + OSC order |

---

## Still manual (Minecraft in-client)

- Dynamic ordinals **1, 32, 33, 64**: draw, DnD, drag, trim, undo, hide, reorder under real ImGui input.
- Project switch with disk full / read-only config dir (hostile I/O).

---

## Next

**EE.2.5.1** — performance baselines (`EE-218`), legacy row cleanup, full regression gate per [EE-05-Performance-Regression.md](EE-05-Performance-Regression.md).