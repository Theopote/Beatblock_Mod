package com.beatblock.timeline.command;

import com.beatblock.audio.analysis.AudioFeatureTimeline;
import com.beatblock.automap.engine.AutoMapSettings;
import com.beatblock.automap.engine.SmartAutoMapEngine;
import com.beatblock.engine.layer.BuildLayerManager;
import com.beatblock.timeline.Timeline;

import org.jspecify.annotations.Nullable;


/**
 * One Smart AutoMap generate = one Undo/Redo step via before/after document snapshots.
 * <p>
 * BB-212: generation mutates only while capturing the after-snapshot, then restores the
 * before-state before returning. {@link CommandManager#execute} applies the after-snapshot;
 * if history refuses the command, the live document never stays mutated.
 * <p>
 * Delegates the snapshot transaction to {@link DocumentSnapshotCommand} so all generation
 * entry points share one restore / dual-fail mechanism.
 */
public final class SmartAutoMapGenerateCommand implements AppliedCommand {

	private final DocumentSnapshotCommand<SmartAutoMapEngine.AutoMapResult> delegate;

	private SmartAutoMapGenerateCommand(DocumentSnapshotCommand<SmartAutoMapEngine.AutoMapResult> delegate) {
		this.delegate = delegate;
	}

	public static void armRestoreFailureForTest() {
		DocumentSnapshotCommand.armRestoreFailureForTest();
	}

	/** Fail the next {@code count} restore attempts (for execute install dual-fail). */
	public static void armRestoreFailuresForTest(int count) {
		DocumentSnapshotCommand.armRestoreFailuresForTest(count);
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
		DocumentSnapshotCommand<SmartAutoMapEngine.AutoMapResult> command =
			DocumentSnapshotCommand.runAndCapture(
				timeline,
				layerManager,
				() -> SmartAutoMapEngine.generate(featureTimeline, settings, timeline, layerManager)
			);
		return new SmartAutoMapGenerateCommand(command);
	}

	public SmartAutoMapEngine.AutoMapResult result() {
		SmartAutoMapEngine.AutoMapResult result = delegate.result();
		return result != null ? result : new SmartAutoMapEngine.AutoMapResult(0, 0, 0, 0, "");
	}

	/** {@code false} when generate produced no document diff — must not enter history (BB-227). */
	public boolean documentChanged() {
		return delegate.documentChanged();
	}

	@Override
	public boolean wasApplied() {
		return delegate.wasApplied();
	}

	@Override
	public void execute() {
		delegate.execute();
	}

	@Override
	public void undo() {
		delegate.undo();
	}
}
