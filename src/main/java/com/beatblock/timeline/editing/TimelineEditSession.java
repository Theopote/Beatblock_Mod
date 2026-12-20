package com.beatblock.timeline.editing;

import com.beatblock.timeline.Clip;
import com.beatblock.timeline.Timeline;
import com.beatblock.timeline.Track;
import com.beatblock.timeline.command.CommandManager;
import com.beatblock.timeline.command.CutTimelineEventsCommand;
import com.beatblock.timeline.command.DeleteSelectedTimelineEntriesCommand;
import com.beatblock.timeline.command.DuplicateTimelineEventsCommand;
import com.beatblock.timeline.command.PasteTimelineEventsCommand;
import com.beatblock.timeline.command.SplitClipCommand;
import com.beatblock.timeline.editor.SelectionState;
import com.beatblock.timeline.interaction.TimelineInteraction;
import com.beatblock.timeline.interaction.TimelineInteractionClipboard;
import com.beatblock.timeline.interaction.TimelineInteractionDeleteSupport;
import com.beatblock.timeline.interaction.TimelineInteractiveTrackSlots;
import com.beatblock.timeline.rendering.TimelineTrackListState;

import org.jspecify.annotations.Nullable;

import java.util.function.DoubleSupplier;

/**
 * 时间线编辑会话：集中管理选区、剪贴板和可撤销编辑命令。
 * 文档、视图与播放状态不属于本会话。
 */
public final class TimelineEditSession {

	private final Timeline timeline;
	private final SelectionState selection;
	private final TimelineTrackListState trackListState;
	private final TimelineInteraction interaction;
	private final CommandManager commands;
	private final DoubleSupplier playheadSeconds;

	public TimelineEditSession(
		Timeline timeline,
		SelectionState selection,
		TimelineTrackListState trackListState,
		TimelineInteraction interaction,
		CommandManager commands,
		DoubleSupplier playheadSeconds
	) {
		this.timeline = timeline;
		this.selection = selection;
		this.trackListState = trackListState;
		this.interaction = interaction;
		this.commands = commands;
		this.playheadSeconds = playheadSeconds;
	}

	public SelectionState selection() {
		return selection;
	}

	public CommandManager commands() {
		return commands;
	}

	public void clearHistory() {
		commands.clear();
	}

	/** Clear interaction clipboard buffer (project switch / New Project). */
	public void clearClipboard() {
		interaction.clipboardEvents().clear();
		interaction.clipboardClips().clear();
	}

	public boolean hasSelection() {
		return !selection.getSelectedEvents().isEmpty() || !selection.getSelectedClips().isEmpty();
	}

	public boolean hasClipboardContent() {
		return interaction.hasClipboardPayload();
	}

	public boolean canDelete() {
		return TimelineInteractionDeleteSupport.hasDeletableSelection(timeline, selection, trackListState);
	}

	public boolean canDuplicate() {
		return DuplicateTimelineEventsCommand.canDuplicate(timeline, selection, trackListState);
	}

	public boolean canSplitAtPlayhead() {
		return findSplittableClip(playheadSeconds.getAsDouble()) != null;
	}

	public boolean canSplitAt(double timeSeconds) {
		return findSplittableClip(timeSeconds) != null;
	}

	/**
	 * Brief refuse reason when split is unavailable at {@code timeSeconds} (EE-307).
	 * Prefers the current selection / context clip so Dolly and single-owned animation
	 * refusals surface even though {@link #canSplitAt} is false.
	 */
	public @Nullable String splitRefuseReason(double timeSeconds) {
		for (String clipId : selection.getSelectedClips()) {
			String reason = refuseForClip(clipId, timeSeconds);
			if (reason != null) {
				return reason;
			}
		}
		String contextClipId = interaction.contextClipIdForClipboard();
		if (contextClipId != null) {
			String reason = refuseForClip(contextClipId, timeSeconds);
			if (reason != null) {
				return reason;
			}
		}
		return null;
	}

	public @Nullable String splitRefuseReasonAtPlayhead() {
		return splitRefuseReason(playheadSeconds.getAsDouble());
	}

	public void copy() {
		TimelineInteractionClipboard.copy(
			interaction.clipboardEvents(),
			interaction.clipboardClips(),
			timeline,
			selection,
			trackListState,
			false);
	}

	public void cut() {
		if (!canDelete()) {
			return;
		}
		CutTimelineEventsCommand command = new CutTimelineEventsCommand(
			timeline, selection, trackListState,
			interaction.clipboardEvents(), interaction.clipboardClips());
		commands.execute(command);
	}

	public void pasteAtPlayhead() {
		pasteAt(playheadSeconds.getAsDouble());
	}

	public void pasteAt(double anchorTimeSeconds) {
		if (!hasClipboardContent()) {
			return;
		}
		PasteTimelineEventsCommand command = new PasteTimelineEventsCommand(
			new TimelineInteractionClipboard.PasteRequest(
				timeline,
				selection,
				interaction.clipboardEvents(),
				interaction.clipboardClips(),
				anchorTimeSeconds,
				interaction.contextTrackIdForClipboard(),
				interaction.contextClipIdForClipboard(),
				trackListState
			));
		commands.execute(command);
	}

	public void deleteSelection() {
		if (!canDelete()) {
			return;
		}
		DeleteSelectedTimelineEntriesCommand command = new DeleteSelectedTimelineEntriesCommand(
			timeline, selection, trackListState);
		commands.execute(command);
	}

	public boolean duplicateSelection() {
		if (!canDuplicate()) {
			return false;
		}
		DuplicateTimelineEventsCommand command =
			new DuplicateTimelineEventsCommand(timeline, selection, trackListState);
		return commands.execute(command);
	}

	public boolean splitAtPlayhead() {
		return splitAt(playheadSeconds.getAsDouble());
	}

	public boolean splitAt(double timeSeconds) {
		ClipRef ref = findSplittableClip(timeSeconds);
		if (ref == null) {
			return false;
		}
		SplitClipCommand command = new SplitClipCommand(
			timeline, ref.trackId(), ref.clipId(), timeSeconds, selection);
		return commands.execute(command);
	}

	private @Nullable String refuseForClip(String clipId, double timeSeconds) {
		ClipRef ref = findClipRef(clipId);
		if (ref == null) {
			return null;
		}
		if (TimelineInteractiveTrackSlots.isTrackLocked(timeline, trackListState, ref.trackId())) {
			return "track_locked";
		}
		String typed = SplitClipCommand.refuseReason(ref.clip(), timeSeconds, ref.trackId());
		return typed;
	}

	private @Nullable ClipRef findSplittableClip(double timeSeconds) {
		for (String clipId : selection.getSelectedClips()) {
			ClipRef ref = findClipRef(clipId);
			if (ref != null
				&& !TimelineInteractiveTrackSlots.isTrackLocked(timeline, trackListState, ref.trackId())
				&& SplitClipCommand.canSplit(ref.clip(), timeSeconds, ref.trackId())) {
				return ref;
			}
		}
		String contextClipId = interaction.contextClipIdForClipboard();
		if (contextClipId != null) {
			ClipRef ref = findClipRef(contextClipId);
			if (ref != null
				&& !TimelineInteractiveTrackSlots.isTrackLocked(timeline, trackListState, ref.trackId())
				&& SplitClipCommand.canSplit(ref.clip(), timeSeconds, ref.trackId())) {
				return ref;
			}
		}
		for (Track track : timeline.getTracks()) {
			if (TimelineInteractiveTrackSlots.isTrackLocked(timeline, trackListState, track.getId())) {
				continue;
			}
			for (Clip clip : track.getClips()) {
				if (SplitClipCommand.canSplit(clip, timeSeconds, track.getId())
					&& clip.containsTime(timeSeconds)) {
					return new ClipRef(track.getId(), clip.getId(), clip);
				}
			}
		}
		return null;
	}

	private @Nullable ClipRef findClipRef(String clipId) {
		if (clipId == null || clipId.isBlank()) return null;
		for (Track track : timeline.getTracks()) {
			Clip clip = track.getClip(clipId);
			if (clip != null) {
				return new ClipRef(track.getId(), clipId, clip);
			}
		}
		return null;
	}

	private record ClipRef(String trackId, String clipId, Clip clip) {}
}
