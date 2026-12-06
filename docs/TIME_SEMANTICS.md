# BeatBlock Time Semantics (Phase 1.1 / 1.2)

Timeline time is the **sole logical time authority** for preview, formal playback, and video export.
Authority unit: **`double` seconds**.

**Phase 1.1 delivery:** `9cefd852752885eca8b40aeb81c0852004dd7684` · CI run `47668272432` (6/6).  
**Phase 1.2 delivery:** `7e1cbc5` · CI run [`47672611105`](https://github.com/Theopote/Beatblock_Mod/actions/runs/47672611105) (6/6).

## Domain mapping

| Domain | Standard |
|---|---|
| Timeline document | `double` seconds |
| Clip / continuous effect windows | `double` seconds, half-open `[start, end)` |
| Instant event due time | `double` seconds; due when `eventTime ≤ t` |
| Music beats | Beat index + BPM mapping → timeline seconds |
| PCM audio | `long` sample index |
| Video export | Frame index + FPS → timeline seconds |
| System monotonic clock | `long` nanoseconds (scheduling only) |
| Minecraft tick | Runtime scheduling unit — **not** logical performance time |
| UI pixel position | Rendering / interaction only |

## Invariants

1. **Playhead:** `0 ≤ currentTime ≤ duration` (inclusive end). Sitting on `duration` is valid for a stopped clock.
2. **Clip / continuous windows:** half-open `[start, end)`. Adjacent clips with `A.end == B.start` uniquely belong to **B**.
3. **Instant events:** fire when `eventTime ≤ t`. Do not fire “early” via epsilon.
4. **Finite inputs:** NaN / ±Infinity are rejected (`IllegalArgumentException`) and must not poison clock or document state.
5. **Minecraft tick / wall clock** may drive `deltaSeconds`, but reconstructed stage state must follow timeline seconds.

## Epsilon roles (do not conflate)

| Use | Role |
|---|---|
| Event due? | Strict `eventTime ≤ t` |
| Rewind / float compare | `PlaybackEngine.EVENT_EPSILON` (1e-4) — detect going backwards only |
| UI snap | Separate (editor) |
| Audio sync tolerance | Separate (Phase 1.4+) |
| Continuous / envelope windows | Half-open `[start, end)` |

## Loop contract (BB-094)

`TimelineClock.update(..., loop=true)` currently resets to **`0`** when crossing duration (asserted by tests).

| Semantics | Behavior | Status |
|---|---|---|
| Free-running clock | Preserve overshoot (`t' = t + Δ - duration`) | Deferred to Phase 1.4 |
| Performance-transaction loop | May wait for world restore, then restart from Loop In | Deferred to Phase 1.4 |

Phase 1.1 records the contract only; it does not change the playback state machine.

## Seek vs jitter (BB-097)

Distinguishing intentional Seek from playhead jitter / audio-clock drift belongs to the Phase 1.4 Seek / Loop state machine. Phase 1.2 does not introduce a separate SM for this.

## Audio silence gaps (BB-101)

Gaps between audio clips are **silent zones**: timeline time continues. Today `PlaybackSession` still pauses music **and** the clock when no active clip is under the playhead; switching to “clock continues through silence” is deferred to Phase 1.4.

## Helpers

Production math lives in `com.beatblock.timeline.util.TimeUtils`:
`requireFinite`, `requireFiniteNonNegative`, `clampPlayhead`, `containsHalfOpen`, `halfOpenFrameCount`.
