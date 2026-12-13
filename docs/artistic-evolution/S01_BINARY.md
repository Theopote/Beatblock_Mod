# S01 — Binary

**Track:** Technical Golden (not Artistic Showcase)

| Field | Value |
|-------|-------|
| Project ID | `ae0-s01-binary` |
| Creative Brief | Minimal white cube matrix on a dark ground plane; one accent column; rhythm as the only drama. |
| Artistic direction | Near-monochrome; ~9×9 stage units; stable wide camera; pulse / bounce / WAVE / CASCADE / ALTERNATE only. |
| Audio source and license | Project `audioPath`: `synthetic://ae0/s01.wav` → file `src/test/resources/audio/ae0/s01.wav` — **SYNTHETIC** (see `LICENSE.txt`) |
| Actual duration | 32.0 s |
| Actual beat times | 120 BPM grid — see `s01.beats.txt` and plan `musicalStructure.beatTimes` |
| Scene description | Ground y=63 (−4..4)×(−4..4); filler `Matrix` StageObject + 8 motif cubes on z=0 (−4..3); Accent at (0,65–66,0). |
| StageObject references | `Ground`, `Matrix`, `Cube_0`…`Cube_7`, `Accent` |
| BuildLayer references | `layer-ground`, `layer-matrix`, `layer-cube_*`, `layer-accent` |
| Choreography description | Intro → Development → Anticipation → Climax → Resolution. Motif sets capped at 8 StageObjects (budget). Spatial CASCADE/WAVE/ALTERNATE + grammar halves. |
| Camera description | Single STATIC WIDE on `Accent` for full duration. |
| Export configuration | Suggested 1920×1080 @ 30 fps, `[0,32)`, include audio when bound to `s01.wav`. |
| Rendering status | `NOT_EXECUTED` |
| Artistic evaluation status | `NOT_EVALUATED` |

## Review checklist

- [ ] Intro establishes the matrix motif
- [ ] Development alternating pulses / spatial waves readable
- [ ] Anticipation reduces density before Climax
- [ ] Climax returns and expands the motif
- [ ] Resolution settles without leftover motion chaos
- [ ] Visual impacts feel musically aligned (or gap logged)

## Artistic review form

| Metric | Score | Status |
|--------|-------|--------|
| Musical synchronization | — | NOT_EVALUATED |
| Spatial readability | — | NOT_EVALUATED |
| Motion quality | — | NOT_EVALUATED |
| Visual hierarchy | — | NOT_EVALUATED |
| Anticipation | — | NOT_EVALUATED |
| Contrast | — | NOT_EVALUATED |
| Climax | — | NOT_EVALUATED |
| Theme identity | — | NOT_EVALUATED |
| Camera comfort | — | NOT_EVALUATED |
| Overall artistic impression | — | NOT_EVALUATED |

## Start-semantics observation (for AE.1)

Current events use `timeSeconds` as **start** (due when `eventTime ≤ t`). Influence peaks follow preset curves inside `[start, end)`; Impact VFX defaults near `t≈0.92` (near **end**). Building Binary cannot place a true “hit on the kick” without offsetting start earlier than the beat — recorded as gap B in the gap log.

## Known limitations

- No anticipation-before-onset primitive.
- Motif-addressable StageObjects capped at 8 by `ChoreographyBudget` (G-13); full 9×9 cannot be one WAVE target set.
- Filler geometry lives on a single `Matrix` StageObject (visual only).
- Synthetic click bed is rhythm-truthful but not musically rich.
