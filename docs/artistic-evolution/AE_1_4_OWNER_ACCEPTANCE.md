# AE.1.4 — Owner Acceptance Guide (Level C/D)

**Purpose:** Minecraft Client playback / edit / export acceptance for Gravity, Pulse, and Rhythm Dialogue.  
**Level A/B** (unit + Golden production chain) is already covered by `Ae14ArtisticReferenceTest`.  
**Do not invent scores** — fill the tables only after real viewing.

**Stop:** This handoff is for Level C/D only. Do **not** start AE.2 from this guide.

---

## 1. Assets

| Ref | OSC | Synthetic URI | On-disk WAV |
|-----|-----|---------------|-------------|
| A Gravity | `src/test/resources/projects/ae14-a-gravity.osc` | `synthetic://ae14/gravity.wav` | `src/test/resources/audio/ae14/gravity.wav` |
| B Pulse | `src/test/resources/projects/ae14-b-pulse.osc` | `synthetic://ae14/pulse.wav` | `src/test/resources/audio/ae14/pulse.wav` |
| C Rhythm Dialogue | `src/test/resources/projects/ae14-c-rhythm-dialogue.osc` | `synthetic://ae14/rhythm-dialogue.wav` | `src/test/resources/audio/ae14/rhythm-dialogue.wav` |

- BPM: **120** for all three. Durations: Gravity / Pulse **18s**, Rhythm Dialogue **24s**.
- Audio license: `src/test/resources/audio/ae14/LICENSE.txt` (SYNTHETIC).
- Regenerate: `python tools/gen_ae14_synthetic_audio.py` then  
  `./gradlew test --tests com.beatblock.timeline.project.golden.Ae14ArtisticReferenceResourceWriterTest`

---

## 2. World / stage / camera / audio bind

1. New **Creative Superflat** world; stage origin ~`(0, 64, 0)`.
2. Creator → Open Project → select the `.osc` from the table above.
3. If `synthetic://` does not resolve, **bind** the matching on-disk WAV under `audio/ae14/`.
4. Confirm duration / BPM / markers load; stages place without missing-target warnings.
5. Camera: Gravity / Pulse start WIDE on stage; Rhythm Dialogue has authored Dolly → Orbit → Crane — do not replace for acceptance capture unless noted.

---

## 3. Per-reference observation focus

| Ref | Watch for |
|-----|-----------|
| **Gravity** | Single-block accents; Bounce / Damping contrast; multi-block **SyncSlab** landing vs ground; Zero Anticipation at ~16s |
| **Pulse** | Soft → Punch → Elastic sequential identity; **same-beat triple** at 16s (identical Energy / Duration / Anticipation) |
| **Rhythm Dialogue** | Low/high call-response; Tutti multi-object + flash; musical close ~22–23s (no dead tail); camera + lighting/VFX |

---

## 4. Functional checklist (Level C)

| Item | Gravity | Pulse | Dialogue |
|------|---------|-------|----------|
| Load / place stages | ☐ | ☐ | ☐ |
| Play / pause / seek | ☐ | ☐ | ☐ |
| Impact Marker drag | ☐ | ☐ | ☐ |
| Beat snap | ☐ | ☐ | ☐ |
| Undo / Redo | ☐ | ☐ | ☐ |
| Copy / Paste / Duplicate | ☐ | ☐ | ☐ |
| Save / reload | ☐ | ☐ | ☐ |
| Two full plays, no hitch / jump / stray VFX | ☐ | ☐ | ☐ |

---

## 5. Export checklist (Level D)

| Item | Gravity | Pulse | Dialogue |
|------|---------|-------|----------|
| Export **30 FPS** MP4 with audio | ☐ | ☐ | ☐ |
| Export **60 FPS** MP4 with audio | ☐ | ☐ | ☐ |
| Preview vs export pose parity | ☐ | ☐ | ☐ |
| A/V sync acceptable | ☐ | ☐ | ☐ |

Artifacts (local, gitignored): `artifacts/ae14/` recommended.

---

## 6. Artistic scoring (fill after viewing only)

Score 1–5; leave blank / `NOT_EVALUATED` until watched.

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
