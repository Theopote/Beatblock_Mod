package com.beatblock.automap.engine;

import com.beatblock.BeatBlock;
import com.beatblock.test.WithBeatBlockContext;
import com.beatblock.audio.analysis.AudioFeatureTimeline;
import com.beatblock.audio.analysis.DetectedBeat;
import com.beatblock.audio.analysis.EnergyFrame;
import com.beatblock.audio.analysis.FrequencyBands;
import com.beatblock.automap.choreography.ChoreographyPlanStore;
import com.beatblock.engine.StageObjectSystem;
import com.beatblock.engine.layer.BuildLayerManager;
import com.beatblock.timeline.Timeline;
import net.minecraft.util.math.BlockPos;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

@WithBeatBlockContext
class SmartAutoMapEngineTest {

	private static void registerTargets(String... ids) {
		var system = BeatBlock.getContext().blockAnimationEngine().getStageObjectSystem();
		int x = 0;
		for (String id : ids) {
			system.register(StageObjectSystem.fromBlocks(id, id, List.of(new BlockPos(x, 64, 0))));
			x += 4;
		}
	}

	@Test
	void generatesAnimationAndCameraEventsFromFeatureTimeline() {
		registerTargets("stage-main");
		Timeline timeline = Timeline.createDefault();
		AutoMapSettings settings = new AutoMapSettings();
		settings.setStyle(AutoMapStyle.EDM);
		settings.setComplexity(Complexity.MEDIUM);
		settings.setCameraEnabled(true);
		settings.setParticlesEnabled(false);
		settings.setTargetObjectIds(List.of("stage-main"));

		AudioFeatureTimeline feature = new AudioFeatureTimeline(
			32.0,
			List.of(
				new DetectedBeat(1.0, 0.8f),
				new DetectedBeat(1.5, 0.7f),
				new DetectedBeat(2.0, 0.75f)
			),
			List.of(
				new EnergyFrame(0.0, 0.1f),
				new EnergyFrame(4.0, 0.2f),
				new EnergyFrame(8.0, 0.15f),
				new EnergyFrame(12.0, 0.9f),
				new EnergyFrame(16.0, 0.85f),
				new EnergyFrame(28.0, 0.1f),
				new EnergyFrame(31.0, 0.08f)
			),
			List.of(
				new FrequencyBands(1.0, 0.8f, 0.1f, 0.1f),
				new FrequencyBands(1.5, 0.1f, 0.7f, 0.2f),
				new FrequencyBands(2.0, 0.1f, 0.1f, 0.8f)
			),
			new com.beatblock.audio.analysis.WaveformExtractor.WaveformFrame[0],
			120f,
			null
		);

		SmartAutoMapEngine.AutoMapResult result = SmartAutoMapEngine.generate(feature, settings, timeline);

		assertTrue(result.getAnimationEvents() > 0);
		assertTrue(result.getCameraEvents() > 0);
		assertEquals(0, result.getParticleEvents());
		assertTrue(timeline.getAutoAnimationEvents().size() >= result.getAnimationEvents());
		assertTrue(timeline.getTrack(Timeline.TRACK_ID_CAMERA).getClips().size() >= result.getCameraEvents());
		var plan = ChoreographyPlanStore.loadPlan(timeline);
		assertTrue(plan != null && !plan.musicalStructure().bars().isEmpty());
	}

	@Test
	void assignsPerFeatureTargetsWhenSettingsProvideThreeIds() {
		registerTargets("stage-kick", "stage-snare", "stage-hat");
		Timeline timeline = Timeline.createDefault();
		AutoMapSettings settings = new AutoMapSettings();
		settings.setCameraEnabled(false);
		settings.setParticlesEnabled(false);
		settings.setComplexity(Complexity.HIGH);
		settings.setTargetObjectIds(List.of("stage-kick", "stage-snare", "stage-hat"));

		AudioFeatureTimeline feature = new AudioFeatureTimeline(
			8.0,
			List.of(
				new DetectedBeat(1.0, 0.8f),
				new DetectedBeat(1.1, 0.7f)
			),
			List.of(new EnergyFrame(0.0, 0.5f), new EnergyFrame(4.0, 0.5f)),
			List.of(
				new FrequencyBands(1.0, 0.9f, 0.1f, 0.1f),
				new FrequencyBands(1.1, 0.1f, 0.8f, 0.1f)
			),
			new com.beatblock.audio.analysis.WaveformExtractor.WaveformFrame[0],
			120f,
			null
		);

		SmartAutoMapEngine.generate(feature, settings, timeline);

		assertTrue(timeline.getAutoAnimationEvents().size() >= 2);
		boolean hasKickTarget = timeline.getAutoAnimationEvents().stream()
			.anyMatch(ev -> "stage-kick".equals(ev.getTargetObjectId()));
		boolean hasSnareTarget = timeline.getAutoAnimationEvents().stream()
			.anyMatch(ev -> "stage-snare".equals(ev.getTargetObjectId()));
		assertTrue(hasKickTarget || hasSnareTarget);
	}

	@Test
	void managerAwareBuildRevealEmitsBuildEventAndBindsRealLayer() {
		StageObjectSystem stages = new StageObjectSystem();
		BuildLayerManager layers = new BuildLayerManager(stages);
		var layer = layers.createFromSelection("Reveal", List.of(new BlockPos(0, 64, 0)));
		assertNotNull(layer);
		Timeline timeline = Timeline.createDefault();
		AutoMapSettings settings = new AutoMapSettings();
		settings.setCameraEnabled(false);
		settings.setParticlesEnabled(false);
		settings.setBuildLayerId(layer.getId());
		settings.setTargetObjectIds(List.of(layer.getStageObjectId()));

		SmartAutoMapEngine.AutoMapResult result = SmartAutoMapEngine.generate(
			sampleFeatures(), settings, timeline, layers);

		assertEquals(1, result.getBuildEvents());
		assertEquals(1, timeline.getBuildReverseEvents().size());
		assertNotNull(layer.getBoundClipId());
	}

	@Test
	void nullFeatureTimelineClearsAutoGeneratedTracks() {
		Timeline timeline = Timeline.createDefault();
		TimelineBuilder.writeAnimationEvents(
			timeline,
			List.of(new RhythmEvent(1.0, RhythmType.KICK, 0.8f)),
			AutoMapStyle.EDM,
			List.of("stage-main")
		);
		assertEquals(1, timeline.getAutoAnimationEvents().size());

		SmartAutoMapEngine.AutoMapResult result = SmartAutoMapEngine.generate(null, new AutoMapSettings(), timeline);

		assertEquals(0, result.getAnimationEvents());
		assertTrue(timeline.getAutoAnimationEvents().isEmpty());
	}

	private static AudioFeatureTimeline sampleFeatures() {
		return new AudioFeatureTimeline(
			8.0,
			List.of(
				new DetectedBeat(1.0, 0.8f),
				new DetectedBeat(2.0, 0.7f),
				new DetectedBeat(3.0, 0.75f)
			),
			List.of(
				new EnergyFrame(0.0, 0.1f),
				new EnergyFrame(4.0, 0.2f),
				new EnergyFrame(8.0, 0.1f)
			),
			List.of(
				new FrequencyBands(1.0, 0.8f, 0.1f, 0.1f),
				new FrequencyBands(2.0, 0.1f, 0.7f, 0.2f),
				new FrequencyBands(3.0, 0.1f, 0.1f, 0.8f)
			),
			new com.beatblock.audio.analysis.WaveformExtractor.WaveformFrame[0],
			120f,
			null
		);
	}
}
