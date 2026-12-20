# EE.3.0 / EE.3.1 — Editing contract (do not merge clip types)

**Baseline:** `6919ccf`. Unify **user operations and command submission**, not internal time models.

## Time meaning by type

| Type | Timeline start/end | Extra time | What move/trim/split must preserve |
|------|--------------------|------------|-------------------------------------|
| Audio | `Clip` start/end, half-open, no overlap (`AudioClipEditConstraints`) | `sourceStart` (`TimelineAudioBindingSupport`) | Duration on move. Left trim advances source start. Right trim does not. Split advances right `sourceStart` by `split - left.start`. |
| Camera | Half-open, no overlap (`CameraClipEditPolicy`) | Keyframe times inside the clip | Mouse may preview across neighbors; commit only a legal gap. Keyboard stops at neighbor. PATH+LINEAR split samples boundary pose. Dolly/Orbit refuse split. |
| Animation | Clip bounds plus event time | Musical bar payload | Overlap allowed. Single-owned clips refuse split. Multi-event clips split only when both sides keep animation events. |
| Global / build layer | Own track | Instantaneous vs continuous (NLE-3) | No generic trim until type classified. |
| Feature | Not a clip | `FeatureEvent` time | Follows audio via `AudioClipFeatureProjection` only. |

Playback rate and in-clip loop are **not** fields on `Clip`. Out of scope.

## Overlap

| Track | Rule |
|-------|------|
| Camera | Exclusive. Adjacent touch legal. No auto-delete/truncate of neighbor. |
| Audio | Exclusive. Same half-open test. |
| Animation | Overlap allowed. |
| Global, build layer | No exclusive policy. Leave until product rule exists. |

## Cross-track move (NLE-1)

| From → To | Rule |
|-----------|------|
| Animation → compatible animation | Allowed (future EE.3.3) |
| Build layer → compatible build layer | Evaluate later |
| Animation → camera | Forbidden |
| Camera → audio | Forbidden |
| Audio → Feature | Forbidden |
| Inside single camera track | Allowed (same-track move) |

EE.3.1 does **not** implement cross-track move.

## Snap contract (NLE-2)

| Entry | Time rule |
|-------|-----------|
| Mouse drag | Toolbar snap flags → `SnapSystem` |
| Keyboard arrows | Exact fine step |
| Shift + arrows | Coarse exact step |
| Properties time fields | Exact typed value |
| AutoMap / generators | Own music placement (`TimingSnapResolver` etc.) — do not merge into drag snap |

Do not force every entry through `SnapSystem` for “code uniformity.”

## Split contract (NLE-4)

| Type | Allowed when |
|------|----------------|
| Audio | Min side duration; right `sourceStart` updated |
| Camera PATH | LINEAR ease spanning the cut; boundary pose sampled |
| Camera Dolly/Orbit/procedural | **Refuse** + brief feedback |
| Single-owned animation | **Refuse** |
| Multi-event animation | Both sides keep ≥1 animation event |
| Global instantaneous | Prefer refuse / disable until classified |

## Command contract

- Success → one undo entry.
- Refuse → no empty undo (`wasApplied == false`).
- Cancel drag → full revert.
- Batch must not leave partial success.
- Locked tracks reject mouse, keyboard, properties, and clipboard paths.

## Weather sound source (deferred)

`EditorWeatherSoundGate` blocks only `minecraft` + four vanilla weather paths.
