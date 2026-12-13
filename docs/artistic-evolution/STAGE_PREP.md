# AE.0 Technical Golden — Stage Prep

Use this checklist when placing S01–S03 into a Minecraft Client for playback / capture.

**Track:** Technical Golden only. Artistic Showcase (licensed full music + richer stages) is a separate dependency and is **not** shipped in AE.0.1.

## World

- Create an **isolated creative flat** test world (void/flat).
- Do **not** use important survival saves. Stop/restore can rewrite stage blocks.

## Load project

| Showcase | OSC resource | Synthetic audio URI | On-disk WAV (Creator bind) |
|----------|--------------|---------------------|----------------------------|
| S01 Binary | `src/test/resources/projects/ae0-s01-binary.osc` | `synthetic://ae0/s01.wav` | `src/test/resources/audio/ae0/s01.wav` |
| S02 Genesis | `src/test/resources/projects/ae0-s02-genesis.osc` | `synthetic://ae0/s02.wav` | `src/test/resources/audio/ae0/s02.wav` |
| S03 Resonance | `src/test/resources/projects/ae0-s03-resonance.osc` | `synthetic://ae0/s03.wav` | `src/test/resources/audio/ae0/s03.wav` |

Bind audio in Creator to the on-disk WAV when the client cannot resolve `synthetic://`.

## Expected materials (deterministic)

| Project | Layer / object | Block |
|---------|----------------|-------|
| S01 Binary | Ground | black concrete |
| S01 Binary | Matrix + Cube_* | white concrete |
| S01 Binary | Accent | yellow concrete |
| S02 Genesis | Roads | gray concrete (existing) |
| S02 Genesis | Hero / Supports | stone bricks / quartz / smooth stone (existing) |
| S03 Resonance | Field | quartz |
| S03 Resonance | Pillars | light gray concrete |
| S03 Resonance | WaveSource | cyan concrete |

## Camera

- Start at a **stable WIDE** framing of the stage origin (~0, 64, 0).
- S01 keeps a single WIDE camera phrase; S02/S03 use authored plan cameras.

## Playback safety

1. Place / load project → confirm materials match the table.
2. Play from 0 → seek mid-section → Stop/Restore.
3. Confirm stop restores captured block states (do not leave a half-mutated important world).
4. Optional: export via Client + ffmpeg; store under `artifacts/ae0/` (gitignored).

## Artistic Showcase dependency

Lawful full-music asset for Artistic Showcase = **DEPENDENCY / not shipped in AE.0.1**. Synthetic click tracks remain Technical Golden only.
