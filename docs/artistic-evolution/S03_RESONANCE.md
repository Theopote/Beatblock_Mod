# S03 — Resonance

**Track:** Technical Golden (not Artistic Showcase)

| Field | Value |
|-------|-------|
| Project ID | `ae0-s03-resonance` |
| Creative Brief | A readable musical wave travels through a regular pillar field from a clear source. |
| Artistic direction | Restrained background; WAVE / RIPPLE / SWEEP / CASCADE with stagger / propagation delay; slow ORBIT later. |
| Audio source and license | Project `audioPath`: `synthetic://ae0/s03.wav` → file `src/test/resources/audio/ae0/s03.wav` — **SYNTHETIC** (see `LICENSE.txt`) |
| Actual duration | 48.0 s |
| Actual beat times | 128 BPM grid — see `s03.beats.txt` and plan `musicalStructure.beatTimes` |
| Scene description | 8 motif pillars along X (−4..3, z=0); `WaveSource` at (−5,65–66,0); background `Field` StageObject. |
| StageObject references | `Field`, `Pillar_0`…`Pillar_7`, `WaveSource` |
| BuildLayer references | `layer-field`, `layer-pillar_*`, `layer-wavesource` |
| Choreography description | Seed → Propagation → Interference → Decay. SpatialMotifPhrase RIPPLE/WAVE/SWEEP/CASCADE + grammar WAVE/SWEEP/RIPPLE. |
| Camera description | STATIC WIDE then slow ORBIT on `WaveSource`. |
| Export configuration | Suggested 1920×1080 @ 30 fps, `[0,48)`, include audio when bound to `s03.wav`. |
| Rendering status | `NOT_EXECUTED` |
| Artistic evaluation status | `NOT_EVALUATED` |

## Review checklist

- [ ] Propagation source is visually clear
- [ ] Spatial delay / stagger reads as a traveling wave
- [ ] Direction of travel is unambiguous
- [ ] Motion stays continuous without temporal holes
- [ ] Relationship to kick grid is perceptible
- [ ] No Spatial Field system required for the effect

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

## Propagation investigation notes

Observed while authoring with existing motifs only:

- `propagationDelaySeconds` / stagger produce readable delay along axis order, but delay is participant-order based — not a true distance field.
- RIPPLE/RADIAL uses layout centers; without runtime world coords at edit time, synthetic layout order can differ from in-world geometry until compile with registered stages.
- Visual continuity depends on motif re-triggers; gaps between EveryNBeats windows can “stop” the wave.
- Motif participant count must stay ≤ ~8 or `ChoreographyBudgetEnforcer` drops the entire phrase (G-13).
- AE.0.1: budget/conflict drops emit `PhraseCompileTrace` (`BUDGET_REJECTED` / `CONFLICT_REJECTED`) instead of silent omission (G-14). Decay-window spatial RIPPLE (~38s) may rest or reject with a diagnostic — not an undocumented hole.
- No continuous Spatial Field in AE.0 — wave is a series of discrete StageEvents.
