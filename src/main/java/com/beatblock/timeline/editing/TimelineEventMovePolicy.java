package com.beatblock.timeline.editing;

import com.beatblock.timeline.Clip;
import com.beatblock.timeline.EventType;
import com.beatblock.timeline.TimelineEvent;
import org.jspecify.annotations.Nullable;

/**
 * Product rules for moving timeline events — shared by Properties editors and Timeline drag.
 * <p>
 * Default for ordinary events: clamp into the parent clip range (do not auto-expand the clip).
 * Single-event owned animation clips (production {@code addAnimationEvent} path) may translate
 * freely with the clip (BB-357). This free-move contract applies to <em>all</em> single
 * {@link EventType#ANIMATION} clips (Musical and Legacy) — intentional product behavior.
 * {@link EventType#CAMERA_SEGMENT} heads are pinned.
 */
public final class TimelineEventMovePolicy {

	/** Practical upper bound for free single-clip translation (timeline may extend). */
	public static final double FREE_MOVE_MAX_SECONDS = 1.0e9;

	public record MoveBounds(double minTimeSeconds, double maxTimeSeconds) {
		public MoveBounds {
			if (maxTimeSeconds < minTimeSeconds) {
				double tmp = minTimeSeconds;
				minTimeSeconds = maxTimeSeconds;
				maxTimeSeconds = tmp;
			}
		}

		public double clamp(double timeSeconds) {
			return Math.max(minTimeSeconds, Math.min(maxTimeSeconds, timeSeconds));
		}

		/** True when the event must stay at a single time (e.g. segment head). */
		public boolean isFixed() {
			return Math.abs(maxTimeSeconds - minTimeSeconds) < 1e-12;
		}
	}

	private TimelineEventMovePolicy() {}

	/**
	 * Production animation clips from {@code Timeline.addAnimationEvent} hold exactly one
	 * {@link EventType#ANIMATION} event sized to the event duration.
	 */
	public static boolean isSingleAnimationOwnedClip(@Nullable Clip clip) {
		if (clip == null) {
			return false;
		}
		int animationCount = 0;
		for (TimelineEvent e : clip.getEvents()) {
			if (e == null) {
				continue;
			}
			if (e.getType() != EventType.ANIMATION) {
				return false;
			}
			animationCount++;
			if (animationCount > 1) {
				return false;
			}
		}
		return animationCount == 1;
	}

	/**
	 * Bounds for dragging or editing {@code event} inside {@code clip}.
	 * Unknown / null inputs fall back to a degenerate [0, 0] range.
	 */
	public static MoveBounds boundsFor(@Nullable Clip clip, @Nullable TimelineEvent event) {
		if (clip == null || event == null) {
			return new MoveBounds(0.0, 0.0);
		}
		if (event.getType() == EventType.CAMERA_SEGMENT) {
			return new MoveBounds(event.getTimeSeconds(), event.getTimeSeconds());
		}
		// BB-357: single-owned animation clip translates freely (clip follows).
		if (isSingleAnimationOwnedClip(clip)) {
			return new MoveBounds(0.0, FREE_MOVE_MAX_SECONDS);
		}
		return boundsFor(
			clip.getStartTimeSeconds(),
			clip.getEndTimeSeconds(),
			event.getType(),
			event.getTimeSeconds()
		);
	}

	/** Scalar form used by {@link TimedMember} (avoids storing mutable Clip/Event refs). */
	public static MoveBounds boundsFor(
		double clipStartSeconds,
		double clipEndSeconds,
		@Nullable EventType eventType,
		double eventTimeSeconds
	) {
		if (eventType == EventType.CAMERA_SEGMENT) {
			return new MoveBounds(eventTimeSeconds, eventTimeSeconds);
		}
		return clipRange(clipStartSeconds, clipEndSeconds);
	}

	/** Clip-range bounds used by Properties editors when only start/end are known. */
	public static MoveBounds clipRange(double clipStartSeconds, double clipEndSeconds) {
		return new MoveBounds(clipStartSeconds, clipEndSeconds);
	}

	public static double clampToBounds(
		@Nullable Clip clip,
		@Nullable TimelineEvent event,
		double timeSeconds
	) {
		return boundsFor(clip, event).clamp(timeSeconds);
	}

	/**
	 * Shrinks {@code requestedDelta} so every movable member stays inside its move bounds.
	 * Fixed events (e.g. camera segment heads) are ignored. Preserves relative spacing (BB-182).
	 */
	public static double limitSharedDelta(
		double requestedDelta,
		@Nullable Iterable<TimedMember> members
	) {
		if (members == null) {
			return requestedDelta;
		}
		double delta = requestedDelta;
		for (TimedMember member : members) {
			if (member == null) {
				continue;
			}
			MoveBounds bounds = member.moveBounds();
			if (bounds.isFixed()) {
				continue;
			}
			double initial = member.initialTimeSeconds();
			double minDelta = bounds.minTimeSeconds() - initial;
			double maxDelta = bounds.maxTimeSeconds() - initial;
			delta = Math.max(minDelta, Math.min(maxDelta, delta));
		}
		return delta;
	}

	/**
	 * One event participating in a shared time-delta edit (canvas multi-select or batch offset).
	 * Stores only immutable scalars so SpotBugs does not flag mutable Clip/Event exposure.
	 */
	public record TimedMember(
		double clipStartSeconds,
		double clipEndSeconds,
		@Nullable EventType eventType,
		double initialTimeSeconds,
		boolean singleAnimationOwned
	) {
		public TimedMember(
			double clipStartSeconds,
			double clipEndSeconds,
			@Nullable EventType eventType,
			double initialTimeSeconds
		) {
			this(clipStartSeconds, clipEndSeconds, eventType, initialTimeSeconds, false);
		}

		public MoveBounds moveBounds() {
			if (eventType == EventType.CAMERA_SEGMENT) {
				return new MoveBounds(initialTimeSeconds, initialTimeSeconds);
			}
			if (singleAnimationOwned) {
				return new MoveBounds(0.0, FREE_MOVE_MAX_SECONDS);
			}
			return boundsFor(clipStartSeconds, clipEndSeconds, eventType, initialTimeSeconds);
		}

		public static @Nullable TimedMember of(
			@Nullable Clip clip,
			@Nullable TimelineEvent event,
			double initialTimeSeconds
		) {
			if (clip == null || event == null) {
				return null;
			}
			return new TimedMember(
				clip.getStartTimeSeconds(),
				clip.getEndTimeSeconds(),
				event.getType(),
				initialTimeSeconds,
				isSingleAnimationOwnedClip(clip)
			);
		}
	}
}
