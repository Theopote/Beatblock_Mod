package com.beatblock.timeline.command;

import com.beatblock.BeatBlock;
import com.beatblock.engine.layer.BuildLayerManager;
import com.beatblock.timeline.Timeline;
import com.beatblock.timeline.editor.SelectionState;
import com.beatblock.timeline.interaction.TimelineInteractionClipboard;
import com.beatblock.timeline.interaction.TimelineInteractionClipboard.ClipboardClip;
import com.beatblock.timeline.interaction.TimelineInteractionClipboard.ClipboardEvent;
import com.beatblock.timeline.rendering.TimelineTrackListState;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;

/**
 * Cut selection into the timeline clipboard, then delete it in one Undo step.
 * <p>
 * Copies discrete events and full selected clips (bounds + metadata), then deletes via
 * {@link DeleteSelectedTimelineEntriesCommand}. Refuses unsafe BUILD layer-bound clips
 * rather than silently dropping them (BB-169).
 */
public final class CutTimelineEventsCommand implements AppliedCommand {

	private final Timeline timeline;
	private final @Nullable BuildLayerManager layerManager;
	private final SelectionState selectionState;
	private final TimelineTrackListState trackListState;
	private final List<ClipboardEvent> eventBuffer;
	private final List<ClipboardClip> clipBuffer;
	private final DeleteSelectedTimelineEntriesCommand deleteCommand;

	private List<ClipboardEvent> previousEvents = List.of();
	private List<ClipboardClip> previousClips = List.of();
	private List<ClipboardEvent> cutEvents = List.of();
	private List<ClipboardClip> cutClips = List.of();
	private boolean executed;
	private boolean snapshotCaptured;

	public CutTimelineEventsCommand(
		@NonNull Timeline timeline,
		@NonNull SelectionState selectionState,
		@NonNull TimelineTrackListState trackListState,
		@NonNull List<ClipboardEvent> eventBuffer
	) {
		this(timeline, selectionState, trackListState, eventBuffer, new ArrayList<>());
	}

	public CutTimelineEventsCommand(
		@NonNull Timeline timeline,
		@NonNull SelectionState selectionState,
		@NonNull TimelineTrackListState trackListState,
		@NonNull List<ClipboardEvent> eventBuffer,
		@NonNull List<ClipboardClip> clipBuffer
	) {
		this(timeline, currentLayerManager(), selectionState, trackListState, eventBuffer, clipBuffer);
	}

	public CutTimelineEventsCommand(
		@NonNull Timeline timeline,
		@Nullable BuildLayerManager layerManager,
		@NonNull SelectionState selectionState,
		@NonNull TimelineTrackListState trackListState,
		@NonNull List<ClipboardEvent> eventBuffer
	) {
		this(timeline, layerManager, selectionState, trackListState, eventBuffer, new ArrayList<>());
	}

	public CutTimelineEventsCommand(
		@NonNull Timeline timeline,
		@Nullable BuildLayerManager layerManager,
		@NonNull SelectionState selectionState,
		@NonNull TimelineTrackListState trackListState,
		@NonNull List<ClipboardEvent> eventBuffer,
		@NonNull List<ClipboardClip> clipBuffer
	) {
		this.timeline = timeline;
		this.layerManager = layerManager;
		this.selectionState = selectionState;
		this.trackListState = trackListState;
		this.eventBuffer = eventBuffer;
		this.clipBuffer = clipBuffer;
		this.deleteCommand = new DeleteSelectedTimelineEntriesCommand(
			timeline, layerManager, selectionState, trackListState);
	}

	@Override
	public boolean wasApplied() {
		return executed;
	}

	@Override
	public void execute() {
		if (executed) {
			return;
		}
		if (snapshotCaptured) {
			restoreBuffers(cutEvents, cutClips);
			deleteCommand.execute();
			executed = deleteCommand.wasApplied();
			return;
		}

		if (TimelineInteractionClipboard.selectionHasUnsafeBoundBuildForCut(
			timeline, layerManager, selectionState, trackListState)) {
			return;
		}

		previousEvents = snapshotEvents(eventBuffer);
		previousClips = snapshotClips(clipBuffer);

		boolean copied = TimelineInteractionClipboard.copy(
			eventBuffer, clipBuffer, timeline, selectionState, trackListState, true);
		if (!copied) {
			restoreBuffers(previousEvents, previousClips);
			return;
		}
		cutEvents = snapshotEvents(eventBuffer);
		cutClips = snapshotClips(clipBuffer);

		boolean hadPayload = !eventBuffer.isEmpty() || !clipBuffer.isEmpty()
			|| !selectionState.getSelectedClips().isEmpty();
		if (!hadPayload && selectionState.getSelectedEvents().isEmpty()) {
			return;
		}

		deleteCommand.execute();
		executed = deleteCommand.wasApplied();
		if (!executed) {
			restoreBuffers(previousEvents, previousClips);
			cutEvents = List.of();
			cutClips = List.of();
			return;
		}
		snapshotCaptured = true;
	}

	@Override
	public void undo() {
		if (!executed) {
			return;
		}
		deleteCommand.undo();
		restoreBuffers(previousEvents, previousClips);
		executed = false;
	}

	private void restoreBuffers(List<ClipboardEvent> events, List<ClipboardClip> clips) {
		eventBuffer.clear();
		eventBuffer.addAll(events);
		clipBuffer.clear();
		clipBuffer.addAll(clips);
	}

	private static List<ClipboardEvent> snapshotEvents(List<ClipboardEvent> buffer) {
		return buffer == null || buffer.isEmpty() ? List.of() : List.copyOf(buffer);
	}

	private static List<ClipboardClip> snapshotClips(List<ClipboardClip> buffer) {
		return buffer == null || buffer.isEmpty() ? List.of() : List.copyOf(buffer);
	}

	private static @Nullable BuildLayerManager currentLayerManager() {
		var ctx = BeatBlock.getContextOrNull();
		return ctx != null ? ctx.buildLayerManager() : null;
	}
}
