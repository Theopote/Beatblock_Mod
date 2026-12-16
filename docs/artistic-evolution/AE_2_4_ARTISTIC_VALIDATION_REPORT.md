# AE.2.4 — Artistic Validation Report

**Baseline:** `f8aa5cc`  
**Scope:** Integration fix for BB-393–398 on the existing SmartAutoMap → Plan → Compiler chain. No AE.3.

---

## Root causes fixed

| Issue | Fix |
|-------|-----|
| AE23 writer hardcoded `stage-low/mid/high` | Prefer AE14 fixture IDs (Pulse / Gravity / Rhythm Dialogue); exclude Ground; never fabricate |
| Compiler re-decided Impact with `band=null` | `MotionPhrase` carries `impactMode` / anticipation / release / pulseStyle; Compiler executes only |
| Semantic toggle not passed to compile | `ChoreographyCompileOptions.semanticChoreographyEnabled` + `smartAutoMap(boolean)` from settings |
| Gap before Impact back-date | Gap / conflict use effective start (`time − anticipation`) |
| Energy `Math.max` blocked weaken | Semantic path uses `clamp01(decision.energyScale())` |
| Pulse style not written | Policy maps Soft/Punch/Elastic → `PulseMotionStyle.KEY` on Pulse events |
| REST via section midpoint only | Skip PHRASE/Hero when section overlaps any REST musical-phrase interval |

---

## Pack bindings (BB-393)

| Pack | StageCast order (low → mid → high) |
|------|-------------------------------------|
| Pulse | `SoftCube`, `PunchCube`, `ElasticCube` |
| Gravity | `DropA_0`, `DropB_0`, `SyncSlab` |
| Rhythm Dialogue | `Bass_0`, `Treble_0`, `TuttiSlab` |

Six packs regenerated under `src/test/resources/portable/ae23/**` via:

```text
./gradlew test "-Dbeatblock.writeAe23Resources=true" --tests *.Ae23SemanticCompareResourceWriterTest
```

---

## Unit / integration evidence

| Test | Covers |
|------|--------|
| `Ae24IntegrationValidationTest` | Toggle OFF/ON, Impact offset, PulseStyle, energy weaken, REST PHRASE skip, AE14 target resolve, OSC bind when packs present |
| `Ae23SemanticChoreographyTest` | Policy RhythmDrop / REST skip / merger (regression) |
| `Ae23SemanticCompareReferenceTest` | Baseline vs semantic Impact stamp + OSC round-trip |

---

## Gravity Semantic note

If analysis still yields few/zero RhythmDrop accents on the Gravity WAV, that is an analysis density outcome — packs are not hand-patched. Rule/policy side still maps low + strong accent → RhythmDrop when accents exist.

---

## Minecraft / MP4

| Item | Status |
|------|--------|
| In-game playback of six packs | **NOT_EXECUTED** |
| MP4 export | **NOT_EXECUTED** |

Automated acceptance is green; owner stage eye-check remains manual.

---

## Out of scope (confirmed)

AE.3 Spatial Field, new engines, curve polish, large UI, forged OSC edits.
