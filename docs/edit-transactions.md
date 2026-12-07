# Edit transactions (Phase 1.5.1)

BeatBlock timeline edits commit through a single undo framework: `CommandManager` + `Command` / `AppliedCommand` / `MergeableCommand` / `CompositeCommand`.

There is no second UI undo stack.

## Commit order

1. **execute** — If the undo top is mergeable with the new command, compute `merged = top.mergeWith(cmd)` **without** popping. Run `merged.execute()`. If `AppliedCommand` and `!wasApplied()`, leave stacks unchanged. On success: pop old top (when merging), push the applied command, clear redo, enforce the 128-entry cap, then notify once.
2. **undo** — Peek → `undo()` → on success pop undo / push redo → notify. On exception the undo stack stays intact.
3. **redo** — Peek → `execute()` → if `AppliedCommand` and `!wasApplied()`, stacks stay put. On success pop redo / push undo → notify.

## Atomic composites

`CompositeCommand` is an `AppliedCommand`. Children run in order. On refuse or exception, successfully applied children are reverse-undone and `wasApplied()` stays false so history is not committed. Empty composites are no-ops. One composite → one history entry → one document notification.

## Mergeable absolute-state contract

`MergeableCommand.mergeWith` must produce a command that holds the **absolute** final document state:

- baseline undo state from the first command in the chain
- execute endpoint from the latest command
- `execute` is idempotent for that absolute state (no incremental double-apply)
- `undo` restores the pre-merge baseline
- `canMergeWith` refuses cross-target merges

## Document notification / compile invalidation

Successful history mutation calls `TimelineDocumentChangeNotifier.notifyDocumentEdited()` once from `CommandManager`. That path bumps document generation and refreshes formal compiled playback while driving.

No-op / refused commands do not notify and do not clear redo. Draft / generated inserts may use `CommandManager.executeWithoutDocumentNotify` so generators can batch history without mid-flight hot-reload; a later user-facing commit (or undo/redo) still notifies.

## Related

- Playback settle leftovers (BB-155–158): BUILD catch-up via `BuildSequencer.hasUnsubmittedWorkAt`, journal `needsRetry`, FAILED gates authoritative writes, hot-reload clears stale transport resume.
- Next: Phase 1.5.2 Clip editing.
