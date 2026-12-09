package com.beatblock.timeline;

import com.beatblock.automap.AutoMapConfig;
import com.beatblock.automap.AutoMapRule;
import com.beatblock.automap.choreography.ChoreographyPlan;
import com.beatblock.automap.choreography.ChoreographyPlanStore;
import com.beatblock.automap.choreography.DensityCurve;
import com.beatblock.automap.choreography.grammar.ChoreographyPhrase;
import com.beatblock.automap.choreography.grammar.IntensityEnvelope;
import com.beatblock.automap.choreography.grammar.MotionPresetSpec;
import com.beatblock.automap.choreography.grammar.SpatialPatternSpec;
import com.beatblock.automap.choreography.grammar.TargetSet;
import com.beatblock.automap.choreography.grammar.TimingPatternSpec;
import com.beatblock.automap.choreography.grammar.TriggerSpec;
import com.beatblock.automap.choreography.grammar.VariationSpec;
import com.beatblock.automap.engine.AutoMapSettingsStore;
import com.beatblock.engine.StageObjectSystem;
import com.beatblock.engine.layer.BuildLayer;
import com.beatblock.engine.layer.BuildLayerManager;
import com.beatblock.engine.layer.LayerVisibilityState;
import com.beatblock.testutil.MinecraftTestBootstrap;
import com.beatblock.timeline.command.CommandManager;
import com.beatblock.timeline.command.layer.DeleteLayerCommand;
import com.beatblock.timeline.playback.GlobalEventPayload;
import com.beatblock.ui.i18n.BBTexts;
import com.beatblock.ui.presenter.BuildLayersPresenter;
import net.minecraft.util.math.BlockPos;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

class StageObjectReferenceServiceTest {

	private StageObjectSystem stageObjectSystem;
	private BuildLayerManager layerManager;
	private Timeline timeline;
	private CommandManager commandManager;
	private BuildLayersPresenter presenter;

	@BeforeAll
	static void bootstrapMinecraft() {
		MinecraftTestBootstrap.ensureInitialized();
	}

	@BeforeEach
	void setUp() {
		AutoMapSettingsStore.resetForTests();
		stageObjectSystem = new StageObjectSystem();
		layerManager = new BuildLayerManager(stageObjectSystem);
		timeline = Timeline.createDefault();
		commandManager = new CommandManager();
		presenter = new BuildLayersPresenter(() -> commandManager, () -> layerManager, () -> timeline);
	}

	@AfterEach
	void tearDown() {
		AutoMapSettingsStore.resetForTests();
	}

	@Test
	void findCollectsAnimationBindingPlanAndAutoMapTargets() {
		BuildLayer layer = layerManager.createFromSelection("Tower", List.of(new BlockPos(1, 64, 0)));
		assertNotNull(layer);
		String stageId = layer.getStageObjectId();

		timeline.addBlockAnimationEvent(new TimelineAnimationEvent(
			"ev1", 1.0, 0.5, "Pulse", stageId, 0.8f, Map.of()));

		com.beatblock.timeline.binding.AnimationBindingEngine.saveRules(timeline, List.of(
			com.beatblock.timeline.binding.AnimationBindingRule.builder()
				.id("r1")
				.sourceFeatureKey("kick")
				.animationTypeId("Pulse")
				.targetObjectId(stageId)
				.build()
		));

		ChoreographyPlan plan = new ChoreographyPlan(
			List.of(),
			List.of(new ChoreographyPlan.StageRoleAssignment("kick", stageId)),
			List.of(),
			List.of(),
			List.of(),
			DensityCurve.uniform(1.0),
			List.of(),
			ChoreographyPlan.MusicalStructure.empty(),
			List.of(),
			List.of(new ChoreographyPhrase(
				new TriggerSpec.OnFeature("kick"),
				TargetSet.of(stageId),
				SpatialPatternSpec.leftToRight(),
				MotionPresetSpec.bounce(),
				new TimingPatternSpec.Simultaneous(),
				IntensityEnvelope.flat(0.8f),
				VariationSpec.none(),
				0
			))
		);
		AutoMapConfig config = AutoMapConfig.builder()
			.rule(new AutoMapRule("kick", 0.2f, "Pulse", 0.4, true, 1.5f, 0.1, stageId))
			.targetForFeature("snare", stageId)
			.build();
		ChoreographyPlanStore.save(timeline, plan, config);
		AutoMapSettingsStore.current().setTargetObjectIds(List.of(stageId));

		var summary = StageObjectReferenceService.find(timeline, Set.of(stageId));
		assertTrue(summary.count() >= 5);
		assertTrue(summary.countOf(StageObjectReferenceService.ReferenceType.ANIMATION_EVENT) >= 1);
		assertTrue(summary.countOf(StageObjectReferenceService.ReferenceType.BINDING_RULE) >= 1);
		assertTrue(summary.countOf(StageObjectReferenceService.ReferenceType.STAGE_ROLE) >= 1);
		assertTrue(summary.countOf(StageObjectReferenceService.ReferenceType.GRAMMAR_TARGET) >= 1);
		assertTrue(summary.countOf(StageObjectReferenceService.ReferenceType.AUTOMAP_RULE) >= 1);
		assertTrue(summary.countOf(StageObjectReferenceService.ReferenceType.AUTOMAP_FEATURE_TARGET) >= 1);
		assertTrue(summary.countOf(StageObjectReferenceService.ReferenceType.AUTOMAP_SETTINGS) >= 1);
	}

	@Test
	void deleteWithoutClearingRefsIsBlocked() {
		BuildLayer layer = layerManager.createFromSelection("Used", List.of(new BlockPos(2, 64, 0)));
		assertNotNull(layer);
		timeline.addBlockAnimationEvent(new TimelineAnimationEvent(
			"ev", 1.0, 0.5, "Pulse", layer.getStageObjectId(), 1f, Map.of()));

		var blocked = presenter.deleteLayer(layer.getId(), false);
		assertFalse(blocked.result().ok());
		assertFalse(blocked.blockedReferences().isEmpty());
		assertNotNull(layerManager.get(layer.getId()));
		assertNotNull(stageObjectSystem.get(layer.getStageObjectId()));
	}

	@Test
	void deleteWithClearRefsUnbindsAnimationTargetsAndRemovesLayer() {
		BuildLayer layer = layerManager.createFromSelection("Used", List.of(new BlockPos(3, 64, 0)));
		assertNotNull(layer);
		// Unit tests have no Minecraft world — FREE_VISIBLE deletes immediately (BB-204).
		layer.setState(LayerVisibilityState.FREE_VISIBLE);
		String stageId = layer.getStageObjectId();
		timeline.addBlockAnimationEvent(new TimelineAnimationEvent(
			"ev", 1.0, 0.5, "Pulse", stageId, 1f, Map.of()));
		AutoMapSettingsStore.current().setTargetObjectIds(List.of(stageId));

		var cleared = presenter.deleteLayer(layer.getId(), true);
		assertTrue(cleared.result().ok());
		assertNull(layerManager.get(layer.getId()));
		assertNull(stageObjectSystem.get(stageId));
		assertTrue(timeline.getStageEvents().getFirst().isUnboundTarget());
		assertTrue(AutoMapSettingsStore.current().getTargetObjectIds().isEmpty());
	}

	@Test
	void deleteClearRefsUndoRestoresTargets() {
		BuildLayer layer = layerManager.createFromSelection("Used", List.of(new BlockPos(4, 64, 0)));
		assertNotNull(layer);
		layer.setState(LayerVisibilityState.FREE_VISIBLE);
		String stageId = layer.getStageObjectId();
		timeline.addBlockAnimationEvent(new TimelineAnimationEvent(
			"ev", 1.0, 0.5, "Pulse", stageId, 1f, Map.of()));

		DeleteLayerCommand cmd = new DeleteLayerCommand(layerManager, layer.getId(), timeline, true);
		cmd.execute();
		assertTrue(cmd.wasApplied());
		assertTrue(timeline.getStageEvents().getFirst().isUnboundTarget());

		cmd.undo();
		assertNotNull(layerManager.get(layer.getId()));
		assertEquals(stageId, timeline.getStageEvents().getFirst().getTargetObjectId());
	}

	@Test
	void remapRewritesAutoMapConfigAndGrammarTargets() {
		String oldId = "stage-old";
		String newId = "stage-new";
		ChoreographyPlan plan = new ChoreographyPlan(
			List.of(),
			List.of(new ChoreographyPlan.StageRoleAssignment("kick", oldId)),
			List.of(),
			List.of(),
			List.of(),
			DensityCurve.uniform(1.0),
			List.of(),
			ChoreographyPlan.MusicalStructure.empty(),
			List.of(),
			List.of(new ChoreographyPhrase(
				new TriggerSpec.OnFeature("kick"),
				TargetSet.of(oldId, "keep-me"),
				SpatialPatternSpec.leftToRight(),
				MotionPresetSpec.bounce(),
				new TimingPatternSpec.Simultaneous(),
				IntensityEnvelope.flat(0.8f),
				VariationSpec.none(),
				0
			))
		);
		AutoMapConfig config = AutoMapConfig.builder()
			.targetForFeature("kick", oldId)
			.build();
		ChoreographyPlanStore.save(timeline, plan, config);

		StageObjectReferenceService.MutationResult mutation =
			StageObjectReferenceService.remap(timeline, Set.of(oldId), newId);
		assertFalse(mutation.isEmpty());

		ChoreographyPlan remapped = ChoreographyPlanStore.loadPlan(timeline);
        assertNotNull(remapped);
        assertEquals(newId, remapped.stageRoles().getFirst().targetObjectId());
		assertEquals(List.of(newId, "keep-me"), remapped.choreographyPhrases().getFirst().targets().objectIds());
		assertEquals(newId, Objects.requireNonNull(ChoreographyPlanStore.loadConfig(timeline)).getTargetByNormalizedFeature().get("low"));

		StageObjectReferenceService.restore(timeline, mutation);
		assertEquals(oldId, Objects.requireNonNull(ChoreographyPlanStore.loadPlan(timeline)).stageRoles().getFirst().targetObjectId());
	}

	@Test
	void mergeSelectedLayersReportsOverlappingTargetConflicts() {
		BuildLayer layerA = layerManager.createFromSelection("A", List.of(new BlockPos(10, 64, 0)));
		BuildLayer layerB = layerManager.createFromSelection("B", List.of(new BlockPos(11, 64, 0)));
		assertNotNull(layerA);
		assertNotNull(layerB);

		timeline.addBlockAnimationEvent(new TimelineAnimationEvent(
			"bounce", 10.0, 1.0, "Bounce", layerA.getStageObjectId(), 1f, Map.of()));
		timeline.addBlockAnimationEvent(new TimelineAnimationEvent(
			"fall", 10.5, 1.0, "Fall", layerB.getStageObjectId(), 1f, Map.of()));

		layerManager.selectLayer(layerA.getId(), false, false, List.of(layerA.getId(), layerB.getId()));
		layerManager.selectLayer(layerB.getId(), true, false, List.of(layerA.getId(), layerB.getId()));

		var outcome = presenter.mergeSelectedLayers("Merged");
		assertTrue(outcome.result().ok());
		assertNotNull(outcome.primaryId());
		assertEquals(1, outcome.mergeConflicts().count());
		BuildLayer merged = layerManager.get(outcome.primaryId());
		assertNotNull(merged);
		assertEquals(
			BBTexts.get("beatblock.message.layers_merged_with_conflicts", merged.getName(), 1),
			outcome.result().messageOrEmpty()
		);
	}

	@Test
	void findClearRemapAndRestoreGlobalVfxParticleReferences() {
		BuildLayer layer = layerManager.createFromSelection("ParticleAnchor", List.of(new BlockPos(5, 64, 5)));
		assertNotNull(layer);
		String stageId = layer.getStageObjectId();
		String newId = "stage-merged";

		var burst = new com.beatblock.timeline.playback.GlobalEventPayload.ParticleBurst(
			"Spark",
			"minecraft:end_rod",
			5.5, 64.5, 5.5,
			24, 0.5, 0.04,
			com.beatblock.automap.camera.CameraSubjectKind.STAGE_OBJECT,
			stageId
		);
		Track globalTrack = timeline.getTrack(Timeline.TRACK_ID_GLOBAL);
		assertNotNull(globalTrack);
		Clip clip = new Clip("vfx-clip", 2.0, 4.0);
		TimelineEvent ev = new TimelineEvent(
			"vfx-ev",
			2.5,
			EventType.GLOBAL,
			com.beatblock.timeline.playback.GlobalEventPayloadCodec.encode(burst)
		);
		clip.addEvent(ev);
		globalTrack.addClip(clip);

		var summary = StageObjectReferenceService.find(timeline, Set.of(stageId));
		assertEquals(1, summary.countOf(StageObjectReferenceService.ReferenceType.GLOBAL_VFX_PARTICLE));
		assertTrue(StageObjectReferenceService.collectReferencedStageObjectIds(timeline).contains(stageId));

		// Deleting without clearReferences must be blocked
		var blocked = presenter.deleteLayer(layer.getId(), false);
		assertFalse(blocked.result().ok());
		assertEquals(1, blocked.blockedReferences().countOf(StageObjectReferenceService.ReferenceType.GLOBAL_VFX_PARTICLE));

		// Remap rewrites followSubjectRef and restores cleanly
		var remap = StageObjectReferenceService.remap(timeline, Set.of(stageId), newId);
		assertFalse(remap.isEmpty());
		assertEquals(1, remap.globalEventPatches().size());
		var remappedPayload = com.beatblock.timeline.playback.GlobalEventPayloadCodec.decode(ev.getParameters());
        assertInstanceOf(GlobalEventPayload.ParticleBurst.class, remappedPayload);
		var remappedBurst = (com.beatblock.timeline.playback.GlobalEventPayload.ParticleBurst) remappedPayload;
		assertEquals(com.beatblock.automap.camera.CameraSubjectKind.STAGE_OBJECT, remappedBurst.followSubjectKind());
		assertEquals(newId, remappedBurst.followSubjectRef());

		StageObjectReferenceService.restore(timeline, remap);
		var restoredBurst = (com.beatblock.timeline.playback.GlobalEventPayload.ParticleBurst)
			com.beatblock.timeline.playback.GlobalEventPayloadCodec.decode(ev.getParameters());
		assertEquals(stageId, restoredBurst.followSubjectRef());

		// Clear falls back to ALL_STAGE_OBJECTS without dangling ref, and restores on undo
		var cleared = StageObjectReferenceService.clear(timeline, Set.of(stageId));
		assertFalse(cleared.isEmpty());
		var clearedBurst = (com.beatblock.timeline.playback.GlobalEventPayload.ParticleBurst)
			com.beatblock.timeline.playback.GlobalEventPayloadCodec.decode(ev.getParameters());
		assertEquals(com.beatblock.automap.camera.CameraSubjectKind.ALL_STAGE_OBJECTS, clearedBurst.followSubjectKind());
		assertEquals("", clearedBurst.followSubjectRef());
		assertTrue(StageObjectReferenceService.find(timeline, Set.of(stageId)).isEmpty());

		StageObjectReferenceService.restore(timeline, cleared);
		var undoneBurst = (com.beatblock.timeline.playback.GlobalEventPayload.ParticleBurst)
			com.beatblock.timeline.playback.GlobalEventPayloadCodec.decode(ev.getParameters());
		assertEquals(com.beatblock.automap.camera.CameraSubjectKind.STAGE_OBJECT, undoneBurst.followSubjectKind());
		assertEquals(stageId, undoneBurst.followSubjectRef());
	}

	@Test
	void everyReferenceTypeIsOwnedByExactlyOneContributor() {
		var claimed = new java.util.EnumMap<StageObjectReferenceService.ReferenceType, com.beatblock.timeline.reference.StageObjectReferenceContributor>(
			StageObjectReferenceService.ReferenceType.class
		);
		for (var contributor : StageObjectReferenceService.contributors()) {
			assertFalse(contributor.supportedTypes().isEmpty(), "contributor must declare at least one ReferenceType");
			for (var type : contributor.supportedTypes()) {
				var previous = claimed.put(type, contributor);
                assertNull(previous, "duplicate contributor for ReferenceType " + type);
			}
		}
		for (var type : StageObjectReferenceService.ReferenceType.values()) {
			assertTrue(claimed.containsKey(type), "missing StageObjectReferenceContributor for " + type);
		}
	}
}
