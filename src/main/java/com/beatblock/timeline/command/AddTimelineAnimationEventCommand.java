package com.beatblock.timeline.command;

import com.beatblock.timeline.AnimationEventParams;
import com.beatblock.timeline.Clip;
import com.beatblock.timeline.EventType;
import com.beatblock.timeline.Timeline;
import com.beatblock.timeline.TimelineAnimationEvent;
import com.beatblock.timeline.TimelineOperations;
import com.beatblock.timeline.Track;

import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * 通过 Clip + Event 写入 {@link TimelineAnimationEvent}，支持 Undo。
 * <p>
 * Implements {@link AppliedCommand} so {@link CompositeCommand} can refuse/rollback
 * when create fails mid-batch (BB-314).
 */
public final class AddTimelineAnimationEventCommand implements AppliedCommand {

	/** Test-only: refuse the Nth execute (1-based) once, then clear. */
	private static final AtomicInteger FORCE_REFUSE_NTH_FOR_TEST = new AtomicInteger(0);
	/** Test-only: throw on the Nth execute (1-based) once, then clear. */
	private static final AtomicInteger FORCE_THROW_NTH_FOR_TEST = new AtomicInteger(0);
	private static final AtomicInteger EXECUTE_ORDINAL = new AtomicInteger(0);

	private final Timeline timeline;
	private final String trackId;
	private final TimelineAnimationEvent animationEvent;
	private @Nullable String clipId;
	private @Nullable String eventId;
	private volatile boolean done;

	public AddTimelineAnimationEventCommand(
		@NonNull Timeline timeline,
		@NonNull String trackId,
		@NonNull TimelineAnimationEvent animationEvent
	) {
		this.timeline = timeline;
		this.trackId = trackId;
		this.animationEvent = animationEvent;
	}

	/** Arm one refuse on the Nth {@link #execute()} in this JVM (1-based). */
	public static void armRefuseNthExecuteForTest(int nth) {
		FORCE_REFUSE_NTH_FOR_TEST.set(Math.max(0, nth));
		FORCE_THROW_NTH_FOR_TEST.set(0);
		EXECUTE_ORDINAL.set(0);
	}

	/** Arm one throw on the Nth {@link #execute()} in this JVM (1-based). */
	public static void armThrowNthExecuteForTest(int nth) {
		FORCE_THROW_NTH_FOR_TEST.set(Math.max(0, nth));
		FORCE_REFUSE_NTH_FOR_TEST.set(0);
		EXECUTE_ORDINAL.set(0);
	}

	public static void clearFailureInjectionForTest() {
		FORCE_REFUSE_NTH_FOR_TEST.set(0);
		FORCE_THROW_NTH_FOR_TEST.set(0);
		EXECUTE_ORDINAL.set(0);
	}

	/** Clip id created by the last successful {@link #execute()}; null before execute / after undo. */
	public @Nullable String createdClipId() {
		return done ? clipId : null;
	}

	/** Event id created by the last successful {@link #execute()}; null before execute / after undo. */
	public @Nullable String createdEventId() {
		return done ? eventId : null;
	}

	@Override
	public boolean wasApplied() {
		return done;
	}

	@Override
	public void execute() {
		if (timeline == null || animationEvent == null || done) return;
		int ordinal = EXECUTE_ORDINAL.incrementAndGet();
		int refuseNth = FORCE_REFUSE_NTH_FOR_TEST.get();
		if (refuseNth > 0 && ordinal == refuseNth) {
			FORCE_REFUSE_NTH_FOR_TEST.set(0);
			return;
		}
		int throwNth = FORCE_THROW_NTH_FOR_TEST.get();
		if (throwNth > 0 && ordinal == throwNth) {
			FORCE_THROW_NTH_FOR_TEST.set(0);
			throw new IllegalStateException("injected AddTimelineAnimationEventCommand failure at #" + ordinal);
		}
		Track track = timeline.getTrack(trackId);
		if (track == null) return;
		Clip clip = TimelineOperations.addClip(track, animationEvent.getTimeSeconds(), animationEvent.getEndTimeSeconds());
		if (clip == null) return;
		Map<String, Object> params = AnimationEventParams.fromAnimationEvent(animationEvent).toParameterMap();
		var event = TimelineOperations.addEvent(clip, animationEvent.getTimeSeconds(), EventType.ANIMATION, params);
		if (event == null) {
			// BB-314: do not leave an empty Clip when event create refuses.
			track.removeClip(clip.getId());
			return;
		}
		clipId = clip.getId();
		eventId = event.getId();
		timeline.markAnimationEventsDirty(trackId);
		done = true;
	}

	@Override
	public void undo() {
		if (!done || timeline == null) return;
		Track track = timeline.getTrack(trackId);
		if (track == null) return;
		Clip clip = clipId != null ? track.getClip(clipId) : null;
		if (clip != null && eventId != null) {
			clip.removeEvent(eventId);
			if (clip.getEvents().isEmpty()) {
				track.removeClip(clipId);
			}
		}
		timeline.markAnimationEventsDirty(trackId);
		done = false;
		clipId = null;
		eventId = null;
	}

	static Map<String, Object> buildParams(TimelineAnimationEvent event) {
		return AnimationEventParams.fromAnimationEvent(event).toParameterMap();
	}
}
