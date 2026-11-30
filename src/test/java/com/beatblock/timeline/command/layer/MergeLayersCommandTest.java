package com.beatblock.timeline.command.layer;

import com.beatblock.engine.RuntimeStageObject;
import com.beatblock.engine.StageObjectSystem;
import com.beatblock.engine.layer.BuildLayer;
import com.beatblock.engine.layer.BuildLayerManager;
import com.beatblock.engine.layer.LayerVisibilityState;
import com.beatblock.testutil.MinecraftTestBootstrap;
import net.minecraft.block.Blocks;
import net.minecraft.nbt.NbtCompound;
import net.minecraft.util.math.BlockPos;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;

class MergeLayersCommandTest {

	@BeforeAll
	static void bootstrapMinecraft() {
		MinecraftTestBootstrap.ensureInitialized();
	}

	@Test
	void undoRestoresContainerSnapshotsForEachSourceLayer() {
		BlockPos firstPos = new BlockPos(1, 64, 2);
		BlockPos secondPos = new BlockPos(2, 64, 2);
		BuildLayerManager manager = new BuildLayerManager(new StageObjectSystem());
		manager.registerRestored(layer("first", firstPos, "First chest"));
		manager.registerRestored(layer("second", secondPos, "Second chest"));
		MergeLayersCommand command = new MergeLayersCommand(
			manager, List.of("first", "second"), "Merged");

		command.execute();
		BuildLayer merged = command.getMergedLayer();
		assertNotNull(merged);
		assertEquals("First chest", merged.getCapturedBlockEntityNbt().get(firstPos)
			.getString("CustomName").orElseThrow());
		assertEquals("Second chest", merged.getCapturedBlockEntityNbt().get(secondPos)
			.getString("CustomName").orElseThrow());

		command.undo();
		assertNull(command.getMergedLayer());
		assertEquals("First chest", manager.get("first").getCapturedBlockEntityNbt().get(firstPos)
			.getString("CustomName").orElseThrow());
		assertEquals("Second chest", manager.get("second").getCapturedBlockEntityNbt().get(secondPos)
			.getString("CustomName").orElseThrow());
	}

	private static BuildLayer layer(String id, BlockPos pos, String customName) {
		RuntimeStageObject stage = StageObjectSystem.fromBlocks(id + "-stage", id, List.of(pos));
		NbtCompound nbt = new NbtCompound();
		nbt.putString("CustomName", customName);
		return new BuildLayer(
			id, id, stage, LayerVisibilityState.FREE_HIDDEN,
			Map.of(pos, Blocks.CHEST.getDefaultState()), Map.of(pos, nbt), null);
	}
}
