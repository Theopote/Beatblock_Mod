package com.beatblock.timeline.editing;

import com.beatblock.timeline.Clip;
import com.beatblock.timeline.Timeline;
import com.beatblock.timeline.TimelineEvent;
import com.beatblock.timeline.command.ApplyClipDragCommand;
import com.beatblock.timeline.command.Command;
import com.beatblock.timeline.command.CommandManager;
import com.beatblock.timeline.command.CompositeCommand;
import com.beatblock.timeline.command.MoveEventCommand;
import com.beatblock.timeline.interaction.EventMoveSnapshot;
import com.beatblock.timeline.command.UpdateAnimationEventCommand;
import com.beatblock.timeline.command.UpdateClipPropertiesCommand;

import com.beatblock.timeline.Track;

import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;

/**
 * 通过 CommandManager 提交事件 / 片段属性编辑，供 Panel 与 Interaction 共用。
 */
public final class TimelineEventEditActions {

	private TimelineEventEditActions() {}

	public static boolean execute(
		@Nullable Timeline timeline,
		@Nullable CommandManager commandManager,
		@Nullable String trackId,
		@Nullable String clipId,
		@Nullable String eventId,
		AnimationEventSnapshot before,
		AnimationEventSnapshot after
	) {
		if (timeline == null || commandManager == null || trackId == null || clipId == null) {
			return false;
		}
		if (eventId == null || eventId.isBlank()) {
			return false;
		}
		Track track = timeline.getTrack(trackId);
		Clip clip = track != null ? track.getClip(clipId) : null;
			if (clip == null || clip.getEvent(eventId) == null) {
				return false;
			}
			// Honor AppliedCommand.wasApplied() — refused / no-op must not look like success (BB-353).
			return commandManager.execute(new UpdateAnimationEventCommand(
				timeline, trackId, clipId, eventId, before, after
			));
		}

	public static boolean execute(
		@Nullable Timeline timeline,
		@Nullable CommandManager commandManager,
		@Nullable String trackId,
		@Nullable Clip clip,
		@Nullable TimelineEvent event,
		AnimationEventSnapshot before,
		AnimationEventSnapshot after
	) {
		if (clip == null || event == null) {
			return false;
		}
		return execute(timeline, commandManager, trackId, clip.getId(), event.getId(), before, after);
	}

	/**
	 * Clip-only edit (no event required): timing, shifted child event times, timeline metadata.
	 */
	public static boolean executeClipOnly(
		@Nullable Timeline timeline,
		@Nullable CommandManager commandManager,
		@Nullable String trackId,
		@Nullable String clipId,
		AnimationEventSnapshot before,
		AnimationEventSnapshot after
	) {
		if (timeline == null || commandManager == null || trackId == null || clipId == null) {
			return false;
		}
		if (before == null || after == null) {
			return false;
		}
		Track track = timeline.getTrack(trackId);
		if (track == null || track.getClip(clipId) == null) {
			return false;
		}
		commandManager.execute(new UpdateClipPropertiesCommand(
			timeline, trackId, clipId, before, after
		));
		return true;
	}

	public static boolean executeClipOnly(
		@Nullable Timeline timeline,
		@Nullable CommandManager commandManager,
		@Nullable String trackId,
		@Nullable Clip clip,
		AnimationEventSnapshot before,
		AnimationEventSnapshot after
	) {
		if (clip == null) {
			return false;
		}
		return executeClipOnly(timeline, commandManager, trackId, clip.getId(), before, after);
	}

	public static boolean commitEventMoves(
		Timeline timeline,
		CommandManager commandManager,
		List<EventMoveSnapshot> moves
	) {
		if (timeline == null || commandManager == null || moves == null || moves.isEmpty()) {
			return false;
		}
		List<Command> commands = new ArrayList<>();
		for (EventMoveSnapshot move : moves) {
			if (move == null || Math.abs(move.oldTimeSeconds() - move.newTimeSeconds()) < 1e-9) {
				continue;
			}
			commands.add(new MoveEventCommand(
				timeline,
				move.trackId(),
				move.clipId(),
				move.eventId(),
				move.oldTimeSeconds(),
				move.newTimeSeconds()
			));
		}
		if (commands.isEmpty()) {
			return false;
		}
		if (commands.size() == 1) {
			commandManager.execute(commands.getFirst());
		} else {
			commandManager.execute(new CompositeCommand(commands));
		}
		return true;
	}

	public static boolean commitEventMove(
		Timeline timeline,
		CommandManager commandManager,
		String trackId,
		String clipId,
		String eventId,
		double oldTimeSeconds,
		double newTimeSeconds
	) {
		if (timeline == null || commandManager == null || trackId == null || clipId == null || eventId == null) {
			return false;
		}
		if (Math.abs(oldTimeSeconds - newTimeSeconds) < 1e-9) {
			return false;
		}
		commandManager.execute(new MoveEventCommand(
			timeline, trackId, clipId, eventId, oldTimeSeconds, newTimeSeconds
		));
		return true;
	}

	public static boolean commitClipDrag(
		Timeline timeline,
		CommandManager commandManager,
		ClipDragStateSnapshot before,
		ClipDragStateSnapshot after
	) {
		if (timeline == null || commandManager == null || before == null || after == null) {
			return false;
		}
		if (before.equals(after)) {
			return false;
		}
		commandManager.execute(new ApplyClipDragCommand(timeline, before, after));
		return true;
	}
}
