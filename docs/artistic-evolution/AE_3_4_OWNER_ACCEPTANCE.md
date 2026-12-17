# AE.3.4 Owner Acceptance

**Scope:** Spatial Integration and Artistic Validation (BB-419～424 + four portable packs).  
**Stop after:** loadable `portable/ae34/**` packs + CI green + this doc + validation report. **Not AE.4** (Lighting / Morph / GPU).

## Preferred: portable packs

| Pack | Path | OSC | Validates |
|------|------|-----|-----------|
| Spatial Wave | `src/test/resources/portable/ae34/AE34-Spatial-Wave/` | `spatial-wave.osc` | linear, reverse, Drop+Pulse, FIRST/MID/LAST |
| Radial Resonance | `src/test/resources/portable/ae34/AE34-Radial-Resonance/` | `radial-resonance.osc` | out/in radial, tutti, accent |
| Architectural Field | `src/test/resources/portable/ae34/AE34-Architectural-Field/` | `architectural-field.osc` | horizontal, MIRROR, ALTERNATE, SpiralLift |
| Spatial Symphony | `src/test/resources/portable/ae34/AE34-Spatial-Symphony/` | `spatial-symphony.osc` | build/develop/climax/release + REST + camera/VFX |

Audio WAVs are licensed AE14 synthetics reused under each pack’s `LICENSE.txt`. Relative `audioPath` only.

## Owner checklist (Minecraft)

1. Open each portable `.osc` (Creator → Open).
2. Confirm stage targets bind (WaveGrid / ResonanceRings / Facade / CenterPad+Pillars).
3. Play: Effective Start order feels correct for LAST-aligned waves; no skipped early-start events.
4. Seek mid-wave: instances resume from baked schedule (no authored-span recompute drift).
5. Spatial tab: MIRROR / ALTERNATE selectable; presets match names; 2D preview scrub lights blocks in order.
6. Group Trim disabled on multi-block span bars; Musical Impact diamond only on musical anchors.
7. REST tail on Spatial Symphony stays blank (no filler motion).

## Regenerate packs (gated)

```bash
./gradlew test -Dbeatblock.writeAe34Resources=true --tests *.Ae34PortableReferenceWriterTest
```

CI must **not** pass this property. Tests never auto-overwrite committed packs.

## Freeze

Do **not** regenerate AE.0 Technical Golden to match AE.3.4 bake/reorder behavior.
