package com.beatblock.timeline.project.golden;

import com.beatblock.engine.influence.PulseMotionStyle;
import com.beatblock.engine.influence.WeightedDropMotion;
import com.beatblock.engine.layer.BuildLayerManager;
import com.beatblock.test.WithBeatBlockContext;
import com.beatblock.testutil.MinecraftTestBootstrap;
import com.beatblock.timeline.Clip;
import com.beatblock.timeline.EventType;
import com.beatblock.timeline.Timeline;
import com.beatblock.timeline.TimelineEvent;
import com.beatblock.timeline.Track;
import com.beatblock.timeline.impact.ImpactAnchorMode;
import com.beatblock.timeline.impact.ImpactAnchorTiming;
import com.beatblock.timeline.project.OscProjectStore;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * AE.1.4 Level A/B checks for artistic reference projects.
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
		roundTrip(ctx, "ae14-a-gravity.osc");
	}

	@Test
	void pulseComparesThreeStyles() throws Exception {
		GoldenProjectContext ctx = Ae14ArtisticReferenceFixtures.pulse();
		assertEquals("ae14-b-pulse", ctx.timeline().getMetadata("projectId"));
		assertTrue(countStyle(ctx.timeline(), PulseMotionStyle.SOFT) >= 3);
		assertTrue(countStyle(ctx.timeline(), PulseMotionStyle.PUNCH) >= 3);
		assertTrue(countStyle(ctx.timeline(), PulseMotionStyle.ELASTIC) >= 3);
		roundTrip(ctx, "ae14-b-pulse.osc");
	}

	@Test
	void rhythmDialogueCombinesDropAndPulse() throws Exception {
		GoldenProjectContext ctx = Ae14ArtisticReferenceFixtures.rhythmDialogue();
		assertEquals("ae14-c-rhythm-dialogue", ctx.timeline().getMetadata("projectId"));
		assertTrue(countMusical("RhythmDrop", ctx.timeline()) >= 4);
		assertTrue(countMusical("Pulse", ctx.timeline()) >= 4);
		assertFalse(ctx.layers().getAll().isEmpty());
		roundTrip(ctx, "ae14-c-rhythm-dialogue.osc");
	}

	@Test
	void allReferencesExposeSyntheticAudioBinding() {
		for (Map.Entry<String, GoldenProjectContext> entry : Ae14ArtisticReferenceFixtures.all()) {
			Timeline timeline = entry.getValue().timeline();
			assertEquals("SYNTHETIC", timeline.getMetadata("audioKind"), entry.getKey());
			assertTrue(String.valueOf(timeline.getMetadata("audioPath")).startsWith("synthetic://"), entry.getKey());
			assertEquals("true", String.valueOf(timeline.getMetadata("ae14ArtisticReference")), entry.getKey());
		}
	}

	private void roundTrip(GoldenProjectContext ctx, String fileName) throws Exception {
		Path file = tempDir.resolve(fileName);
		OscProjectStore.save(file, ctx.timeline(), ctx.layers());
		Timeline loaded = Timeline.createDefault();
		BuildLayerManager layers = new BuildLayerManager(new com.beatblock.engine.StageObjectSystem());
		OscProjectStore.load(file, layers, loaded);
		assertEquals(ctx.timeline().getMetadata("projectId"), loaded.getMetadata("projectId"));
		assertTrue(countMusicalAnimation(loaded) > 0);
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
}
