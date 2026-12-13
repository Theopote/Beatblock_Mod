# AE.0 Artistic Gap Log

Issues discovered while building S01–S03. Only observed limitations — not hypothetical feature wishlists.

Severity: `blocker` | `high` | `medium` | `low`  
Evidence: `SOURCE` (code/project inspection) | `JVM` (tests/compile) | `VISUAL` (actual render/review — none yet)

Target phases follow [BEATBLOCK_ARTISTIC_EVOLUTION_V1.md](../../BEATBLOCK_ARTISTIC_EVOLUTION_V1.md) / owner AE roadmap:
AE.1 Rhythm & Motion · AE.2 musical structure · AE.3 Spatial Field / architecture · AE.4 Light & Atmosphere · AE.5 Morph.

| ID | Showcase | Class | Evidence | Repro | Timestamp | Expected | Observed | Module | Severity | Target AE |
|----|----------|-------|----------|-------|-----------|----------|----------|--------|----------|-----------|
| G-01 | S01 | B Impact/timing | SOURCE | Place Pulse on Accent at kick time 24.0 | 24.0s | Visual “hit” coincides with kick | Motion starts at kick; peak / ImpactVFX near animation end (~0.92) | `TimelineAnimationEvent`, `ImpactVfxTracker` | high | AE.1 |
| G-02 | S01 | B Impact/timing | SOURCE | Compare Anticipation vs Climax density | 16–28s | True anticipation before drop | Density lowered via fewer phrases only; no pre-onset wind-up | Choreography grammar / start semantics | high | AE.1 |
| G-03 | S01 | C Motion quality | SOURCE | Watch matrix WAVE with stagger 0.04 | Development | Soft traveling pulse | Readable but mechanical; multi-motif can compete | `PhraseGrammarExpander`, presets | medium | AE.2 |
| G-04 | S02 | E Architectural grouping | SOURCE | Inspect layers for structure vs facade | all | First-class architectural roles | Manual BuildLayer names only; `StageRole` is cast HERO/LEAD/… | `BuildLayer`, `StageRole` | high | AE.3 |
| G-05 | S02 | F Lighting | SOURCE | Enable EnvironmentLighting / ScreenTint at Genesis | 48.5s | Scene lighting / city light-up | Client color overlay / tint only; no MC light engine | `EnvironmentLightingRuntime` | high | AE.4 |
| G-06 | S02 | D Spatial organization | SOURCE | BUILD reveal of many blocks | Foundation–Ascension | Controlled architectural growth | Per-block BUILD expansion; no structure→enclosure→skin grammar | BuildLayer / BuildSequence | medium | AE.3 |
| G-07 | S03 | D Spatial organization | SOURCE | RIPPLE from WaveSource across pillars | 4.0s / 10.0s | Distance-true radial delay | Delay follows participant order / layout axis, not continuous field | `SpatialMotifLayout`, `SpatialMotifCompiler` | high | AE.3 |
| G-08 | S03 | C Motion quality | SOURCE | Propagation then Interference | 8–36s | Continuous traveling wave | Discrete re-triggers leave temporal gaps between EveryNBeats windows | Grammar triggers / motif phrases | medium | AE.3 |
| G-09 | All | A Musical reference | SOURCE | Use synthetic click bed | all | Groove / section emotion | Rhythm-truthful but not verse/chorus semantics | Synthetic fixtures / `MusicStructure` | medium | AE.2 |
| G-10 | All | J Preview/export | JVM | Run production video export | n/a | Real MP4 for review | Client+ffmpeg+authoritative writes required — `NOT_EXECUTED` | `VideoExportCoordinator` | high | AE.0.1 env |
| G-11 | All | H Creator workflow | SOURCE | Bind synthetic audio in Creator UI | open project | One-click open + hear | `synthetic://ae0/*.wav` needs bind to on-disk resource | Project audio path | medium | AE.0.1 |
| G-12 | All | I Performance | JVM | Many StageObjects for matrix cells | compile | Lightweight motif targets | Many StageObjects inflate plan/compile surface | StageObject model | low | AE.3 |
| G-13 | S01/S03 | D Spatial / I Performance | SOURCE+JVM | Target WAVE/CASCADE at >8 StageObjects | compile | Full field participates in motif | `maxConcurrentStageObjects` ≈ 8 drops whole phrase instance | `ChoreographyBudgetEnforcer` | high | AE.3 |
| G-14 | S03 | H Creator workflow | JVM | Plan declares RIPPLE/CASCADE; timeline missing markers | 4s / 26s / 38s | Authored spatial phrases emit events **or** `PhraseCompileTrace` BUDGET/CONFLICT_REJECTED | AE.0.1: silent drop replaced by traces on compile result + timeline metadata; full Spatial Field still AE.3 | Compiler / BudgetEnforcer / `PhraseCompileTrace` | high | AE.0.1 (diagnostics done) → AE.3 |

## Priority for real artistic creation

1. **G-01 / G-02** — without impact anchors / anticipation, works stay “aligned” not “gripping” (AE.1).
2. **G-13 / G-14** — budget silently drops large spatial art; need diagnostics now, Spatial Field later (AE.0.1 → AE.3).
3. **G-07 / G-08** — continuous spatial propagation (AE.3).
4. **G-05 / G-04** — lighting and architectural grouping (AE.4 / AE.3).
5. **G-10** — cannot close artistic acceptance without rendered evidence.
