# EE.2.1 — Dynamic visible row model

**Status:** EE.2.2.1 done · **EE.2.3** track management UI + `visibleByRowId` persistence.  
**Baseline:** `aa73a21` → EE.2.3 commits on `master`.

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

- `TimelineViewController` builds one `frameVisibleRowModel` per frame; `TimelineLayout.attachTrackAreaFromVisibleRowModel` copies Y geometry into legacy hit-test arrays.
- `TimelineRenderer` draws headers/backgrounds by iterating `layout.visibleRowModel()` (EE.2.2).
- **Still on legacy row index:** clip draw/edit for rows with `legacyRowIndex == -1` (EE.2.4). Coordinates stay aligned via shared layout sync.

## EE-201 stable row ids

| Row kind | Row id pattern |
|----------|----------------|
| Group | `group:audio` / `group:animation` / `group:action` |
| Document track | `doc:<trackId>` |
| Audio feature | `feature:audio:<key>` |
| Anim control | `feature:anim_ctrl:<featureKey>` |

`legacyRowIndex` remains for fixed-slot UI arrays; extension-row **UI visibility** uses `visibleByRowId` (persisted via `TimelineUiStateStore`).

## EE.2.2 scope (done when this section ships)

- Visible-row-driven header draw, row backgrounds, hover highlight, content height / scroll dummy.
- **Not in EE.2.2:** full clip interaction migration (EE.2.4).

## EE.2.2.1 interaction identity (EE-205～207)

- `TrackRenderer.drawVisibleRowHeader` — ImGui ids use stable `rowId`; document dynamic mute/solo/lock via `trackId`.
- `TimelineLayout.findVisibleRowAtScreenY` — returns `TimelineVisibleRow` (extension rows included); legacy `findRowAtScreenY` unchanged for unmigrated clip code.
- `TimelineTrackListState.beginDocumentFrame` binds **all** dynamic tracks; `visibleByRowId` for UI visibility on extension rows.
- Tests: `Ee221ExtensionTrackIdentityTest` (33～40 tracks).

## EE-119

`Timeline.replaceTrackList` now requires the **same track id set** as the current document (reorder-only). Adds/removes use `addTrack` / `removeTrack` / `insertTrackAt`.

## EE.2.3 track management + UI state

- Toolbar **Track** menu + track header context menu: create/rename/delete animation tracks, move up/down (`SwapAdjacentDynamicTracksCommand`), mute/solo/lock (commands), UI row show/hide (`visibleByRowId`).
- `TimelineUiStateStore` saves/restores `visibleByRowId` per project key; prunes entries when dynamic tracks are removed.
- Document cap **64** tracks (`DynamicAnimationTrackSupport.MAX_TRACKS`); clip lane bridge still **32** slots (`LEGACY_CLIP_CONTENT_SLOTS`) until EE.2.4.
- **EE-208** addressed: visibility persisted. **EE-209** addressed in EE.2.4: extension tracks use `drawDocumentDynamicAnimationRow` + `buildForLayout` interaction.

## Tests

- `Ee21DynamicVisibleRowModelTest` — row counts, reorder binding, collapse height, >32 dynamics, rename id.
- `Ee221ExtensionTrackIdentityTest` — extension row identity (33～40).
- `Ee23TrackManagementAndUiStateTest` — visibility persist helpers, delete prune, swap undo, 64 cap.
- `Ee24ExtensionTrackClipPathTest` — extension slots + content geometry.
- `Ee119ReplaceTrackListGuardTest` — subset replace rejected.

## EE.2.4 clip path (in progress)

See [EE-03-Clip-Visible-Row-Migration.md](EE-03-Clip-Visible-Row-Migration.md).

## Next (EE.2.5 / EE.3)

Retire remaining `findRowAtScreenY` call sites; unify legacy dynamic slots where safe.