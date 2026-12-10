package com.beatblock.timeline.command.layer;

import com.beatblock.engine.layer.BuildLayer;
import com.beatblock.engine.layer.BuildLayerManager;
import com.beatblock.engine.RuntimeStageObject;
import com.beatblock.timeline.command.AppliedCommand;
import com.beatblock.timeline.command.CommandManager;
import net.minecraft.world.World;
import org.jspecify.annotations.Nullable;

/**
 * 为已有 StageObject 启用 Build / Reveal（附加 BuildLayer 包装）。
 * Undo 与 {@link CreateLayerCommand} 共用 delete-after-restore + pending 完成契约（BB-232）。
 */
public final class AttachBuildRevealCommand implements AppliedCommand {

	private final BuildLayerManager manager;
	private final @Nullable CommandManager commandManager;
	private final RuntimeStageObject stageObject;
	private final String layerName;
	private @Nullable BuildLayer attached;
	private boolean applied;
	private boolean ownsPendingDelete;

	public AttachBuildRevealCommand(
		BuildLayerManager manager,
		RuntimeStageObject stageObject,
		String layerName
	) {
		this(manager, stageObject, layerName, null);
	}

	public AttachBuildRevealCommand(
		BuildLayerManager manager,
		RuntimeStageObject stageObject,
		String layerName,
		@Nullable CommandManager commandManager
	) {
		this.manager = manager;
		this.stageObject = stageObject;
		this.layerName = layerName != null ? layerName.trim() : "";
		this.commandManager = commandManager;
	}

	public @Nullable BuildLayer getAttachedLayer() {
		return attached;
	}

	@Override
	public boolean wasApplied() {
		return applied;
	}

	@Override
	public void execute() {
		if (manager == null || stageObject == null || applied) {
			return;
		}
			if (attached != null) {
				BuildLayer existing = manager.get(attached.getId());
				if (existing != null && existing != attached) {
					return;
				}
				if (existing == null) {
					if (!manager.registerRestored(attached)) {
						return;
					}
					World world = BuildLayerManager.currentWorld();
					if (world == null || !manager.hideLayer(attached, world)) {
						// Keep the user's original StageObject — only drop the layer wrap (BB-242).
						manager.discardRestoredKeepStageObject(attached);
						return;
					}
				}
				applied = true;
				return;
			}
		if (manager.findLayerOwningStageObject(stageObject.getId()) != null) {
			return;
		}
		attached = manager.attachBuildReveal(stageObject, layerName);
		applied = attached != null;
	}

	@Override
	public void undo() {
		if (!applied || attached == null || manager == null) {
			return;
		}
		World world = BuildLayerManager.currentWorld();
		boolean wasPending = manager.isDeletePending(attached.getId());
		boolean removed = manager.removeLayerKeepStageObject(attached, world);
		if (removed) {
			applied = false;
			return;
		}
		if (!wasPending && manager.isDeletePending(attached.getId())) {
			if (commandManager != null
				&& !commandManager.beginPending(this, CommandManager.PendingKind.UNDO)) {
				manager.cancelPendingDelete(attached.getId());
				return;
			}
			ownsPendingDelete = true;
			manager.onDeleteSettled(attached.getId(), this::onRestoreReadyForUndo);
		} else if (wasPending && manager.tryBindDeleteSettledListener(
			attached.getId(), this::onRestoreReadyForUndo)
		) {
			if (commandManager != null
				&& !commandManager.beginPending(this, CommandManager.PendingKind.UNDO)) {
				manager.cancelPendingDelete(attached.getId());
				ownsPendingDelete = false;
				return;
			}
			ownsPendingDelete = true;
		}
	}

	private void onRestoreReadyForUndo(boolean success) {
		if (!ownsPendingDelete) {
			return;
		}
		if (!success || attached == null) {
			releasePendingUndo(attached != null ? attached.getId() : null);
			return;
		}
		if (commandManager != null && !commandManager.canCompletePendingUndo(this)) {
			releasePendingUndo(attached.getId());
			return;
		}
		if (!manager.isPendingDeleteReady(attached.getId())
			|| !manager.commitPendingDelete(attached.getId())) {
			releasePendingUndo(attached.getId());
			return;
		}
		applied = false;
		ownsPendingDelete = false;
		if (commandManager != null) {
			commandManager.completePendingUndo(this);
		}
	}

	/** Keep layer / StageObject; release CommandManager gate only for this command (BB-240). */
	private void releasePendingUndo(@Nullable String layerId) {
		ownsPendingDelete = false;
		if (layerId != null) {
			manager.cancelPendingDelete(layerId);
		}
		if (commandManager != null) {
			commandManager.cancelPending(this);
		}
	}
}
