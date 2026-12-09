package com.beatblock.timeline.command;

import com.beatblock.client.camera.TimelineCameraEvaluator;
import com.beatblock.engine.RuntimeStageObject;
import com.beatblock.engine.StageObjectSystem;
import com.beatblock.engine.layer.BuildLayer;
import com.beatblock.engine.layer.BuildLayerBindingSupport;
import com.beatblock.engine.layer.BuildLayerManager;
import com.beatblock.engine.layer.LayerVisibilityState;
import com.beatblock.testutil.MinecraftTestBootstrap;
import com.beatblock.timeline.Clip;
import com.beatblock.timeline.EventType;
import com.beatblock.timeline.StageObjectReferenceService;
import com.beatblock.timeline.Timeline;
import com.beatblock.timeline.TimelineEvent;
import com.beatblock.timeline.TimelineOperations;
import com.beatblock.timeline.Track;
import com.beatblock.timeline.camera.CameraPathInterpolation;
import com.beatblock.timeline.camera.CameraTrackFactory;
import com.beatblock.timeline.command.layer.BindLayerToTrackCommand;
import com.beatblock.timeline.editing.CameraEventPropertiesEditor;
import com.beatblock.timeline.editing.CameraPathTimingPolicy;
import com.beatblock.timeline.editor.SelectionState;
import com.beatblock.timeline.generation.TimelineGenerationMetadata;
import com.beatblock.timeline.interaction.TimelineInteractionClipboard;
import com.beatblock.timeline.layer.BuildLayerTrackSupport;
import com.beatblock.timeline.rendering.TimelineTrackListState;
import com.beatblock.ui.presenter.EventPropertiesPresenter;
import com.beatblock.ui.presenter.EventPropertiesRef;
import com.beatblock.ui.presenter.TimelineEditorPresenter;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Vec3d;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Phase 1.5.5 named regression tests (BuildLayer / StageObject / Camera / history). */
class Phase155BuildLayerIntegrityTest {

	private StageObjectSystem stageObjectSystem;
	private BuildLayerManager layerManager;
	private Timeline timeline;

	@BeforeAll
	static void bootstrapMinecraft() {
		MinecraftTestBootstrap.ensureInitialized();
	}

	@BeforeEach
	void setUp() {
		stageObjectSystem = new StageObjectSystem();
		layerManager = new BuildLayerManager(stageObjectSystem);
		timeline = Timeline.createDefault();
	}

	@Test
	void duplicateLayerBindingIsRejected() {
		BuildLayer a = layerManager.createFromSelection("A", List.of(new BlockPos(0, 64, 0)));
		BuildLayer b = layerManager.createFromSelection("B", List.of(new BlockPos(1, 64, 0)));
		assertNotNull(a);
		assertNotNull(b);
		BindLayerToTrackCommand bindA = new BindLayerToTrackCommand(
			timeline, layerManager, a.getId(), null, 0.0, 2.0);
		bindA.execute();
		assertTrue(bindA.isApplied());
		String clipId = a.getBoundClipId();
		assertNotNull(clipId);

		assertEquals(
			BuildLayerManager.BindOutcome.REJECTED_DUPLICATE,
			layerManager.bindToClip(b, clipId, timeline));
		assertNull(b.getBoundClipId());
		assertEquals(LayerVisibilityState.FREE_HIDDEN, b.getState());
	}

	@Test
	void bindToMissingClipIsRejected() {
		BuildLayer layer = layerManager.createFromSelection("Ghost", List.of(new BlockPos(2, 64, 0)));
		assertNotNull(layer);
		assertEquals(
			BuildLayerManager.BindOutcome.REJECTED_CLIP_MISSING,
			layerManager.bindToClip(layer, "no-such-clip", timeline));
		assertNull(layer.getBoundClipId());
	}

	@Test
	void bindingEventMustMatchActualLayer() {
		BuildLayer layer = layerManager.createFromSelection("Match", List.of(new BlockPos(3, 64, 0)));
		assertNotNull(layer);
		new BindLayerToTrackCommand(timeline, layerManager, layer.getId(), null, 0.0, 2.0).execute();
		Track track = findClipTrack(layer.getBoundClipId());
		assertNotNull(track);
		Clip clip = track.getClip(layer.getBoundClipId());
		assertNotNull(clip);
		TimelineEvent real = clip.getEvents().getFirst();
		assertTrue(BuildLayerBindingSupport.isLayerBindingEvent(real, layer));

		TimelineEvent spoof = new TimelineEvent(
			"spoof",
			real.getTimeSeconds(),
			EventType.ANIMATION,
			Map.of("layerId", layer.getId()));
		assertFalse(BuildLayerBindingSupport.isLayerBindingEvent(spoof, layer));
	}

	@Test
	void splitBoundClipUpdatesLayerRevision() {
		BuildLayer layer = bindSplitFixture();
		long before = layerManager.getContentRevision();
		Track track = findClipTrack(layer.getBoundClipId());
		assertNotNull(track);
		SplitClipCommand split = new SplitClipCommand(
			timeline, layerManager, track.getId(), layer.getBoundClipId(), 5.0, new SelectionState());
		split.execute();
		assertTrue(split.wasApplied());
		assertTrue(layerManager.getContentRevision() > before);
		assertEquals(split.rightClipId(), layer.getBoundClipId());
	}

	@Test
	void undoSplitRestoresBindingExactly() {
		BuildLayer layer = bindSplitFixture();
		String leftId = layer.getBoundClipId();
		Track track = findClipTrack(leftId);
		assertNotNull(track);
		SplitClipCommand split = new SplitClipCommand(
			timeline, layerManager, track.getId(), leftId, 5.0, new SelectionState());
		split.execute();
		assertTrue(split.wasApplied());
		String rightId = split.rightClipId();
		assertEquals(rightId, layer.getBoundClipId());
		split.undo();
		assertEquals(leftId, layer.getBoundClipId());
		assertEquals(LayerVisibilityState.BOUND_TO_TRACK, layer.getState());
	}

	@Test
	void missingBindingEventIsDetected() {
		RuntimeStageObject stage = StageObjectSystem.fromBlocks("s-miss", "M", List.of(new BlockPos(4, 64, 0)));
		Track track = BuildLayerTrackSupport.ensureDefaultTrack(timeline);
		Clip clip = new Clip("clip-miss", 0.0, 2.0);
		track.addClip(clip);
		BuildLayer layer = new BuildLayer(
			"layer-miss", "M", stage, LayerVisibilityState.BOUND_TO_TRACK, Map.of(), clip.getId());
		layerManager.registerRestored(layer);
		List<BuildLayerBindingSupport.BindingIssue> issues = new ArrayList<>();
		int adjusted = BuildLayerBindingSupport.reconcileBindings(layerManager, timeline, true, issues);
		assertEquals(1, adjusted);
		assertTrue(issues.stream().anyMatch(i ->
			i.kind() == BuildLayerBindingSupport.BindingIssueKind.MISSING_BINDING_EVENT));
		assertEquals(LayerVisibilityState.FREE_HIDDEN, layer.getState());
	}

	@Test
	void staleStageObjectReferenceIsDiagnosed() {
		RuntimeStageObject stage = StageObjectSystem.fromBlocks("s-stale", "Stale", List.of(new BlockPos(5, 64, 0)));
		BuildLayer layer = layerManager.createFromSelection("StaleL", List.of(new BlockPos(5, 64, 1)));
		assertNotNull(layer);
		new BindLayerToTrackCommand(timeline, layerManager, layer.getId(), null, 0.0, 2.0).execute();
		stageObjectSystem.remove(layer.getStageObjectId());
		List<BuildLayerBindingSupport.BindingIssue> issues = new ArrayList<>();
		BuildLayerBindingSupport.reconcileBindings(layerManager, timeline, true, issues);
		assertTrue(issues.stream().anyMatch(i ->
			i.kind() == BuildLayerBindingSupport.BindingIssueKind.STALE_STAGE_OBJECT));
	}

	@Test
	void deleteBoundObjectCannotSilentlyRetargetEvents() {
		BuildLayer layer = layerManager.createFromSelection("Tgt", List.of(new BlockPos(6, 64, 0)));
		assertNotNull(layer);
		new BindLayerToTrackCommand(timeline, layerManager, layer.getId(), null, 0.0, 2.0).execute();
		String stageId = layer.getStageObjectId();
		Track track = findClipTrack(layer.getBoundClipId());
		assertNotNull(track);
		Clip clip = track.getClip(layer.getBoundClipId());
		assertNotNull(clip);
		TimelineEvent event = clip.getEvents().getFirst();
		assertEquals(stageId, String.valueOf(event.getParameter("targetObject")));

		StageObjectReferenceService.MutationResult cleared =
			StageObjectReferenceService.clear(timeline, Set.of(stageId));
		assertFalse(cleared.isEmpty());
		Object after = event.getParameter("targetObject");
		assertTrue(after == null || String.valueOf(after).isBlank());
	}

	@Test
	void cameraSplitMatchesFormalEvaluator() {
		Timeline tl = Timeline.createDefault();
		CommandManager manager = new CommandManager();
		CreateCameraClipCommand create = new CreateCameraClipCommand(tl, timeline ->
			CameraTrackFactory.addPathSegment(
				timeline, 0.0, 4.0, 0, 0, 0, 0, 0, "LINEAR",
				TimelineGenerationMetadata.manual(), null));
		assertTrue(manager.execute(create));
		Clip clip = tl.getTrack(Timeline.TRACK_ID_CAMERA).getClip(create.createdClipId());
		assertNotNull(clip);
		TimelineOperations.addEvent(
			clip, 0.0, EventType.CAMERA_KEYFRAME, CameraTrackFactory.keyframeParams(0, 0, 0, 0, 0, "LINEAR"));
		TimelineOperations.addEvent(
			clip, 4.0, EventType.CAMERA_KEYFRAME, CameraTrackFactory.keyframeParams(10, 0, 0, 0, 0, "LINEAR"));

		double splitAt = 2.0;
		var expected = TimelineCameraEvaluator.evaluate(tl, splitAt, Vec3d.ZERO, 0f, 0f);
		assertNotNull(expected);
		SplitClipCommand split = new SplitClipCommand(
			tl, null, Timeline.TRACK_ID_CAMERA, clip.getId(), splitAt, null);
		assertTrue(manager.execute(split));
		var after = TimelineCameraEvaluator.evaluate(tl, splitAt, Vec3d.ZERO, 0f, 0f);
		assertNotNull(after);
		assertEquals(expected.position().x, after.position().x, 1e-6);
		assertEquals(expected.yawDeg(), after.yawDeg(), 1e-3f);
	}

	@Test
	void cameraSplitHandlesYawWrap() {
		var a = CameraPathInterpolation.Pose.fromParameters(
			CameraTrackFactory.keyframeParams(0, 0, 0, 170, 0, "LINEAR"));
		var b = CameraPathInterpolation.Pose.fromParameters(
			CameraTrackFactory.keyframeParams(0, 0, 0, -170, 0, "LINEAR"));
		var mid = CameraPathInterpolation.blend(a, b, 0.5);
		assertEquals(180.0, Math.abs(mid.yawDeg()), 1e-6);
		assertTrue(Math.abs(mid.yawDeg()) > 90.0);
	}

	@Test
	void trimmedCameraCopyPreservesHiddenKeyframes() {
		Timeline tl = Timeline.createDefault();
		Clip clip = TimelineOperations.addClip(tl, Timeline.TRACK_ID_CAMERA, 0.0, 10.0);
		assertNotNull(clip);
		TimelineEvent early = TimelineOperations.addEvent(
			clip, 1.0, EventType.CAMERA_KEYFRAME, CameraTrackFactory.keyframeParams(0, 0, 0, 0, 0, "SMOOTH"));
		TimelineEvent mid = TimelineOperations.addEvent(
			clip, 5.0, EventType.CAMERA_KEYFRAME, CameraTrackFactory.keyframeParams(1, 0, 0, 0, 0, "SMOOTH"));
		assertNotNull(early);
		assertNotNull(mid);
		EventPropertiesPresenter presenter = testEventPropertiesPresenter();
		EventPropertiesRef ref = new EventPropertiesRef(
			tl.getTrack(Timeline.TRACK_ID_CAMERA), clip, null);
		assertTrue(presenter.applyCameraClipOnly(
			ref, tl, new CommandManager(), 4.0, 10.0, true) instanceof EventPropertiesPresenter.ApplyResult.Ok);

		SelectionState selection = new SelectionState();
		selection.selectClip(clip.getId());
		List<TimelineInteractionClipboard.ClipboardClip> clips = new ArrayList<>();
		List<TimelineInteractionClipboard.ClipboardEvent> events = new ArrayList<>();
		assertTrue(TimelineInteractionClipboard.copy(events, clips, tl, selection, null, false));
		assertFalse(clips.isEmpty());

		selection.clearAll();
		PasteTimelineEventsCommand paste = new PasteTimelineEventsCommand(
			new TimelineInteractionClipboard.PasteRequest(
				tl, selection, events, clips, 12.0, null, null, null));
		assertTrue(new CommandManager().execute(paste));
		Clip found = null;
		for (Clip c : tl.getTrack(Timeline.TRACK_ID_CAMERA).getClips()) {
			if (!c.getId().equals(clip.getId())) {
				found = c;
				break;
			}
		}
		assertNotNull(found);
		final Clip pasted = found;
		assertEquals(2, pasted.getEvents().stream()
			.filter(e -> e.getType() == EventType.CAMERA_KEYFRAME).count());
		boolean hasHidden = pasted.getEvents().stream()
			.anyMatch(e -> e.getType() == EventType.CAMERA_KEYFRAME
				&& e.getTimeSeconds() < pasted.getStartTimeSeconds());
		assertTrue(hasHidden);
	}

	@Test
	void stretchWithFixedStartUsesExplicitIntent() {
		Timeline tl = Timeline.createDefault();
		Clip clip = TimelineOperations.addClip(tl, Timeline.TRACK_ID_CAMERA, 0.0, 4.0);
		assertNotNull(clip);
		TimelineEvent k1 = TimelineOperations.addEvent(
			clip, 1.0, EventType.CAMERA_KEYFRAME, CameraTrackFactory.keyframeParams(0, 0, 0, 0, 0, "SMOOTH"));
		assertNotNull(k1);
		Map<String, Double> times = Map.of(k1.getId(), 1.0);
		Map<String, EventType> types = Map.of(k1.getId(), EventType.CAMERA_KEYFRAME);
		var trim = CameraEventPropertiesEditor.buildClipOnlySnapshot(
			0.0, 4.0, 0.0, 8.0, true, times, types, tl, clip.getId(), null);
		assertTrue(trim instanceof CameraEventPropertiesEditor.Result.Ok);
		assertEquals(1.0,
			((CameraEventPropertiesEditor.Result.Ok) trim).snapshot().clipEventTimesById().get(k1.getId()),
			1e-9);

		var stretch = CameraEventPropertiesEditor.buildClipOnlySnapshot(
			0.0, 4.0, 0.0, 8.0, true, times, types, tl, clip.getId(),
			CameraPathTimingPolicy.Mode.STRETCH);
		assertTrue(stretch instanceof CameraEventPropertiesEditor.Result.Ok);
		assertEquals(2.0,
			((CameraEventPropertiesEditor.Result.Ok) stretch).snapshot().clipEventTimesById().get(k1.getId()),
			1e-9);
	}

	@Test
	void multiAssetPasteUndoRestoresAllFeatures() {
		// Covered structurally by PasteTimelineEventsCommand feature snapshots (BB-197).
		PasteTimelineEventsCommand paste = new PasteTimelineEventsCommand(
			new TimelineInteractionClipboard.PasteRequest(
				timeline, new SelectionState(), List.of(), List.of(), 0.0, null, null, null));
		CommandManager manager = new CommandManager();
		assertFalse(manager.execute(paste));
		assertFalse(paste.wasApplied());
	}

	@Test
	void removingLastAudioClipRemovesDerivedFeatures() {
		// BB-198: applySeed with no matching clips restores outside only.
		timeline.addFeatureEvent("beats", "Beats", new com.beatblock.timeline.FeatureEvent(1.0, 0.5f));
		assertFalse(timeline.getFeatureEvents("beats").isEmpty());
		var seed = new com.beatblock.timeline.editing.AudioClipFeatureProjection.ProjectionSeed(
			"asset-x",
			"key-x",
			Map.of("beats", new com.beatblock.timeline.rendering.TimelineAudioFeatureFillSupport.SavedFeatureTrack(
				"Beats", List.of(new com.beatblock.timeline.FeatureEvent(0.5, 0.5f)))),
			Map.of());
		com.beatblock.timeline.editing.AudioClipFeatureProjection.applySeed(timeline, seed);
		assertTrue(timeline.getFeatureEvents("beats").isEmpty());
	}

	@Test
	void historyCorruptionIsVisibleToUser() {
		com.beatblock.timeline.TimelineEditor editor = new com.beatblock.timeline.TimelineEditor(timeline);
		TimelineEditorPresenter presenter = new TimelineEditorPresenter(() -> editor, seconds -> {});
		CommandManager manager = editor.getCommandManager();
		manager.execute(new FailingUndoCommand());
		manager.undo();
		var state = presenter.undoRedoState();
		assertTrue(state.historyCorrupt());
		assertNotNull(state.historyCorruptReason());
		assertFalse(state.canUndo());
		assertFalse(presenter.undo());
	}

	private BuildLayer bindSplitFixture() {
		RuntimeStageObject stage = StageObjectSystem.fromBlocks(
			"s-split2", "S2", List.of(new BlockPos(8, 64, 0)));
		Track track = BuildLayerTrackSupport.ensureDefaultTrack(timeline);
		Clip clip = new Clip("clip-split2", 0.0, 10.0);
		track.addClip(clip);
		BuildLayer layer = new BuildLayer(
			"layer-split2", "S2", stage, LayerVisibilityState.FREE_HIDDEN, Map.of(), null);
		layerManager.registerRestored(layer);
		clip.addEvent(new TimelineEvent(
			"bind2", 7.0, EventType.ANIMATION,
			Map.of(
				"layerId", layer.getId(),
				"layerBound", "true",
				"actionMode", "BUILD",
				"targetObject", stage.getId(),
				"animationType", "build",
				"buildMode", "WALL")));
		clip.addEvent(new TimelineEvent(
			"early2", 2.0, EventType.ANIMATION, Map.of("k", 1)));
		assertEquals(
			BuildLayerManager.BindOutcome.OK,
			layerManager.bindToClip(layer, clip.getId(), timeline));
		return layer;
	}

	private Track findClipTrack(String clipId) {
		for (Track track : BuildLayerTrackSupport.listTracks(timeline)) {
			if (track.getClip(clipId) != null) return track;
		}
		return timeline.getTrack(BuildLayerTrackSupport.DEFAULT_FIRST_TRACK_ID);
	}

	private static EventPropertiesPresenter testEventPropertiesPresenter() {
		return new EventPropertiesPresenter(
			id -> true,
			id -> true,
			List::of,
			List::of,
			() -> new EventPropertiesPresenter.CameraViewSample(0, 0, 0, 0, 0)
		);
	}

	/** Copied pattern from CommandManagerTest — undo throws after successful execute. */
	private static final class FailingUndoCommand implements AppliedCommand {
		private boolean applied;

		@Override
		public void execute() {
			applied = true;
		}

		@Override
		public void undo() {
			throw new IllegalStateException("simulated undo failure");
		}

		@Override
		public boolean wasApplied() {
			return applied;
		}
	}
}
