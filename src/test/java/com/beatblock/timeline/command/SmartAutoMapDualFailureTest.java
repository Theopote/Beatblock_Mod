package com.beatblock.timeline.command;

import com.beatblock.audio.analysis.AudioFeatureTimeline;
import com.beatblock.audio.analysis.DetectedBeat;
import com.beatblock.audio.analysis.EnergyFrame;
import com.beatblock.audio.analysis.FrequencyBands;
import com.beatblock.automap.choreography.ChoreographyPlanStore;
import com.beatblock.automap.engine.AutoMapSettings;
import com.beatblock.engine.StageObjectSystem;
import com.beatblock.engine.layer.BuildLayer;
import com.beatblock.engine.layer.BuildLayerManager;
import com.beatblock.testutil.MinecraftTestBootstrap;
import com.beatblock.timeline.Timeline;
import net.minecraft.util.math.BlockPos;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** BB-311 — generate failure + snapshot restore failure → CommandRollbackFailedException. */
class SmartAutoMapDualFailureTest {

	@BeforeAll
	static void bootstrap() {
		MinecraftTestBootstrap.ensureInitialized();
	}

	@Test
	void generateAndRestoreFailureThrowsRollbackFailed() {
		FailingTimeline timeline = new FailingTimeline();
		timeline.setDurationSeconds(12);
		timeline.setMetadata(ChoreographyPlanStore.KEY_PLAN, "before-plan");

		StageObjectSystem stages = new StageObjectSystem();
		BuildLayerManager layers = new BuildLayerManager(stages);
		BuildLayer layer = layers.createFromSelection("Reveal", List.of(new BlockPos(0, 64, 0)));
		assertTrue(layer != null);
		AutoMapSettings settings = new AutoMapSettings();
		settings.setCameraEnabled(false);
		settings.setParticlesEnabled(false);
		settings.setBuildLayerId(layer.getId());
		settings.setTargetObjectIds(List.of(layer.getStageObjectId()));

		timeline.armPlanSaveFailure();
		SmartAutoMapGenerateCommand.armRestoreFailureForTest();

		CommandRollbackFailedException dual = assertThrows(
			CommandRollbackFailedException.class,
			() -> SmartAutoMapGenerateCommand.runAndCapture(
				sampleFeatures(16.0), settings, timeline, layers));
		assertTrue(dual.getMessage().toLowerCase().contains("restore"));
		assertInstanceOf(RuntimeException.class, dual.getCause());
		assertTrue(dual.getSuppressed().length >= 1);
	}

	private static AudioFeatureTimeline sampleFeatures(double durationSeconds) {
		return new AudioFeatureTimeline(
			durationSeconds,
			List.of(
				new DetectedBeat(0.5, 1f),
				new DetectedBeat(1.0, 1f),
				new DetectedBeat(2.0, 0.8f),
				new DetectedBeat(4.0, 1f),
				new DetectedBeat(8.0, 1f)
			),
			List.of(
				new EnergyFrame(0.0, 0.4f),
				new EnergyFrame(4.0, 0.7f),
				new EnergyFrame(8.0, 0.9f)
			),
			List.of(
				new FrequencyBands(0.5, 0.4f, 0.3f, 0.2f),
				new FrequencyBands(1.0, 0.6f, 0.5f, 0.4f)
			),
			new com.beatblock.audio.analysis.WaveformExtractor.WaveformFrame[0],
			120f,
			null
		);
	}

	private static final class FailingTimeline extends Timeline {
		private boolean failOnPlanSave;

		private FailingTimeline() {
			resetToEmptyProject();
		}

		private void armPlanSaveFailure() {
			failOnPlanSave = true;
		}

		@Override
		public void setMetadata(String key, Object value) {
			if (failOnPlanSave && ChoreographyPlanStore.KEY_PLAN.equals(key)) {
				failOnPlanSave = false;
				throw new IllegalStateException("injected plan-save failure");
			}
			super.setMetadata(key, value);
		}
	}
}
