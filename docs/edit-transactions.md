# Edit transactions (Phase 1.5.1–1.5.4)

BeatBlock timeline edits commit through a single undo framework: `CommandManager` + `Command` / `AppliedCommand` / `MergeableCommand` / `CompositeCommand`.

There is no second UI undo stack.

## Commit order

1. **execute** — Returns `boolean` (BB-166): `true` when committed to undo history. If the undo top is mergeable with the new command, compute `merged = top.mergeWith(cmd)` **without** popping. Run `merged.execute()`. If `AppliedCommand` and `!wasApplied()`, leave stacks unchanged and return `false`. On success: pop old top (when merging), push the applied command, clear redo, enforce the 128-entry cap, then notify once.
2. **undo** — Peek → `undo()` → on success pop undo / push redo → notify. On exception (BB-187) history is marked **corrupt**, both stacks are cleared, and further mutations refuse until `clear()` — the document may already be partially undone.
3. **redo** — Peek → `execute()` → if `AppliedCommand` and `!wasApplied()`, stacks stay put. On success pop redo / push undo → notify. On exception (BB-187) history is marked corrupt the same way as undo.

Callers must use the execute return value / `wasApplied()` — never infer success from undo-stack size alone.

## Atomic composites

`CompositeCommand` is an `AppliedCommand`. Children run in order. On refuse or exception, successfully applied children are reverse-undone and `wasApplied()` stays false so history is not committed. When compensating undo fails, Composite throws `CommandRollbackFailedException` (wrapping the primary failure); `CommandManager.execute` marks history corrupt **only** on that explicit type — not on incidental `Throwable.getSuppressed()` from try-with-resources (BB-303 / R3-02 / R3-03). Ordinary `undo()` still stops on the first child failure so Manager can corrupt without re-undoing success paths (BB-187). Empty composites are no-ops. One composite → one history entry → one document notification.

## Mergeable absolute-state contract

`MergeableCommand.mergeWith` must produce a command that holds the **absolute** final document state:

- baseline undo state from the first command in the chain
- execute endpoint from the latest command
- `execute` is idempotent for that absolute state (no incremental double-apply)
- `undo` restores the pre-merge baseline
- `canMergeWith` refuses cross-target merges and cross-field metadata edits (BB-168)

## Document notification / compile invalidation

Successful history mutation calls `TimelineDocumentChangeNotifier.notifyDocumentEdited()` once from `CommandManager`. Order (BB-164): **bump document generation first**, then refresh formal compiled playback while driving, then listeners.

No-op / refused commands do not notify and do not clear redo. Draft / generated inserts may use `CommandManager.executeWithoutDocumentNotify` so generators can batch history without mid-flight hot-reload; a later user-facing commit (or undo/redo) still notifies.

## Clip editing (Phase 1.5.2)

- **AppliedCommand** on Split / Delete / Cut / Paste / Duplicate / ApplyClipDrag / UpdateClipProperties — refused or no-op edits do not enter history.
- **Clip drag undo** restores event parameters / ownership (GENERATED stays GENERATED after undo) (BB-167).
- **FeatureEvent** value equality so unchanged drag snapshots do not commit (BB-171).
- **Clipboard**: Event clipboard (discrete events) + Clip clipboard (bounds, children, per-clip metadata). Audio reuses asset ids / sourceStart; unsafe BUILD layer-bound clips refuse rather than silent drop (BB-169).
- **Audio move**: no time-overlap auto-link of other tracks; locked tracks are not indirectly modified; half-open `[start, end)` (BB-170).
- **Camera Trim**: edge resize clamps keyframes into half-open clip range without Move/Stretch semantics (BB-172 base). Stretch redistribution and path polish are deferred.

## Clipboard closeout + Event multi-select (Phase 1.5.3)

- **Paste duration** (BB-173): `PasteResult` records `durationBeforeSeconds` / `durationAfterSeconds`; undo restores the prior timeline length.
- **Audio overlap** (BB-174): Move / Trim / Paste / Properties share `AudioClipEditConstraints` half-open overlap refuse.
- **Feature remap** (BB-175): Audio clip drag snapshots feature tracks and reprojects owned events in `[start, end)`; no cross-track event auto-link.
- **Atomic paste** (BB-176/177/179): `ClipboardClip.trackType`, unified `preflightPaste`, mixed Clip+Event refuse rolls back created clips; redo revalidates locked / missing / overlap targets via `canReapply`.
- **BUILD bind** (BB-178): Cut refuses bound BuildLayer clips and discrete binding events; Copy of a binding event strips `layerBound`/`layerId` as plain BUILD.
- **Multi-event move**: one snapped delta for the group, whole-group clamp (no relative compression), locked tracks skipped, one `CompositeCommand` / `MoveEventCommand` undo step.
- **Batch edit**: field-merge only; locked tracks skipped when editor is supplied; ownership promote/undo via `UpdateAnimationEventCommand`; one composite notify.
- **BB-180**: incomplete explicit link API (`putLinkedEvent`) disabled until a full linked-move undo snapshot exists.

Named regression: `Phase153ClipboardCloseoutTest` (17 cases).

## Camera path timing (Phase 1.5.4)

- **Stable IDs** (BB-188/189): `AddCameraKeyframeCommand` / `CreateCameraClipCommand` are `AppliedCommand`s that freeze created identities; Redo restores snapshots and does not re-run generators.
- **Move / Trim / Stretch** (BB-172/190): `CameraPathTimingPolicy` is the shared contract for canvas edge resize and Properties clip timing. Trim keeps absolute keyframe times (no boundary pile-up); Stretch remaps proportionally; Move shifts by a shared delta.
- **Split** (BB-191): PATH clips sample a boundary pose for continuity; procedural segment kinds refuse split.
- **History isolation** (BB-187): undo/redo failures mark `CommandManager` corrupt until `clear()`.
- **Batch offset** (BB-182): shared `TimelineEventMovePolicy.limitSharedDelta` preserves relative spacing.
- **Audio feature projection** (BB-181): named feature tracks are derived from `AudioAsset` + Clip source range via `AudioClipFeatureProjection` (invert → remap). Paste / Duplicate / Undo remount onto every matching clip; bound audio drag uses a projection seed instead of time-window shift (unbound clips keep BB-175 `[start, end)` shift).

Named regression: `Phase154CameraEditingTest` (18 cases). Phase 1.5.4 accepted on `b615d39`.

## BuildLayer / StageObject integrity (Phase 1.5.5)

- **Binding authority** (BB-186/200/203): `BuildLayerManager.bindToClip` / `transferBoundClip` enforce unique clip binding, track compatibility, and content revision; `BuildLayerBindingSupport.isLayerBindingEvent` requires `layerBound` + matching `layerId` + BUILD markers (not a single flag).
- **Load reconcile** (BB-202): detects missing binding events, duplicates, incompatible tracks, and stale StageObject ids without mutating world blocks.
- **Camera split math** (BB-192/193): boundary pose uses shared `CameraPathInterpolation` (formal easing + shortest-path yaw); non-LINEAR spans refuse rather than rematerialize ease domains.
- **Camera clipboard / intent** (BB-194/195): trimmed PATH copy keeps hidden keyframes; Properties Apply classifies (fixed edge → Trim); Stretch is an explicit button/`Mode.STRETCH`.
- **Audio projection txn** (BB-197–199): paste/delete use full feature snapshots; multi-asset `applySeeds`; last-clip drop skips Legacy Offset; sort+linear dedupe. Full asset analysis cache remains Phase 3.3 (BB-196).
- **History corrupt UI** (BB-187 / Task G): `TimelineEditorPresenter.UndoRedoViewState` exposes corrupt reason; Edit menu + error toast; stacks stay disabled until `clear()`.

Named regression: `Phase155BuildLayerIntegrityTest` (15 cases).

## Related

- Playback settle leftovers (BB-155–158): BUILD catch-up via `BuildSequencer.hasUnsubmittedWorkAt`, journal `needsRetry`, FAILED gates authoritative writes, hot-reload clears stale transport resume.
- Next after 1.5.5: Phase 1.5.6 auto-choreography generate/undo.
