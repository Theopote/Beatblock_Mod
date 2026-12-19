# BeatBlock — Editor Evolution (EE) Roadmap

**Status:** EE.2.4 persistence development **closed (automation)** · EE.2.5.3b interaction consistency + weather isolation landed in code · client confirmation **NOT MEASURED**. EE.2.5 is not complete.  
**Baseline:** `9c86cee` (EE.2.5.3a NullAway camera policy)  
**Product stance:** Timeline is the only performance authority. EE raises **authoring exposure**; AE.4 visual systems wait.

Historical Phase map (infrastructure / timeline core): [CREATOR_MATURITY_ROADMAP.md](../CREATOR_MATURITY_ROADMAP.md).  
Artistic milestones AE.0–AE.3: [docs/artistic-evolution/](../artistic-evolution/).

---

## Stage overview

| Stage | Theme | Priority | Status |
|-------|-------|----------|--------|
| **AE.0–AE.3** | Baseline → musical semantics → spatial | — | Code complete; Owner live mostly through |
| **EE.0** | Editor architecture audit | P0 | **Done (this package)** |
| **EE.1** | Dynamic track data model + commands + persist | P0 | **Code closed** (review accepted → EE.2) |
| **EE.2** | Multi-track timeline UI (headers, track management, scroll/fold) | P0 | **In progress** (EE.2.5.3b client confirmation; EE.3 waits) |
| **EE.3** | Clip NLE completeness | P0 | After EE.2 |
| **EE.4** | Keyframes / automation curves (Linear/Smooth/Step) | P1 | After EE.3 or parallel thin spike |
| **EE.5** | StageObject multi-track bind + blend | P0 | After EE.1 hooks |
| **EE.6** | Smart AutoMap ↔ editable locked clips | P1 | After EE.3 |
| **EE.7** | Blank-project creation acceptance | P0 | After EE.5–6 |
| **AE.4** | Lighting / Morph / advanced visuals | — | **Deferred until EE authorship catches up** |
| **AE.5 / Release** | Large shows / polish / ship | — | Planning |

---

## Why EE before AE.4

Owner feedback and the EE.0 matrix show **engine capability > UI reach**. Adding Lighting/Morph/GPU before free track authorship widens the same gap. EE priority is intentional.

---

## EE.0 deliverables

| Doc | Role |
|-----|------|
| [EE-00-Editor-Architecture-Audit.md](EE-00-Editor-Architecture-Audit.md) | Keep vs change; model/UI/runtime |
| [EE-00-Capability-Matrix.md](EE-00-Capability-Matrix.md) | Cite-backed capability grid |
| [EE-00-Timeline-Gap-Analysis.md](EE-00-Timeline-Gap-Analysis.md) | Vision vs code gaps |
| [EE-01-Implementation-Plan.md](EE-01-Implementation-Plan.md) | EE.1 plan + closure |
| [EE-02-Visible-Row-Model.md](EE-02-Visible-Row-Model.md) | EE.2.1 dynamic visible rows |
| [EE-03-Clip-Visible-Row-Migration.md](EE-03-Clip-Visible-Row-Migration.md) | EE.2.4 clip draw / interaction |
| [EE-04-Track-Management-Closeout.md](EE-04-Track-Management-Closeout.md) | EE.2.3.1 UI isolation + reorder |
| [EE-05-Performance-Regression.md](EE-05-Performance-Regression.md) | EE.2.5 perf + regression gate |
| [EE-2.5.1-Performance-Baseline.md](EE-2.5.1-Performance-Baseline.md) | EE.2.5.1 JVM layout probe; client frames NOT MEASURED |
| [EE-06-Final-Reliability.md](EE-06-Final-Reliability.md) | EE.2.4.1 persist identity + interaction tests |

---

## Phase intent (one line each)

- **EE.1** — Document tracks you can create/mute/persist; compilers honor flags.  
- **EE.2** — Timeline looks and behaves like a multi-track NLE header strip + Add Track.  
- **EE.3** — Clips behave as editable media, type-aware.  
- **EE.4** — Parameters can be keyed over time without full Bézier.  
- **EE.5** — One StageObject, many tracks, deterministic blend.  
- **EE.6** — AutoMap is a generator into the same Timeline, with lock/regen rules.  
- **EE.7** — Empty project → full show via UI only.

---

## Hard stops

- No second show/timeline model  
- No visual-only tracks  
- No AE.4 in EE.1–EE.3  
- No spatial algorithm rewrite for “more tracks”

---

## Next action

1. **EE.2.5.3b** Owner client confirmation of EE-292..295 plus EE-296..299 (nudge semantics, camera jump-over, weather isolation). Client results remain **NOT MEASURED**. EE.2.5 stays open. [EE-05](EE-05-Performance-Regression.md).  
2. **EE.3** only after the EE.2.5 regression gate.
