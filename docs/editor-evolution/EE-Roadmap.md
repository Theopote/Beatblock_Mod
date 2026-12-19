# BeatBlock — Editor Evolution (EE) Roadmap

**Status:** EE.2 interaction closeout is in code on `e1ac61df`. Client frame times remain **NOT MEASURED**, so EE.2.5 is not formally closed. EE.3.0 audit is written. EE.3.1 waits for acceptance.  
**Baseline:** `e1ac61df` (blank-area vertical scroll)  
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
| **EE.2** | Multi-track timeline UI (headers, track management, scroll/fold) | P0 | **Code closeout** on `e1ac61df`. Client perf **NOT MEASURED** |
| **EE.3** | Clip NLE completeness | P0 | **EE.3.0 audit written.** EE.3.1 not started |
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
| [EE-07-NLE-Capability-Audit.md](EE-07-NLE-Capability-Audit.md) | EE.3.0 capability matrix |
| [EE-08-NLE-Editing-Contract.md](EE-08-NLE-Editing-Contract.md) | Per-type time and overlap contract |
| [EE-09-NLE-Implementation-Plan.md](EE-09-NLE-Implementation-Plan.md) | EE.3.1 boundary |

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

1. Owner accepts the EE.3.0 audit ([EE-07](EE-07-NLE-Capability-Audit.md), [EE-08](EE-08-NLE-Editing-Contract.md), [EE-09](EE-09-NLE-Implementation-Plan.md)).  
2. One Performance Monitor capture pass. Until those rows exist, client perf stays **NOT MEASURED**. [EE-05](EE-05-Performance-Regression.md).  
3. EE.3.1 only after that acceptance. Do not start from the audit alone.
