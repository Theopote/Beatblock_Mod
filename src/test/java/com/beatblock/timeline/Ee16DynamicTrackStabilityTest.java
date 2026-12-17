package com.beatblock.timeline;

import com.beatblock.timeline.command.CommandManager;
import com.beatblock.timeline.command.track.CreateAnimationTrackCommand;
import com.beatblock.timeline.command.track.DeleteTrackCommand;
import com.beatblock.timeline.command.track.RenameTrackCommand;
import com.beatblock.timeline.command.track.ReorderTracksCommand;
import com.beatblock.timeline.project.TimelineAnimationPersistence;
import com.beatblock.timeline.rendering.TimelineFrameTrackSnapshot;
import com.google.gson.JsonArray;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class Ee16DynamicTrackStabilityTest {

	private static TimelineAnimationEvent event(String id, double t) {
		return new TimelineAnimationEvent(
			id, t, 1.0, "pulse", "stage", 1f,
			Map.of("eventOrigin", TimelineEventOrigin.MANUAL.name()));
	}

	private static String createDynamic(CommandManager commands, Timeline timeline) {
		var cmd = new CreateAnimationTrackCommand(timeline);
		assertTrue(commands.execute(cmd));
		assertNotNull(cmd.getCreatedTrackId());
		return cmd.getCreatedTrackId();
	}

	@Test
	void projectSwitchDoesNotLeaveOrphanDynamicTracks() {
		Timeline a = Timeline.createDefault();
		CommandManager commands = new CommandManager();
		String id1 = createDynamic(commands, a);
		createDynamic(commands, a);
		JsonArray jsonA = TimelineAnimationPersistence.toJson(a);

		Timeline b = Timeline.createDefault();
		String id3 = createDynamic(commands, b);
		b.addAnimationEvent(id3, event("only-b", 1.0));
		JsonArray jsonB = TimelineAnimationPersistence.toJson(b);

		TimelineAnimationPersistence.loadInto(a, jsonB);
		assertEquals(1, DynamicAnimationTrackSupport.listTracks(a).size());
		assertNull(a.getTrack(id1));

		TimelineAnimationPersistence.loadInto(a, jsonA);
		assertEquals(2, DynamicAnimationTrackSupport.listTracks(a).size());
		assertNotNull(a.getTrack(id1));
		assertNull(a.getTrack(id3));
	}

	@Test
	void tripleLoadSameProjectIsIdempotent() {
		Timeline timeline = Timeline.createDefault();
		CommandManager commands = new CommandManager();
		createDynamic(commands, timeline);
		createDynamic(commands, timeline);
		JsonArray json = TimelineAnimationPersistence.toJson(timeline);

		for (int i = 0; i < 3; i++) {
			TimelineAnimationPersistence.loadInto(timeline, json);
		}
		assertEquals(2, DynamicAnimationTrackSupport.listTracks(timeline).size());
		List<String> ids = DynamicAnimationTrackSupport.listTracks(timeline).stream()
			.map(Track::getId)
			.collect(Collectors.toList());
		assertEquals(ids.size(), ids.stream().distinct().count());
	}

	@Test
	void createUndoRedoUndoKeepsStableTrackId() {
		Timeline timeline = Timeline.createDefault();
		CommandManager commands = new CommandManager();
		CreateAnimationTrackCommand create = new CreateAnimationTrackCommand(timeline);
		assertTrue(commands.execute(create));
		String id = create.getCreatedTrackId();
		assertNotNull(id);

		commands.undo();
		assertNull(timeline.getTrack(id));

		commands.redo();
		assertNotNull(timeline.getTrack(id));
		assertEquals(id, create.getCreatedTrackId());

		commands.undo();
		assertNull(timeline.getTrack(id));
	}

	@Test
	void deleteUndoRedoUndoRestoresEvents() {
		Timeline timeline = Timeline.createDefault();
		CommandManager commands = new CommandManager();
		String trackId = createDynamic(commands, timeline);
		timeline.addAnimationEvent(trackId, event("evt-del", 2.0));

		commands.execute(new DeleteTrackCommand(timeline, trackId));
		assertNull(timeline.getTrack(trackId));

		commands.undo();
		assertEquals(1, timeline.getAnimationEvents(trackId).size());

		commands.redo();
		assertNull(timeline.getTrack(trackId));

		commands.undo();
		assertEquals("evt-del", timeline.getAnimationEvents(trackId).getFirst().getEventId());
	}

	@Test
	void renameSnapshotRefreshesDisplayName() {
		Timeline timeline = Timeline.createDefault();
		CommandManager commands = new CommandManager();
		String trackId = createDynamic(commands, timeline);
		var before = TimelineFrameTrackSnapshot.build(timeline, null);
		String oldLabel = before.dynamicAnimationTracks().getFirst().getDisplayName();

		commands.execute(new RenameTrackCommand(timeline, trackId, "Renamed Track"));
		var after = TimelineFrameTrackSnapshot.build(timeline, before);
		assertFalse(oldLabel.equals(after.dynamicAnimationTracks().getFirst().getDisplayName()));
		assertEquals("Renamed Track", after.dynamicAnimationTracks().getFirst().getDisplayName());

		commands.undo();
		var undone = TimelineFrameTrackSnapshot.build(timeline, after);
		assertEquals(oldLabel, undone.dynamicAnimationTracks().getFirst().getDisplayName());
	}

	@Test
	void partialReorderPreservesRelativeOrderOfOtherTracks() {
		Timeline timeline = Timeline.createDefault();
		CommandManager commands = new CommandManager();
		String d1 = createDynamic(commands, timeline);
		String d2 = createDynamic(commands, timeline);
		List<String> before = timeline.getTracks().stream().map(Track::getId).toList();

		commands.execute(new ReorderTracksCommand(timeline, List.of(d2, d1)));
		List<String> after = timeline.getTracks().stream().map(Track::getId).toList();

		List<String> beforeOthers = before.stream()
			.filter(id -> !id.equals(d1) && !id.equals(d2))
			.toList();
		List<String> afterOthers = after.stream()
			.filter(id -> !id.equals(d1) && !id.equals(d2))
			.toList();
		assertEquals(beforeOthers, afterOthers);

		commands.undo();
		assertEquals(before, timeline.getTracks().stream().map(Track::getId).toList());
	}

	@Test
	void createAtCapDoesNotPolluteUndoStack() {
		Timeline timeline = Timeline.createDefault();
		CommandManager commands = new CommandManager();
		for (int i = 0; i < DynamicAnimationTrackSupport.MAX_TRACKS; i++) {
			assertTrue(commands.execute(new CreateAnimationTrackCommand(timeline)));
		}
		int stackBefore = commands.undoCount();
		boolean applied = commands.execute(new CreateAnimationTrackCommand(timeline));
		assertFalse(applied);
		assertEquals(DynamicAnimationTrackSupport.MAX_TRACKS, DynamicAnimationTrackSupport.listTracks(timeline).size());
		assertEquals(stackBefore, commands.undoCount());
	}
}