# EE.2.3.1 — Track management closeout

**Status:** Done (EE-212 follow-up in EE.2.4 commit)  
**Baseline:** `54d3584` → EE.2.3.1 patch commits  
**Fixes:** EE-210 (project UI isolation), EE-211 (dynamic reorder semantics)

## EE-210 — Project UI state

- No silent fallback from project B → `default` bucket in `ui.json`.
- Missing file or missing project entry → `TimelineTrackListState.resetToFreshUiDefaults()`.
- Project switch flushes dirty state for the **previous** project key before loading the next.
- `default` key still reads legacy `timelineTrackList` migration only when the active key is `default`.

Tests: `Ee231ProjectUiStateIsolationTest`.

## EE-211 — Dynamic track reorder

- Move up/down swaps within the **ordered list of dynamic animation track indices** in the document, not raw `index ± 1` when a core track sits between two dynamics in the file.
- Shared helpers on `DynamicAnimationTrackSupport`; `SwapAdjacentDynamicTracksCommand` delegates to them.

Tests: `Ee231DynamicTrackReorderTest`.

## EE.2.4 regression (partial)

- Extension-track hit-test with real events and UI-hidden rows: `Ee24ExtensionTrackClipPathTest` additions.
- Full in-client drag/trim/drop QA remains manual until EE.2.4 sign-off.