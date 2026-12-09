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
 * Redo 保留原 Layer / StageObject 身份。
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
			// Redo: restore the same layer / stage identity (BB-219).
			if (manager.get(created.getId()) == null) {
				manager.registerRestored(created);
				if (wroteWorldAtCreate) {
					World world = BuildLayerManager.currentWorld();
					if (world != null) {
						manager.hideLayer(created, world);
					} else {
						created.setState(LayerVisibilityState.FREE_HIDDEN);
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
		if (!wroteWorldAtCreate) {
			// Create never wrote the world in this session — tear down registration only.
			manager.dissolveLayer(created);
			applied = false;
			return;
		}
		World world = BuildLayerManager.currentWorld();
		boolean wasPending = manager.isDeletePending(created.getId());
		boolean deleted = manager.deleteLayer(created, world);
		if (deleted) {
			applied = false;
			return;
		}
		if (!wasPending && manager.isDeletePending(created.getId())) {
			ownsPendingDelete = true;
			manager.onDeleteSettled(created.getId(), this::onRestoreReadyForUndo);
			// Stay applied until settle + completePendingUndo (BB-219).
			return;
		}
		// Cannot start restore (e.g. no world) — refuse undo; stacks stay put.
	}

	private void onRestoreReadyForUndo(boolean success) {
		if (!success || !ownsPendingDelete || created == null) {
			ownsPendingDelete = false;
			return;
		}
		if (commandManager != null && commandManager.isHistoryCorrupt()) {
			manager.cancelPendingDelete(created.getId());
			ownsPendingDelete = false;
			return;
		}
		if (!manager.commitPendingDelete(created.getId())) {
			ownsPendingDelete = false;
			return;
		}
		applied = false;
		ownsPendingDelete = false;
		if (commandManager != null) {
			commandManager.completePendingUndo(this);
		}
	}
}
