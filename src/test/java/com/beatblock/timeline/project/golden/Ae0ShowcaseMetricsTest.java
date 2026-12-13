package com.beatblock.timeline.project.golden;

import com.beatblock.automap.choreography.ChoreographyPlan;
import com.beatblock.automap.choreography.ChoreographyPlanStore;
import com.beatblock.engine.layer.BuildLayer;
import com.beatblock.test.WithBeatBlockContext;
import com.beatblock.testutil.MinecraftTestBootstrap;
import com.beatblock.timeline.Timeline;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Prints measured AE.0 technical baseline counts (not artistic scores). */
@WithBeatBlockContext
class Ae0ShowcaseMetricsTest {

	@BeforeAll
	static void bootstrapMinecraft() {
		MinecraftTestBootstrap.ensureInitialized();
	}

	@TempDir
	Path tempDir;

	@Test
	void printMeasuredBaselines() throws Exception {
		printOne("ae0-s01-binary.osc", 0.0, 16.0, 32.0);
		printOne("ae0-s02-genesis.osc", 0.0, 28.0, 64.0);
		printOne("ae0-s03-resonance.osc", 0.0, 24.0, 48.0);
	}

	private void printOne(String file, double... probes) throws Exception {
		Path source = GoldenProjectRegressionHarness.copyResourceTo(tempDir, file);
		Path roundTrip = tempDir.resolve("metrics-rt-" + file);
		long t0 = System.nanoTime();
		GoldenProjectRegressionHarness.RoundTripResult result =
			GoldenProjectRegressionHarness.run(source, roundTrip, probes);
		long ms = (System.nanoTime() - t0) / 1_000_000L;
		assertNotNull(result.compileFingerprint());

		GoldenProjectRegressionHarness.LoadedProject loaded =
			GoldenProjectRegressionHarness.loadProject(source);
		Timeline timeline = loaded.timeline();
		ChoreographyPlan plan = ChoreographyPlanStore.loadPlan(timeline);
		assertNotNull(plan);

		int layers = loaded.layers().getAll().size();
		int stageObjects = 0;
		int rawBlocks = 0;
		java.util.HashSet<net.minecraft.util.math.BlockPos> uniqueBlocks = new java.util.HashSet<>();
		int capturedLayers = 0;
		for (BuildLayer layer : loaded.layers().getAll()) {
			if (layer.getCapturedStates() != null && !layer.getCapturedStates().isEmpty()) {
				capturedLayers++;
			}
			if (layer.getStageObject() != null) {
				stageObjects++;
				var blocks = layer.getStageObject().getBlocks();
				rawBlocks += blocks.size();
				uniqueBlocks.addAll(blocks);
			}
		}
		int animEvents = timeline.getStageEvents().size();
		int autoEvents = timeline.getAutoAnimationEvents().size();
		int cameraPhrases = plan.cameraPhrases().size();
		int spatialPhrases = plan.spatialMotifPhrases().size();
		int grammarPhrases = plan.choreographyPhrases().size();

		System.out.printf(
			"[AE0 Metrics] %s stages=%d rawBlocks=%d uniqueBlocks=%d capturedLayers=%d layers=%d stageEvents=%d autoEvents=%d cameraPhrases=%d spatial=%d grammar=%d roundTripMs=%d%n",
			file, stageObjects, rawBlocks, uniqueBlocks.size(), capturedLayers, layers,
			animEvents, autoEvents, cameraPhrases, spatialPhrases, grammarPhrases, ms
		);
		assertTrue(stageObjects > 0);
		assertTrue(animEvents > 0);
		assertTrue(uniqueBlocks.size() > 0);
	}
}
