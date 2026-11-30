package com.beatblock.timeline.project.golden;

import com.beatblock.test.WithBeatBlockContext;
import com.beatblock.testutil.MinecraftTestBootstrap;
import com.beatblock.timeline.project.OscProjectStore;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.nio.file.Paths;

/** Golden fixtures compile without rewriting tracked test resources. */
@WithBeatBlockContext
class GoldenProjectResourceGeneratorTest {

	@BeforeAll
	static void bootstrapMinecraft() {
		MinecraftTestBootstrap.ensureInitialized();
	}

	@Test
	void committedGoldenProjectsCompile(@TempDir Path tempDir) throws Exception {
		Path committedDir = Paths.get("src/test/resources/projects");
		for (var entry : GoldenProjectFixtures.all()) {
			Path roundTrip = tempDir.resolve("roundtrip-" + entry.getKey());
			GoldenProjectRegressionHarness.run(
				committedDir.resolve(entry.getKey()), roundTrip, entry.getValue().probeTimesSeconds());
		}
	}

	@Test
	void generatedFixturesCompileInMemory(@TempDir Path tempDir) throws Exception {
		for (var entry : GoldenProjectFixtures.all()) {
			Path source = tempDir.resolve(entry.getKey());
			Path roundTrip = tempDir.resolve("roundtrip-" + entry.getKey());
			OscProjectStore.save(source, entry.getValue().timeline(), entry.getValue().layers());
			GoldenProjectRegressionHarness.run(
				source, roundTrip, entry.getValue().probeTimesSeconds());
		}
	}
}
