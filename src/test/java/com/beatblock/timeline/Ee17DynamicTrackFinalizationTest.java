package com.beatblock.timeline;

import com.beatblock.timeline.command.CommandManager;
import com.beatblock.timeline.command.track.CreateAnimationTrackCommand;
import com.beatblock.timeline.command.track.DeleteTrackCommand;
import com.beatblock.timeline.command.track.ReorderTracksCommand;
import com.beatblock.timeline.command.track.SetTrackFlagsCommand;
import com.beatblock.timeline.rendering.TimelineTrackListState;
import com.beatblock.timeline.rendering.TimelineTrackMeta;
import com.beatblock.timeline.rendering.TrackDefinition;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class Ee17DynamicTrackFinalizationTest {

	@Test
	void reorderRejectsDuplicateIdsWithoutMutatingTracks() {
		Timeline timeline = Timeline.createDefault();
		CommandManager commands = new CommandManager();
		var create = new CreateAnimationTrackCommand(timeline);
		commands.execute(create);
		String a = create.getCreatedTrackId();
		commands.execute(new CreateAnimationTrackCommand(timeline));
		String b = timeline.getTracks().stream()
			.map(Track::getId)
			.filter(id -> !id.equals(a))
			.filter(DynamicAnimationTrackSupport::isDynamicAnimationTrackId)
			.findFirst()
			.orElseThrow();
		List<String> before = timeline.getTracks().stream().map(Track::getId).toList();
		int undoBefore = commands.undoCount();

		assertFalse(commands.execute(new ReorderTracksCommand(timeline, List.of(a, a, b))));
		assertEquals(before, timeline.getTracks().stream().map(Track::getId).toList());
		assertEquals(undoBefore, commands.undoCount());
	}

	@Test
	void reorderRejectsUnknownId() {
		Timeline timeline = Timeline.createDefault();
		CommandManager commands = new CommandManager();
		String a = createOne(commands, timeline);
		List<String> before = timeline.getTracks().stream().map(Track::getId).toList();
		assertFalse(commands.execute(new ReorderTracksCommand(timeline, List.of(a, "animation_dyn_unknown"))));
		assertEquals(before, timeline.getTracks().stream().map(Track::getId).toList());
	}

	@Test
	void reorderUndoRedoRestoresOrder() {
		Timeline timeline = Timeline.createDefault();
		CommandManager commands = new CommandManager();
		String a = createOne(commands, timeline);
		String b = createOne(commands, timeline);
		List<String> original = timeline.getTracks().stream().map(Track::getId).toList();
		assertTrue(commands.execute(new ReorderTracksCommand(timeline, List.of(b, a))));
		commands.undo();
		assertEquals(original, timeline.getTracks().stream().map(Track::getId).toList());
		commands.redo();
		List<String> firstIds = timeline.getTracks().stream().map(Track::getId).toList();
		int bIndex = firstIds.indexOf(b);
		int aIndex = firstIds.indexOf(a);
		assertTrue(bIndex >= 0 && aIndex > bIndex);
	}

	@Test
	void createNoopWhenTrackAlreadyPresentDoesNotPolluteUndo() {
		Timeline timeline = Timeline.createDefault();
		CommandManager commands = new CommandManager();
		CreateAnimationTrackCommand create = new CreateAnimationTrackCommand(timeline);
		assertTrue(commands.execute(create));
		int afterFirst = commands.undoCount();
		assertFalse(commands.execute(create));
		assertEquals(afterFirst, commands.undoCount());
	}

	@Test
	void deleteNoopWhenTrackMissingDoesNotPolluteUndo() {
		Timeline timeline = Timeline.createDefault();
		CommandManager commands = new CommandManager();
		String id = createOne(commands, timeline);
		assertTrue(commands.execute(new DeleteTrackCommand(timeline, id)));
		int afterDelete = commands.undoCount();
		assertFalse(commands.execute(new DeleteTrackCommand(timeline, id)));
		assertEquals(afterDelete, commands.undoCount());
	}

	@Test
	void renameEditingCommitsOnlyWhenTrackIdStillAtRow() {
		Timeline timeline = Timeline.createDefault();
		CommandManager commands = new CommandManager();
		String idA = createOne(commands, timeline);
		String idB = createOne(commands, timeline);
		Track trackA = timeline.getTrack(idA);
		assertNotNull(trackA);
		trackA.setName("Track A");
		timeline.getTrack(idB).setName("Track B");

		TimelineTrackListState state = new TimelineTrackListState();
		List<TrackDefinition> orderAb = List.of(
			def(idA, "Track A"),
			def(idB, "Track B"));
		state.beginDocumentFrame(timeline, orderAb);
		int row0 = TimelineTrackMeta.ROW_DYNAMIC_ANIM_START;
		state.startEditing(row0);
		state.getRenameBuffer().set("Hijacked");

		List<TrackDefinition> orderBa = List.of(def(idB, "Track B"), def(idA, "Track A"));
		state.beginDocumentFrame(timeline, orderBa);

		AtomicReference<String> renamed = new AtomicReference<>();
		state.setDocumentTrackRenameHandler((trackId, name) -> renamed.set(trackId + "->" + name));
		state.finishEditing(true);
		assertNull(renamed.get());
	}

	@Test
	void dynamicSoloIncludedInHasAnySolo() {
		Timeline timeline = Timeline.createDefault();
		CommandManager commands = new CommandManager();
		String id = createOne(commands, timeline);
		commands.execute(new SetTrackFlagsCommand(
			timeline, id, new SetTrackFlagsCommand.Flags(true, false, true, false)));

		TimelineTrackListState state = new TimelineTrackListState();
		state.beginDocumentFrame(timeline, List.of(def(id, "Animation 1")));
		assertTrue(state.hasAnySolo());
	}

	private static String createOne(CommandManager commands, Timeline timeline) {
		CreateAnimationTrackCommand cmd = new CreateAnimationTrackCommand(timeline);
		assertTrue(commands.execute(cmd));
		return cmd.getCreatedTrackId();
	}

	private static TrackDefinition def(String id, String name) {
		return new TrackDefinition(id, name, TrackDefinition.VisualType.ANIMATION_CLIP, TrackDefinition.GROUP_NONE, 0);
	}
}