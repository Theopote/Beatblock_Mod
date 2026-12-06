package com.beatblock.timeline.rendering;

import com.beatblock.BeatBlock;
import com.beatblock.audio.analysis.AudioFeatureTimeline;
import com.beatblock.audio.assets.AudioAsset;
import com.beatblock.audio.assets.AudioAssetManager;
import com.beatblock.runtime.BeatBlockContext;
import com.beatblock.timeline.Clip;
import com.beatblock.timeline.Timeline;
import com.beatblock.timeline.TimelineOperations;
import com.beatblock.timeline.command.DeleteSelectedTimelineEntriesCommand;
import com.beatblock.timeline.editor.SelectionState;
import com.beatblock.timeline.project.ProjectSessionState;
import com.beatblock.timeline.rendering.TimelineTrackListState;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class TimelineAudioBindingLifecycleTest {

	@TempDir
	Path temp;

	@BeforeEach
	void setUp() {
		AudioAssetManager.getInstance().bindContext(() -> BeatBlockContext.builder().build());
		ProjectSessionState.resetForTests();
		ProjectSessionState.get().markNewProject("proj-lifecycle");
	}

	@AfterEach
	void tearDown() {
		AudioAssetManager manager = AudioAssetManager.getInstance();
		for (AudioAsset asset : java.util.List.copyOf(manager.getAssets())) {
			manager.remove(asset.getId());
		}
		manager.bindContext(BeatBlock::getContext);
		ProjectSessionState.resetForTests();
	}

	@Test
	void clipDeleteClearsAssetBinding() throws Exception {
		Path audio = Files.write(temp.resolve("clip.wav"), new byte[]{1});
		AudioAsset asset = AudioAssetManager.getInstance().addFromPath(audio.toString());
		assertNotNull(asset);
		Timeline timeline = Timeline.createDefault();
		Clip clip = TimelineOperations.addClip(timeline, Timeline.TRACK_ID_AUDIO, 0.0, 2.0);
		TimelineAudioBindingSupport.bindClipAudio(timeline, clip.getId(), asset, audio.toString(), true);
		TimelineAudioBindingSupport.bindMainAudio(timeline, asset, audio.toString(), clip.getId(), true);

		SelectionState selection = new SelectionState();
		selection.selectClip(clip.getId());
		DeleteSelectedTimelineEntriesCommand command = new DeleteSelectedTimelineEntriesCommand(
			timeline, selection, new TimelineTrackListState());
		command.execute();

		assertNull(timeline.getMetadata("clipAudioAssetId_" + clip.getId()));
		assertNull(timeline.getMetadata("clipAudioPath_" + clip.getId()));
		assertNull(timeline.getMetadata("audioAssetId"));
		assertNull(timeline.getMetadata("audioPath"));
	}

	@Test
	void clipUndoRestoresAssetBinding() throws Exception {
		Path audio = Files.write(temp.resolve("undo.wav"), new byte[]{1});
		AudioAsset asset = AudioAssetManager.getInstance().addFromPath(audio.toString());
		assertNotNull(asset);
		Timeline timeline = Timeline.createDefault();
		Clip clip = TimelineOperations.addClip(timeline, Timeline.TRACK_ID_AUDIO, 0.0, 2.0);
		TimelineAudioBindingSupport.bindClipAudio(timeline, clip.getId(), asset, audio.toString(), true);
		TimelineAudioBindingSupport.bindMainAudio(timeline, asset, audio.toString(), clip.getId(), true);
		String assetId = asset.getId();

		SelectionState selection = new SelectionState();
		selection.selectClip(clip.getId());
		DeleteSelectedTimelineEntriesCommand command = new DeleteSelectedTimelineEntriesCommand(
			timeline, selection, new TimelineTrackListState());
		command.execute();
		command.undo();

		assertEquals(assetId, String.valueOf(timeline.getMetadata("clipAudioAssetId_" + clip.getId())));
		assertEquals(audio.toString(), String.valueOf(timeline.getMetadata("clipAudioPath_" + clip.getId())));
		assertEquals(clip.getId(), timeline.getMetadata("audioRootClipId"));
		assertEquals(assetId, String.valueOf(timeline.getMetadata("audioAssetId")));
	}

	@Test
	void deletingRootClipUpdatesMainAudioBinding() throws Exception {
		Path aPath = Files.write(temp.resolve("a.wav"), new byte[]{1});
		Path bPath = Files.write(temp.resolve("b.wav"), new byte[]{2});
		AudioAsset a = AudioAssetManager.getInstance().addFromPath(aPath.toString());
		AudioAsset b = AudioAssetManager.getInstance().addFromPath(bPath.toString());
		assertNotNull(a);
		assertNotNull(b);

		Timeline timeline = Timeline.createDefault();
		Clip root = TimelineOperations.addClip(timeline, Timeline.TRACK_ID_AUDIO, 0.0, 2.0);
		Clip other = TimelineOperations.addClip(timeline, Timeline.TRACK_ID_AUDIO, 2.0, 4.0);
		TimelineAudioBindingSupport.bindClipAudio(timeline, root.getId(), a, aPath.toString(), true);
		TimelineAudioBindingSupport.bindClipAudio(timeline, other.getId(), b, bPath.toString(), true);
		TimelineAudioBindingSupport.bindMainAudio(timeline, a, aPath.toString(), root.getId(), true);

		SelectionState selection = new SelectionState();
		selection.selectClip(root.getId());
		new DeleteSelectedTimelineEntriesCommand(timeline, selection, new TimelineTrackListState()).execute();

		assertEquals(other.getId(), timeline.getMetadata("audioRootClipId"));
		assertEquals(b.getId(), String.valueOf(timeline.getMetadata("audioAssetId")));
		assertEquals(bPath.toString(), String.valueOf(timeline.getMetadata("audioPath")));
		assertNotEquals(a.getId(), String.valueOf(timeline.getMetadata("audioAssetId")));
	}

	@Test
	void staleAnalysisCannotApplyToNewProject() throws Exception {
		Path audio = Files.write(temp.resolve("shared.wav"), new byte[]{1});
		AudioAsset asset = AudioAssetManager.getInstance().addFromPath(audio.toString());
		assertNotNull(asset);
		AudioFeatureTimeline feature = new AudioFeatureTimeline(
			1.0, java.util.List.of(), java.util.List.of(), java.util.List.of(), null, 120f, null);

		Timeline timeline = Timeline.createDefault();
		TimelineAudioBindingSupport.bindMainAudio(timeline, asset, audio.toString(), "c1", false);
		ProjectSessionState.get().markNewProject("proj-A");

		TimelineDenseFeatureApplier applier = new TimelineDenseFeatureApplier();
		long current = applier.currentAnalysisGenerationForTests();
		applier.enqueuePendingForTests(asset, feature, "proj-A", current);

		ProjectSessionState.get().markNewProject("proj-B");
		BeatBlockContext context = BeatBlockContext.builder().timeline(timeline).build();
		applier.applyPendingUpdates(context, timeline);
		assertNull(asset.getFeatureTimeline(), "project switch must not leave stale pending apply on the asset");

		boolean committed = applier.commitAnalyzedIfCurrent(asset, feature, "proj-A", asset.getId(), current);
		assertTrue(!committed, "old project identity must not write featureTimeline");
		assertNull(asset.getFeatureTimeline());
		applier.shutdown();
	}

	@Test
	void staleGenerationCannotWriteFeatureTimeline() throws Exception {
		Path audio = Files.write(temp.resolve("token.wav"), new byte[]{1});
		AudioAsset asset = AudioAssetManager.getInstance().addFromPath(audio.toString());
		assertNotNull(asset);
		AudioFeatureTimeline feature = new AudioFeatureTimeline(
			1.0, java.util.List.of(), java.util.List.of(), java.util.List.of(), null, 120f, null);
		ProjectSessionState.get().markNewProject("proj-token");
		TimelineDenseFeatureApplier applier = new TimelineDenseFeatureApplier();
		long stale = applier.currentAnalysisGenerationForTests();
		applier.invalidateAsset(asset.getId());
		assertTrue(applier.currentAnalysisGenerationForTests() > stale);
		assertTrue(!applier.commitAnalyzedIfCurrent(asset, feature, "proj-token", asset.getId(), stale));
		assertNull(asset.getFeatureTimeline());
		long fresh = applier.currentAnalysisGenerationForTests();
		assertTrue(applier.commitAnalyzedIfCurrent(asset, feature, "proj-token", asset.getId(), fresh));
		assertNotNull(asset.getFeatureTimeline());
		applier.shutdown();
	}

	@Test
	void staleAnalysisCannotOverrideNewAnalysis() throws Exception {
		Path audio = Files.write(temp.resolve("gen.wav"), new byte[]{1});
		AudioAsset asset = AudioAssetManager.getInstance().addFromPath(audio.toString());
		assertNotNull(asset);
		AudioFeatureTimeline feature = new AudioFeatureTimeline(
			1.0, java.util.List.of(), java.util.List.of(), java.util.List.of(), null, 120f, null);

		Timeline timeline = Timeline.createDefault();
		TimelineAudioBindingSupport.bindMainAudio(timeline, asset, audio.toString(), "c1", false);
		ProjectSessionState.get().markNewProject("proj-gen");

		TimelineDenseFeatureApplier applier = new TimelineDenseFeatureApplier();
		long staleGen = applier.currentAnalysisGenerationForTests();
		applier.enqueuePendingForTests(asset, feature, "proj-gen", staleGen);
		applier.invalidateAsset(asset.getId()); // bumps generation past staleGen
		assertTrue(applier.currentAnalysisGenerationForTests() > staleGen);

		BeatBlockContext context = BeatBlockContext.builder().timeline(timeline).build();
		applier.applyPendingUpdates(context, timeline);
		// Stale payload was removed by invalidateAsset; nothing left to apply.
		applier.shutdown();
	}
}
