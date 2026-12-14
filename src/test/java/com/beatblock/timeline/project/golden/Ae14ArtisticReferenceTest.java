package com.beatblock.timeline.project.golden;

import com.beatblock.engine.AnimationDefinition;
import com.beatblock.engine.AnimationPlayer;
import com.beatblock.engine.BlockAnimationEngine;
import com.beatblock.engine.EngineAnimationInstance;
import com.beatblock.engine.WorldMutationSink;
import com.beatblock.engine.influence.BlockInfluenceOrchestrator;
import com.beatblock.engine.influence.BlockInfluencePresets;
import com.beatblock.engine.influence.InfluenceSamplingIntent;
import com.beatblock.engine.influence.PulseMotionStyle;
import com.beatblock.engine.influence.WeightedDropMotion;
import com.beatblock.engine.layer.BuildLayer;
import com.beatblock.engine.layer.BuildLayerManager;
import com.beatblock.test.WithBeatBlockContext;
import com.beatblock.testutil.MinecraftTestBootstrap;
import com.beatblock.timeline.Clip;
import com.beatblock.timeline.EventType;
import com.beatblock.timeline.Timeline;
import com.beatblock.timeline.TimelineAnimationEvent;
import com.beatblock.timeline.TimelineEvent;
import com.beatblock.timeline.Track;
import com.beatblock.timeline.impact.ImpactAnchorMode;
import com.beatblock.timeline.impact.ImpactAnchorTiming;
import com.beatblock.timeline.playback.CompiledTimelineSnapshot;
import com.beatblock.timeline.playback.StageStateResolver;
import com.beatblock.timeline.playback.TimelineCompiler;
import com.beatblock.timeline.playback.TimelineValidator;
import com.beatblock.timeline.project.OscProjectStore;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * AE.1.4 Level A/B checks for artistic reference projects.
 * Level B = Golden harness Load→Validate→Compile→Playback/Seek→Save→Reload→fingerprint
 * plus binding / Impact / audio / pose probes.
 * Level C/D (Minecraft UI / MP4) are NOT_EXECUTED here.
 */
@WithBeatBlockContext
class Ae14ArtisticReferenceTest {

	@BeforeAll
	static void bootstrapMinecraft() {
		MinecraftTestBootstrap.ensureInitialized();
	}

	@TempDir
	Path tempDir;

	@Test
	void gravityHasMusicalDropsAndRoundTrips() throws Exception {
		GoldenProjectContext ctx = Ae14ArtisticReferenceFixtures.gravity();
		assertEquals("ae14-a-gravity", ctx.timeline().getMetadata("projectId"));
		assertTrue(countMusical("RhythmDrop", ctx.timeline()) >= 8);
		assertTrue(hasDampingAndBounce(ctx.timeline()));
		assertTrue(hasMultiBlockStage(ctx.layers(), "SyncSlab"));
		assertEquals(Ae14ArtisticReferenceFixtures.AUDIO_GRAVITY, ctx.timeline().getMetadata("audioPath"));
		roundTrip(ctx, "ae14-a-gravity.osc");
	}

	@Test
	void pulseComparesThreeStyles() throws Exception {
		GoldenProjectContext ctx = Ae14ArtisticReferenceFixtures.pulse();
		assertEquals("ae14-b-pulse", ctx.timeline().getMetadata("projectId"));
		assertTrue(countStyle(ctx.timeline(), PulseMotionStyle.SOFT) >= 4);
		assertTrue(countStyle(ctx.timeline(), PulseMotionStyle.PUNCH) >= 4);
		assertTrue(countStyle(ctx.timeline(), PulseMotionStyle.ELASTIC) >= 4);
		assertTrue(hasSameBeatStyleSync(ctx.timeline(), 16.0));
		assertEquals(Ae14ArtisticReferenceFixtures.AUDIO_PULSE, ctx.timeline().getMetadata("audioPath"));
		roundTrip(ctx, "ae14-b-pulse.osc");
	}

	@Test
	void rhythmDialogueCombinesDropAndPulse() throws Exception {
		GoldenProjectContext ctx = Ae14ArtisticReferenceFixtures.rhythmDialogue();
		assertEquals("ae14-c-rhythm-dialogue", ctx.timeline().getMetadata("projectId"));
		assertTrue(countMusical("RhythmDrop", ctx.timeline()) >= 4);
		assertTrue(countMusical("Pulse", ctx.timeline()) >= 4);
		assertFalse(ctx.layers().getAll().isEmpty());
		assertTrue(hasMultiBlockStage(ctx.layers(), "TuttiSlab"));
		assertFalse(GoldenProjectEventCounts.camera(ctx.timeline()).total() == 0);
		assertFalse(GoldenProjectEventCounts.global(ctx.timeline()).total() == 0);
		assertTrue(hasEventNear(ctx.timeline(), 22.0), "musical close near 22s");
		assertEquals(Ae14ArtisticReferenceFixtures.AUDIO_DIALOGUE, ctx.timeline().getMetadata("audioPath"));
		roundTrip(ctx, "ae14-c-rhythm-dialogue.osc");
	}

	@Test
	void allReferencesExposeSyntheticAudioBinding() {
		for (Map.Entry<String, GoldenProjectContext> entry : Ae14ArtisticReferenceFixtures.all()) {
			Timeline timeline = entry.getValue().timeline();
			assertEquals("SYNTHETIC", timeline.getMetadata("audioKind"), entry.getKey());
			String audioPath = String.valueOf(timeline.getMetadata("audioPath"));
			assertTrue(audioPath.startsWith("synthetic://ae14/"), entry.getKey() + "=" + audioPath);
			assertEquals("true", String.valueOf(timeline.getMetadata("ae14ArtisticReference")), entry.getKey());
			assertEquals(120.0, Double.parseDouble(String.valueOf(timeline.getMetadata("bpm"))), 1e-9, entry.getKey());
			assertEquals(120.0, timeline.getBpm(), 1e-9, entry.getKey());
		}
		assertTrue(Files.isRegularFile(Paths.get("src/test/resources/audio/ae14/gravity.wav")));
		assertTrue(Files.isRegularFile(Paths.get("src/test/resources/audio/ae14/pulse.wav")));
		assertTrue(Files.isRegularFile(Paths.get("src/test/resources/audio/ae14/rhythm-dialogue.wav")));
		assertTrue(Files.isRegularFile(Paths.get("src/test/resources/audio/ae14/LICENSE.txt")));
	}

	@ParameterizedTest
	@CsvSource({
		"ae14-a-gravity.osc, ae14-a-gravity",
		"ae14-b-pulse.osc, ae14-b-pulse",
		"ae14-c-rhythm-dialogue.osc, ae14-c-rhythm-dialogue"
	})
	void levelBCommittedOscProductionChain(String file, String projectId) throws Exception {
		Path source = GoldenProjectRegressionHarness.copyResourceTo(tempDir, file);
		Path roundTrip = tempDir.resolve("roundtrip-" + file);

		GoldenProjectRegressionHarness.LoadedProject loaded =
			GoldenProjectRegressionHarness.loadProject(source);
		assertEquals(projectId, String.valueOf(loaded.timeline().getMetadata("projectId")));
		String audioPath = String.valueOf(loaded.timeline().getMetadata("audioPath"));
		assertTrue(audioPath.startsWith("synthetic://ae14/"), audioPath);

		// Binding-strict: layers only — no autofill of missing stage refs.
		BlockAnimationEngine engine = GoldenProjectRegressionHarness.engineFromLayersOnly(loaded.layers());
		assertFalse(TimelineValidator.validate(loaded.timeline(), engine, loaded.layers()).hasErrors());
		assertTrue(allTargetsBound(loaded.timeline(), loaded.layers()), "unbound animation targets");

		GoldenProjectRegressionHarness.RoundTripResult result = GoldenProjectRegressionHarness.run(
			source,
			roundTrip,
			probeTimesFor(file)
		);
		assertEquals(result.compileFingerprint(), result.reloadedCompileFingerprint());
		assertFalse(result.probes().isEmpty());

		// Impact musical keys survive reload.
		GoldenProjectRegressionHarness.LoadedProject reloaded =
			GoldenProjectRegressionHarness.loadProject(roundTrip);
		assertTrue(countMusicalAnimation(reloaded.timeline()) > 0);
		assertTrue(impactsAlignToBeatGrid(reloaded.timeline(), 120.0, 0.02));

		// Pose probes via StageStateResolver (production path) + influence sample.
		CompiledTimelineSnapshot compiled = TimelineCompiler.compile(
			loaded.timeline(),
			GoldenProjectRegressionHarness.engineFromLayersOnly(loaded.layers()),
			loaded.layers());
		for (double t : probeTimesFor(file)) {
			var resolved = StageStateResolver.resolve(compiled, t);
			assertNotNull(resolved);
			assertEquals(t, resolved.timeSeconds(), 1e-9);
		}
		assertMusicalPoseActive(loaded.timeline(), loaded.layers());
	}

	private void roundTrip(GoldenProjectContext ctx, String fileName) throws Exception {
		Path file = tempDir.resolve(fileName);
		OscProjectStore.save(file, ctx.timeline(), ctx.layers());
		Timeline loaded = Timeline.createDefault();
		BuildLayerManager layers = new BuildLayerManager(new com.beatblock.engine.StageObjectSystem());
		OscProjectStore.load(file, layers, loaded);
		assertEquals(ctx.timeline().getMetadata("projectId"), loaded.getMetadata("projectId"));
		assertTrue(countMusicalAnimation(loaded) > 0);
		assertEquals(ctx.timeline().getMetadata("audioPath"), loaded.getMetadata("audioPath"));
	}

	private static double[] probeTimesFor(String file) {
		if (file.contains("gravity")) {
			return new double[] {0.0, 4.0, 10.0, 14.0, 16.0, 18.0};
		}
		if (file.contains("pulse")) {
			return new double[] {0.0, 2.0, 7.0, 12.0, 16.0, 18.0};
		}
		return new double[] {0.0, 8.0, 16.0, 18.0, 22.0, 24.0};
	}

	private static int countMusical(String animationType, Timeline timeline) {
		int n = 0;
		Track track = timeline.getTrack(Timeline.TRACK_ID_ANIMATION_BLOCK);
		if (track == null) return 0;
		for (Clip clip : track.getClips()) {
			for (TimelineEvent event : clip.getEvents()) {
				if (event == null || event.getType() != EventType.ANIMATION) continue;
				Map<String, Object> p = event.getParameters();
				if (!animationType.equals(String.valueOf(p.get("animationType")))) continue;
				if (ImpactAnchorTiming.modeOf(p) != ImpactAnchorMode.MUSICAL_IMPACT) continue;
				n++;
			}
		}
		return n;
	}

	private static int countMusicalAnimation(Timeline timeline) {
		return countMusical("RhythmDrop", timeline) + countMusical("Pulse", timeline);
	}

	private static int countStyle(Timeline timeline, PulseMotionStyle style) {
		int n = 0;
		Track track = timeline.getTrack(Timeline.TRACK_ID_ANIMATION_BLOCK);
		if (track == null) return 0;
		for (Clip clip : track.getClips()) {
			for (TimelineEvent event : clip.getEvents()) {
				if (event == null || event.getType() != EventType.ANIMATION) continue;
				if (PulseMotionStyle.fromParams(event.getParameters()) == style) {
					n++;
				}
			}
		}
		return n;
	}

	private static boolean hasDampingAndBounce(Timeline timeline) {
		Track track = timeline.getTrack(Timeline.TRACK_ID_ANIMATION_BLOCK);
		if (track == null) return false;
		for (Clip clip : track.getClips()) {
			for (TimelineEvent event : clip.getEvents()) {
				if (event == null) continue;
				Map<String, Object> p = event.getParameters();
				if (p.containsKey(WeightedDropMotion.KEY_DAMPING) && p.containsKey(WeightedDropMotion.KEY_BOUNCE)) {
					return true;
				}
			}
		}
		return false;
	}

	private static boolean hasMultiBlockStage(BuildLayerManager layers, String stageId) {
		BuildLayer layer = layers.get("layer-" + stageId);
		if (layer == null || layer.getStageObject() == null) {
			return false;
		}
		return layer.getStageObject().getBlocks().size() >= 2;
	}

	private static boolean hasSameBeatStyleSync(Timeline timeline, double impactSeconds) {
		Set<PulseMotionStyle> styles = new HashSet<>();
		Track track = timeline.getTrack(Timeline.TRACK_ID_ANIMATION_BLOCK);
		if (track == null) return false;
		for (Clip clip : track.getClips()) {
			for (TimelineEvent event : clip.getEvents()) {
				if (event == null || event.getType() != EventType.ANIMATION) continue;
				Map<String, Object> p = event.getParameters();
				double impact = ImpactAnchorTiming.impactTimeSeconds(
					event.getTimeSeconds(), p, ((Number) p.getOrDefault("durationSeconds", 0.6)).doubleValue());
				if (Math.abs(impact - impactSeconds) > 1e-6) continue;
				PulseMotionStyle style = PulseMotionStyle.fromParams(p);
				if (style != null) styles.add(style);
			}
		}
		return styles.contains(PulseMotionStyle.SOFT)
			&& styles.contains(PulseMotionStyle.PUNCH)
			&& styles.contains(PulseMotionStyle.ELASTIC);
	}

	private static boolean hasEventNear(Timeline timeline, double timeSeconds) {
		Track track = timeline.getTrack(Timeline.TRACK_ID_ANIMATION_BLOCK);
		if (track == null) return false;
		for (Clip clip : track.getClips()) {
			for (TimelineEvent event : clip.getEvents()) {
				if (event == null) continue;
				if (Math.abs(event.getTimeSeconds() - (timeSeconds - 0.5)) < 0.3
					|| Math.abs(event.getTimeSeconds() - timeSeconds) < 0.3) {
					return true;
				}
			}
		}
		return false;
	}

	private static boolean allTargetsBound(Timeline timeline, BuildLayerManager layers) {
		Set<String> known = new HashSet<>();
		for (BuildLayer layer : layers.getAll()) {
			if (layer != null && layer.getStageObject() != null) {
				known.add(layer.getStageObject().getId());
			}
		}
		for (TimelineAnimationEvent event : timeline.getStageEvents()) {
			if (event == null) continue;
			String target = event.getTargetObjectId();
			if (target == null || target.isBlank()) continue;
			if (!known.contains(target)) return false;
		}
		return true;
	}

	private static boolean impactsAlignToBeatGrid(Timeline timeline, double bpm, double tolerance) {
		double beat = 60.0 / bpm;
		Track track = timeline.getTrack(Timeline.TRACK_ID_ANIMATION_BLOCK);
		if (track == null) return false;
		int checked = 0;
		for (Clip clip : track.getClips()) {
			for (TimelineEvent event : clip.getEvents()) {
				if (event == null || event.getType() != EventType.ANIMATION) continue;
				Map<String, Object> p = event.getParameters();
				if (ImpactAnchorTiming.modeOf(p) != ImpactAnchorMode.MUSICAL_IMPACT) continue;
				double duration = ((Number) p.getOrDefault("durationSeconds", 1.0)).doubleValue();
				double impact = ImpactAnchorTiming.impactTimeSeconds(event.getTimeSeconds(), p, duration);
				double nearest = Math.round(impact / beat) * beat;
				if (Math.abs(impact - nearest) > tolerance) {
					return false;
				}
				checked++;
			}
		}
		return checked > 0;
	}

	private static void assertMusicalPoseActive(Timeline timeline, BuildLayerManager layers) {
		TimelineAnimationEvent sample = null;
		for (TimelineAnimationEvent event : timeline.getStageEvents()) {
			if (event == null) continue;
			String type = event.getAnimationTypeId();
			if ("RhythmDrop".equals(type) || "Pulse".equals(type)) {
				sample = event;
				break;
			}
		}
		assertNotNull(sample, "need a musical animation event for pose probe");
		BuildLayer layer = null;
		for (BuildLayer candidate : layers.getAll()) {
			if (candidate != null
				&& candidate.getStageObject() != null
				&& sample.getTargetObjectId().equals(candidate.getStageObject().getId())) {
				layer = candidate;
				break;
			}
		}
		assertNotNull(layer, "stage layer for " + sample.getTargetObjectId());

		Map<String, Object> params = sample.getParameters();
		double start = sample.getTimeSeconds();
		double duration = sample.getDurationSeconds();
		double mid = start + duration * 0.5;
		BlockInfluenceOrchestrator orch = new BlockInfluenceOrchestrator();
		AnimationPlayer player = new AnimationPlayer();
		player.addInstance(new EngineAnimationInstance(
			new AnimationDefinition(BlockInfluencePresets.get(sample.getAnimationTypeId())),
			layer.getStageObject(),
			start,
			start + duration,
			sample.getEnergy(),
			params,
			sample.getEventId()
		));
		orch.tick(mid, player, null, null, WorldMutationSink.NO_OP, InfluenceSamplingIntent.CONTINUOUS_PLAY);
		assertFalse(orch.getLastFrame().getAnimatedBlocks().isEmpty(),
			"musical pose should animate mid-event");
	}
}
