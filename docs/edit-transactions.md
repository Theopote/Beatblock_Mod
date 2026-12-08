# Edit transactions (Phase 1.5.1 + 1.5.2)

BeatBlock timeline edits commit through a single undo framework: `CommandManager` + `Command` / `AppliedCommand` / `MergeableCommand` / `CompositeCommand`.

There is no second UI undo stack.

## Commit order

1. **execute** — Returns `boolean` (BB-166): `true` when committed to undo history. If the undo top is mergeable with the new command, compute `merged = top.mergeWith(cmd)` **without** popping. Run `merged.execute()`. If `AppliedCommand` and `!wasApplied()`, leave stacks unchanged and return `false`. On success: pop old top (when merging), push the applied command, clear redo, enforce the 128-entry cap, then notify once.
2. **undo** — Peek → `undo()` → on success pop undo / push redo → notify. On exception the undo stack stays intact.
3. **redo** — Peek → `execute()` → if `AppliedCommand` and `!wasApplied()`, stacks stay put. On success pop redo / push undo → notify.

Callers must use the execute return value / `wasApplied()` — never infer success from undo-stack size alone.

## Atomic composites

`CompositeCommand` is an `AppliedCommand`. Children run in order. On refuse or exception, successfully applied children are reverse-undone and `wasApplied()` stays false so history is not committed. Rollback failures are attached via `Throwable.addSuppressed` (or rethrown on the refuse path) — they are not swallowed (BB-163). Empty composites are no-ops. One composite → one history entry → one document notification.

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

## Related

- Playback settle leftovers (BB-155–158): BUILD catch-up via `BuildSequencer.hasUnsubmittedWorkAt`, journal `needsRetry`, FAILED gates authoritative writes, hot-reload clears stale transport resume.
- Next: Phase 1.5.3 Event multi-select / batch edit.
