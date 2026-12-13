# AE.0 Technical Golden — Stage Prep

Use this checklist when placing S01–S03 into a Minecraft Client for playback / capture.

**Track:** Technical Golden only. Artistic Showcase (licensed full music + richer stages) is a separate dependency and is **not** shipped in AE.0.1 / AE.0.1 Final.

**Reproducibility goal (BB-313):** same world type, materials, audio bind, camera, and restore steps for every tester. A future developer Showcase Launcher may automate this; until then follow this checklist exactly. Do **not** treat JVM golden tests as MC playback proof.

## World (deterministic)

1. Create a **new** Creative world:
   - World type: **Superflat** (default classic flat; or void flat if your launcher preset matches)
   - Game mode: Creative
   - Cheats: ON (for `/tp` if needed)
   - Do **not** reuse survival or “important” saves — Stop/Restore rewrites stage blocks
2. Suggested spawn / stage origin: stand at **~0, 64, 0** facing south (+Z) before load
3. Optional note in world name: `ae0-s01` / `ae0-s02` / `ae0-s03` so runs are distinguishable

## Load project

| Showcase | OSC resource | Synthetic audio URI | On-disk WAV (Creator bind) |
|----------|--------------|---------------------|----------------------------|
| S01 Binary | `src/test/resources/projects/ae0-s01-binary.osc` | `synthetic://ae0/s01.wav` | `src/test/resources/audio/ae0/s01.wav` |
| S02 Genesis | `src/test/resources/projects/ae0-s02-genesis.osc` | `synthetic://ae0/s02.wav` | `src/test/resources/audio/ae0/s02.wav` |
| S03 Resonance | `src/test/resources/projects/ae0-s03-resonance.osc` | `synthetic://ae0/s03.wav` | `src/test/resources/audio/ae0/s03.wav` |

1. Open Creator → Open Project → select the `.osc` above (from repo checkout).
2. If audio does not resolve `synthetic://`, **bind** the matching on-disk WAV from `src/test/resources/audio/ae0/`.
3. Confirm project metadata shows the expected duration (32s / 64s / 48s) and BPM (120 / 110 / 128).

## Expected materials (deterministic)

| Project | Layer / object | Block |
|---------|----------------|-------|
| S01 Binary | Ground | black concrete |
| S01 Binary | Matrix + Cube_* | white concrete |
| S01 Binary | Accent | yellow concrete |
| S02 Genesis | Roads | gray concrete |
| S02 Genesis | Hero / Supports | stone bricks / quartz / smooth stone |
| S03 Resonance | Field | quartz |
| S03 Resonance | Pillars | light gray concrete |
| S03 Resonance | WaveSource | cyan concrete |

After place/load, visually confirm materials match before play.

## Camera

- Start at a **stable WIDE** framing of the stage origin (~0, 64, 0).
- Suggested pose: eye ~`(0, 72, -14)` looking at `(0, 66, 0)` (adjust only if blocks are clipped).
- S01 keeps a single WIDE camera phrase; S02/S03 use authored plan cameras — do not replace with free-cam for acceptance capture unless noted in the review form.

## Playback / restore checklist

1. Place / load project → confirm materials.
2. Play from **0** → seek mid-section → **Stop/Restore**.
3. Confirm stop restores **captured** block states.
4. Optional: export via Client + ffmpeg; store under `artifacts/ae0/` (gitignored).
5. Record run notes: world name, OSC path, audio bind path, client version, whether export succeeded.

## Status when not executed

If Client + ffmpeg + authoritative writes are unavailable, leave playback / render / human review as **`NOT_EXECUTED`**. Never fabricate screenshots or scores.

## Artistic Showcase dependency

Lawful full-music asset for Artistic Showcase = **DEPENDENCY / not shipped**. Synthetic click tracks remain Technical Golden only.
