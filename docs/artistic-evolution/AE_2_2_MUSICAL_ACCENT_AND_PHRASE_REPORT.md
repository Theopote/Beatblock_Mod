# AE.2.2 — Musical Accent & Phrase Foundation Report

**Baseline SHA:** `031cd000482c7ce8363d54f6f6849e6a6c3044b2`  
**Scope:** Phase 0 hotfixes BB-384–387 + AE.2.2 semantic framework (Phases A–F). Stops before AE.2.3.  
**Principle:** Tag accents / phrase development / call–response on the existing Analyzer → MusicStructure → ChoreographyPlan → SmartAutoMap chain. No second analysis engine, no new timeline/playback engine, no full semantic choreography strategy (AE.2.3).

---

## Summary

| Track | Topic | Result |
|-------|-------|--------|
| Phase 0A | BB-384 Audio playback / portable path | Unit **PASS** — owner Minecraft play/import still required |
| Phase 0B | BB-385 Dolly collision / reach | Unit **PASS** |
| Phase 0C | BB-386 VFX off ImGui FG | Code delivered — Level C/D NOT_EXECUTED |
| Phase 0D | BB-387 Performance Check i18n | Code delivered — Level C NOT_EXECUTED |
| Phase A | AE.2.1 → SmartAutoMap path | Verified; blockers fixed |
| Phase B | MusicalAccentLabel / Event / Analyzer | Delivered |
| Phase C | PhraseDevelopment (conservative) | Delivered |
| Phase D | CallResponseCandidate + RepeatGroup reuse | Delivered |
| Phase E | PatternGenerator / SmartAutoMap plumbing | Delivered (keep-boost only) |
| Phase F | Tests + reports | This document + AE.1.4 CONDITIONAL_PASS |

---

## Phase 0 — Production hotfixes

### BB-384 — Audio playback

- Resolve relative / embedded audio via `AudioPathPolicy` (not raw `Path.of`).
- Legacy root `audioPath` without clips → migrate / bind a clip; empty clips → avoid silent “playing” traps.
- Import creates a formal audio clip; portable AE14 packs covered by `Bb384AudioPlaybackHotfixTest`.
- **Owner gate:** Minecraft open/play/import of portable packs remains the true close.

### BB-385 — Dolly / collision damping

- Collision damping scoped per camera clip (`c@startTime`); reset on clip change.
- Dialogue Dolly reach no longer forced through a broken `Math.max(0.05, reach)` clamp that collapsed travel.
- Evidence: `Bb385DollyStabilityTest`.

### BB-386 — Global VFX layer

- Tint / flash / lighting drawn via scene/HUD (`GlobalVisualEffectOverlay.renderScene`) under ImGui, not ImGui foreground.
- Avoids export double-draw on the ImGui path.

### BB-387 — Performance Check copy

- Minecraft `I18n` uses `%d` / `%s` (not `{0}`); ASCII-safe icons; clearer audio diagnostics / wrap long errors.

---

## Phases B–E — Semantic framework

### Accent model (B)

| Type | Role |
|------|------|
| `MusicalAccentLabel` | DOWNBEAT, ACCENT, NORMAL_BEAT, PHRASE_START/END, SECTION_START, … |
| `MusicalAccentEvent` | Multi-label event at `timeSeconds` + strength/confidence/source |
| `MusicalAccentAnalyzer` | Rule-based from BeatGrid / bars / phrases / sections / energy |

Attached on `ChoreographyPlan.MusicalStructure.accents` via `MusicalStructureMapper.fromAnalysis` (+ optional `AudioFeatureTimeline`).

### Phrase development (C)

`PhraseDevelopment`: UNKNOWN (default), REST, STEADY, BUILD_UP, RELEASE, CLIMAX.  
`PhraseDevelopmentClassifier` is conservative — weak evidence stays UNKNOWN; not every loud hit is CLIMAX.  
Stored on `MusicalPhrasePlan.development`.

### Call / response (D)

`CallResponseInferrer` uses adjacent high-similarity / repeat-anchor phrases (reuses AE.2.1 `RepeatGroupBuilder` identity).  
Candidates live on `MusicalStructure.callResponseCandidates`. JSON codec round-trips accents / development / callResponse.

### Plumbing only (E)

- `SmartAutoMapEngine`: classify → `MusicalAccentAnalyzer.analyze` → `PatternGenerator.filter(..., accents)`.
- Accent keep-boost for DOWNBEAT / ACCENT (slightly lower energy floor / gap); **no** AE.2.3 motion grammar rewrite.

Queries on plan: `accentsNear`, `developmentAt`, `repeatGroupOf`.

---

## Phase F — Evidence levels

| Level | Meaning | Status |
|-------|---------|--------|
| A | Unit / structure | **PASS** — `Ae22MusicalAccentPhraseTest`, `Bb384AudioPlaybackHotfixTest`, `Bb385DollyStabilityTest` |
| B | Real OSC validate/compile (scoped) | Unchanged from AE.1.4 scoped PASS; hotfixes covered by unit path tests |
| C | Minecraft UI play/edit | **NOT_EXECUTED** (owner) |
| D | MP4 + artistic scores | **NOT_EXECUTED** |

Focused local run (`--no-daemon`):

```text
./gradlew test --tests com.beatblock.timeline.playback.Bb384AudioPlaybackHotfixTest --tests com.beatblock.client.camera.Bb385DollyStabilityTest --tests com.beatblock.audio.analysis.accent.Ae22MusicalAccentPhraseTest
```

**PASS** (2026-12-16).

Production facade unchanged:

`Python Analyzer → BeatmapReader → AudioFeatureTimeline → MusicStructureAnalyzer → MusicalAccentAnalyzer / PhraseDevelopment / CallResponse → ChoreographyPlan → SmartAutoMap`

---

## Not executed / deferred

| Item | Status |
|------|--------|
| AE.1 Level C/D Minecraft artistic acceptance | Owner / NOT_EXECUTED |
| Owner close BB-384 play/import in-game | Open |
| AE.2.3 semantic accent choreography / motion strategy | **Deferred** |
| AE.2.4 / AE.2.5 | Not started |
| New timeline / playback / analysis engine | Out of scope |

---

## Stop

AE.2.2 complete. Do **not** auto-enter AE.2.3. Prefer owner Minecraft verification for Phase 0 audio/VFX before claiming AE.1 full PASS.
