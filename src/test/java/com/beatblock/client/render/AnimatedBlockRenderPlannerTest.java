package com.beatblock.client.render;

import com.beatblock.engine.AnimatedBlock;
import com.beatblock.testutil.MinecraftTestBootstrap;
import net.minecraft.block.Blocks;
import net.minecraft.util.math.BlockPos;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AnimatedBlockRenderPlannerTest {

	@BeforeAll
	static void bootstrap() {
		MinecraftTestBootstrap.ensureInitialized();
	}

	@Test
	void redundancySkipsStaticRestBlocksButKeepsTransformAndAppearanceOverride() {
		BlockPos pos = new BlockPos(10, 64, -5);
		AnimatedBlock rest = new AnimatedBlock(pos);
		assertTrue(AnimatedBlockRenderPlanner.isRedundantWithWorldBlock(pos, rest, rest.getPosition()));

		AnimatedBlock moved = new AnimatedBlock(pos);
		moved.setPosition(10.5, 64.2, -4.5);
		assertFalse(AnimatedBlockRenderPlanner.isRedundantWithWorldBlock(pos, moved, moved.getPosition()));

		AnimatedBlock rotated = new AnimatedBlock(pos);
		rotated.setRotationYaw(12f);
		assertFalse(AnimatedBlockRenderPlanner.isRedundantWithWorldBlock(pos, rotated, rotated.getPosition()));

		AnimatedBlock scaled = new AnimatedBlock(pos);
		scaled.setScale(1.15f);
		assertFalse(AnimatedBlockRenderPlanner.isRedundantWithWorldBlock(pos, scaled, scaled.getPosition()));

		AnimatedBlock flashed = new AnimatedBlock(pos);
		flashed.setAppearanceOverride(Blocks.GLOWSTONE.getDefaultState());
		assertFalse(AnimatedBlockRenderPlanner.isRedundantWithWorldBlock(pos, flashed, flashed.getPosition()));
	}

	@Test
	void frustumCullsBlocksBehindAndOutsideConeWhileKeepingInFront() {
		// Camera at (0, 64, 0) looking straight toward +Z (yaw=0, pitch=0)
		var frustum = AnimatedBlockRenderPlanner.ViewFrustum.fromYawPitch(
			0.0, 64.0, 0.0,
			0.0f, 0.0f,
			90.0, 16.0 / 9.0, 128.0
		);
		assertNotNull(frustum);

		Map<BlockPos, AnimatedBlock> frame = new LinkedHashMap<>();
		BlockPos inFront = new BlockPos(0, 64, 20);
		BlockPos behind = new BlockPos(0, 64, -15);
		BlockPos farSide = new BlockPos(80, 64, 10);
		BlockPos beyondFar = new BlockPos(0, 64, 200);
		BlockPos atRest = new BlockPos(1, 64, 20);

		frame.put(inFront, movedBlock(inFront));
		frame.put(behind, movedBlock(behind));
		frame.put(farSide, movedBlock(farSide));
		frame.put(beyondFar, movedBlock(beyondFar));
		frame.put(atRest, new AnimatedBlock(atRest));

		List<AnimatedBlockRenderPlanner.Candidate> pool = new ArrayList<>();
		List<AnimatedBlockRenderPlanner.Candidate> visible = new ArrayList<>();
		var stats = AnimatedBlockRenderPlanner.planFrame(frame, frustum, 0.0, 64.0, 0.0, 2048, pool, visible);

		assertEquals(5, stats.totalCandidates());
		assertEquals(1, stats.redundantSkipped());
		assertEquals(3, stats.frustumCulled());
		assertEquals(1, stats.renderedCount());
		assertEquals(0, stats.budgetTruncated());
		assertEquals(1, visible.size());
		assertEquals(inFront, visible.getFirst().orig);
	}

	@Test
	void budgetPrioritizesBlocksClosestToCameraAndReusesCandidatePool() {
		Map<BlockPos, AnimatedBlock> frame = new LinkedHashMap<>();
		int totalBlocks = 400;
		// Insert far blocks first so hash/insertion order differs from distance order
		for (int i = totalBlocks; i >= 1; i--) {
			BlockPos pos = new BlockPos(0, 64, i * 2);
			frame.put(pos, movedBlock(pos));
		}

		List<AnimatedBlockRenderPlanner.Candidate> pool = new ArrayList<>();
		List<AnimatedBlockRenderPlanner.Candidate> visible = new ArrayList<>();
		var stats = AnimatedBlockRenderPlanner.planFrame(
			frame, null, 0.0, 64.0, 0.0,
			AnimatedBlockRenderPlanner.MIN_DRAW_BUDGET,
			pool, visible
		);

		assertEquals(totalBlocks, stats.totalCandidates());
		assertEquals(AnimatedBlockRenderPlanner.MIN_DRAW_BUDGET, stats.renderedCount());
		assertEquals(totalBlocks - AnimatedBlockRenderPlanner.MIN_DRAW_BUDGET, stats.budgetTruncated());
		assertEquals(AnimatedBlockRenderPlanner.MIN_DRAW_BUDGET, visible.size());
		// Closest block z=2 must be first, z=512 (256*2) must be last
		assertEquals(2, visible.getFirst().orig.getZ());
		assertEquals(AnimatedBlockRenderPlanner.MIN_DRAW_BUDGET * 2, visible.getLast().orig.getZ());

		// Second smaller frame must reuse existing Candidate instances and clear tail references
		AnimatedBlockRenderPlanner.Candidate firstPooled = pool.getFirst();
		Map<BlockPos, AnimatedBlock> smallFrame = Map.of(new BlockPos(0, 64, 4), movedBlock(new BlockPos(0, 64, 4)));
		var stats2 = AnimatedBlockRenderPlanner.planFrame(smallFrame, null, 0.0, 64.0, 0.0, 2048, pool, visible);
		assertEquals(1, stats2.renderedCount());
		assertSame(firstPooled, visible.getFirst());
		assertNull(pool.get(1).orig);
		assertNull(pool.get(1).block);
	}

	@Test
	void largeScaleBlockStillPassesFrustumEdgeConservatively() {
		var frustum = AnimatedBlockRenderPlanner.ViewFrustum.fromYawPitch(
			0.0, 64.0, 0.0,
			0.0f, 0.0f,
			90.0, 1.0, 100.0
		);
		assertNotNull(frustum);
		// Slightly outside frustum center-point (x=12 at z=10, tan(45)=1 => plane at x=10),
		// but scaled 4x so bounding sphere reaches inside the frustum
		assertTrue(frustum.intersectsSphere(
			12.0, 64.5, 10.0,
			AnimatedBlockRenderPlanner.boundingSphereRadius(4.0f)
		));
		assertFalse(frustum.intersectsSphere(
			12.0, 64.5, 10.0,
			AnimatedBlockRenderPlanner.boundingSphereRadius(1.0f)
		));
	}

	private static AnimatedBlock movedBlock(BlockPos pos) {
		AnimatedBlock ab = new AnimatedBlock(pos);
		ab.setPosition(pos.getX() + 0.5, pos.getY() + 0.35, pos.getZ() + 0.5);
		return ab;
	}
}
