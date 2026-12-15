# AE.2.1 — Musical Semantic Foundation Report

**Baseline SHA:** `f01744b8a45e9730ee5592780e4a139296e3d40a`  
**Scope:** BB-377 … BB-382 (semantic contract). Stops before AE.2.2 / BB-383.  
**Principle:** Improve the existing Analyzer → Beatmap → MusicStructure → ChoreographyPlan → SmartAutoMap chain. No second analysis engine, playback model, or semantic choreography strategy.

---

## Summary

| ID | Topic | Result |
|----|-------|--------|
| BB-377 | Beat / Onset separation | Fixed |
| BB-378 | Multi-band rhythm retention | Fixed |
| BB-379 | Repeat phrase identity | Fixed |
| BB-380 | Energy vs Confidence / UNKNOWN | Fixed |
| BB-381 | Sparse feature silence | Fixed |
| BB-382 | Structure analysis performance | Fixed (budget + hop + NN index) |
| BB-383 | Accent / semantic choreography | **Deferred** (AE.2.2–2.3) |

---

## BB-377 — Beat / Onset separation

**Contract**

| Stream | Source | Consumer |
|--------|--------|----------|
| Musical Beat Grid | `meta.beat_times_ms` (librosa `beat_track`) | `BeatGrid`, `MusicStructure.beatTimes`, `EveryNBeats` |
| Band Onsets / Features | `beats[]` | `DetectedBeat`, `EveryNFeatureHits`, rhythm classify |

**Changes**

- Python [`analyze.py`](../../src/main/resources/beatblock/analyzer/analyze.py) (+ config copy) exports `meta.beat_times_ms`.
- [`BeatmapMeta`](../../src/main/java/com/beatblock/audio/beatmap/BeatmapMeta.java) / [`BeatmapReader`](../../src/main/java/com/beatblock/audio/beatmap/BeatmapReader.java) parse the field.
- [`BeatmapFeatureTimelineAdapter`](../../src/main/java/com/beatblock/audio/analysis/BeatmapFeatureTimelineAdapter.java) builds `BeatGrid.fromMusicalBeats` when present.
- [`MusicStructure.collectBeatTimes`](../../src/main/java/com/beatblock/audio/analysis/structure/MusicStructure.java) **prefers BeatGrid**; DetectedBeat is onset fallback only.
- [`BeatmapStructureAdapter`](../../src/main/java/com/beatblock/automap/choreography/BeatmapStructureAdapter.java) resolves musical beats from meta / grid / BPM synthesis — not onset times.

Legacy beatmaps without `beat_times_ms` use BPM-synthesized grids (compatibility derivation; not advertised as general meter detection). Fixed 4/4 bar grouping unchanged.

---

## BB-378 — Multi-band rhythm

- [`RhythmClassifier.classifyMulti`](../../src/main/java/com/beatblock/automap/engine/RhythmClassifier.java): bands ≥ `MULTI_BAND_THRESHOLD` (0.35) each emit a `RhythmEvent`.
- Missing bands / near-zero energy → `RhythmType.UNKNOWN` (never fake KICK).
- [`SmartAutoMapEngine`](../../src/main/java/com/beatblock/automap/engine/SmartAutoMapEngine.java) uses `classifyMulti`; [`PatternGenerator`](../../src/main/java/com/beatblock/automap/engine/PatternGenerator.java) drops UNKNOWN and still applies per-feature minGap / budget.
- [`BeatEvent.equals/hashCode`](../../src/main/java/com/beatblock/audio/beatmap/BeatEvent.java): `(timeMs, bandKey)` so same-ms multi-band events do not collapse in sets.

---

## BB-379 — Repeat identity

- [`SelfSimilarityMatrix.bestPriorMatch`](../../src/main/java/com/beatblock/audio/analysis/structure/SelfSimilarityMatrix.java) → `{priorStartIndex, score}`.
- `PhraseSpan` carries `matchPriorPhraseIndex`.
- [`MusicalStructureMapper`](../../src/main/java/com/beatblock/automap/choreography/MusicalStructureMapper.java) / [`RepeatGroupBuilder`](../../src/main/java/com/beatblock/automap/choreography/RepeatGroupBuilder.java) use real match anchors; cross-section allowed; **no** invent-first-phrase fallback.

---

## BB-380 — Energy / Confidence / Unknown

- Section `energyMean` is **not** used as confidence.
- Missing analyzer confidence → `0.0` (unknown), not invented from loudness.
- `SectionLabel.UNKNOWN` → `SectionType.UNKNOWN` (not fake VERSE).
- Empty sections fallback uses UNKNOWN rather than inventing VERSE as a real label.

---

## BB-381 — Silence / sparse features

- [`StructureFeatureExtractor`](../../src/main/java/com/beatblock/audio/analysis/structure/StructureFeatureExtractor.java): nearest-neighbor energy/bands require distance ≤ `MAX_SPARSE_SAMPLE_DISTANCE_SECONDS` (0.35s).
- Outside window → `0` (no observation), not stretched prior hit.
- Distinguishes missing measurement from sustained high energy.

---

## BB-382 — Performance

| Guard | Value |
|-------|-------|
| `MIN_HOP_SECONDS` | 0.125 (applied in both resolve + sample-time build) |
| `MAX_STRUCTURE_SAMPLES` | 2400 |
| Nearest neighbor | binary search on sorted times |

**Measured environment (local unit test `phaseGPerfSyntheticDurationsRecordable`, 2026-12-15)**

- OS: Windows 10; Gradle `--no-daemon` test worker JVM.
- Input: synthetic sparse Energy/Bands + 120 BPM BeatGrid (not full WAV decode); SelfSimilarity on capped frames.

| Duration | Samples | Matrix | Elapsed | Heap Δ (approx) |
|----------|---------|--------|---------|-----------------|
| 1 min | 481 | 481² | 23 ms | ~11 MiB |
| 3 min | 1441 | 1441² | 48 ms | ~95 MiB |
| 5 min | 2400 (capped) | 2400² | 178 ms | ~101 MiB |
| 10 min | 2400 (capped) | 2400² | 176 ms | ~111 MiB |

Sample cap prevents unbounded O(n²) growth for 5–10 minute tracks. Analysis remains off the Minecraft client tick path.

---

## Phase G — Integration

Primary regression: [`Ae21MusicalSemanticFoundationTest`](../../src/test/java/com/beatblock/audio/analysis/structure/Ae21MusicalSemanticFoundationTest.java).

Covers: beat-grid vs onset, multi-band, UNKNOWN, repeat A–B–A–C–B anchors, silence sampling, hop/budget, mapper → RepeatGroup, synthetic 1/3/5/10 min structure extract.

Production path unchanged at the facade level:

`Python Analyzer → BeatmapReader → AudioFeatureTimeline → MusicStructureAnalyzer → ChoreographyPlan → SmartAutoMap`

User-edited / locked Sections & Phrases still protected by existing `ChoreographyStructureMerger`.

---

## CI / Tests

Focused AE.2.1 + adjacent regressions (local, `--no-daemon`): **PASS**

- `Ae21MusicalSemanticFoundationTest`
- `RhythmClassifierTest`, `RepeatGroupBuilderTest`, `BeatGridTest`, `SelfSimilarityMatrixTest`
- `BeatmapStructureAdapterTest`, `BeatmapFeatureTimelineAdapterTest`, `BeatmapMetaTest`, `BeatEventTest`
- `MusicStructureAnalyzerTest`, `PhraseTriggerResolverTest`, `ChoreographyPlanBuilderMusicStructureTest`, `BeatmapReaderTest`

```text
./gradlew test --tests com.beatblock.audio.analysis.structure.Ae21MusicalSemanticFoundationTest
```

Full-repo CI status: record on the delivery commit / GitHub Actions run after push.

---

## Not executed / deferred

| Item | Status |
|------|--------|
| AE.1 Level C/D Minecraft artistic acceptance | Owner / NOT_EXECUTED in this phase |
| BB-383 semantic accent choreography | Deferred to AE.2.2–2.3 |
| AE.2.2 / AE.2.3 / AE.2.4 | Not started |
| New animation / playback / Undo / analysis engine | Out of scope |
| Arbitrary time signatures / complex tempo maps | Not claimed |

---

## Stop

AE.2.1 complete. Do **not** auto-enter AE.2.2.
