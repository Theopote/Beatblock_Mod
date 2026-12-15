package com.beatblock.timeline.interaction;

import com.beatblock.timeline.Clip;
import com.beatblock.timeline.Timeline;
import com.beatblock.timeline.TimelineEvent;
import com.beatblock.timeline.editing.AnimationEventSnapshot;
import com.beatblock.timeline.editing.TimelineEventMovePolicy;
import com.beatblock.timeline.editor.HitResult;
import com.beatblock.timeline.editor.InteractionMode;
import com.beatblock.timeline.editor.InteractionState;
import com.beatblock.timeline.editor.SelectionState;
import com.beatblock.timeline.rendering.TimelineTrackListState;
import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** 事件拖动开始时的 timeSeconds 快照；支持多选组拖。 */
public final class TimelineEventDragSession {

	public record Member(
		String trackId,
		String clipId,
		String eventId,
		double initialTimeSeconds,
		boolean singleAnimationOwned,
		@Nullable AnimationEventSnapshot before
	) {
		public Member(String trackId, String clipId, String eventId, double initialTimeSeconds) {
			this(trackId, clipId, eventId, initialTimeSeconds, false, null);
		}
	}

	private String primaryEventId;
	private double initialTimeSeconds;
	private final Map<String, Member> members = new LinkedHashMap<>();

	public double initialTimeSeconds() {
		return initialTimeSeconds;
	}

	public String primaryEventId() {
		return primaryEventId;
	}

	public Collection<Member> members() {
		return List.copyOf(members.values());
	}

	public Set<String> memberEventIds() {
		return Set.copyOf(members.keySet());
	}

	public Member member(String eventId) {
		return members.get(eventId);
	}

	public static TimelineEventDragSession begin(
		Timeline timeline,
		HitResult hit,
		SelectionState selectionState,
		TimelineTrackListState trackListState,
		InteractionState interactionState,
		float mx,
		float my
	) {
		TimelineEventDragSession session = new TimelineEventDragSession();
		interactionState.setMode(InteractionMode.DRAG_EVENT);
		interactionState.setMouseStart(mx, my);
		interactionState.setActiveEventId(hit.getEventId());
		interactionState.setActiveClipId(hit.getClipId());
		interactionState.setActiveTrackId(hit.getTrackId());

		String activeEventId = hit.getEventId();
		session.primaryEventId = activeEventId;
		boolean groupDrag = selectionState != null
			&& activeEventId != null
			&& selectionState.isEventSelected(activeEventId)
			&& selectionState.getSelectedEvents().size() > 1;

		if (groupDrag) {
			for (String eventId : selectionState.getSelectedEvents()) {
				session.tryAddMember(timeline, trackListState, eventId);
			}
		} else if (activeEventId != null) {
			session.tryAddMember(timeline, trackListState, activeEventId);
		}

		Member primary = session.members.get(activeEventId);
		if (primary != null) {
			session.initialTimeSeconds = primary.initialTimeSeconds();
		} else if (activeEventId != null) {
			TimelineEventRef dragRef = TimelineEventRefs.find(timeline, activeEventId);
			if (dragRef != null && dragRef.event() != null) {
				session.initialTimeSeconds = dragRef.event().getTimeSeconds();
			}
		}
		return session;
	}

	private void tryAddMember(Timeline timeline, TimelineTrackListState trackListState, String eventId) {
		if (timeline == null || eventId == null || eventId.isBlank() || members.containsKey(eventId)) {
			return;
		}
		TimelineEventRef ref = TimelineEventRefs.find(timeline, eventId);
		if (ref == null || ref.event() == null || ref.track() == null || ref.clip() == null) {
			return;
		}
		if (TimelineInteractiveTrackSlots.isTrackLocked(timeline, trackListState, ref.track().getId())) {
			return;
		}
		if (TimelineEventMovePolicy.boundsFor(ref.clip(), ref.event()).isFixed()) {
			return;
		}
		boolean singleOwned = TimelineEventMovePolicy.isSingleAnimationOwnedClip(ref.clip());
		AnimationEventSnapshot before = AnimationEventSnapshot.capture(ref.event(), ref.clip(), timeline, ref.clip().getId());
		members.put(eventId, new Member(
			ref.track().getId(),
			ref.clip().getId(),
			eventId,
			ref.event().getTimeSeconds(),
			singleOwned,
			before
		));
	}

	/**
	 * BB-374: restore only move-owned fields (event times + clip bounds + timeline duration).
	 * Does <strong>not</strong> rewrite parameters — preserves external Energy/Bounce edits.
	 */
	public void restoreMoveOwnedFields(Timeline timeline) {
		if (timeline == null) {
			return;
		}
		for (Member member : members.values()) {
			TimelineEventRef ref = TimelineEventRefs.find(timeline, member.eventId());
			if (ref == null || ref.event() == null || ref.clip() == null) {
				continue;
			}
			TimelineEvent event = ref.event();
			Clip clip = ref.clip();
			AnimationEventSnapshot before = member.before();
			if (before != null) {
				if (!before.clipEventTimesById().isEmpty()) {
					for (Map.Entry<String, Double> entry : before.clipEventTimesById().entrySet()) {
						TimelineEvent clipEvent = clip.getEvent(entry.getKey());
						if (clipEvent != null) {
							clipEvent.setTimeSeconds(entry.getValue());
						}
					}
				} else {
					event.setTimeSeconds(before.timeSeconds());
				}
				clip.setStartTimeSeconds(before.clipStartSeconds());
				clip.setEndTimeSeconds(before.clipEndSeconds());
				if (before.timelineDurationSeconds() > 0.0) {
					timeline.setDurationSeconds(before.timelineDurationSeconds());
				}
			} else {
				event.setTimeSeconds(member.initialTimeSeconds());
			}
			if (Timeline.isAnimationEventsTrackId(member.trackId())) {
				timeline.markAnimationEventsDirty(member.trackId());
			}
		}
	}

	/** Alias for {@link #restoreMoveOwnedFields} (existing call sites). */
	public void restoreInitialTimes(Timeline timeline) {
		restoreMoveOwnedFields(timeline);
	}

	public List<EventMoveSnapshot> collectMoveSnapshots(Timeline timeline) {
		List<EventMoveSnapshot> moves = new ArrayList<>();
		if (timeline == null) {
			return moves;
		}
		for (Member member : members.values()) {
			if (member.singleAnimationOwned()) {
				continue; // committed via UpdateAnimationEventCommand
			}
			TimelineEventRef ref = TimelineEventRefs.find(timeline, member.eventId());
			if (ref == null || ref.event() == null) {
				continue;
			}
			double newTime = ref.event().getTimeSeconds();
			if (Math.abs(newTime - member.initialTimeSeconds()) < 1e-9) {
				continue;
			}
			moves.add(new EventMoveSnapshot(
				member.trackId(),
				member.clipId(),
				member.eventId(),
				member.initialTimeSeconds(),
				newTime
			));
		}
		return moves;
	}

	/** Single-owned clip moves that need UpdateAnimationEventCommand (clip + event). */
	public List<SingleOwnedMove> collectSingleOwnedMoves(Timeline timeline) {
		List<SingleOwnedMove> moves = new ArrayList<>();
		if (timeline == null) {
			return moves;
		}
		for (Member member : members.values()) {
			AnimationEventSnapshot before = member.before();
			if (!member.singleAnimationOwned() || before == null) {
				continue;
			}
			TimelineEventRef ref = TimelineEventRefs.find(timeline, member.eventId());
			if (ref == null) {
				continue;
			}
			TimelineEvent event = ref.event();
			Clip clip = ref.clip();
			if (event == null || clip == null) {
				continue;
			}
			String clipId = clip.getId();
			if (clipId == null || clipId.isBlank()) {
				continue;
			}
			AnimationEventSnapshot after = AnimationEventSnapshot.capture(event, clip, timeline, clipId);
			if (before.equals(after)) {
				continue;
			}
			moves.add(new SingleOwnedMove(member.trackId(), member.clipId(), member.eventId(), before, after));
		}
		return moves;
	}

	public record SingleOwnedMove(
		String trackId,
		String clipId,
		String eventId,
		AnimationEventSnapshot before,
		AnimationEventSnapshot after
	) {}

	public void clear() {
		primaryEventId = null;
		initialTimeSeconds = 0.0;
		members.clear();
	}
}
