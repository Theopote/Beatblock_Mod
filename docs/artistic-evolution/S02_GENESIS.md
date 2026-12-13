# S02 — Genesis

**Track:** Technical Golden (not Artistic Showcase)

| Field | Value |
|-------|-------|
| Project ID | `ae0-s02-genesis` |
| Creative Brief | A city grows from roads and structure into a complete hero building through music. |
| Artistic direction | Architectural narrative: ground → structure → supports → facade; restrained VFX at Genesis. |
| Audio source and license | Project `audioPath`: `synthetic://ae0/s02.wav` → file `src/test/resources/audio/ae0/s02.wav` — **SYNTHETIC** (see `LICENSE.txt`) |
| Actual duration | 64.0 s |
| Actual beat times | 110 BPM grid — see `s02.beats.txt` and plan `musicalStructure.beatTimes` |
| Scene description | Cross-roads on y=63; Hero structure column at origin; six supporting towers; hero facade accents. |
| StageObject references | `Roads`, `Hero_Structure`, `Hero_Facade`, `Support_A`…`Support_F` |
| BuildLayer references | `layer-roads` (ground), `layer-hero-structure`, `layer-hero-facade`, `layer-support_*` — roles assigned **manually**, no recognition engine. |
| Choreography description | Awakening → Foundation → Ascension → Genesis. BUILD clips reveal layers in architectural order; CASCADE/WAVE on supports; hero bounce at Genesis. |
| Camera description | WIDE → ORBIT → PUSH → HERO orbit across sections. |
| Export configuration | Suggested 1920×1080 @ 30 fps, `[0,64)`, include audio when bound to `s02.wav`. |
| Rendering status | `NOT_EXECUTED` |
| Artistic evaluation status | `NOT_EVALUATED` |

## Review checklist

- [ ] Awakening shows few visible elements first
- [ ] Foundation reads as roads + structure
- [ ] Ascension grows volume / facade
- [ ] Genesis reveals the complete city
- [ ] Camera storytelling supports growth without nausea
- [ ] MANUAL / locked build order survives section recompile

## Artistic review form

| Metric | Score | Status |
|--------|-------|--------|
| Musical synchronization | — | NOT_EVALUATED |
| Spatial readability | — | NOT_EVALUATED |
| Motion quality | — | NOT_EVALUATED |
| Visual hierarchy | — | NOT_EVALUATED |
| Anticipation | — | NOT_EVALUATED |
| Contrast | — | NOT_EVALUATED |
| Climax | — | NOT_EVALUATED |
| Theme identity | — | NOT_EVALUATED |
| Camera comfort | — | NOT_EVALUATED |
| Overall artistic impression | — | NOT_EVALUATED |

## Known limitations

- Architectural grouping is manual BuildLayer naming only (`StageRole` is cast HERO/LEAD/…, not structure/facade).
- EnvironmentLightingRuntime is client tint overlay, not Minecraft light-engine lighting.
- Reveal density still expands per-block via BUILD; large cities remain a performance ceiling.
