# EE.2.4 — Reliability & Interaction Closure (2.4.1 + 2.4.2)

**Baseline:** `97fe722` (EE.2.4.6). EE.2.4 persistence development is closed for automation.  
**Scope:** UI state persistence identity and safety; interaction test depth. **Not** EE.3 / AE.4.  
**Next:** EE.2.5.3c Owner client confirmation for EE-300 weather sound isolation and EE-301 Alt-wheel exclusivity. Client frame times are **NOT MEASURED**.

---

## Issues closed (automation)

| ID | Fix |
|----|-----|
| **EE-214** | Outgoing project UI snapshot retained in `pendingSnapshots` when disk write fails; switching projects still allowed; reopen restores pending before disk. |
| **EE-215** | `ui.json` written via temp file + atomic replace (fallback copy); corrupt JSON backed up as `ui.json.corrupt.<ts>`; parse errors handled; write retry backoff 5s. |
| **EE-216** | `resolveProjectKey`: `projectId` → `projectPath` → stable `uiSessionKey` for unsaved docs. **Audio path removed** as identity. |
| **EE-217** | (bundled) `TimelineRenderer` builds `trackId → custom color` index once per frame. |
| **EE-219** | `Ee24DynamicTrackInteractionParityTest`: ordinals 1/32/33/64 drag begin; drag commit + undo/redo on 32/33/64; OSC order 8/33/64; locked delete guard. |
| **EE-220** | `persistProjectEntryToDisk` does not clear `pendingSnapshots`; `retryPendingDiskWrites` uses iterator-only removal. |
| **EE-221** | `IOException` on read: no backup/move; corrupt JSON only when backup succeeds. |
| **EE-222** | `normalizeUiConfig()` / `normalizeTrackListData()` — null `projects`, bad widths, migrated arrays. |
| **EE-223** | Session → `id:` migration keeps live UI; retire `session:` bucket on first persist under stable key (`identityMigrationRetireKey`). |
| **EE-230** | `finishLoadHashTracking` resets dirty per loaded key (no inheritance). |
| **EE-231** | `IO_FAILED` → `persistBlockedKeys`; recovery re-reads disk; user edits preserved when dirty. |
| **EE-232** | `normalizeUiConfig()` only entry; legacy migrate after `projects` init. |
| **EE-233** | `PendingUiWrite(snapshot, retireProjectKey)`; retire survives project switch. |
| **EE-234** | `canAttemptWrite()` side-effect free; switch queues pending under backoff. |
| **EE-235** | `dirty` ≠ `persistBlocked`; blocked display baseline; no-edit recovery reloads disk. |
| **EE-236** | Recovery handles FOUND / NOT_FOUND / IO_FAILED / CORRUPT_RECOVERED. |
| **EE-237** | `hasUnsavedUserEdits` vs `canWriteProjectKey`; blocked switch queues pending. |
| **EE-238** | Switch persist uses `retireKeyFor(outgoing)`; retire clears caches. |
| **EE-239** | 2s read-recovery backoff + throttled read logs; testable clock. |
| **EE-240** | Blocked edits stay deltas until disk is read; persist block is not cleared on switch without a cache. |
| **EE-241** | Map / set / lock-array merges are per element. |
| **EE-242** | Session→id migration carries the read block and retires the old key only after the merged write. |
| **EE-243** | Missing file is `NoSuchFileException`; other IO errors stay `IO_FAILED`. |
| **EE-244** | Retired-key cleanup runs after the pending-write iteration. |
| **EE-245** | Current and background recovery share `resolveBlockedDelta`, including retired session keys. |
| **EE-246** | Merged snapshots become ready pending entries before read protection is cleared. |
| **EE-247** | Successful retire cleanup runs in `finally` if a later write returns early. |
| **EE-248** | First save migrates session UI state even when no UI field changed. |
| **EE-249** | Retire cleanup test now performs a real session→id migration and keeps the later failed pending write. |
| **EE-250** | Element merge test asserts names, lock, collapse, visibility, and a fresh-store reload. |
| **EE-251** | No-edit recovery of a normal project still writes `ui.json`. Measured; left for EE.2.5.2 I/O work. |

---

## Regression tests

| Test class | Covers |
|------------|--------|
| `Ee241FinalReliabilityTest` | EE-214 A→B→C pending (retry via `syncAndFlush`), EE-216 keys, corrupt backup, atomic write |
| `Ee242PersistenceHardeningTest` | EE-220 retry path, multi-pending, EE-221/222/223 |
| `Ee243StateLifecycleTest` | EE-230..234 dirty isolation, IO recovery, legacy NPE, session retire, backoff |
| `Ee244RecoveryProtectionTest` | EE-235..239 no-cache recover, field merge, switch, NOT_FOUND, read backoff, Save As lifecycle |
| `Ee212UiStatePersistReliabilityTest` | EE-212 direct write + outgoing key |
| `Ee231ProjectUiStateIsolationTest` | Per-project UI buckets |
| `Ee24DynamicTrackInteractionParityTest` | EE-213/219 interaction + OSC order |
| `Ee246UnifiedRecoveryTest` | EE-245..250 unified recovery, session retire, element merge |
| `Ee251TimelineLayoutBaselineTest` | EE-218 structural layout counts; EE-251 no-edit recovery write |

---

## Still manual (Minecraft in-client)

- Dynamic ordinals **1, 32, 33, 64**: draw, DnD, drag, trim, undo, hide, reorder under real ImGui input.
- Project switch with disk full / read-only config dir (hostile I/O).

---

## Next

**EE.2.5.3** client capture — [EE-2.5.1-Performance-Baseline.md](EE-2.5.1-Performance-Baseline.md). Persistence behavior is unchanged.