package com.beatblock.timeline.command;

import com.beatblock.engine.StageObjectSystem;
import com.beatblock.timeline.Timeline;
import com.beatblock.timeline.command.stageobject.DeleteStageObjectCommand;
import com.beatblock.ui.presenter.QuickStartTimelineSnapshot;
import net.minecraft.util.math.BlockPos;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;

class CommandDescriptionsTest {

	@Test
	void compositeCommandUsesCustomLabelWhenProvidedAndFallsBackWhenAbsent() {
		CompositeCommand labeled = new CompositeCommand(List.of(), "Bake STEP events");
		assertEquals("Bake STEP events", CommandDescriptions.describe(labeled));

		CompositeCommand unlabeled = new CompositeCommand(List.of());
		String fallback = CommandDescriptions.describe(unlabeled);
		assertFalse(fallback.isBlank());
		assertNotEquals("CompositeCommand", fallback);
	}

	@Test
	void auditedCommandsReturnLocalizedDescriptionsInsteadOfRawClassNames() {
		Timeline timeline = Timeline.createDefault();
		StageObjectSystem system = new StageObjectSystem();
		var stageObj = StageObjectSystem.fromBlocks("s1", "Stage 1", List.of(new BlockPos(0, 64, 0)));
		QuickStartTimelineSnapshot emptySnap = QuickStartTimelineSnapshot.capture(timeline);

		List<Command> commands = List.of(
			ApplyTimelineTracksCommand.alreadyApplied(timeline, emptySnap, emptySnap, new String[0], false),
			CreateStageObjectCommand.alreadyApplied(system, stageObj),
			new DeleteStageObjectCommand(system, timeline, "s1", false),
			new CopyEventsCommand(List.of()),
			new CutEventsCommand(timeline, Timeline.TRACK_ID_ANIMATION_BLOCK, List.of()),
			new PasteEventsCommand(timeline, Timeline.TRACK_ID_ANIMATION_BLOCK, 0.0)
		);

		for (Command cmd : commands) {
			String desc = CommandDescriptions.describe(cmd);
			assertFalse(desc.isBlank(), "Blank description for " + cmd.getClass().getSimpleName());
			assertNotEquals(cmd.getClass().getSimpleName(), desc,
				"Command fell back to raw class name: " + cmd.getClass().getSimpleName());
		}
	}
}
