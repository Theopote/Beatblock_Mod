# AE.0 Official Showcase Specification

Lightweight official schema for BeatBlock artistic showcases.
Reuses Creator Alpha / Golden Project infrastructure (`.osc` under
`src/test/resources/projects/`, programmatic fixtures, regression harness).
Do not invent a second showcase framework.

## Dual-track deliverables (AE.0.1)

| Track | Purpose | Current AE.0 assets |
|-------|---------|---------------------|
| **Technical Golden** | Small, deterministic, easy to regression-test | S01 Binary, S02 Genesis, S03 Resonance fixtures |
| **Artistic Showcase** | Real architecture, full music, designed camera/theme; for review & release | **Not shipped in AE.0.1** — music asset DEPENDENCY |

Both tracks share `.osc` format, compiler, and runtime. A Technical Golden must not be treated as a flagship artistic work.
Client place/load steps: [STAGE_PREP.md](STAGE_PREP.md).

## Required fields

| Field | Description |
|-------|-------------|
| Project ID | Stable id (e.g. `ae0-s01-binary`) |
| Creative Brief | One-paragraph artistic intent |
| Artistic direction | Motif / palette / camera posture |
| Audio source and license | Path + `SYNTHETIC` / rights note |
| Actual duration | Seconds matching audio |
| Actual beat times | Authoritative grid (plan `musicalStructure.beatTimes` + `*.beats.txt`) |
| Scene description | Stage layout in world units |
| StageObject references | Ids used by events |
| BuildLayer references | Layer ids / architectural roles |
| Choreography description | Sections, motifs, presets used |
| Camera description | Clip / phrase plan |
| Export configuration | Resolution, fps, range, audio include |
| Review checklist | Manual review items |
| Known limitations | Observed limits only |
| Technical baseline | Counts + compile timing (measured) |
| Rendering status | `EXECUTED` / `NOT_EXECUTED` |
| Artistic evaluation status | `EVALUATED` / `NOT_EVALUATED` / `INCOMPLETE` |

## Project docs

- [S01_BINARY.md](S01_BINARY.md)
- [S02_GENESIS.md](S02_GENESIS.md)
- [S03_RESONANCE.md](S03_RESONANCE.md)

## Engineering resources

| Project | Fixture | `.osc` | Audio |
|---------|---------|--------|-------|
| S01 Binary | `Ae0ShowcaseFixtures.binary()` | `ae0-s01-binary.osc` | `synthetic://ae0/s01.wav` → `audio/ae0/s01.wav` |
| S02 Genesis | `Ae0ShowcaseFixtures.genesis()` | `ae0-s02-genesis.osc` | `synthetic://ae0/s02.wav` → `audio/ae0/s02.wav` |
| S03 Resonance | `Ae0ShowcaseFixtures.resonance()` | `ae0-s03-resonance.osc` | `synthetic://ae0/s03.wav` → `audio/ae0/s03.wav` |

Regenerate `.osc`:

```bash
./gradlew test --tests com.beatblock.timeline.project.golden.Ae0ShowcaseResourceWriterTest
```

Structural regression:

```bash
./gradlew test --tests com.beatblock.timeline.project.golden.Ae0ShowcaseRegressionTest
./gradlew test --tests com.beatblock.timeline.project.golden.GoldenProjectRegressionTest
```

## Artistic review rule

Automated choreography metrics are **structural diagnostics only**.
They must never be presented as artistic ratings.
If no human review was performed, leave scores blank and mark `NOT_EVALUATED`.
