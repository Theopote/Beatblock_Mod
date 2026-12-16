# AE.2.3 — Semantic Choreography Report

**Baseline SHA:** `66c77f8c`  
**Scope:** Phase 0 hotfixes BB-388–390 (+ light BB-392) + Phases A–H semantic choreography on the existing SmartAutoMap → Compiler → timeline chain.  
**Principle:** Map accents / phrase development / repeat / multi-band roles into motion on the existing Analyzer → MusicStructure → ChoreographyPlan → SmartAutoMap path. No second analysis engine, no new timeline/playback engine, no AE.2.4.

---

## Summary

| Track | Topic | Result |
|-------|-------|--------|
| Phase 0A | BB-388 Audio import duration / clip integrity | Unit **PASS** |
| Phase 0B | BB-389 Merger remap anchors / callResponse / accents | Unit **PASS** |
| Phase 0C | BB-390/392 Beat vs onset; local energy; binary search | Unit **PASS** |
| Phase A | `SemanticMotionPolicy` in SmartAutoMap | Delivered |
| Phase B | Musical Impact on Pulse / RhythmDrop | Delivered |
| Phase C | PhraseDevelopment → motion; REST = silence | Delivered |
| Phase D | Repeat motif intensity / style variation | Delivered |
| Phase E | StageCast band role defaults | Delivered |
| Phase F | Semantic Choreography toggle in AutoMap settings | Delivered |
| Phase G | AE14 compare OSC packs | Delivered (writer gated) |
| Phase H | Integration / unit evidence | Unit **PASS** |

---

## Phase 0 — Production hotfixes

### BB-388 — Audio import integrity

- Import analysis no longer shrinks an authored show: `AudioLoader.applyImportDurationPolicy` adopts media length only on empty projects; authored animation/clips keep `max(existing, media)`.
- Clip length stays media-based via `TimelineAudioBindingSupport` (project duration ≠ clip duration).
- Evidence: `Bb388AudioImportIntegrityTest`.

### BB-389 — Semantic identity across merge

- `ChoreographyStructureMerger` remaps `repeatAnchorPhraseIndex`, `callResponseCandidates`, and accents when phrases are reindexed.
- USER_EDITED / LOCKED structure still wins; analyzed accents attach without dropping dialogue identity.
- Evidence: `Ae23SemanticChoreographyTest.mergerRemapsCallResponseAfterReindex`.

### BB-390 / BB-392 — Accent precision

- Musical beats prefer `BeatGrid`; onset-only `DetectedBeat` is not treated as a full musical grid.
- Local energy + binary-search helpers for near-accent queries; PatternGenerator keep-boost retained.
- Evidence: `Ae23SemanticChoreographyTest.onsetWithoutBeatGridIsNotMusicalBeat`.

---

## Phases A–F — Semantic choreography

### Motion policy (A)

`SemanticMotionPolicy.decide(time, band, energy, musical, enabled)` chooses Pulse / RhythmDrop (and scales) from accents + band + `PhraseDevelopment`. Wired in `ChoreographyPlanBuilder.fromRhythmAnalysis` when `semanticChoreographyEnabled` is true; default AutoMapRule animation no longer overrides semantic primitives.

### Musical Impact (B)

`ChoreographyPlanCompiler.applyMusicalImpactIfSupported` stamps `ImpactAnchorMode.MUSICAL_IMPACT` + anticipation offset on Pulse / RhythmDrop accent-layer events via `ImpactAnchorTiming`.

### Phrase development (C)

- BUILD_UP / CLIMAX / RELEASE scale intensity / anticipation.
- REST → `skipMotion` (no accent phrase written); grammar phrases also skip REST sections.

### Repeat motif (D)

`RepeatMotifSupport` + `SemanticMotionPolicy.withRepeatVariation` intensify or restyle repeats when `repeatAnchorPhraseIndex >= 0`.

### Multi-band roles (E)

`MultiBandRoleSupport` defaults: low → RhythmDrop, mid/high → Pulse; StageCast still owns target binding; user rules / locked content win outside the policy.

### UI toggle (F)

`AutoMapSettings.semanticChoreographyEnabled` (default **on**), persisted by `AutoMapSettingsStore`, exposed on `AutoMapSettingsPanel` with `en_us` / `zh_cn` keys. No new panel.

---

## Phase G — Reference comparison

Reuses AE14 Gravity / Pulse / Rhythm Dialogue original audio.

| Variant | Path |
|---------|------|
| Gravity baseline / semantic | `src/test/resources/portable/ae23/AE23-Gravity-Baseline\|Semantic/` |
| Pulse baseline / semantic | `src/test/resources/portable/ae23/AE23-Pulse-Baseline\|Semantic/` |
| Rhythm Dialogue baseline / semantic | `src/test/resources/portable/ae23/AE23-Rhythm-Dialogue-Baseline\|Semantic/` |

Regenerate:

```text
./gradlew test -Dbeatblock.writeAe23Resources=true --tests *.Ae23SemanticCompareResourceWriterTest
```

Compare focus (owner viewing): Impact alignment, accent vs normal beat motion, build/climax/release/REST, repeat consistency, multi-band division. **No fabricated artistic scores.**

CI unit compare (no writer): `Ae23SemanticCompareReferenceTest` — semantic vs baseline impact stamps + OSC round-trip.

---

## Phase H — Evidence levels

| Level | Meaning | Status |
|-------|---------|--------|
| A | Unit / structure | **PASS** — `Ae23SemanticChoreographyTest`, `Ae23SemanticCompareReferenceTest`, `Bb388AudioImportIntegrityTest` |
| B | Loadable OSC compare packs | Writer delivers portable AE23 packs (gated); round-trip covered in unit test |
| C | Minecraft UI play/edit | **NOT_EXECUTED** (owner) |
| D | MP4 + artistic scores | **NOT_EXECUTED** |

Focused local run:

```text
./gradlew test --tests com.beatblock.automap.semantic.Ae23SemanticChoreographyTest --tests com.beatblock.automap.semantic.Ae23SemanticCompareReferenceTest --tests com.beatblock.audio.Bb388AudioImportIntegrityTest
```

**PASS** (2026-12-16).

Production facade:

`Analyzer → Beatmap / FeatureTimeline → MusicStructure → MusicalAccent / PhraseDevelopment → SemanticMotionPolicy → ChoreographyPlan → Compiler (ImpactAnchor) → Canonical Timeline`

---

## Not executed / deferred

| Item | Status |
|------|--------|
| AE.1 / AE.2.3 Level C/D Minecraft + MP4 artistic acceptance | Owner / NOT_EXECUTED |
| AE.2.4 artistic validation | Not started |
| AE.2.5 / AE.3–5 | Out of scope |
| New analysis / animation / playback engine | Out of scope |

---

## Stop

AE.2.3 complete. Do **not** auto-enter AE.2.4. Prefer owner Minecraft compare of AE23 portable packs before claiming artistic PASS.
