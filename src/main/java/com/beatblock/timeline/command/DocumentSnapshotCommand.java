package com.beatblock.timeline.command;

import com.beatblock.engine.layer.BuildLayerManager;
import com.beatblock.timeline.Timeline;
import com.beatblock.timeline.generation.GenerationDocumentSnapshot;
import com.beatblock.timeline.generation.TimelineDraftWriter;

import org.jspecify.annotations.Nullable;

import java.util.function.Supplier;

/**
 * Generic before/after {@link GenerationDocumentSnapshot} transaction for any generation
 * mutation (Section Edit, Toolbar AutoMap, and Smart AutoMap via wrapper).
 * <p>
 * Capture before → mutate under {@link TimelineDraftWriter#runWithoutUndo} → capture after →
 * restore before. {@link CommandManager#execute} installs after; failure restores before
 * (dual restore failure → {@link CommandRollbackFailedException}).
 */
public final class DocumentSnapshotCommand<T> implements AppliedCommand {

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
	private final @Nullable T result;
	private final boolean documentChanged;
	private volatile boolean applied;

	private DocumentSnapshotCommand(
		@Nullable Timeline timeline,
		@Nullable BuildLayerManager layerManager,
		GenerationDocumentSnapshot before,
		GenerationDocumentSnapshot after,
		double beforeDurationSeconds,
		double afterDurationSeconds,
		@Nullable T result,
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
		this.result = result;
		this.documentChanged = documentChanged;
		this.applied = applied;
	}

	/**
	 * Capture before, run {@code mutation} into {@code timeline}, capture after, then restore before.
	 * Returned command is <em>not</em> applied — {@link #execute()} installs the after snapshot.
	 */
	public static <T> DocumentSnapshotCommand<T> runAndCapture(
		@Nullable Timeline timeline,
		@Nullable BuildLayerManager layerManager,
		Supplier<T> mutation
	) {
		if (mutation == null) {
			throw new IllegalArgumentException("mutation");
		}
		GenerationDocumentSnapshot before = GenerationDocumentSnapshot.capture(timeline, layerManager);
		double beforeDurationSeconds = timeline != null ? timeline.getDurationSeconds() : 0.0;
		try {
			T result = TimelineDraftWriter.runWithoutUndo(mutation);
			GenerationDocumentSnapshot after = GenerationDocumentSnapshot.capture(timeline, layerManager);
			double afterDurationSeconds = timeline != null ? timeline.getDurationSeconds() : 0.0;
			boolean changed = !before.sameDocumentContent(after)
				|| Double.compare(beforeDurationSeconds, afterDurationSeconds) != 0;
			restore(before, timeline, layerManager, beforeDurationSeconds);
			return new DocumentSnapshotCommand<>(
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
				CommandRollbackFailedException rollbackFailed = new CommandRollbackFailedException(
					"Document mutation failed and snapshot restore also failed",
					failure instanceof RuntimeException runtime ? runtime : new RuntimeException(failure)
				);
				rollbackFailed.addSuppressed(rollbackFailure);
				throw rollbackFailed;
			}
			if (failure instanceof RuntimeException runtime) {
				throw runtime;
			}
			throw failure;
		}
	}

	public @Nullable T result() {
		return result;
	}

	/** {@code false} when mutation produced no document diff — must not enter history. */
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
			try {
				restore(before, beforeDurationSeconds);
			} catch (RuntimeException | Error rollbackFailure) {
				CommandRollbackFailedException dual = new CommandRollbackFailedException(
					"Document execute install failed and before-snapshot restore also failed",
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
