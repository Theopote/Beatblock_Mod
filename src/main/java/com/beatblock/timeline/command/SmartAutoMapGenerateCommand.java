package com.beatblock.timeline.command;

import com.beatblock.audio.analysis.AudioFeatureTimeline;
import com.beatblock.automap.engine.AutoMapSettings;
import com.beatblock.automap.engine.SmartAutoMapEngine;
import com.beatblock.engine.layer.BuildLayerManager;
import com.beatblock.timeline.Timeline;
import com.beatblock.timeline.editing.TimelineDocumentChangeNotifier;
import com.beatblock.timeline.generation.GenerationDocumentSnapshot;
import com.beatblock.timeline.generation.TimelineDraftWriter;

import org.jspecify.annotations.Nullable;

/**
 * One Smart AutoMap generate = one Undo/Redo step via before/after document snapshots.
 */
public final class SmartAutoMapGenerateCommand implements AppliedCommand {

	private final @Nullable Timeline timeline;
	private final @Nullable BuildLayerManager layerManager;
	private final GenerationDocumentSnapshot before;
	private final GenerationDocumentSnapshot after;
	private final double beforeDurationSeconds;
	private final double afterDurationSeconds;
	private final SmartAutoMapEngine.AutoMapResult result;
	private boolean applied;

	private SmartAutoMapGenerateCommand(
		@Nullable Timeline timeline,
		@Nullable BuildLayerManager layerManager,
		GenerationDocumentSnapshot before,
		GenerationDocumentSnapshot after,
		double beforeDurationSeconds,
		double afterDurationSeconds,
		SmartAutoMapEngine.AutoMapResult result,
		boolean applied
	) {
		this.timeline = timeline;
		this.layerManager = layerManager;
		this.before = before != null
			? before
			: GenerationDocumentSnapshot.capture(null, null);
		this.after = after != null
			? after
			: GenerationDocumentSnapshot.capture(null, null);
		this.beforeDurationSeconds = beforeDurationSeconds;
		this.afterDurationSeconds = afterDurationSeconds;
		this.result = result != null ? result : new SmartAutoMapEngine.AutoMapResult(0, 0, 0, 0, "");
		this.applied = applied;
	}

	/**
	 * Capture before, run generate into {@code timeline}, capture after.
	 * Returned command is already applied — first {@link CommandManager#execute} is a no-op push.
	 */
	public static SmartAutoMapGenerateCommand runAndCapture(
		@Nullable AudioFeatureTimeline featureTimeline,
		@Nullable AutoMapSettings settings,
		@Nullable Timeline timeline,
		@Nullable BuildLayerManager layerManager
	) {
		GenerationDocumentSnapshot before = GenerationDocumentSnapshot.capture(timeline, layerManager);
		double beforeDurationSeconds = timeline != null ? timeline.getDurationSeconds() : 0.0;
		SmartAutoMapEngine.AutoMapResult result;
		GenerationDocumentSnapshot after;
		try {
			result = TimelineDraftWriter.runWithoutUndo(() ->
				SmartAutoMapEngine.generate(featureTimeline, settings, timeline, layerManager));
			after = GenerationDocumentSnapshot.capture(timeline, layerManager);
		} catch (RuntimeException | Error failure) {
			try {
				restore(before, timeline, layerManager, beforeDurationSeconds);
			} catch (RuntimeException | Error rollbackFailure) {
				failure.addSuppressed(rollbackFailure);
			}
			throw failure;
		}
		double afterDurationSeconds = timeline != null ? timeline.getDurationSeconds() : 0.0;
		SmartAutoMapGenerateCommand command = new SmartAutoMapGenerateCommand(
			timeline, layerManager, before, after, beforeDurationSeconds, afterDurationSeconds, result, true);
		if (timeline != null) {
			TimelineDocumentChangeNotifier.notifyDocumentEdited();
		}
		return command;
	}

	public SmartAutoMapEngine.AutoMapResult result() {
		return result;
	}

	@Override
	public boolean wasApplied() {
		return applied;
	}

	@Override
	public void execute() {
		if (applied) {
			return;
		}
		restore(after, afterDurationSeconds);
		applied = true;
		notifyChanged();
	}

	@Override
	public void undo() {
		if (!applied) {
			return;
		}
		restore(before, beforeDurationSeconds);
		applied = false;
		notifyChanged();
	}

	private void restore(GenerationDocumentSnapshot snapshot, double durationSeconds) {
		restore(snapshot, timeline, layerManager, durationSeconds);
	}

	private static void restore(
		GenerationDocumentSnapshot snapshot,
		@Nullable Timeline timeline,
		@Nullable BuildLayerManager layerManager,
		double durationSeconds
	) {
		snapshot.restore(timeline, layerManager);
		if (timeline != null) {
			timeline.setDurationSeconds(durationSeconds);
		}
	}

	private void notifyChanged() {
		if (timeline != null) {
			TimelineDocumentChangeNotifier.notifyDocumentEdited();
		}
	}
}
