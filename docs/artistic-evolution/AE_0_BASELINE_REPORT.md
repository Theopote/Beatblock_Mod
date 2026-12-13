# AE.0 Baseline Report

**Phase:** Artistic Baseline & Real Showcase Development  
**Reference baseline SHA:** `4296c8021b8545065270c976d2b7b3b7b330bb04`  
**Start SHA (AE.0 begin):** `d674881209586d6100455cdee17b3774d5f36450`  
**Delivered SHA (AE.0 commit):** `ac299cc31791c0ccc7d75b9e187fb7b61b27b4b5`  
**AE.0.1 start:** same as delivered SHA above  
**Date:** 2026-12-13

## Status summary

| Gate | Status |
|------|--------|
| Technical preparation (capabilities, 3 Technical Golden showcases, audio truth, architecture, regressions, gaps, AE.1 proposal) | **PASS** (conditional — see AE.0.1 closure) |
| Artistic acceptance (real exported videos + human review) | **PENDING** — rendering `NOT_EXECUTED`, reviews `NOT_EVALUATED` |

AE.0 delivered docs, Technical Golden fixtures, synthetic audio, and regression tests. S01–S03 are **Technical Golden**, not Artistic Showcase flagships. Follow-up: [AE.0.1 closure](AE_0_1_CLOSURE_REPORT.md). Roadmap handbook: [BEATBLOCK_ARTISTIC_EVOLUTION_V1.md](../BEATBLOCK_ARTISTIC_EVOLUTION_V1.md).

---

## 1. Capability inventory (AE0-01)

Honest production inspection — not inferred from names alone.

### MusicStructure (`com.beatblock.audio.analysis.structure.MusicStructure`)

| Column | Finding |
|--------|---------|
| Production entry | Built from beat grid / bars / phrase spans / structural sections; also mirrored as `ChoreographyPlan.MusicalStructure` (bars/phrases/repeats/`beatTimes`) |
| Supported behavior | Duration, beat times, bar spans, phrase spans, structural sections; `fallback(duration)` |
| Editor availability | Structure used by Automap / section UI; not a free-form artistic editor |
| Timeline representation | Feature tracks + markers + plan metadata |
| Runtime representation | Not consumed by playback engine for event generation |
| Export support | Indirect (compiled timeline only) |
| Known limitations | Structural sections are analysis/heuristic, not reliable verse/chorus semantics |
| Existing tests | `MusicStructureAnalyzerTest`, plan builder / merger tests |
| Artistic use cases | Beat grid for S01–S03; section labels authored manually in showcases |

### EnergyAnalyzer

| Column | Finding |
|--------|---------|
| Production entry | `EnergyAnalyzer.analyze(AudioBuffer)` via `AudioAnalysisEngine` |
| Supported behavior | Windowed RMS (`WINDOW_SIZE=512`, `STEP=256`) → `EnergyFrame` list |
| Editor availability | Feeds feature/energy fields after analysis — not a live meter in AE.0 showcases |
| Timeline / runtime / export | Editing-time only; runtime must not re-analyze |
| Known limitations | RMS intensity only — not a full-song tension / energy-arc model |
| Existing tests | Indirect via analysis engine tests |
| Artistic use cases | Not used as driver for AE.0 fixtures (synthetic kick energies authored) |

### ChoreographyPlan / ChoreographyPhrase

| Column | Finding |
|--------|---------|
| Production entry | `ChoreographyPlan` record; grammar `ChoreographyPhrase`; stored via `ChoreographyPlanStore`; compiled by `ChoreographyPlanCompiler.compileAll` |
| Supported behavior | Sections, stage role assignments, motion/camera/VFX phrases, density, section edits, musical structure, spatial motif phrases, grammar phrases, build sequences |
| Editor availability | Section edit presenter / Automap |
| Timeline representation | Expanded StageEvents / camera / global events |
| Runtime | Compiled snapshot only |
| Export | Same compiled program as preview |
| Known limitations | Quality depends on input structure; section recompile must protect MANUAL; budget can drop large target sets (G-13) |
| Existing tests | Extensive automap + Creator Alpha / AE.0 showcase regressions |
| Artistic use cases | Primary authoring path for S01–S03 |

### IntensityEnvelope

| Column | Finding |
|--------|---------|
| Production entry | `IntensityEnvelope` FLAT / CRESCENDO / DECAY |
| Supported behavior | Samples energy across trigger index within a phrase |
| Editor | Grammar / section overrides |
| Not | Per-event anticipation envelope |
| Tests | Phrase grammar compiler / expander tests |
| Artistic use | S01–S03 phrase intensity shaping |

### PhaseAnimation

| Column | Finding |
|--------|---------|
| Production entry | `StepParams.usePhaseAnimation` + entry/idle/exit %; UI `PhaseAnimationSection` |
| Supported behavior | STEP dispatch lifetime split only |
| Not | Musical anticipation-before-onset |
| Timeline | STEP payload fields |
| Runtime | Baked/expanded step events |
| Limitation | BURST path clears phase params; not an AE.1 impact system |
| Tests | Property editor / payload tests |

### SpatialMotif

| Column | Finding |
|--------|---------|
| Production entry | Frozen `SpatialMotifId` enum (CASCADE…EXPLODE); `SpatialMotifPhrase` + grammar `SpatialPatternSpec` |
| Supported behavior | Cross-object ordering / stagger / propagation delay |
| Editor | Section spatial motif overrides |
| Limitation | No new enum values in AE.0; not a continuous Spatial Field; participant count constrained by budget |
| Tests | `SpatialMotifCompilerTest`, showcase regressions |
| Artistic use | S01 WAVE/CASCADE/ALTERNATE; S03 WAVE/RIPPLE/SWEEP/CASCADE |

### StageRole

| Column | Finding |
|--------|---------|
| Production entry | Cast enum `HERO/LEAD/SUPPORT/ACCENT/BACKGROUND`; plan also has feature→target `StageRoleAssignment` |
| Supported behavior | Prominence / focusable casting — **not** architectural structure/facade roles |
| Limitation | Genesis uses manual BuildLayer naming for architecture |
| Artistic use | Feature band targeting in plans |

### BuildLayer

| Column | Finding |
|--------|---------|
| Production entry | `BuildLayer` + `BuildLayerManager`; BUILD clips; visibility states; requires `capturedStates` for BUILD compile |
| Supported behavior | Capture blocks, bind clips, reveal sequencing |
| Export / runtime | Via compiled build progress / stage resolver |
| Limitation | No automatic architectural recognition |
| Tests | Golden build-demo, reference integrity tests |
| Artistic use | S02 reveal order |

### BlockInfluenceEvaluator

| Column | Finding |
|--------|---------|
| Production entry | Channel apply for position/scale/rotation paths |
| Supported behavior | OFFSET_Y, WORLD_TRAJECTORY, RADIAL, WAVE_Y, SPIRAL, ORBIT, etc. |
| EXISTENCE / APPEARANCE / VFX | Stubs / other trackers — not full systems here |
| Artistic use | pulse/bounce presets in showcases |

### CameraDirector

| Column | Finding |
|--------|---------|
| Production entry | Editing-time `CameraDirector.generate` / `generateShots` |
| Supported behavior | Section-based shot lists snapped to beats |
| Runtime | Compiled camera track only |
| Showcase use | S01–S03 use `CameraPhrase` compiled into timeline (Director-style vocabulary), not a parallel engine |

### EnvironmentLightingRuntime

| Column | Finding |
|--------|---------|
| Production entry | Client-only `State` intensity/RGB/transition |
| **Honest limit** | **Does not mutate Minecraft skylight / block light / light engine** — presentation overlay |
| Export | Sampled into presentation / VFX state path |
| Artistic use | Not relied on as “real lighting” in Genesis |

### Global VFX

| Column | Finding |
|--------|---------|
| Production entry | `ChoreographyVfx` → global events; `GlobalEffectActiveWindow`; frame compositor on export |
| Supported behavior | Particles, screen flash/tint, weather payloads, etc. |
| Artistic use | S02 Genesis tint / particle burst |

### VideoExportFrameSampler

| Column | Finding |
|--------|---------|
| Production entry | Export semantic authority: camera/stage/VFX/audio time from compiled snapshot |
| Supported behavior | Shares `StageStateResolver` with scrub/seek |
| Limitation | Full MP4 needs client window + authoritative world + ffmpeg |
| AE.0 status | Preflight/unit path tested; world render **NOT_EXECUTED** here |

---

## 2. Showcase projects (AE0-02 … AE0-05)

See [SHOWCASE_SPEC.md](SHOWCASE_SPEC.md), [S01_BINARY.md](S01_BINARY.md), [S02_GENESIS.md](S02_GENESIS.md), [S03_RESONANCE.md](S03_RESONANCE.md).

| ID | File | Duration | BPM | Audio |
|----|------|----------|-----|-------|
| S01 | `ae0-s01-binary.osc` | 32s | 120 | SYNTHETIC `synthetic://ae0/s01.wav` → `audio/ae0/s01.wav` |
| S02 | `ae0-s02-genesis.osc` | 64s | 110 | SYNTHETIC `synthetic://ae0/s02.wav` → `audio/ae0/s02.wav` |
| S03 | `ae0-s03-resonance.osc` | 48s | 128 | SYNTHETIC `synthetic://ae0/s03.wav` → `audio/ae0/s03.wav` |

Architecture: Golden fixtures + `ChoreographyPlanCompiler` + existing motifs/presets only.

### Start-semantics note (S01)

Events use `timeSeconds` as start (due when `eventTime ≤ t`). Influence peaks follow curves inside `[start,end)`; Impact VFX defaults near `t≈0.92`. Kick-aligned hits require anticipation offset — gap G-01 / AE.1 proposal.

---

## 3. Audio truthfulness (AE0-06)

- All three fixtures labeled **SYNTHETIC** (`synthetic://` audioPath + `LICENSE.txt` + `*.beats.txt`).
- Beat grids match project BPM/duration.
- No unauthorized commercial music embedded.
- Regenerate WAVs: `python tools/gen_ae0_synthetic_audio.py`

---

## 4. Export / rendering (AE0-07)

| Item | Status |
|------|--------|
| Production export pipeline | `VideoExportService` → `VideoExportCoordinator` → `VideoExportFrameSampler` |
| Real showcase MP4 in this environment | **NOT_EXECUTED** |
| Valid loadable projects | Yes |
| Manual reproduction | 1) Open `ae0-s0N-*.osc` in Creator 2) Bind audio to `src/test/resources/audio/ae0/s0N.wav` 3) Play / seek 4) Export via production dialog 5) Store under `artifacts/ae0/` (gitignored) |

---

## 5. Technical baseline metrics (AE0-08)

Measured by `Ae0ShowcaseMetricsTest` (JVM golden harness; not invented).

| Metric | S01 Binary | S02 Genesis | S03 Resonance |
|--------|------------|-------------|---------------|
| StageObject count | 11 | 9 | 10 |
| Block count | 164 | 93 | 127 |
| BuildLayer count | 11 | 9 | 10 |
| Stage events (post-compile) | 29 | 109 | 67 |
| Auto animation events | 29 | 100 | 67 |
| Camera phrases | 1 | 4 | 2 |
| Spatial motif phrases | 4 | 0 | 5 |
| Grammar phrases | 4 | 3 | 3 |
| Round-trip load/compile/seek/save ms | 252 | 309 | 102 |
| Export throughput | N/A (NOT_EXECUTED) | N/A | N/A |
| Hardware / MC | Agent JVM tests (`MinecraftTestBootstrap`); no world render | | |

Export settings (suggested, not executed): 1920×1080 @ 30 fps, full project range, include audio when bound.

---

## 6. Regression (AE0-09)

Commands run (2026-12-13), all **PASS**:

```text
./gradlew test --tests com.beatblock.timeline.project.golden.Ae0ShowcaseResourceWriterTest
./gradlew test --tests com.beatblock.timeline.project.golden.Ae0ShowcaseRegressionTest
./gradlew test --tests com.beatblock.timeline.project.golden.Ae0ShowcaseMetricsTest
./gradlew test --tests com.beatblock.timeline.project.golden.GoldenProjectResourceGeneratorTest
./gradlew test --tests com.beatblock.timeline.project.golden.GoldenProjectRegressionTest
./gradlew test --tests com.beatblock.timeline.playback.GoldenPlaybackContractTest
./gradlew test --tests com.beatblock.client.export.VideoExportPreflightTest
```

Coverage: load / compile / seek probes / save-reload fingerprint / section recompile + MANUAL preservation / synthetic audioPath labeling.  
Undo-Redo and in-game stop/restoration: covered by existing production contracts where present; full stop/restore requires Minecraft client (manual).

---

## 7. Artistic review (AE0-10)

All three showcases: **NOT_EVALUATED** (forms in per-project docs).  
Automated choreography metrics are structural diagnostics only — not artistic ratings.

---

## 8. Gap analysis (AE0-11)

See [gaps/AE_0_GAP_LOG.md](gaps/AE_0_GAP_LOG.md). Highest creative impact: G-01/G-02 (impact/anticipation), G-13 (budget drops >8 concurrent StageObjects), G-07 (no distance field), G-05/G-04 (lighting / architectural roles), G-10 (no rendered evidence yet).

---

## 9. AE.1 preparation (AE0-12)

See [AE_1_IMPACT_ANCHOR_PROPOSAL.md](AE_1_IMPACT_ANCHOR_PROPOSAL.md). **Not implemented** in AE.0. Minimal scope: payload impact offset + editor + seek/export parity + defaults for backward compatibility.

---

## 10. Stop condition

AE.0 delivery stops here. No AE.1 code, no new SpatialMotif values, no lighting system, no Morph Engine, no Smart AutoMap rewrite. Await owner review before AE.1.
