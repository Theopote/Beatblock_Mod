package com.beatblock.timeline.command;

import com.beatblock.timeline.editor.SelectionState;
import com.beatblock.timeline.interaction.TimelineInteractionClipboard;
import com.beatblock.timeline.interaction.TimelineInteractionClipboard.ClipboardClip;
import com.beatblock.timeline.interaction.TimelineInteractionClipboard.ClipboardEvent;
import com.beatblock.timeline.interaction.TimelineInteractionClipboard.PasteRequest;
import com.beatblock.timeline.rendering.TimelineTrackListState;
import com.beatblock.timeline.Timeline;

import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;

/**
 * Duplicates the current selection (discrete events and/or full clips) just after the selection span.
 * Does not mutate the user clipboard buffer.
 */
public final class DuplicateTimelineEventsCommand implements AppliedCommand {

	private static final double MIN_OFFSET_SECONDS = 0.25;

	private final PasteTimelineEventsCommand pasteCommand;
	private boolean applied;

	public DuplicateTimelineEventsCommand(
		@NonNull Timeline timeline,
		@NonNull SelectionState selectionState,
		@Nullable TimelineTrackListState trackListState
	) {
		List<ClipboardEvent> events = new ArrayList<>();
		List<ClipboardClip> clips = new ArrayList<>();
		boolean copied = TimelineInteractionClipboard.copy(
			events, clips, timeline, selectionState, trackListState, true);
		double anchor = copied
			? TimelineInteractionClipboard.resolveAnchorAfterSelection(events, clips, MIN_OFFSET_SECONDS)
			: 0.0;
		this.pasteCommand = new PasteTimelineEventsCommand(new PasteRequest(
			timeline,
			selectionState,
			copied ? events : List.of(),
			copied ? clips : List.of(),
			anchor,
			null,
			null,
			trackListState
		));
	}

	public static boolean canDuplicate(
		@NonNull Timeline timeline,
		@NonNull SelectionState selectionState,
		@Nullable TimelineTrackListState trackListState
	) {
		if (TimelineInteractionClipboard.selectionHasUnsafeBoundBuildClip(
			timeline, selectionState, trackListState, true)) {
			return false;
		}
		List<ClipboardEvent> events = new ArrayList<>();
		List<ClipboardClip> clips = new ArrayList<>();
		boolean copied = TimelineInteractionClipboard.copy(
			events, clips, timeline, selectionState, trackListState, true);
		return copied && (!events.isEmpty() || !clips.isEmpty());
	}

	@Override
	public void execute() {
		if (applied) return;
		pasteCommand.execute();
		applied = pasteCommand.wasApplied();
	}

	@Override
	public void undo() {
		if (!applied) return;
		pasteCommand.undo();
		applied = false;
	}

	@Override
	public boolean wasApplied() {
		return applied;
	}
}
