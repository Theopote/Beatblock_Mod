package com.beatblock.timeline;

import com.beatblock.timeline.command.CommandManager;
import com.beatblock.timeline.command.track.CreateAnimationTrackCommand;
import com.beatblock.timeline.command.track.DeleteTrackCommand;
import com.beatblock.timeline.command.track.SetTrackFlagsCommand;
import com.beatblock.timeline.project.TimelineAnimationPersistence;
import com.beatblock.timeline.rendering.TimelineTrackListState;
import com.beatblock.timeline.rendering.TimelineTrackMeta;
import com.beatblock.timeline.rendering.TrackDefinition;
import com.google.gson.JsonArray;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class Ee1DynamicAnimationTrackTest {

	private static TimelineAnimationEvent animEvent(String id, double time) {
		return new TimelineAnimationEvent(
			id, time, 1.0, "pulse", "stage-a", 1f,
			Map.of("eventOrigin", TimelineEventOrigin.MANUAL.name()));
	}

	@Test
	void twoDynamicTracksCompileIntoStageEvents() {
		Timeline timeline = Timeline.createDefault();
		CommandManager commands = new CommandManager();
		commands.execute(new CreateAnimationTrackCommand(timeline));
		commands.execute(new CreateAnimationTrackCommand(timeline));
		List<Track> dynamic = DynamicAnimationTrackSupport.listTracks(timeline);
		assertEquals(2, dynamic.size());
		String trackA = dynamic.get(0).getId();
		String trackB = dynamic.get(1).getId();
		timeline.addAnimationEvent(trackA, animEvent("evt-a", 1.0));
		timeline.addAnimationEvent(trackB, animEvent("evt-b", 2.0));

		List<TimelineAnimationEvent> stage = timeline.getStageEvents();
		assertTrue(stage.stream().anyMatch(e -> "evt-a".equals(e.getEventId())));
		assertTrue(stage.stream().anyMatch(e -> "evt-b".equals(e.getEventId())));
		assertEquals(2, timeline.getBlockAnimationEvents().stream()
			.filter(e -> "evt-a".equals(e.getEventId()) || "evt-b".equals(e.getEventId()))
			.count());
	}

	@Test
	void disabledAndMutedTracksSkipStageCompile() {
		Timeline timeline = Timeline.createDefault();
		CommandManager commands = new CommandManager();
		commands.execute(new CreateAnimationTrackCommand(timeline));
		String trackId = DynamicAnimationTrackSupport.listTracks(timeline).getFirst().getId();
		timeline.addAnimationEvent(trackId, animEvent("skip-me", 1.0));

		commands.execute(new SetTrackFlagsCommand(
			timeline, trackId, new SetTrackFlagsCommand.Flags(true, true, false, false)));
		assertTrue(timeline.getStageEvents().stream().noneMatch(e -> "skip-me".equals(e.getEventId())));

		commands.execute(new SetTrackFlagsCommand(
			timeline, trackId, new SetTrackFlagsCommand.Flags(false, false, false, false)));
		assertTrue(timeline.getStageEvents().stream().noneMatch(e -> "skip-me".equals(e.getEventId())));

		commands.execute(new SetTrackFlagsCommand(
			timeline, trackId, new SetTrackFlagsCommand.Flags(true, false, false, false)));
		assertTrue(timeline.getStageEvents().stream().anyMatch(e -> "skip-me".equals(e.getEventId())));
	}

	@Test
	void soloDoesNotExcludeTracksFromStageCompile() {
		Timeline timeline = Timeline.createDefault();
		CommandManager commands = new CommandManager();
		commands.execute(new CreateAnimationTrackCommand(timeline));
		commands.execute(new CreateAnimationTrackCommand(timeline));
		List<Track> dynamic = DynamicAnimationTrackSupport.listTracks(timeline);
		timeline.addAnimationEvent(dynamic.get(0).getId(), animEvent("solo-a", 1.0));
		timeline.addAnimationEvent(dynamic.get(1).getId(), animEvent("solo-b", 2.0));
		commands.execute(new SetTrackFlagsCommand(
			timeline, dynamic.get(0).getId(),
			new SetTrackFlagsCommand.Flags(true, false, true, false)));

		assertEquals(2, timeline.getStageEvents().stream()
			.filter(e -> "solo-a".equals(e.getEventId()) || "solo-b".equals(e.getEventId()))
			.count());
	}

	@Test
	void emptyDynamicTrackRoundTripsPersistence() {
		Timeline original = Timeline.createDefault();
		new CommandManager().execute(new CreateAnimationTrackCommand(original));
		assertEquals(1, DynamicAnimationTrackSupport.listTracks(original).size());

		JsonArray json = TimelineAnimationPersistence.toJson(original);
		Timeline restored = Timeline.createDefault();
		TimelineAnimationPersistence.loadInto(restored, json);
		assertEquals(1, DynamicAnimationTrackSupport.listTracks(restored).size());
	}

	@Test
	void deleteTrackUndoRestoresClipsAndOrder() {
		Timeline timeline = Timeline.createDefault();
		CommandManager commands = new CommandManager();
		commands.execute(new CreateAnimationTrackCommand(timeline));
		String trackId = DynamicAnimationTrackSupport.listTracks(timeline).getFirst().getId();
		timeline.addAnimationEvent(trackId, animEvent("restore-me", 3.0));
		int indexBefore = TrackSnapshots.indexOfTrack(timeline, trackId);

		commands.execute(new DeleteTrackCommand(timeline, trackId));
		assertNull(timeline.getTrack(trackId));

		commands.undo();
		Track restored = timeline.getTrack(trackId);
		assertNotNull(restored);
		assertEquals(indexBefore, TrackSnapshots.indexOfTrack(timeline, trackId));
		assertEquals(1, timeline.getAnimationEvents(trackId).size());
		assertEquals("restore-me", timeline.getAnimationEvents(trackId).getFirst().getEventId());
	}

	@Test
	void documentBackedRowFlagsUseTrackNotRowIndex() {
		Timeline timeline = Timeline.createDefault();
		CommandManager commands = new CommandManager();
		commands.execute(new CreateAnimationTrackCommand(timeline));
		commands.execute(new CreateAnimationTrackCommand(timeline));
		List<TrackDefinition> defs = com.beatblock.timeline.rendering.TimelineTrackRowBindings
			.buildDynamicAnimationTrackDefinitions(timeline);
		TimelineTrackListState state = new TimelineTrackListState();
		AtomicReference<String> lastTrackId = new AtomicReference<>();
		state.setDocumentTrackFlagHandler((trackId, enabled, muted, soloed, locked) -> {
			lastTrackId.set(trackId);
			commands.execute(new SetTrackFlagsCommand(
				timeline, trackId, new SetTrackFlagsCommand.Flags(enabled, muted, soloed, locked)));
		});
		state.beginDocumentFrame(timeline, defs);
		int row0 = TimelineTrackMeta.ROW_DYNAMIC_ANIM_START;
		state.toggleMuted(row0);
		assertEquals(defs.get(0).getKey(), lastTrackId.get());
		assertTrue(timeline.getTrack(defs.get(0).getKey()).isMuted());
		assertFalse(timeline.getTrack(defs.get(1).getKey()).isMuted());
	}

	@Test
	void legacyDefaultProjectStillLoadsCoreAnimations() {
		Timeline timeline = Timeline.createDefault();
		timeline.addBlockAnimationEvent(animEvent("legacy-block", 1.0));
		timeline.addAutoAnimationEvent(animEvent("legacy-auto", 2.0));
		JsonArray json = TimelineAnimationPersistence.toJson(timeline);

		Timeline restored = Timeline.createDefault();
		TimelineAnimationPersistence.loadInto(restored, json);
		assertEquals(1, restored.getBlockAnimationEvents().size());
		assertEquals(1, restored.getAutoAnimationEvents().size());
	}

	@Test
	void cannotDeleteProtectedCoreTrack() {
		Timeline timeline = Timeline.createDefault();
		CommandManager commands = new CommandManager();
		commands.execute(new DeleteTrackCommand(timeline, Timeline.TRACK_ID_ANIMATION_BLOCK));
		assertNotNull(timeline.getTrack(Timeline.TRACK_ID_ANIMATION_BLOCK));
	}

	@Test
	void repeatedLoadDoesNotDuplicateDynamicTracks() {
		Timeline source = Timeline.createDefault();
		new CommandManager().execute(new CreateAnimationTrackCommand(source));
		JsonArray json = TimelineAnimationPersistence.toJson(source);

		Timeline target = Timeline.createDefault();
		TimelineAnimationPersistence.loadInto(target, json);
		TimelineAnimationPersistence.loadInto(target, json);
		assertEquals(1, DynamicAnimationTrackSupport.listTracks(target).size());
	}
}