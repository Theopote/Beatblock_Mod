package com.beatblock.timeline.project.golden;

import com.beatblock.test.WithBeatBlockContext;
import com.beatblock.testutil.MinecraftTestBootstrap;
import com.beatblock.timeline.project.OscProjectStore;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Writes AE.1.4 artistic reference {@code .osc} into {@code src/test/resources/projects}.
 * Safe to re-run; regenerates committed fixtures from {@link Ae14ArtisticReferenceFixtures}.
 * Also regenerate audio: {@code python tools/gen_ae14_synthetic_audio.py}.
 */
@WithBeatBlockContext
class Ae14ArtisticReferenceResourceWriterTest {

	@BeforeAll
	static void bootstrapMinecraft() {
		MinecraftTestBootstrap.ensureInitialized();
	}

	@Test
	void writeAe14ArtisticReferenceProjects() throws Exception {
		Path dir = Paths.get("src/test/resources/projects");
		Files.createDirectories(dir);
		List<Map.Entry<String, GoldenProjectContext>> projects = Ae14ArtisticReferenceFixtures.all();
		for (var entry : projects) {
			Path out = dir.resolve(entry.getKey());
			OscProjectStore.save(out, entry.getValue().timeline(), entry.getValue().layers());
			assertTrue(Files.size(out) > 100, "expected non-empty " + out);
		}
		assertTrue(Files.isRegularFile(Paths.get("src/test/resources/audio/ae14/gravity.wav")));
		assertTrue(Files.isRegularFile(Paths.get("src/test/resources/audio/ae14/pulse.wav")));
		assertTrue(Files.isRegularFile(Paths.get("src/test/resources/audio/ae14/rhythm-dialogue.wav")));
	}
}
