# AE.0 Artistic Gap Log

Issues discovered while building S01–S03. Only observed limitations — not hypothetical feature wishlists.

Severity: `blocker` | `high` | `medium` | `low`

| ID | Showcase | Class | Repro | Timestamp | Expected | Observed | Module | Severity | Target AE |
|----|----------|-------|-------|-----------|----------|----------|--------|----------|-----------|
| G-01 | S01 | B Impact/timing | Place Pulse on Accent at kick time 24.0; play | 24.0s | Visual “hit” coincides with kick | Motion starts at kick; peak / ImpactVFX near animation end (~0.92) | `TimelineAnimationEvent`, `ImpactVfxTracker`, influence curves | high | AE.1 |
| G-02 | S01 | B Impact/timing | Compare Anticipation section sparsity vs Climax | 16–28s | True anticipation before drop | Density lowered via fewer phrases only; no pre-onset wind-up | Choreography grammar / event start semantics | high | AE.1 |
| G-03 | S01 | C Motion quality | Watch matrix WAVE with stagger 0.04 | Development | Soft traveling pulse | Readable but mechanical; simultaneous multi-motif can compete | `PhraseGrammarExpander`, presets | medium | AE.2+ |
| G-04 | S02 | E Architectural grouping | Inspect layers for structure vs facade | all | First-class architectural roles | Manual BuildLayer names only; `StageRole` is cast HERO/LEAD/… | `BuildLayer`, `StageRole` | high | AE.4 / AE.5 |
| G-05 | S02 | F Lighting | Enable EnvironmentLighting / ScreenTint at Genesis | 48.5s | Scene lighting / city light-up | Client color overlay / tint only; no MC light engine | `EnvironmentLightingRuntime` | high | AE.3 |
| G-06 | S02 | D Spatial organization | BUILD reveal of many blocks | Foundation–Ascension | Controlled architectural growth | Per-block BUILD expansion; no structure→enclosure→skin grammar | BuildLayer / BuildSequence | medium | AE.4 |
| G-07 | S03 | D Spatial organization | RIPPLE from WaveSource across pillars | 4.0s / 10.0s | Distance-true radial delay | Delay follows participant order / layout axis, not continuous field | `SpatialMotifLayout`, `SpatialMotifCompiler` | high | AE.2 (Spatial Field later) |
| G-08 | S03 | C Motion quality | Propagation then Interference | 8–36s | Continuous traveling wave | Discrete re-triggers leave temporal gaps between EveryNBeats windows | Grammar triggers / motif phrases | medium | AE.2 |
| G-09 | All | A Musical reference | Use synthetic click bed | all | Groove / section emotion | Rhythm-truthful but not verse/chorus semantics; analysis labels not used for AE.0 art | Synthetic fixtures / `MusicStructure` | medium | AE.2 analysis |
| G-10 | All | J Preview/export | Run production video export in this env | n/a | Real MP4 for review | Export requires MC client + authoritative writes + ffmpeg — `NOT_EXECUTED` | `VideoExportCoordinator` | high | env / AE.0 artistic acceptance |
| G-11 | All | H Creator workflow | Bind classpath synthetic audio in Creator UI | open project | One-click open + hear | `classpath:audio/ae0/*.wav` needs manual bind to on-disk resource for play/export | Project audio path | medium | AE.0 docs / workflow |
| G-12 | All | I Performance | S01 81 cubes as separate StageObjects | compile | Lightweight motif targets | Many StageObjects inflate plan/compile surface; artistic convenience vs cost | StageObject model | low | measure in baseline |
| G-13 | S01/S03 | D Spatial / I Performance | Target WAVE/CASCADE at >8 StageObjects at density≈1 | compile | Full field participates in motif | `ChoreographyBudget.maxConcurrentStageObjects` ≈ 8 at peak density drops the whole phrase instance | `ChoreographyBudgetEnforcer` | high | AE.2 budget UX / Spatial Field |

## Priority for real artistic creation

1. **G-01 / G-02** — without impact anchors / anticipation, works stay “aligned” not “gripping”.
2. **G-07** — wave readability is the core of Resonance and similar pieces.
3. **G-05 / G-04** — lighting and architectural grouping are the differentiators for Genesis-class works.
4. **G-10** — cannot close artistic acceptance without rendered evidence.
