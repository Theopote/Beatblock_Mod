package com.beatblock.timeline.playback;

import com.beatblock.automap.spatial.EffectiveTiming;
import com.beatblock.timeline.TimelineAnimationEvent;
import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * Formal-playback engine: advances only over a {@link CompiledTimelineSnapshot}.
 * <p>
 * Does not read the live editable {@code Timeline}. Preview paths stay in
 * {@code BeatBlockClientDriver} and may use the document directly.
 * <p>
 * Stage dispatch uses a dual-pointer cursor over the pre-sorted event list (O(k) per frame).
 * Compiled stage events are indexed by id for O(1) lookup.
 */
public final class PlaybackEngine {

	/**
	 * Float tolerance for rewind detection only ({@code currentTime + eps < lastTime}).
	 * Instant event due checks use strict {@code eventTime ≤ t} — do not add this epsilon there.
	 */
	public static final double EVENT_EPSILON = 1e-4;

	/** Sink for due stage events (world / animation side effects stay outside). */
	@FunctionalInterface
	public interface StageEventHandler {
		void onStageEvent(CompiledStageEvent compiled, TimelineAnimationEvent event);
	}

	/** Sink for due global/VFX cues. */
	@FunctionalInterface
	public interface GlobalEventHandler {
		void onGlobalEvent(CompiledGlobalEvent event);
	}

	private @Nullable CompiledTimelineSnapshot program;
	private final Map<String, CompiledStageEvent> stageById = new HashMap<>();
	private final Set<Long> scheduledStageSequences = new HashSet<>();
	private final Set<String> scheduledGlobalIds = new HashSet<>();
	private int stageCursor;
	private int globalCursor;
	private double lastTime;

	public void load(@Nullable CompiledTimelineSnapshot snapshot) {
		reset();
		if (snapshot != null) {
			TimelineCompiler.requireNoUnresolvedStep(snapshot);
		}
		this.program = snapshot;
		if (snapshot == null) {
			return;
		}
		for (CompiledStageEvent compiled : snapshot.compiledStageEvents()) {
			if (compiled == null || compiled.event() == null) {
				continue;
			}
			String id = compiled.event().getEventId();
			if (id != null && !id.isBlank()) {
				stageById.put(id, compiled);
			}
		}
	}

	public void reset() {
		program = null;
		stageById.clear();
		scheduledStageSequences.clear();
		scheduledGlobalIds.clear();
		stageCursor = 0;
		globalCursor = 0;
		lastTime = 0;
	}

	public @Nullable CompiledTimelineSnapshot program() {
		return program;
	}

	public boolean isLoaded() {
		return program != null;
	}

	public @Nullable CompiledStageEvent findCompiledStage(String eventId) {
		if (eventId == null || eventId.isBlank()) {
			return null;
		}
		return stageById.get(eventId);
	}

	/**
	 * Advance formal playback to {@code currentTime}, invoking handlers for newly due events.
	 * On rewind ({@code currentTime < lastTime - epsilon}), cursors and scheduled sets reset.
	 */
	public void advance(
		double currentTime,
		@Nullable StageEventHandler stageHandler,
		@Nullable GlobalEventHandler globalHandler
	) {
		if (program == null) {
			return;
		}
		if (!Double.isFinite(currentTime)) {
			throw new IllegalArgumentException("currentTime must be finite");
		}
		if (currentTime + EVENT_EPSILON < lastTime) {
			seek(currentTime, SeekMode.JUMP_WITHOUT_REPLAY, null, null);
			return;
		}

		List<CompiledStageEvent> stages = program.compiledStageEvents();
		if (stageCursor < 0 || stageCursor > stages.size()) {
			stageCursor = 0;
		}
		while (stageCursor < stages.size()) {
			CompiledStageEvent compiled = stages.get(stageCursor);
			TimelineAnimationEvent event = compiled != null ? compiled.event() : null;
			if (event == null) {
				stageCursor++;
				continue;
			}
				if (event.getTimeSeconds() > currentTime) {
					break;
				}
			long key = compiled.stableSequence();
			if (scheduledStageSequences.add(key) && stageHandler != null) {
				stageHandler.onStageEvent(compiled, event);
			}
			stageCursor++;
		}

		List<CompiledGlobalEvent> globals = program.globalEvents();
		if (globalCursor < 0 || globalCursor > globals.size()) {
			globalCursor = 0;
		}
		while (globalCursor < globals.size()) {
			CompiledGlobalEvent ge = globals.get(globalCursor);
			if (ge == null) {
				globalCursor++;
				continue;
			}
				if (ge.timeSeconds() > currentTime) {
					break;
				}
			String key = globalKey(ge);
			if (scheduledGlobalIds.add(key) && globalHandler != null) {
				globalHandler.onGlobalEvent(ge);
			}
			globalCursor++;
		}

		lastTime = currentTime;
	}

	/**
	 * Repositions playback independently from forward advancement.
	 * {@link SeekMode#RECONSTRUCT_STATE} replays state-bearing stage events and only
	 * still-active global VFX ({@code CONTINUOUS_STATE} / mid-{@code FINITE_ENVELOPE});
	 * never re-fires {@code IMPULSE} particles.
	 */
	public void seek(
		double targetTime,
		SeekMode mode,
		@Nullable StageEventHandler stageHandler,
		@Nullable GlobalEventHandler globalHandler
	) {
		seek(targetTime, mode, Double.NaN, stageHandler, globalHandler);
	}

	/**
	 * @param previousSampleTimeSeconds for {@link SeekMode#EXPORT_RECONSTRUCT}: open end of
	 *        {@code (previous, current]} used to keep short TRANSIENT Impacts that ended
	 *        before {@code targetTime} (BB-343). Ignored for other modes.
	 */
	public void seek(
		double targetTime,
		SeekMode mode,
		double previousSampleTimeSeconds,
		@Nullable StageEventHandler stageHandler,
		@Nullable GlobalEventHandler globalHandler
	) {
		if (program == null) return;
		if (!Double.isFinite(targetTime)) {
			throw new IllegalArgumentException("targetTime must be finite");
		}
		SeekMode effectiveMode = mode != null ? mode : SeekMode.JUMP_WITHOUT_REPLAY;
		double target = Math.max(0, targetTime);
		double previousSample = Double.isFinite(previousSampleTimeSeconds)
			? previousSampleTimeSeconds
			: Double.NEGATIVE_INFINITY;
		scheduledStageSequences.clear();
		scheduledGlobalIds.clear();
		stageCursor = 0;
		globalCursor = 0;

		List<CompiledStageEvent> stages = program.compiledStageEvents();
		while (stageCursor < stages.size()) {
			CompiledStageEvent compiled = stages.get(stageCursor);
			TimelineAnimationEvent event = compiled != null ? compiled.event() : null;
			if (event == null) {
				stageCursor++;
				continue;
			}
				if (event.getTimeSeconds() > target) break;
				// BB-406: prefer effective duration (motion + propagation span) for Seek/Export windows.
				double eventEnd = EffectiveTiming.endTimeSeconds(event);
				// RECONSTRUCT_STATE: non-TRANSIENT + TRANSIENT still active at target (BB-341 pose).
				// EXPORT_RECONSTRUCT: also TRANSIENT intersecting (previous, current] (BB-343).
				boolean activeAtTarget = event.getTimeSeconds() <= target + EVENT_EPSILON
					&& eventEnd > target;
				boolean intersectsExportSample = event.getTimeSeconds() < target + EVENT_EPSILON
					&& eventEnd > previousSample;
			boolean nonTransient = compiled.semantics() != PlaybackSemantics.TRANSIENT;
			boolean replay = effectiveMode == SeekMode.REPLAY_ALL
				|| (effectiveMode == SeekMode.RECONSTRUCT_STATE && (nonTransient || activeAtTarget))
				|| (effectiveMode == SeekMode.EXPORT_RECONSTRUCT
					&& (nonTransient || activeAtTarget || intersectsExportSample));
			if (replay) {
				scheduledStageSequences.add(compiled.stableSequence());
				if (stageHandler != null) stageHandler.onStageEvent(compiled, event);
			}
			stageCursor++;
		}

		List<CompiledGlobalEvent> globals = program.globalEvents();
		while (globalCursor < globals.size()) {
			CompiledGlobalEvent event = globals.get(globalCursor);
			if (event == null) {
				globalCursor++;
				continue;
			}
			if (event.timeSeconds() > target) break;
			scheduledGlobalIds.add(globalKey(event));
			boolean replay = effectiveMode == SeekMode.REPLAY_ALL
				|| ((effectiveMode == SeekMode.RECONSTRUCT_STATE
					|| effectiveMode == SeekMode.EXPORT_RECONSTRUCT)
					&& com.beatblock.automap.vfx.GlobalEffectActiveWindow.isActiveAt(event, target));
			if (replay && globalHandler != null) {
				globalHandler.onGlobalEvent(event);
			}
			globalCursor++;
		}
		lastTime = target;
	}
	/** Unit-test helper: how many stage events have been scheduled since load/reset. */
	public int scheduledStageCount() {
		return scheduledStageSequences.size();
	}

	public int scheduledGlobalCount() {
		return scheduledGlobalIds.size();
	}


	private static String globalKey(CompiledGlobalEvent event) {
		if (event.id() != null && !event.id().isBlank()) {
			return event.id();
		}
		return event.timeSeconds() + "|" + event.typeName() + "|" + event.name();
	}

	/** Build a stable synthetic id for global events that lack one. */
	public static String syntheticGlobalId(double time, String type, String name, int index) {
		return "global:" + index + ":" + time + ":" + Objects.toString(type, "") + ":" + Objects.toString(name, "");
	}
}
