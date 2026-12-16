# AE.2.4 — Owner Acceptance

**Baseline:** `f8aa5cc`  
**Stop after:** six bindable OSC packs + CI green + this doc + validation report. **Not AE.3.**

## Checklist (BB-393–398)

| ID | Criterion | Status | Evidence |
|----|-----------|--------|----------|
| BB-393 | AE23 packs bind real AE14 stage IDs (no `stage-low/mid/high`, no Ground); missing targets → UNBOUND trace, no fabricate | **PASS** (unit + writer) | `Ae23SemanticCompareResourceWriterTest`, `Ae24IntegrationValidationTest.ae14PulseFixtureTargetsBindWithoutFabrication`, compiler `isMissingStageObject` |
| BB-394 | Semantic toggle reaches Compiler; OFF ⇒ no `MUSICAL_IMPACT` even with accents | **PASS** | `Ae24IntegrationValidationTest.baselineToggleWritesNoMusicalImpact`; `ChoreographyCompileOptions.smartAutoMap(boolean)` via `SmartAutoMapEngine` |
| BB-395 | Single `SemanticMotionPolicy.decide` in PlanBuilder; Compiler executes phrase Impact only (no re-decide) | **PASS** | `MotionPhrase` Impact fields; `applyMusicalImpactIfSupported` uses instance fields |
| BB-396 | Energy can weaken (no `Math.max`); Pulse Soft/Punch/Elastic written to params | **PASS** | `semanticEnergyCanWeakenBelowEventEnergy`; `semanticToggleOffsetsImpactAndWritesPulseStyle` |
| BB-397 | Minimal StageCast multi-band only (no theme clone) | **PASS** (scope) | Real AE14 cast order low/mid/high; RepeatMotif intensity/style retained; no AE.3 Spatial Field |
| BB-398 | REST interval overlap skips auto PHRASE/Hero; ACCENT still `skipMotion` | **PASS** | `restSectionSkipsPhraseAndHeroLayers`; PlanBuilder `overlapsRestPhrase` |

## Minecraft / MP4

| Item | Status |
|------|--------|
| In-game owner playthrough | **NOT_EXECUTED** |
| MP4 capture | **NOT_EXECUTED** |

Owner visual sign-off remains manual on the six `portable/ae23/**` packs.

## Explicitly out of scope

Complex classifiers, new choreography/playback engines, animation curve polish, large UI, AE.3 Spatial Field, hand-edited OSC pretending to be AutoMap.
