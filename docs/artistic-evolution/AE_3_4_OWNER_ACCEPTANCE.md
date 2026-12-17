# AE.3.4 / AE.3.4.1 Owner Acceptance

**Scope:** Spatial Integration closure (BB-419～431 + four portable packs).  
**Stop after:** loadable `portable/ae34/**` packs + automated tests green + this doc + validation report. **Not AE.4** (Lighting / Morph / GPU).

## Preferred: portable packs

| Pack | Path | OSC | Duration / BPM | Validates |
|------|------|-----|----------------|-----------|
| Spatial Wave | `src/test/resources/portable/ae34/AE34-Spatial-Wave/` | `spatial-wave.osc` | 20s / 120 | linear, reverse, Drop+Pulse, FIRST/MID/LAST |
| Radial Resonance | `src/test/resources/portable/ae34/AE34-Radial-Resonance/` | `radial-resonance.osc` | 20s / 120 | out/in radial, tutti, accent |
| Architectural Field | `src/test/resources/portable/ae34/AE34-Architectural-Field/` | `architectural-field.osc` | 24s / 120 | vertical facade, MIRROR, ALTERNATE |
| Spatial Symphony | `src/test/resources/portable/ae34/AE34-Spatial-Symphony/` | `spatial-symphony.osc` | 30s / 120 | build/develop/climax/release + Y-axis pillars + REST + camera/VFX |

Audio WAVs are duration-matched synthetics (MIT via pack `LICENSE.txt`). Root `audioPath` and `clipAudioPath_*` use relative stems only — no `synthetic://`.

## Owner checklist (Minecraft)

1. Open each portable `.osc` (Creator → Open).
2. Confirm stage targets bind (WaveGrid / ResonanceRings / Facade / CenterPad+Pillars).
3. Play: Effective Start order feels correct for LAST/MID-aligned waves; no skipped early-start events on the timeline.
4. Seek mid-wave: instances resume from baked schedule (no authored-span recompute drift).
5. Spatial tab: MIRROR / ALTERNATE on BURST; STEP hides unsupported modes; 2D preview supports XZ/XY/YZ.
6. Group Trim disabled on multi-block span bars; Musical Impact diamond only on musical anchors.
7. REST tail on Spatial Symphony stays blank (no filler motion).
8. Architectural Field reads as a vertical facade; pillar develop waves climb in Y.

Statuses for Minecraft live play and MP4 export: **NOT_EXECUTED** (owner only).

## Regenerate packs (gated)

```bash
./gradlew test -Dbeatblock.writeAe34Resources=true --tests *.Ae34PortableReferenceWriterTest
```

CI must **not** pass this property. Tests never auto-overwrite committed packs.

## Freeze

Do **not** regenerate AE.0 Technical Golden to match AE.3.4 bake/reorder behavior.
