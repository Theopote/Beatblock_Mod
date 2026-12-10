package com.beatblock.timeline.command.layer;

import com.beatblock.engine.layer.BuildLayer;
import com.beatblock.engine.layer.BuildLayerManager;
import com.beatblock.engine.layer.LayerVisibilityState;
import com.beatblock.timeline.command.AppliedCommand;
import com.beatblock.timeline.command.CommandManager;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.World;

import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;

/**
 * 从当前选区创建图层（初始 FREE_HIDDEN，世界方块写为空气）。
 * <p>
 * Undo 使用与删除相同的恢复确认契约；仅在创建时确认从未写入世界时才直接 dissolve（BB-219）。
 * Redo 保留原 Layer / StageObject 身份；异步完成前必须先通过历史资格校验（BB-230）。
 */
public final class CreateLayerCommand implements AppliedCommand {

	private final BuildLayerManager manager;
	private final @Nullable CommandManager commandManager;
	private final String name;
	private final List<BlockPos> blocks;
	private @Nullable BuildLayer created;
	private boolean wroteWorldAtCreate;
	private boolean applied;
	private boolean ownsPendingDelete;

	public CreateLayerCommand(BuildLayerManager manager, String name, List<BlockPos> blocks) {
		this(manager, name, blocks, null);
	}

	public CreateLayerCommand(
		BuildLayerManager manager,
		String name,
		List<BlockPos> blocks,
		@Nullable CommandManager commandManager
	) {
		this.manager = manager;
		this.name = name;
		this.blocks = blocks != null ? List.copyOf(blocks) : List.of();
		this.commandManager = commandManager;
	}

	public @Nullable BuildLayer getCreatedLayer() {
		return created;
	}

	@Override
	public boolean wasApplied() {
		return applied;
	}

	@Override
	public void execute() {
		if (manager == null || blocks.isEmpty()) {
			return;
		}
		if (applied) {
			return;
		}
		if (created != null) {
			// Redo: restore the same layer / stage identity (BB-219 / BB-235).
			BuildLayer existing = manager.get(created.getId());
			if (existing != null && existing != created) {
				return;
			}
			if (existing == null) {
				if (!manager.registerRestored(created)) {
					return;
				}
				if (wroteWorldAtCreate) {
					World world = BuildLayerManager.currentWorld();
					if (world == null) {
						manager.dissolveLayer(created);
						return;
					}
					if (!manager.hideLayer(created, world)) {
						manager.dissolveLayer(created);
						return;
					}
				} else {
					created.setState(LayerVisibilityState.FREE_HIDDEN);
				}
			}
			applied = true;
			return;
		}
		World worldAtCreate = BuildLayerManager.currentWorld();
		created = manager.createFromSelection(name, new ArrayList<>(blocks));
		if (created == null) {
			return;
		}
		wroteWorldAtCreate = worldAtCreate != null;
		applied = true;
	}

	@Override
	public void undo() {
		if (!applied || created == null || manager == null) {
			return;
		}
		World world = BuildLayerManager.currentWorld();
		boolean wasPending = manager.isDeletePending(created.getId());
		if (!wroteWorldAtCreate && !wasPending) {
			manager.dissolveLayer(created);
			applied = false;
			return;
		}
		boolean deleted = manager.deleteLayer(created, world);
		if (deleted) {
			applied = false;
			return;
		}
		if (!wasPending && manager.isDeletePending(created.getId())) {
			if (commandManager != null
				&& !commandManager.beginPending(this, CommandManager.PendingKind.UNDO)) {
				manager.cancelPendingDelete(created.getId());
				return;
			}
			ownsPendingDelete = true;
			manager.onDeleteSettled(created.getId(), this::onRestoreReadyForUndo);
			return;
		}
		if (wasPending && manager.tryBindDeleteSettledListener(
			created.getId(), this::onRestoreReadyForUndo)
		) {
			if (commandManager != null
				&& !commandManager.beginPending(this, CommandManager.PendingKind.UNDO)) {
				manager.cancelPendingDelete(created.getId());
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
		if (!success || created == null) {
			releasePendingUndo(created != null ? created.getId() : null);
			return;
		}
		// BB-230: history eligibility before document mutation.
		if (commandManager != null && !commandManager.canCompletePendingUndo(this)) {
			releasePendingUndo(created.getId());
			return;
		}
		if (!manager.isPendingDeleteReady(created.getId())
			|| !manager.commitPendingDelete(created.getId())) {
			releasePendingUndo(created.getId());
			return;
		}
		applied = false;
		ownsPendingDelete = false;
		if (commandManager != null) {
			commandManager.completePendingUndo(this);
		}
	}

	/** Keep layer / restore duty; release CommandManager gate only for this command (BB-240). */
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
