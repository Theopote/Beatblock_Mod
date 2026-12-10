package com.beatblock.timeline.command.layer;

import com.beatblock.engine.layer.BuildLayer;
import com.beatblock.engine.layer.BuildLayerManager;
import com.beatblock.engine.layer.LayerVisibilityState;
import com.beatblock.timeline.StageObjectReferenceService;
import com.beatblock.timeline.Timeline;
import com.beatblock.timeline.command.AppliedCommand;
import com.beatblock.timeline.command.CommandManager;
import org.jspecify.annotations.Nullable;

import net.minecraft.world.World;

import java.util.Set;

/**
 * 删除图层（FREE_HIDDEN 必须先等世界恢复确认，BB-204 / BB-216）。
 * <p>
 * FREE_HIDDEN 删除会异步等待 {@code showLayer} 恢复成功后再移除 Layer / StageObject /
 * 方块所有权；恢复失败时保留图层与恢复责任，且不进入撤销历史。
 * 文档引用清理与历史提交只在 {@link BuildLayerManager#commitPendingDelete} 与
 * {@link CommandManager#completePendingCommit} 同一提交边界内完成。
 * 完成前必须先通过历史资格校验（BB-230）；仅 READY 可 commit（BB-231）。
 */
public final class DeleteLayerCommand implements AppliedCommand {

	private final BuildLayerManager manager;
	private final @Nullable Timeline timeline;
	private final @Nullable CommandManager commandManager;
	private final String layerId;
	private final boolean clearReferences;
	private @Nullable BuildLayer snapshot;
	private @Nullable LayerVisibilityState previousState;
	private StageObjectReferenceService.@Nullable MutationResult clearedReferences;
	private @Nullable String clearedStageObjectId;
	private boolean applied;
	private boolean commitAfterRestore;
	private boolean ownsPendingDelete;

	public DeleteLayerCommand(BuildLayerManager manager, String layerId) {
		this(manager, layerId, null, false, null);
	}

	public DeleteLayerCommand(
		BuildLayerManager manager,
		String layerId,
		@Nullable Timeline timeline,
		boolean clearReferences
	) {
		this(manager, layerId, timeline, clearReferences, null);
	}

	public DeleteLayerCommand(
		BuildLayerManager manager,
		String layerId,
		@Nullable Timeline timeline,
		boolean clearReferences,
		@Nullable CommandManager commandManager
	) {
		this.manager = manager;
		this.layerId = layerId;
		this.timeline = timeline;
		this.clearReferences = clearReferences;
		this.commandManager = commandManager;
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
		if (commitAfterRestore) {
			if (manager == null || !manager.isPendingDeleteReady(layerId)
				|| !manager.commitPendingDelete(layerId)) {
				return;
			}
			clearReferencesIfNeeded();
			applied = true;
			commitAfterRestore = false;
			ownsPendingDelete = false;
			return;
		}
		BuildLayer layer = manager != null ? manager.get(layerId) : null;
		if (layer == null || !layer.canDelete()) {
			return;
		}
		previousState = layer.getState();
		snapshot = layer;
		clearedStageObjectId = layer.getStageObjectId();
		clearedReferences = null;

		World world = BuildLayerManager.currentWorld();
		boolean wasPending = manager.isDeletePending(layerId);
		boolean deleted = manager.deleteLayer(layer, world);
		if (deleted) {
			clearReferencesIfNeeded();
			applied = true;
			return;
		}
		if (!wasPending && manager.isDeletePending(layerId)) {
			if (commandManager != null
				&& !commandManager.beginPending(this, CommandManager.PendingKind.COMMIT)) {
				manager.cancelPendingDelete(layerId);
				return;
			}
			ownsPendingDelete = true;
			manager.onDeleteSettled(layerId, this::onRestoreReady);
		} else if (wasPending && manager.tryBindDeleteSettledListener(layerId, this::onRestoreReady)) {
			if (commandManager != null
				&& !commandManager.beginPending(this, CommandManager.PendingKind.COMMIT)) {
				manager.cancelPendingDelete(layerId);
				ownsPendingDelete = false;
				return;
			}
			ownsPendingDelete = true;
		}
	}

	private void onRestoreReady(boolean success) {
		if (!ownsPendingDelete) {
			return;
		}
		if (!success) {
			releasePendingCommit();
			return;
		}
		if (commandManager != null) {
			if (!commandManager.canCompletePendingCommit(this)) {
				releasePendingCommit();
				return;
			}
			commitAfterRestore = true;
			boolean committed = commandManager.completePendingCommit(this);
			if (!committed) {
				releasePendingCommit();
			}
			return;
		}
		if (manager.isPendingDeleteReady(layerId) && manager.commitPendingDelete(layerId)) {
			clearReferencesIfNeeded();
			applied = true;
		}
		commitAfterRestore = false;
		ownsPendingDelete = false;
	}

	/** Keep layer / restore duty; release CommandManager gate only for this command (BB-240). */
	private void releasePendingCommit() {
		manager.cancelPendingDelete(layerId);
		commitAfterRestore = false;
		ownsPendingDelete = false;
		if (commandManager != null) {
			commandManager.cancelPending(this);
		}
	}

	@Override
	public void undo() {
		if (!applied || snapshot == null || manager == null) {
			return;
		}
		BuildLayer existing = manager.get(snapshot.getId());
		if (existing != null && existing != snapshot) {
			return;
		}
		if (existing == null) {
			if (!manager.registerRestored(snapshot)) {
				return;
			}
		}
		if (previousState == LayerVisibilityState.FREE_HIDDEN) {
			World world = BuildLayerManager.currentWorld();
			if (world == null) {
				// Headless / disconnected: restore identity as FREE_HIDDEN without world writes.
				snapshot.setState(LayerVisibilityState.FREE_HIDDEN);
			} else if (!manager.hideLayer(snapshot, world)) {
				if (existing == null) {
					manager.dissolveLayer(snapshot);
				}
				return;
			}
		}
		if (timeline != null && clearedReferences != null) {
			StageObjectReferenceService.restore(timeline, clearedReferences);
			clearedReferences = null;
		}
		applied = false;
	}

	private void clearReferencesIfNeeded() {
		if (!clearReferences || timeline == null
			|| clearedStageObjectId == null || clearedStageObjectId.isBlank()) {
			return;
		}
		clearedReferences = StageObjectReferenceService.clear(
			timeline, Set.of(clearedStageObjectId));
	}
}
