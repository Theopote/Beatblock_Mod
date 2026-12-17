# AE.3.4 / AE.3.4.1 / AE.3.4.2 Owner Acceptance

**Scope:** Spatial Integration + Final Polish + Final Patch (BB-419～446, BB-444 deferred).  
**Stop after:** portable packs + automated tests green + this doc. **Not AE.4.**

## Preferred: portable packs

| Pack | Path | Duration / BPM |
|------|------|----------------|
| Spatial Wave | `portable/ae34/AE34-Spatial-Wave/` | 20s / 120 |
| Radial Resonance | `portable/ae34/AE34-Radial-Resonance/` | 20s / 120 |
| Architectural Field | `portable/ae34/AE34-Architectural-Field/` | 24s / 120 |
| Spatial Symphony | `portable/ae34/AE34-Spatial-Symphony/` | 30s / 120 |

Relative WAV stems only. BB-438/440/441/446: decode + clip bindings + relocate verified in JVM tests.

## Automated patch checklist

| ID | Expectation | Status |
|----|-------------|--------|
| BB-440/441 | Streamed RIFF; reject oversize; no truncate | PASS (`WavDecoderSafetyTest`) |
| BB-442 | Immutable blocks; sys rev on replace | PASS |
| BB-443 | Osc BURST↔STEP keeps MIRROR/ALTERNATE | PASS (`Ae342StepRoundTripTest`) |
| BB-444 | Accent density art policy | **DEFERRED** |
| BB-445 | seekIndex vs seekReconstruct + clearMs | PASS (JVM only) |
| BB-446 | All audio clips bound + decoded | PASS |
| BB-447～450 | Audio decoder patch (batched PCM, RIFF bounds, tests, JavaSound scratch) | PASS (`WavDecoderSafetyTest` / `WavDecoderPerfBaselineTest`) — **not** AE.3 reopen |

## Owner checklist (Minecraft) — NOT_EXECUTED until you run them

1. Open each portable `.osc`; confirm targets bind.
2. Play / Seek mid-wave; confirm baked schedule (no drift).
3. Confirm **audio actually plays** (not silent).
4. Spatial tab: STEP temporary compat; facades upright in XY/YZ.
5. 10k-block feel: FPS / memory — **not** covered by JVM instance counts.
6. Optional MP4 export artistic check.

Statuses for live play, FPS, audio output, MP4: **NOT_EXECUTED**.

## Regenerate packs (gated)

```bash
./gradlew test -Dbeatblock.writeAe34Resources=true --tests *.Ae34PortableReferenceWriterTest
```

## Freeze

Do not regenerate AE.0 Technical Golden for AE.3.4 bake semantics. **AE.3 development stops here.**
