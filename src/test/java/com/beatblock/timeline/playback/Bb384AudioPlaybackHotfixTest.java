package com.beatblock.timeline.playback;

import com.beatblock.audio.AudioPathPolicy;
import com.beatblock.test.WithBeatBlockContext;
import com.beatblock.testutil.MinecraftTestBootstrap;
import com.beatblock.timeline.Timeline;
import com.beatblock.timeline.Track;
import com.beatblock.timeline.project.OscProjectStore;
import com.beatblock.timeline.rendering.TimelineAudioBindingSupport;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * BB-384: relative audioPath validation, legacy root-clip migration, compile schedule.
 */
@WithBeatBlockContext
class Bb384AudioPlaybackHotfixTest {

	@BeforeAll
	static void bootstrapMinecraft() {
		MinecraftTestBootstrap.ensureInitialized();
	}

	@ParameterizedTest
	@CsvSource({
		"AE14-Gravity, gravity",
		"AE14-Pulse, pulse",
		"AE14-Rhythm-Dialogue, rhythm-dialogue"
	})
	void portableRelativeAudioPathExistsViaPolicy(String packDir, String stem) throws Exception {
		Path pack = Paths.get("src/test/resources/portable/ae14").resolve(packDir);
		Path wav = pack.resolve(stem + ".wav");
		assertTrue(Files.isRegularFile(wav));

		Timeline timeline = Timeline.createDefault();
		timeline.setMetadata("audioPath", stem + ".wav");
		timeline.setMetadata(AudioPathPolicy.PROJECT_AUDIO_ROOT_METADATA, pack.toAbsolutePath().normalize().toString());

		assertTrue(TimelineAudioBindingSupport.audioFileExists(
			stem + ".wav", pack.toAbsolutePath().normalize(), false));

		TimelineCompileContext ctx = TimelineCompileContext.of(timeline, null, null);
		DiagnosticCollector diagnostics = new DiagnosticCollector();
		new AudioReferenceValidator().validate(ctx, diagnostics);
		assertFalse(
			diagnostics.diagnostics().stream().anyMatch(d ->
				TimelineValidator.RULE_AUDIO_FILE_MISSING.equals(d.ruleId())),
			"relative pack audio must validate via AudioPathPolicy");
	}

	@ParameterizedTest
	@CsvSource({
		"AE14-Gravity, gravity",
		"AE14-Pulse, pulse",
		"AE14-Rhythm-Dialogue, rhythm-dialogue"
	})
	void compileSynthesizesLegacyClipWhenAudioPathWithoutClips(String packDir, String stem) throws Exception {
		Path pack = Paths.get("src/test/resources/portable/ae14").resolve(packDir);
		Timeline timeline = Timeline.createDefault();
		timeline.setDurationSeconds(18.0);
		timeline.setMetadata("audioPath", stem + ".wav");
		timeline.setMetadata(
			AudioPathPolicy.PROJECT_AUDIO_ROOT_METADATA,
			pack.toAbsolutePath().normalize().toString());

		Track audio = timeline.getTrack(Timeline.TRACK_ID_AUDIO);
		assertTrue(audio == null || audio.getClips().isEmpty());

		CompiledTimelineSnapshot snapshot = TimelineCompiler.compile(timeline);
		assertFalse(snapshot.audio().clips().isEmpty(), "compile must synthesize legacy root schedule");
		assertEquals(stem + ".wav", snapshot.audio().clips().getFirst().path());
		assertTrue(snapshot.audio().fileExists(), "relative path must resolve against project root");
	}

	@Test
	void rebuildRuntimeBindingsMigratesLegacyRootClip() throws Exception {
		Path pack = Paths.get("src/test/resources/portable/ae14/AE14-Gravity");
		Timeline timeline = Timeline.createDefault();
		timeline.setDurationSeconds(18.0);
		timeline.setMetadata("audioPath", "gravity.wav");
		assertTrue(TimelineAudioBindingSupport.needsLegacyRootAudioClip(timeline));

		TimelineAudioBindingSupport.rebuildRuntimeBindings(
			timeline, pack.toAbsolutePath().normalize());

		Track audio = timeline.getTrack(Timeline.TRACK_ID_AUDIO);
		assertTrue(audio != null && !audio.getClips().isEmpty(), "migration must create root clip");
		Object rootId = timeline.getMetadata("audioRootClipId");
		assertTrue(rootId != null && !String.valueOf(rootId).isBlank());
		assertEquals(
			"gravity.wav",
			String.valueOf(timeline.getMetadata("clipAudioPath_" + rootId)));
	}

	@Test
	void userClearedClipsPreventsLegacySynthesis() {
		Timeline timeline = Timeline.createDefault();
		timeline.setDurationSeconds(10.0);
		timeline.setMetadata("audioPath", "missing-but-cleared.wav");
		TimelineAudioBindingSupport.markAudioClipsUserCleared(timeline);

		assertFalse(TimelineAudioBindingSupport.needsLegacyRootAudioClip(timeline));
		CompiledTimelineSnapshot snapshot = TimelineCompiler.compile(timeline);
		assertTrue(snapshot.audio().clips().isEmpty());
	}

	@Test
	void openPortableOscProducesNonEmptyFormalSchedule() throws Exception {
		Path osc = Paths.get("src/test/resources/portable/ae14/AE14-Gravity/gravity.osc");
		assertTrue(Files.isRegularFile(osc));
		Timeline timeline = Timeline.createDefault();
		OscProjectStore.load(osc, null, timeline);
		Path pack = osc.getParent();
		timeline.setMetadata(
			AudioPathPolicy.PROJECT_AUDIO_ROOT_METADATA,
			pack.toAbsolutePath().normalize().toString());
		TimelineAudioBindingSupport.rebuildRuntimeBindings(
			timeline, pack.toAbsolutePath().normalize());

		CompiledTimelineSnapshot snapshot = TimelineCompiler.compile(timeline);
		assertFalse(snapshot.audio().clips().isEmpty());
		assertTrue(snapshot.audio().fileExists() || snapshot.audio().pathPresent());
	}
}
