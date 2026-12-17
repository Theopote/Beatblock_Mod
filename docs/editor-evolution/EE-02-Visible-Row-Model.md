# EE.2.1 — Dynamic visible row model

**Status:** Implemented (bridge only; legacy renderer unchanged).  
**Baseline:** EE.2 opens after EE.1 code closure.

## Goal

Introduce a **document- and registry-backed visible row list** that is not limited to fixed `TimelineTrackMeta` slots, while keeping the existing ImGui renderer on the legacy row-index bridge for EE.2.2+ migration.

## Types (`com.beatblock.timeline.rendering.visible`)

| Type | Role |
|------|------|
| `TimelineVisibleRowKind` | Group header, document track, feature subtrack, build layer |
| `TimelineVisibleRow` | Stable `rowId`, optional `trackId`, display metadata, optional `legacyRowIndex` |
| `TimelineVisibleRowBuilder` | Builds rows from `Timeline`, `TrackRegistry` defs, and `TimelineTrackListState` |
| `TimelineVisibleRowLayout` | Prefix-sum Y positions, collapse-aware visible count, hit-test |
| `TimelineVisibleRowModel` | Immutable snapshot: rows + layout + lookups |

## Row identity

- **`rowId`** — stable for UI state (e.g. `legacy:12`, `dynanim:animation_dyn_abc`).
- **`trackId`** — document authority when the row edits/persists a `Track`; empty for pure feature lanes.
- Dynamic animation tracks beyond **32** legacy slots receive `dynanim:<id>` rows with `legacyRowIndex == -1` (no empty slot height).

## Data sources (single Timeline)

- Core / user animation / build / camera / event: `Timeline.getTracks()`.
- Audio + block-feature control lanes: `TrackRegistry` → `TrackDefinition` lists (same as `TimelineFrameTrackSnapshot`).
- Group headers: synthetic rows, not extra `Track` instances.

## Bridge

- `TimelineViewController.attachTrackAreaContext` builds `frameVisibleRowModel` each frame alongside legacy `TimelineLayout`.
- Row order shared with layout via `TimelineContentRowOrder` (extracted from the view controller).
- **Not migrated in EE.2.1:** clip interaction, selection, clipboard, renderer drawing (EE.2.2–EE.2.4).

## EE-119

`Timeline.replaceTrackList` now requires the **same track id set** as the current document (reorder-only). Adds/removes use `addTrack` / `removeTrack` / `insertTrackAt`.

## Tests

- `Ee21DynamicVisibleRowModelTest` — row counts, reorder binding, collapse height, >32 dynamics, rename id.
- `Ee119ReplaceTrackListGuardTest` — subset replace rejected.

## Next (EE.2.2)

Wire headers and scroll to `TimelineVisibleRowModel` instead of `CONTENT_ROW_COUNT` arrays; then retire fixed dynamic slot growth.