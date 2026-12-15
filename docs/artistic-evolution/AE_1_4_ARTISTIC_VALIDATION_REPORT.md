# AE.1.4 — Artistic Validation Report

**Status:** **CONDITIONAL_PASS** (2026-12-16)  
**Baseline SHA (R1):** `96e30f7f` → delivery `76822008` / docs `fd725492`  
**Readiness patch baseline:** `fd725492`  
**Hotfix baseline (AE.2.2 Phase 0):** `031cd000482c7ce8363d54f6f6849e6a6c3044b2`  
**Scope:** R1 Artistic Reference Delivery (BB-367–373) + Owner Acceptance Readiness (BB-374–376). AE.2.2 Phase 0 addresses production blockers BB-384–387 (unit evidence); Level C/D remain owner gates.  
**Owner guide:** [AE_1_4_OWNER_ACCEPTANCE.md](AE_1_4_OWNER_ACCEPTANCE.md)  
**Related:** [AE_2_2_MUSICAL_ACCENT_AND_PHRASE_REPORT.md](AE_2_2_MUSICAL_ACCENT_AND_PHRASE_REPORT.md)

---

## 1. Phase A — Final Authoring Hotfix (BB-363–366)

| ID | Delivery | Evidence |
|----|----------|----------|
| BB-363–366 | Move refuse/duration; Trim lock; narrow-bar hit; preview duration | `Ae14AuthoringHotfixTest` |

---

## 2. R1 editor + reference delivery (BB-367–373)

| ID | Result | Notes |
|----|--------|-------|
| BB-367 | PASS | Shared multi-select project duration |
| BB-368 | Partial → closed by BB-374 | Detection existed; Move/Trim full-snapshot rollback fixed in readiness |
| BB-369 | PASS | Multi-event parent clip union |
| BB-370 | PASS | 120 BPM ae14 WAV + beats |
| BB-371 | PASS | Committed `ae14-*.osc` |
| BB-372 | Level B PASS (scoped) | Real OSC load/validate/compile/reload/fingerprint + binding; **not** full Preview/Seek/Export pose parity |
| BB-373 | PASS | SyncSlab / style sync / Dialogue structure |

---

## 3. Owner Acceptance Readiness (BB-374–376)

| ID | Delivery | Evidence |
|----|----------|----------|
| BB-374 | Move/Trim refuse restores **owned fields only**; Trim preview skips when non-owned diverge; Marker also checks time/clip | `restoreMoveOwnedFields`; Trim `mergeOwnedKeys` + preview gate; `moveRefuseKeepsExternalEnergy` / `trimRefuseKeepsExternalEnergy` |
| BB-375 | Dialogue 8–12s: integer=low/Drop, half=high/Pulse; Tutti downbeats stack low+high in WAV | Fixture swap; `gen_ae14_synthetic_audio.py`; `dialogueCallResponseMapsLowDropHighPulse` |
| BB-376 | Portable packs with relative `audioPath`; no absolute `projectPath`; writer gated | `src/test/resources/portable/ae14/AE14-*`; `Ae14PortableReferenceTest`; `-Dbeatblock.writeAe14Resources=true` |

Regenerate:

```text
python tools/gen_ae14_synthetic_audio.py
./gradlew test -Dbeatblock.writeAe14Resources=true --tests com.beatblock.timeline.project.golden.Ae14ArtisticReferenceResourceWriterTest
```

Ordinary CI unit runs do **not** rewrite VCS OSC (writer disabled unless property set).

---

## 4. Assets

| Kind | Path |
|------|------|
| Golden OSC | `src/test/resources/projects/ae14-*.osc` (`synthetic://ae14/...`) |
| Golden audio | `src/test/resources/audio/ae14/` |
| **Portable (Creator open)** | `src/test/resources/portable/ae14/AE14-Gravity\|Pulse\|Rhythm-Dialogue/` |

---

## 5. Level evidence

| Level | Meaning | Status |
|-------|---------|--------|
| A | Unit / Hotfix / structure | PASS |
| B | Real OSC + validate/compile/seek probes/reload/fingerprint + binding + basic influence pose | PASS (scoped — not full Preview/Seek/Export parity) |
| C | Minecraft UI play/edit | NOT_EXECUTED |
| D | MP4 + A/V + artistic scores | NOT_EXECUTED |

---

## 6. Artistic Evaluation

| Reference | Status |
|-----------|--------|
| A Gravity / B Pulse / C Rhythm Dialogue | NOT_EVALUATED (fill only after real viewing) |

---

## 7. CI

- SpotBugs (`spotbugsCheck`): PASS (0 new findings).
- Readiness delivery SHA: `9c1389bc`
- Actions: https://github.com/Theopote/Beatblock_Mod/actions/runs/49447829685 — **6/6 PASS**  
  (Java 21 build initially flaked on Maven Central HTTP 429 fetching JaCoCo; rerun green)

---

## 8. CONDITIONAL_PASS — open owner items (BB-384–387)

Unit/CI path for Phase 0 hotfixes is green (`Bb384AudioPlaybackHotfixTest`, `Bb385DollyStabilityTest`). Full AE.1 PASS still requires owner Minecraft Level C/D:

| ID | Topic | Unit | Owner Minecraft |
|----|-------|------|-----------------|
| BB-384 | Portable / relative audio playback + clip migration | PASS | Open — play/import AE14 packs in-game |
| BB-385 | Dolly collision damping + Dialogue reach | PASS | Open — Dialogue camera travel / collision |
| BB-386 | Tint/flash/lighting off ImGui FG | Code | Open — preview + export no double-draw |
| BB-387 | Performance Check `%d` / diagnostics | Code | Open — locale strings readable in UI |

Until those owner checks close, AE.1 remains **CONDITIONAL_PASS** (not full artistic PASS). No invented artistic scores.

---

## 9. Stop

Owner Acceptance Readiness + Phase 0 unit hotfixes delivered. Prefer portable packs for Minecraft Level C/D. Semantic accent/phrase foundation continues in AE.2.2; **do not treat CONDITIONAL_PASS as Level C/D close.**
