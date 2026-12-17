# AE.3.4 / AE.3.4.1 / AE.3.4.2 Artistic Validation Report

**Milestone:** Spatial Integration → Final Closure → Final Polish → Final Patch  
**Stop:** AE.3 complete after this patch; before AE.4 Lighting / Morph / GPU

## Delivered (AE.3.4)

| Item | Status | Notes |
|------|--------|-------|
| BB-419 Effective Start re-order | PASS | `StageEventCompiler` re-sorts after bake |
| BB-420 Shared spatial schedule | PASS | `CompiledSpatialSchedule` on `CompiledStageEvent` |
| BB-421 Timeline integrity | PASS | Group Trim off; Musical Impact diamond Musical-only |
| BB-422 2D spatial preview | PASS | `SpatialPreviewSection` from bake schedule |
| BB-423 Honest presets + MIRROR/ALTERNATE | PASS | Presets + UI combo |
| BB-424 AutoMap mode/reverse/duration | PASS | `SpatialAutoMapPolicy` → PlanBuilder |

## AE.3.4.1 closure (BB-425～431)

| Item | Status | Notes |
|------|--------|-------|
| BB-425 MID/LAST/FIRST max-span + zero-span schedule | PASS | `allowedMaxDelta`; zero-span `hasPropagation` |
| BB-426 Timeline Effective Start visibility | PASS | `EventRenderer` continue |
| BB-427 ALTERNATE full A/B span; STEP filter | PASS | Propagator + STEP UI |
| BB-428 Preview cache + planes | PASS | Superseded by BB-433/434/435 |
| BB-429 AutoMap accents + single large object | PASS | Superseded by BB-437 |
| BB-430 Audio path / duration / BPM | PASS | Strengthened by BB-438/446 |
| BB-431 Vertical facade + Y-axis | PASS | Facade + `spatialAxis` |

## AE.3.4.2 polish (BB-432～439)

| Item | Status | Notes |
|------|--------|-------|
| BB-432 Unified time contract | PASS | Local / event interval / Seek retention |
| BB-433/434 Preview cache split | PASS | `geometryRevision` + schedule vs projection |
| BB-435 Elevation Y-up + sample hint | PASS | XY/YZ world Y up |
| BB-436 STEP intent | PASS | No silent reset; coerce at expand |
| BB-437 Section-range accents | PASS | `accentsInRange` |
| BB-438 Portable WAV decode | PASS | Hardened by BB-440/441 |
| BB-439 JVM baselines | PASS (JVM) | Layered further by BB-445 |

## AE.3.4.2 Final Patch (BB-440～446)

| Item | Status | Notes |
|------|--------|-------|
| BB-440 WAV memory safety | PASS | Size gate before read; streamed RIFF; no `readAllBytes` of unbounded files |
| BB-441 No silent truncate | PASS | Oversize / short-read → null fail |
| BB-442 Geometry revision audit | PASS | Immutable `BlockPos` snapshot; `registerReplace` bumps sys rev; order-only needs replace |
| BB-443 STEP Osc round-trip | PASS | BURST→STEP→save→load→BURST keeps MIRROR/ALTERNATE; user edit vs auto-compat |
| BB-444 Accent strategy homogenization | DEFERRED | Art optimization — not AutoMap redesign |
| BB-445 Perf evidence layers | PASS (JVM) | seekIndex vs seekReconstruct + clearMs; Minecraft FPS NOT_EXECUTED |
| BB-446 Full clip audio bindings | PASS | Walk audio clips; `AudioPathPolicy.resolveEmbedded` + decode |
| Minecraft live play / audio out | NOT_EXECUTED | Owner |
| Minecraft FPS / MP4 | NOT_EXECUTED | Owner |

## Audio Infrastructure Patch (BB-447～450) — not AE.3 reopening

Shared WAV decoder hardening after AE.3 code freeze. Does **not** extend spatial orchestration scope.

| Item | Status | Notes |
|------|--------|-------|
| BB-447 Batched PCM decode | PASS | ~64 KiB `blockAlign`-aligned reads; no per-frame `Channel.read` |
| BB-448 RIFF container bounds | PASS | `riffEnd = 8 + riffSize`; chunks + odd padding; `readFully` |
| BB-449 Safety tests | PASS | `DecodeLimits` gates; real oversize / short-read / RIFF / stereo cases |
| BB-450 JavaSound bounded convert | PASS | Scratch → `float[]` only (no full `byte[] raw`) |
| Multi-minute JVM baseline | PASS | `WavDecoderPerfBaselineTest` (batches ≪ frames; no ms hard assert) |

## Geometry revision contract (BB-442)

- Preview schedule key uses `systemRevision` + `geometryRevision`.
- Coordinate content fingerprint is order-independent (xor/sum); **list-order edits must go through `StageObjectSystem.registerReplace`** so `contentRevision` changes.
- Constructor stores `BlockPos.toImmutable()` so Mutable drift cannot poison caches.

## Artistic scores

Owner visual Level C/D scores are **not fabricated**. Prefer Minecraft play of `portable/ae34/**` before claiming artistic PASS.

## Out of scope / stop AE.3

Morph, lighting rewrite, GPU, AE.0 golden regen, new propagation modes, AutoMap redesign, AE.4.
After this patch: **stop AE.3 development**; proceed to Owner Acceptance then AE.4.
