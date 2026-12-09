package com.beatblock.timeline.command.stageobject;

import com.beatblock.engine.RuntimeStageObject;
import com.beatblock.engine.StageObjectSystem;
import com.beatblock.engine.layer.BuildLayerManager;
import com.beatblock.timeline.StageObjectReferenceService;
import com.beatblock.timeline.Timeline;
import com.beatblock.timeline.command.AppliedCommand;
import org.jspecify.annotations.Nullable;

import java.util.Set;

/**
 * 删除独立 StageObject；可选在删除前清除 Timeline / AutoMap 等引用。
 * Refuses when a BuildLayer owns the StageObject (BB-211).
 */
public final class DeleteStageObjectCommand implements AppliedCommand {

	private final StageObjectSystem system;
	private final @Nullable Timeline timeline;
	private final @Nullable BuildLayerManager layerManager;
	private final String stageObjectId;
	private final boolean clearReferences;
	private @Nullable RuntimeStageObject snapshot;
	private StageObjectReferenceService.@Nullable MutationResult clearedReferences;
	private boolean applied;

	public DeleteStageObjectCommand(StageObjectSystem system, String stageObjectId) {
		this(system, null, null, stageObjectId, false);
	}

	public DeleteStageObjectCommand(
		StageObjectSystem system,
		@Nullable Timeline timeline,
		String stageObjectId,
		boolean clearReferences
	) {
		this(system, timeline, null, stageObjectId, clearReferences);
	}

	public DeleteStageObjectCommand(
		StageObjectSystem system,
		@Nullable Timeline timeline,
		@Nullable BuildLayerManager layerManager,
		String stageObjectId,
		boolean clearReferences
	) {
		this.system = system;
		this.timeline = timeline;
		this.layerManager = layerManager;
		this.stageObjectId = stageObjectId;
		this.clearReferences = clearReferences;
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
		if (system == null || stageObjectId == null || stageObjectId.isBlank()) {
			return;
		}
		if (layerManager != null && layerManager.findLayerOwningStageObject(stageObjectId) != null) {
			// BB-211: layer-owned StageObject must follow Layer lifecycle, not silent delete.
			return;
		}
		snapshot = system.get(stageObjectId);
		if (snapshot == null) {
			return;
		}
		clearedReferences = null;
		if (clearReferences && timeline != null) {
			clearedReferences = StageObjectReferenceService.clear(timeline, Set.of(stageObjectId));
		}
		if (!system.remove(stageObjectId)) {
			if (timeline != null && clearedReferences != null) {
				StageObjectReferenceService.restore(timeline, clearedReferences);
				clearedReferences = null;
			}
			snapshot = null;
			return;
		}
		applied = true;
	}

	@Override
	public void undo() {
		if (!applied || snapshot == null || system == null) {
			return;
		}
		if (!system.register(snapshot)) {
			// Identity conflict on undo — leave applied so history can surface corruption paths.
			return;
		}
		if (timeline != null && clearedReferences != null) {
			StageObjectReferenceService.restore(timeline, clearedReferences);
			clearedReferences = null;
		}
		applied = false;
	}
}
