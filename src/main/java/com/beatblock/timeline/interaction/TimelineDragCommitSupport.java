package com.beatblock.timeline.interaction;

import com.beatblock.timeline.Timeline;
import com.beatblock.timeline.TimelineEditor;
import com.beatblock.timeline.command.Command;
import com.beatblock.timeline.command.CommandManager;
import com.beatblock.timeline.command.CompositeCommand;
import com.beatblock.timeline.command.MoveEventCommand;
import com.beatblock.timeline.command.UpdateAnimationEventCommand;
import com.beatblock.timeline.editing.AnimationEventSnapshot;
import com.beatblock.timeline.editing.ClipDragStateSnapshot;
import com.beatblock.timeline.editing.TimelineEventEditActions;
import com.beatblock.timeline.editor.InteractionState;
import com.beatblock.timeline.rendering.TimelineTrackListState;

import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;

import static com.beatblock.timeline.interaction.TimelineInteractionConstants.DRAG_THRESHOLD_PX;

/** 事件/片段拖拽提交与回滚。 */
public final class TimelineDragCommitSupport {

	private TimelineDragCommitSupport() {}

	/**
	 * BB-363: capture live candidate → restore document → execute command.
	 * Pending/corrupt refuse leaves the restored pre-drag document (no residue).
	 */
	public static boolean commitEventDrag(
		Timeline timeline,
		TimelineEditor editor,
		TimelineEventDragSession session,
		@Nullable TimelineTrackListState trackListState
	) {
		if (editor == null || session == null || timeline == null) return false;
		CommandManager commandManager = editor.getCommandManager();

		// Capture after from live candidate before restoring.
		List<TimelineEventDragSession.SingleOwnedMove> singleOwned =
			session.collectSingleOwnedMoves(timeline);
		List<EventMoveSnapshot> moves = session.collectMoveSnapshots(timeline);

		// BB-367: one shared final duration for the whole multi-select commit.
		double gestureStartDuration = 0.0;
		double maxContentEnd = 0.0;
		for (TimelineEventDragSession.SingleOwnedMove move : singleOwned) {
			gestureStartDuration = Math.max(gestureStartDuration, Math.max(0.0, move.before().timelineDurationSeconds()));
			maxContentEnd = Math.max(maxContentEnd, contentEndSeconds(move.after()));
		}

		List<Command> commands = new ArrayList<>();
		for (TimelineEventDragSession.SingleOwnedMove move : singleOwned) {
			if (TimelineInteractiveTrackSlots.isTrackLocked(timeline, trackListState, move.trackId())) {
				session.restoreInitialTimes(timeline);
				return false;
			}
			TimelineEventRef ref = TimelineEventRefs.find(timeline, move.eventId());
			if (ref == null || ref.event() == null || ref.clip() == null) {
				session.restoreInitialTimes(timeline);
				return false;
			}
			// BB-368: refuse if non-move-owned params were edited externally during drag.
			if (!GestureParamIntegrity.moveParamsUnchanged(
				move.before().parameters(), ref.event().getParameters())) {
				session.restoreInitialTimes(timeline);
				return false;
			}
			double sharedDuration = Math.max(gestureStartDuration, maxContentEnd);
			AnimationEventSnapshot after = withSharedTimelineDuration(move.after(), sharedDuration);
			commands.add(new UpdateAnimationEventCommand(
				timeline, move.trackId(), move.clipId(), move.eventId(), move.before(), after));
		}
		for (EventMoveSnapshot move : moves) {
			if (Math.abs(move.oldTimeSeconds() - move.newTimeSeconds()) < 1e-9) {
				continue;
			}
			if (TimelineInteractiveTrackSlots.isTrackLocked(timeline, trackListState, move.trackId())) {
				session.restoreInitialTimes(timeline);
				return false;
			}
			TimelineEventRef ref = TimelineEventRefs.find(timeline, move.eventId());
			if (ref == null || ref.event() == null) {
				session.restoreInitialTimes(timeline);
				return false;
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

		// Always restore before command apply (trim pattern).
		session.restoreInitialTimes(timeline);

		if (commands.isEmpty()) {
			return false;
		}
		boolean applied;
		if (commands.size() == 1) {
			applied = commandManager.execute(commands.getFirst());
		} else {
			applied = commandManager.execute(new CompositeCommand(commands));
		}
		if (!applied) {
			// Document already restored; leave clean.
			session.restoreInitialTimes(timeline);
		}
		return applied;
	}

	/** Backward-compatible overload without lock state. */
	public static boolean commitEventDrag(
		Timeline timeline,
		TimelineEditor editor,
		TimelineEventDragSession session
	) {
		return commitEventDrag(timeline, editor, session, null);
	}

	public static void commitEventDrag(
		Timeline timeline,
		TimelineEditor editor,
		InteractionState interactionState,
		double dragEventInitialTimeSeconds
	) {
		if (editor == null || interactionState == null) return;
		TimelineEventRef ref = TimelineEventRefs.find(timeline, interactionState.getActiveEventId());
		if (ref == null || ref.event() == null) return;
		TimelineEventEditActions.commitEventMove(
			timeline,
			editor.getCommandManager(),
			interactionState.getActiveTrackId(),
			interactionState.getActiveClipId(),
			interactionState.getActiveEventId(),
			dragEventInitialTimeSeconds,
			ref.event().getTimeSeconds()
		);
	}

	public static void revertEventDrag(Timeline timeline, TimelineEventDragSession session) {
		if (session == null) return;
		session.restoreInitialTimes(timeline);
	}

	public static void revertEventDrag(
		Timeline timeline,
		InteractionState interactionState,
		double dragEventInitialTimeSeconds
	) {
		TimelineEventRef ref = TimelineEventRefs.find(timeline, interactionState.getActiveEventId());
		if (ref == null || ref.event() == null) return;
		ref.event().setTimeSeconds(dragEventInitialTimeSeconds);
	}

	public static void commitClipDrag(Timeline timeline, TimelineEditor editor, ClipDragStateSnapshot before) {
		if (before == null) return;
		if (editor == null) return;
		ClipDragStateSnapshot after = before.captureCurrent(timeline);
		TimelineEventEditActions.commitClipDrag(
			timeline, editor.getCommandManager(), before, after);
	}

	public static void revertClipDrag(Timeline timeline, ClipDragStateSnapshot before) {
		if (before != null) before.applyTo(timeline);
	}

	public static void finishResizeClipDrag(
		Timeline timeline,
		TimelineEditor editor,
		InteractionState interactionState,
		float mx,
		float my,
		ClipDragStateSnapshot resizeClipBeforeSnapshot,
		Runnable clearSnapshot
	) {
		float dx = mx - interactionState.getMouseStartX();
		float dy = my - interactionState.getMouseStartY();
		boolean belowThreshold = dx * dx + dy * dy < DRAG_THRESHOLD_PX * DRAG_THRESHOLD_PX;
		if (belowThreshold) {
			revertClipDrag(timeline, resizeClipBeforeSnapshot);
		} else {
			commitClipDrag(timeline, editor, resizeClipBeforeSnapshot);
		}
		if (clearSnapshot != null) clearSnapshot.run();
	}

	/**
	 * BB-366: final timeline duration from gesture-start duration and final content end —
	 * never keep intermediate drag maxima.
	 */
	static AnimationEventSnapshot withFinalTimelineDuration(
		AnimationEventSnapshot before,
		AnimationEventSnapshot after
	) {
		if (before == null || after == null) {
			return after;
		}
		double gestureStart = Math.max(0.0, before.timelineDurationSeconds());
		double finalDur = Math.max(gestureStart, contentEndSeconds(after));
		return withSharedTimelineDuration(after, finalDur);
	}

	/** BB-367: force a shared duration onto an after snapshot. */
	static AnimationEventSnapshot withSharedTimelineDuration(
		AnimationEventSnapshot after,
		double sharedDurationSeconds
	) {
		if (after == null) {
			return null;
		}
		double finalDur = Math.max(0.0, sharedDurationSeconds);
		if (Math.abs(after.timelineDurationSeconds() - finalDur) < 1e-9) {
			return after;
		}
		return new AnimationEventSnapshot(
			after.timeSeconds(),
			after.parameters(),
			after.clipStartSeconds(),
			after.clipEndSeconds(),
			after.clipEventTimesById(),
			after.timelineMetadata(),
			finalDur
		);
	}

	static double contentEndSeconds(AnimationEventSnapshot after) {
		if (after == null) {
			return 0.0;
		}
		double contentEnd = Math.max(after.clipEndSeconds(), after.timeSeconds());
		Object durObj = after.parameters().get("durationSeconds");
		if (durObj instanceof Number number) {
			contentEnd = Math.max(contentEnd, after.timeSeconds() + Math.max(0.0, number.doubleValue()));
		}
		return contentEnd;
	}
}
