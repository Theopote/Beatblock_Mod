package com.beatblock.timeline.command;

import com.beatblock.audio.analysis.AudioFeatureTimeline;
import com.beatblock.automap.engine.AutoMapSettings;
import com.beatblock.automap.engine.SmartAutoMapEngine;
import com.beatblock.engine.layer.BuildLayerManager;
import com.beatblock.timeline.Timeline;
import com.beatblock.timeline.generation.GenerationDocumentSnapshot;
import com.beatblock.timeline.generation.TimelineDraftWriter;

import org.jspecify.annotations.Nullable;


/**
 * One Smart AutoMap generate = one Undo/Redo step via before/after document snapshots.
 * <p>
 * BB-212: generation mutates only while capturing the after-snapshot, then restores the
 * before-state before returning. {@link CommandManager#execute} applies the after-snapshot;
 * if history refuses the command, the live document never stays mutated.
 */
public final class SmartAutoMapGenerateCommand implements AppliedCommand {

	/** Test-only: fail snapshot restore N times (BB-311 / BB-316 dual-failure). */
	private static final java.util.concurrent.atomic.AtomicInteger FORCE_RESTORE_FAIL_COUNT =
		new java.util.concurrent.atomic.AtomicInteger(0);

	public static void armRestoreFailureForTest() {
		FORCE_RESTORE_FAIL_COUNT.set(1);
	}

	/** Fail the next {@code count} restore attempts (for execute install dual-fail). */
	public static void armRestoreFailuresForTest(int count) {
		FORCE_RESTORE_FAIL_COUNT.set(Math.max(0, count));
	}

	private final @Nullable Timeline timeline;
	private final @Nullable BuildLayerManager layerManager;
	private final GenerationDocumentSnapshot before;
	private final GenerationDocumentSnapshot after;
	private final double beforeDurationSeconds;
	private final double afterDurationSeconds;
	private final SmartAutoMapEngine.AutoMapResult result;
	private final boolean documentChanged;
	private volatile boolean applied;

	private SmartAutoMapGenerateCommand(
		@Nullable Timeline timeline,
		@Nullable BuildLayerManager layerManager,
		GenerationDocumentSnapshot before,
		GenerationDocumentSnapshot after,
		double beforeDurationSeconds,
		double afterDurationSeconds,
		SmartAutoMapEngine.AutoMapResult result,
		boolean documentChanged,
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
		this.documentChanged = documentChanged;
		this.applied = applied;
	}

	/**
	 * Capture before, run generate into {@code timeline}, capture after, then restore before.
	 * Returned command is <em>not</em> applied — {@link #execute()} installs the after snapshot.
	 */
	public static SmartAutoMapGenerateCommand runAndCapture(
		@Nullable AudioFeatureTimeline featureTimeline,
		@Nullable AutoMapSettings settings,
		@Nullable Timeline timeline,
		@Nullable BuildLayerManager layerManager
	) {
		GenerationDocumentSnapshot before = GenerationDocumentSnapshot.capture(timeline, layerManager);
		double beforeDurationSeconds = timeline != null ? timeline.getDurationSeconds() : 0.0;
		try {
			SmartAutoMapEngine.AutoMapResult result = TimelineDraftWriter.runWithoutUndo(() ->
				SmartAutoMapEngine.generate(featureTimeline, settings, timeline, layerManager));
			GenerationDocumentSnapshot after = GenerationDocumentSnapshot.capture(timeline, layerManager);
			double afterDurationSeconds = timeline != null ? timeline.getDurationSeconds() : 0.0;
			boolean changed = !before.sameDocumentContent(after)
				|| Double.compare(beforeDurationSeconds, afterDurationSeconds) != 0;
			// Roll live document back so CommandManager refusal cannot leave a half-applied generate.
			// Keep restore inside try so a restore throw is treated as generate failure (A-04).
			restore(before, timeline, layerManager, beforeDurationSeconds);
			return new SmartAutoMapGenerateCommand(
				timeline,
				layerManager,
				before,
				after,
				beforeDurationSeconds,
				afterDurationSeconds,
				result,
				changed,
				false
			);
		} catch (RuntimeException | Error failure) {
			try {
				restore(before, timeline, layerManager, beforeDurationSeconds);
			} catch (RuntimeException | Error rollbackFailure) {
				// BB-311: dual failure uses the same unreliable-document contract as CompositeCommand.
				CommandRollbackFailedException rollbackFailed = new CommandRollbackFailedException(
					"Smart Auto-Map generate failed and snapshot restore also failed",
					failure
				);
				rollbackFailed.addSuppressed(rollbackFailure);
				throw rollbackFailed;
			}
			throw failure;
		}
	}

	public SmartAutoMapEngine.AutoMapResult result() {
		return result;
	}

	/** {@code false} when generate produced no document diff — must not enter history (BB-227). */
	public boolean documentChanged() {
		return documentChanged;
	}

	@Override
	public boolean wasApplied() {
		return applied;
	}

	@Override
	public void execute() {
		if (applied || !documentChanged) {
			return;
		}
		try {
			restore(after, afterDurationSeconds);
			applied = true;
		} catch (RuntimeException | Error failure) {
			// BB-316: installing after failed — try restore before; dual fail → corrupt signal.
			try {
				restore(before, beforeDurationSeconds);
			} catch (RuntimeException | Error rollbackFailure) {
				CommandRollbackFailedException dual = new CommandRollbackFailedException(
					"Smart Auto-Map execute install failed and before-snapshot restore also failed",
					failure instanceof RuntimeException runtime ? runtime : new RuntimeException(failure)
				);
				dual.addSuppressed(rollbackFailure);
				throw dual;
			}
			if (failure instanceof RuntimeException runtime) {
				throw runtime;
			}
			throw new RuntimeException(failure);
		}
	}

	@Override
	public void undo() {
		if (!applied) {
			return;
		}
		restore(before, beforeDurationSeconds);
		applied = false;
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
		if (FORCE_RESTORE_FAIL_COUNT.get() > 0) {
			FORCE_RESTORE_FAIL_COUNT.decrementAndGet();
			throw new IllegalStateException("injected generation snapshot restore failure");
		}
		if (!snapshot.restore(timeline, layerManager)) {
			throw new IllegalStateException("generation snapshot restore refused required binds");
		}
		if (timeline != null) {
			timeline.setDurationSeconds(durationSeconds);
		}
	}
}
