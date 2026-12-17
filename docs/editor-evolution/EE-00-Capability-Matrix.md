# EE.0 — Capability Matrix

**Baseline:** `286f255c`  
**Statuses:** EXISTS · PARTIAL · MISSING · DEFERRED  
**Rule:** Every row cites real code. “PARTIAL” means some columns work while others do not.

Legend for columns: **Impl** (runtime/engine) · **UI create** · **UI edit** · **Persist** · **Play/Seek** · **Undo** · **Export**

---

## Matrix

| Capability | Impl | UI create | UI edit | Persist | Play/Seek | Undo | Export | Gap / priority |
|------------|------|-----------|---------|---------|-----------|------|--------|----------------|
| **BURST dispatch** | EXISTS — `DispatchModel.BURST`, `StageEventCompiler`, spatial bake | PARTIAL — event/property + AutoMap; not free “add BURST track” | EXISTS — `AnimationPropertyEditor` / spatial sections | EXISTS — event params in `.osc` | EXISTS | EXISTS — update/add event commands | EXISTS | P1: clearer clip/track authorship UX |
| **STEP dispatch** | EXISTS — `StepBurstEventFactory`, `SpatialDispatchMode.coerceForStep` | PARTIAL — Inspector toggle | EXISTS — BB-436 intent kept | EXISTS — Osc round-trip tested (`Ae342StepRoundTripTest`) | EXISTS — expands to bursts | EXISTS | EXISTS | P2: ImGui panel manual confirm only |
| **Spatial propagation** | EXISTS — AE.3 propagator / schedule | PARTIAL — Inspector + presets | EXISTS | EXISTS | EXISTS | EXISTS | EXISTS | P0 polish already done; don’t reopen in EE.1 |
| **EffectiveTiming** | EXISTS — `com.beatblock.automap.spatial.EffectiveTiming`; used in `PlaybackEngine` | N/A (contract) | PARTIAL — timing via event params UI | EXISTS | EXISTS | EXISTS | EXISTS | Keep; expose clearer Inspector labels in EE.2–3 |
| **Animation params / Easing** | EXISTS — animation defs + event params | PARTIAL — library / property editors | EXISTS | EXISTS | EXISTS | EXISTS | EXISTS | P1: more params via EE.4 curves later |
| **Camera motion (PATH / keyframes)** | EXISTS — `TimelineCameraEvaluator`, `CameraPathInterpolation` | EXISTS — `CreateCameraClipCommand`, capture services | EXISTS — keyframe edit + `AddCameraKeyframeCommand` | EXISTS | EXISTS | EXISTS | EXISTS | Strong; keep |
| **Camera Cut track** | MISSING — no cut track / active-camera switcher as document type | MISSING | MISSING | MISSING | MISSING | MISSING | MISSING | **P0 EE.1 design / EE.5–6 impl** |
| **VFX (global)** | EXISTS — `GlobalTrackCompiler`, `PresentationStateCoordinator`, overlay | EXISTS — `VfxCreatorPanel` → global events | PARTIAL — creator + properties | EXISTS — global track events | EXISTS | EXISTS — `CreateGlobalEventCommand` etc. | EXISTS | Not a `TrackType.VFX`; EE may add typed track later without duplicating compiler |
| **Audio analysis** | EXISTS — analysis engine / feature tracks | PARTIAL — Audio Analysis panel | PARTIAL | PARTIAL — metadata + assets | EXISTS (sync) | PARTIAL | PARTIAL | Analysis lanes ≠ free TrackType |
| **MusicalStructure** | EXISTS — structure extractors + codecs | PARTIAL — panels / AutoMap | PARTIAL | EXISTS — JSON codecs in project | EXISTS (markers/phrases) | PARTIAL | PARTIAL | EE.6: don’t fork into second show |
| **Smart AutoMap** | EXISTS — `ChoreographyPlanCompiler`, `SmartAutoMapGenerateCommand` | EXISTS — Quick Start / generate entry | PARTIAL — phrase overrides | EXISTS — writes timeline events | EXISTS | EXISTS — generate command undo | EXISTS | **P1 EE.6:** lock/regenerate policy |
| **Keyframe / Automation (general)** | PARTIAL — camera keyframes only | PARTIAL — camera | PARTIAL — camera | PARTIAL — camera | PARTIAL | PARTIAL | PARTIAL | **P1 EE.4** — Linear/Smooth/Step first |
| **StageObject transform track** | PARTIAL — motion via animation instances / group motion AE.3.2; no `TrackType.TRANSFORM` | MISSING as track | PARTIAL — via animation params / stage explorer | PARTIAL — stage objects in `.osc` | EXISTS (as anim) | PARTIAL | EXISTS | **P0 EE.5** binding + blend; EE.1 may add bind field only |
| **Build layer tracks** | EXISTS | EXISTS — context menu create | EXISTS | EXISTS | EXISTS | EXISTS | EXISTS | Best dynamic-track reference for EE.1 |
| **Particle `TrackType`** | PARTIAL — enum + VFX particle kinds | MISSING as track add | PARTIAL via VFX creator | PARTIAL via global | PARTIAL | PARTIAL | PARTIAL | Don’t fake a particle track without runtime consumer |
| **Markers** | EXISTS — `TimelineMarker` | EXISTS — create marker commands | EXISTS | EXISTS | EXISTS (cues) | EXISTS | PARTIAL | Marker Track UI = polish; model ok |
| **Folder track** | MISSING as document | PARTIAL — fixed UI groups | PARTIAL — collapse | MISSING | N/A | MISSING | MISSING | **P0 EE.1–2** |
| **Multi-track blend** | MISSING authored policy | MISSING | MISSING | MISSING | PARTIAL — overlapping instances | MISSING | PARTIAL | **P0 EE.5** |

---

## Evidence index (primary)

| Area | Paths |
|------|-------|
| Track model | `timeline/Track.java`, `TrackType.java`, `Timeline.java`, `TimelineOperations.java` |
| UI rows | `timeline/rendering/TimelineTrackMeta.java`, `TimelineLayout.java`, `TimelineTrackListState.java`, `TrackRenderer.java` |
| Persistence | `timeline/project/OscProjectStore.java`, `TimelineAnimationPersistence.java` |
| Commands | `timeline/command/*`, `command/layer/CreateBuildLayerTrackCommand.java` |
| Spatial / STEP | `ui/properties/editors/AnimationPropertyEditor.java`, `timeline/generation/StepBurstEventFactory.java`, `automap/spatial/EffectiveTiming` |
| Camera | `client/camera/TimelineCameraEvaluator.java`, `command/AddCameraKeyframeCommand.java`, `command/CreateCameraClipCommand.java` |
| VFX | `timeline/playback/GlobalTrackCompiler.java`, `ui/panels/VfxCreatorPanel.java` |
| AutoMap | `timeline/command/SmartAutoMapGenerateCommand.java`, `automap/choreography/ChoreographyPlanCompiler.java` |
| Export | `client/export/VideoExportFrameSampler.java`, `ExportPlaybackBridge.java` |
| Popups / build track | `timeline/interaction/TimelineInteractionPopups.java` |
| Unused Add Track icon | `ui/icons/Icons.java` (`ADD_TRACK` — no other references) |

---

## Reading guide for EE.1

Highest leverage gaps that are **not** “rebuild the engine”:

1. Fixed UI row grid vs open document tracks (**EE.1 / EE.2**)  
2. Mute/Solo/Lock/Enable document vs UI (**EE.1**)  
3. General Add Track + undoable CRUD (**EE.1**)  
4. Object multi-track blend (**EE.5**)  
5. General automation curves (**EE.4**)  
6. AutoMap → editable locked clips (**EE.6**)
