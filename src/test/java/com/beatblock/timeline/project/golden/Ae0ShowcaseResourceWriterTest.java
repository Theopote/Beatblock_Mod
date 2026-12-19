package com.beatblock.timeline.project.golden;

import com.beatblock.test.WithBeatBlockContext;
import com.beatblock.testutil.MinecraftTestBootstrap;
import com.beatblock.timeline.project.OscProjectStore;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Writes AE.0 showcase {@code .osc} resources into {@code src/test/resources/projects}.
 * Not run in ordinary CI unit suites: production clip/event ids are random UUIDs,
 * so an ungated rewrite would churn committed snapshots on every test run.
 * <pre>
 *   ./gradlew test -Dbeatblock.writeAe0Resources=true --tests *.Ae0ShowcaseResourceWriterTest
 * </pre>
 */
@WithBeatBlockContext
@EnabledIfSystemProperty(named = "beatblock.writeAe0Resources", matches = "true")
class Ae0ShowcaseResourceWriterTest {

	@BeforeAll
	static void bootstrapMinecraft() {
		MinecraftTestBootstrap.ensureInitialized();
	}

	@Test
	void writeAe0ShowcaseProjects() throws Exception {
		Path dir = Paths.get("src/test/resources/projects");
		Files.createDirectories(dir);
		List<Map.Entry<String, GoldenProjectContext>> projects = List.of(
			Map.entry("ae0-s01-binary.osc", Ae0ShowcaseFixtures.binary()),
			Map.entry("ae0-s02-genesis.osc", Ae0ShowcaseFixtures.genesis()),
			Map.entry("ae0-s03-resonance.osc", Ae0ShowcaseFixtures.resonance())
		);
		for (var entry : projects) {
			Path out = dir.resolve(entry.getKey());
			OscProjectStore.save(out, entry.getValue().timeline(), entry.getValue().layers());
			assertTrue(Files.size(out) > 100, "expected non-empty " + out);
		}
	}
}
