package com.beatblock.timeline.generation;

import com.beatblock.BeatBlock;
import com.beatblock.runtime.BeatBlockContext;
import com.beatblock.timeline.AnimationEventParams;
import com.beatblock.timeline.Timeline;
import com.beatblock.timeline.TimelineAnimationEvent;
import com.beatblock.timeline.TimelineEventOrigin;
import com.beatblock.timeline.command.AddTimelineAnimationEventCommand;
import com.beatblock.timeline.command.ClearAnimationTrackCommand;
import com.beatblock.timeline.command.Command;
import com.beatblock.timeline.command.CommandManager;
import com.beatblock.timeline.command.CompositeCommand;
import com.beatblock.timeline.editing.TimelineDocumentChangeNotifier;

import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;

/**
 * Timeline animation-event insertion gateway.
 * <p>
 * Shared transaction semantics for Animation Library, Event Library, Record Mode,
 * RhythmDrop, binding, feature mapping, and auto-generation:
 * origin tagging, {@link CompositeCommand} batching, dirty marks, and (for manual
 * inserts) via {@link CommandManager} / {@link TimelineDocumentChangeNotifier}.
 * <ul>
 *   <li>{@link #insertManualEvents} — UI-committed inserts; notifies document change</li>
 *   <li>{@link #insertGeneratedEvents} — generator / draft writes; no document notify</li>
 *   <li>{@link #replaceGeneratedEvents} — clear AUTO track + insert as one undo</li>
 * </ul>
 */
public final class TimelineDraftWriter {

	/**
	 * Created ids from a successful insertion batch.
	 */
	public record InsertionResult(List<String> eventIds, List<String> clipIds) {
		public static final InsertionResult EMPTY = new InsertionResult(List.of(), List.of());

		public InsertionResult {
			eventIds = List.copyOf(eventIds != null ? eventIds : List.of());
			clipIds = List.copyOf(clipIds != null ? clipIds : List.of());
		}

		public int written() {
			return eventIds.size();
		}

		public boolean isEmpty() {
			return eventIds.isEmpty();
		}
	}

	private static final ThreadLocal<Boolean> DIRECT_WRITES = new ThreadLocal<>();

	private TimelineDraftWriter() {}

	/** Run generated writes inside an outer document-snapshot transaction. */
	public static <T> T runWithoutUndo(Supplier<T> action) {
		Boolean previous = DIRECT_WRITES.get();
		DIRECT_WRITES.set(Boolean.TRUE);
		try {
			return action.get();
		} finally {
			if (previous == null) {
				DIRECT_WRITES.remove();
			} else {
				DIRECT_WRITES.set(previous);
			}
		}
	}

	/** UI-triggered single insert; notifies document change when written. */
	public static boolean insertManualEvent(
		@Nullable Timeline timeline,
		@Nullable String trackId,
		@Nullable TimelineAnimationEvent event
	) {
		if (event == null) return false;
		return insertManualEvents(timeline, trackId, List.of(event)).written() > 0;
	}

	/**
	 * UI-triggered batch insert as one {@link CompositeCommand}.
	 * Notifies document change once when {@code written > 0}.
	 */
	public static InsertionResult insertManualEvents(
		@Nullable Timeline timeline,
		@Nullable String trackId,
		@Nullable List<TimelineAnimationEvent> events
	) {
		// CommandManager.execute notifies once per successful composite commit.
		return insertEvents(timeline, trackId, events, TimelineEventOrigin.MANUAL);
	}

	/** Generator / draft single insert; does not notify document change. */
	public static boolean insertGeneratedEvent(
		@Nullable Timeline timeline,
		@Nullable String trackId,
		@Nullable TimelineAnimationEvent event
	) {
		if (event == null) return false;
		return insertGeneratedEvents(timeline, trackId, List.of(event)) > 0;
	}

	/**
	 * Generator / draft batch insert as one {@link CompositeCommand}.
	 * Does not notify document change — callers that expose a user commit should
	 * notify at their own boundary.
	 */
	public static int insertGeneratedEvents(
		@Nullable Timeline timeline,
		@Nullable String trackId,
		@Nullable List<TimelineAnimationEvent> events
	) {
		return insertGeneratedEventsDetailed(timeline, trackId, events).written();
	}

	/** Same as {@link #insertGeneratedEvents} but returns created event/clip ids (BB-304). */
	public static InsertionResult insertGeneratedEventsDetailed(
		@Nullable Timeline timeline,
		@Nullable String trackId,
		@Nullable List<TimelineAnimationEvent> events
	) {
		return insertEvents(timeline, trackId, events, TimelineEventOrigin.GENERATED);
	}

	/**
	 * Clear the AUTO animation track and insert {@code events} as one undo step.
	 * Returns the number of events inserted (0 if only cleared / empty).
	 */
	public static int replaceGeneratedEvents(
		@Nullable Timeline timeline,
		@Nullable List<TimelineAnimationEvent> events
	) {
		if (timeline == null) return 0;
		String trackId = Timeline.TRACK_ID_ANIMATION_AUTO;
		List<Command> parts = new ArrayList<>();
		parts.add(new ClearAnimationTrackCommand(timeline, trackId));
		List<Command> inserts = buildAddCommands(timeline, trackId, events, TimelineEventOrigin.GENERATED);
		parts.addAll(inserts);
		executeCommands(parts, false);
		if (!inserts.isEmpty()) {
			timeline.sortAll();
		}
		return collectInsertionResult(inserts).written();
	}

	public static void clearTrack(@Nullable Timeline timeline, @Nullable String trackId) {
		if (timeline == null || trackId == null) return;
		executeCommands(List.of(new ClearAnimationTrackCommand(timeline, trackId)), true);
	}

	public static @Nullable TimelineAnimationEvent withOrigin(
		@Nullable TimelineAnimationEvent source,
		@Nullable TimelineEventOrigin origin
	) {
		if (source == null) return null;
		TimelineEventOrigin resolved = origin != null ? origin : TimelineEventOrigin.GENERATED;
		return withMetadata(source, TimelineGenerationMetadata.fromOrigin(resolved));
	}

	public static @Nullable TimelineAnimationEvent withMetadata(
		@Nullable TimelineAnimationEvent source,
		@Nullable TimelineGenerationMetadata metadata
	) {
		if (source == null) return null;
		Map<String, Object> params = TimelineGenerationMetadataSupport.apply(
			AnimationEventParams.fromAnimationEvent(source).toParameterMap(),
			metadata
		);
		AnimationEventParams parsed = AnimationEventParams.fromParameterMap(params);
		return new TimelineAnimationEvent(
			source.getEventId(),
			source.getTimeSeconds(),
			parsed.durationSeconds(),
			parsed.animationType(),
			parsed.targetObject(),
			parsed.energy(),
			parsed.toParameterMap()
		);
	}

	private static InsertionResult insertEvents(
		@Nullable Timeline timeline,
		@Nullable String trackId,
		@Nullable List<TimelineAnimationEvent> events,
		TimelineEventOrigin origin
	) {
		if (timeline == null || trackId == null || events == null || events.isEmpty()) {
			return InsertionResult.EMPTY;
		}
		List<Command> parts = buildAddCommands(timeline, trackId, events, origin);
		if (parts.isEmpty()) return InsertionResult.EMPTY;
		boolean applied = executeCommands(parts, origin != TimelineEventOrigin.GENERATED);
		if (!applied) {
			return InsertionResult.EMPTY;
		}
		timeline.sortAll();
		return collectInsertionResult(parts);
	}

	/**
	 * Remove events (and empty clips) written by a partial atomic phrase failure (BB-314).
	 */
	public static void removeEventsByIds(
		@Nullable Timeline timeline,
		@Nullable String trackId,
		@Nullable List<String> eventIds
	) {
		if (timeline == null || trackId == null || eventIds == null || eventIds.isEmpty()) {
			return;
		}
		var track = timeline.getTrack(trackId);
		if (track == null) return;
		java.util.Set<String> remove = new java.util.HashSet<>();
		for (String id : eventIds) {
			if (id != null && !id.isBlank()) remove.add(id);
		}
		if (remove.isEmpty()) return;
		List<String> emptyClips = new ArrayList<>();
		for (var clip : track.getClips()) {
			if (clip == null) continue;
			for (String eventId : List.copyOf(remove)) {
				if (clip.getEvent(eventId) != null) {
					clip.removeEvent(eventId);
					remove.remove(eventId);
				}
			}
			if (clip.getEvents().isEmpty()) {
				emptyClips.add(clip.getId());
			}
		}
		for (String clipId : emptyClips) {
			track.removeClip(clipId);
		}
		timeline.markAnimationEventsDirty(trackId);
	}

	private static List<Command> buildAddCommands(
		Timeline timeline,
		String trackId,
		@Nullable List<TimelineAnimationEvent> events,
		TimelineEventOrigin origin
	) {
		if (events == null || events.isEmpty()) return List.of();
		List<Command> parts = new ArrayList<>(events.size());
		for (TimelineAnimationEvent event : events) {
			if (event == null) continue;
			TimelineAnimationEvent tagged = tagForWrite(event, origin);
			if (tagged == null) continue;
			parts.add(new AddTimelineAnimationEventCommand(timeline, trackId, tagged));
		}
		return parts;
	}

	private static InsertionResult collectInsertionResult(List<Command> parts) {
		List<String> eventIds = new ArrayList<>(parts.size());
		List<String> clipIds = new ArrayList<>(parts.size());
		for (Command part : parts) {
			if (!(part instanceof AddTimelineAnimationEventCommand add)) continue;
			String eventId = add.createdEventId();
			String clipId = add.createdClipId();
			if (eventId != null) eventIds.add(eventId);
			if (clipId != null) clipIds.add(clipId);
		}
		if (eventIds.isEmpty()) return InsertionResult.EMPTY;
		return new InsertionResult(eventIds, clipIds);
	}

	/** @return {@code true} when the batch mutated the document */
	private static boolean executeCommands(List<Command> parts, boolean notifyDocument) {
		if (parts.isEmpty()) return false;
		Command batch = parts.size() == 1 ? parts.getFirst() : new CompositeCommand(parts);
		if (Boolean.TRUE.equals(DIRECT_WRITES.get())) {
			batch.execute();
			return !(batch instanceof com.beatblock.timeline.command.AppliedCommand applied) || applied.wasApplied();
		}
		CommandManager commands = commandManagerOrNull();
		if (commands != null) {
			if (notifyDocument) {
				return commands.execute(batch);
			}
			return commands.executeWithoutDocumentNotify(batch);
		}
		batch.execute();
		boolean applied = !(batch instanceof com.beatblock.timeline.command.AppliedCommand ac) || ac.wasApplied();
		if (notifyDocument && applied) {
			TimelineDocumentChangeNotifier.notifyDocumentEdited();
		}
		return applied;
	}

	private static @Nullable TimelineAnimationEvent tagForWrite(
		TimelineAnimationEvent event,
		TimelineEventOrigin origin
	) {
		TimelineGenerationMetadata existing = TimelineGenerationMetadata.fromParameters(event.getParameters());
		if (existing.generatorId().isBlank() && existing.generationId().isBlank()) {
			return withOrigin(event, origin);
		}
		return event;
	}

	private static @Nullable CommandManager commandManagerOrNull() {
		return commandManagerOrNull(BeatBlock.getContextOrNull());
	}

	static @Nullable CommandManager commandManagerOrNull(@Nullable BeatBlockContext context) {
		if (context == null) return null;
		return context.commandManager();
	}
}
