# AE.1.4 — Owner Acceptance Guide (Level C/D)

**Purpose:** Minecraft Client playback / edit / export acceptance for Gravity, Pulse, and Rhythm Dialogue.  
**Level A/B** covered by `Ae14ArtisticReferenceTest` / `Ae14PortableReferenceTest` (scoped Level B — not full Preview/Seek/Export pose parity).  
**Do not invent scores** — fill tables only after real viewing.

**Stop:** Level C/D handoff only. Do **not** start AE.2.

---

## 1. Preferred: portable packs (BB-376)

Open these folders in Creator (relative WAV binds via existing `AudioPathPolicy`):

| Ref | Pack directory | OSC | WAV |
|-----|----------------|-----|-----|
| A Gravity | `src/test/resources/portable/ae14/AE14-Gravity/` | `gravity.osc` | `gravity.wav` |
| B Pulse | `src/test/resources/portable/ae14/AE14-Pulse/` | `pulse.osc` | `pulse.wav` |
| C Rhythm Dialogue | `src/test/resources/portable/ae14/AE14-Rhythm-Dialogue/` | `rhythm-dialogue.osc` | `rhythm-dialogue.wav` |

Each pack also has `*.beats.txt` + `LICENSE.txt`. OSC uses **relative** `audioPath` and empty `projectPath`.

### Fallback (Golden + manual bind)

| Ref | OSC | Manual WAV |
|-----|-----|------------|
| Gravity | `src/test/resources/projects/ae14-a-gravity.osc` | `audio/ae14/gravity.wav` |
| Pulse | `ae14-b-pulse.osc` | `pulse.wav` |
| Rhythm Dialogue | `ae14-c-rhythm-dialogue.osc` | `rhythm-dialogue.wav` |

`synthetic://` is **not** resolved by production `AudioPathPolicy` — bind WAV manually if using Golden OSC.

- BPM **120**. Durations: Gravity/Pulse **18s**, Dialogue **24s**.
- Regenerate: `python tools/gen_ae14_synthetic_audio.py` then  
  `./gradlew test -Dbeatblock.writeAe14Resources=true --tests *.Ae14ArtisticReferenceResourceWriterTest`

---

## 2. World / stage / camera / audio

1. New **Creative Superflat** world; origin ~`(0, 64, 0)`.
2. Open portable `.osc` (or Golden + bind WAV).
3. Confirm duration / BPM / markers; stages place cleanly.
4. Camera: Gravity/Pulse WIDE; Dialogue Dolly → Orbit → Crane.

---

## 3. Observation focus

| Ref | Watch for |
|-----|-----------|
| **Gravity** | SyncSlab @ 14s; Bounce/Damping; Zero Anticipation @ 16s |
| **Pulse** | Soft/Punch/Elastic sequence; same-beat triple @ 16s |
| **Rhythm Dialogue** | Integer beats = Drop (low); half-beats = Pulse (high); Tutti + close 22–23s |

---

## 4. Functional checklist (Level C)

| Item | Gravity | Pulse | Dialogue |
|------|---------|-------|----------|
| Load / place stages | ☐ | ☐ | ☐ |
| Audio bind & playback | ☐ | ☐ | ☐ |
| Pause / Seek / resume | ☐ | ☐ | ☐ |
| Impact Marker + Undo/Redo | ☐ | ☐ | ☐ |
| Save / reload | ☐ | ☐ | ☐ |
| Two full plays stable | ☐ | ☐ | ☐ |

---

## 5. Export checklist (Level D)

| Item | Gravity | Pulse | Dialogue |
|------|---------|-------|----------|
| 30 FPS MP4 + audio | ☐ | ☐ | ☐ |
| 60 FPS MP4 + audio | ☐ | ☐ | ☐ |
| Preview vs export pose | ☐ | ☐ | ☐ |
| A/V sync | ☐ | ☐ | ☐ |

Artifacts: `artifacts/ae14/` (gitignored).

---

## 6. Artistic scoring (after viewing only)

| Reference | Rhythm | Weight | Style ID | Fluidity | Ensemble | Authoring | Status |
|-----------|--------|--------|----------|----------|----------|-----------|--------|
| A Gravity | | | | | | | NOT_EVALUATED |
| B Pulse | | | | | | | NOT_EVALUATED |
| C Rhythm Dialogue | | | | | | | NOT_EVALUATED |

---

## 7. Sign-off

| Field | Value |
|-------|-------|
| Tester | |
| Date | |
| Client / commit | |
| Notes | |
