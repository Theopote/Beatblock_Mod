package com.beatblock.client.render;

import com.beatblock.BeatBlock;
import com.beatblock.engine.AnimatedBlock;
import com.beatblock.ui.preferences.UiPreferences;
import net.minecraft.block.BlockState;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.render.BlockRenderLayers;
import net.minecraft.client.render.Camera;
import net.minecraft.client.render.VertexConsumer;
import net.minecraft.client.render.VertexConsumerProvider;
import net.minecraft.client.render.block.BlockRenderManager;
import net.minecraft.client.render.model.BlockModelPart;
import net.minecraft.client.util.math.MatrixStack;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.RotationAxis;
import net.minecraft.util.math.Vec3d;
import net.minecraft.util.math.random.Random;
import org.joml.Vector3fc;
import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * 将 {@link com.beatblock.engine.BlockAnimationEngine#getCurrentFrameBlocks()} 画成真实方块模型。
 * 使用 {@link BlockRenderManager#renderBlock} 并在<strong>原始格位</strong>采样生物群系/环境光，
 * 避免 {@link BlockRenderManager#renderBlockAsEntity} 无 BlockPos 时色调与生态不一致。
 * <p>
 * 渲染前经 {@link AnimatedBlockRenderPlanner} 执行冗余过滤、视锥剔除与按相机距离优先的预算控制，
 * 并复用渲染线程缓存集合与 {@link Random}，消除每帧逐方块堆分配。
 */
public final class BeatBlockAnimatedBlocksRenderer {

	/** Dynamic FOV (sprint/speed/flying) + edge safety multiplier so animated blocks never pop out. */
	private static final double FOV_DYNAMIC_MARGIN_SCALE = 1.25;
	private static final double FOV_SAFETY_PAD_DEG = 8.0;
	private static final double FAR_PLANE_EXTRA_BLOCKS = 48.0;

	/** Render-thread-only scratch buffers reused across frames. */
	private static final List<AnimatedBlockRenderPlanner.Candidate> CANDIDATE_POOL = new ArrayList<>();
	private static final List<AnimatedBlockRenderPlanner.Candidate> VISIBLE_SCRATCH = new ArrayList<>();
	private static final List<BlockModelPart> PARTS_SCRATCH = new ArrayList<>();
	private static final Random REUSABLE_RANDOM = Random.createLocal();

	private static volatile AnimatedBlockRenderPlanner.RenderStats lastStats =
		AnimatedBlockRenderPlanner.RenderStats.empty(AnimatedBlockRenderPlanner.DEFAULT_DRAW_BUDGET);

	private BeatBlockAnimatedBlocksRenderer() {}

	public static AnimatedBlockRenderPlanner.RenderStats getLastRenderStats() {
		return lastStats;
	}

	public static void render(MatrixStack matrices, VertexConsumerProvider consumers) {
		int budget = UiPreferences.animatedBlockRenderBudget();
		var engine = BeatBlock.getContext().blockAnimationEngine();
		if (engine == null) {
			lastStats = AnimatedBlockRenderPlanner.RenderStats.empty(budget);
			return;
		}
		MinecraftClient mc = MinecraftClient.getInstance();
		var clientWorld = mc.world;
		if (clientWorld == null || mc.gameRenderer == null || mc.getBlockRenderManager() == null) {
			lastStats = AnimatedBlockRenderPlanner.RenderStats.empty(budget);
			return;
		}
		Map<BlockPos, AnimatedBlock> frame = engine.getCurrentFrameBlocks();
		if (frame == null || frame.isEmpty()) {
			clearCandidatePool();
			lastStats = AnimatedBlockRenderPlanner.RenderStats.empty(budget);
			return;
		}

		Camera camera = mc.gameRenderer.getCamera();
		Vec3d cam = camera.getCameraPos();
		AnimatedBlockRenderPlanner.ViewFrustum frustum = buildViewFrustum(mc, camera, cam);

		AnimatedBlockRenderPlanner.RenderStats planned = AnimatedBlockRenderPlanner.planFrame(
			frame,
			frustum,
			cam.x,
			cam.y,
			cam.z,
			budget,
			CANDIDATE_POOL,
			VISIBLE_SCRATCH
		);

		BlockRenderManager drm = mc.getBlockRenderManager();
		int rendered = 0;

		for (int i = 0, n = VISIBLE_SCRATCH.size(); i < n; i++) {
			AnimatedBlockRenderPlanner.Candidate candidate = VISIBLE_SCRATCH.get(i);
			BlockPos orig = candidate.orig;
			AnimatedBlock ab = candidate.block;
			if (orig == null || ab == null) {
				continue;
			}
			if (clientWorld.getChunkAsView(orig.getX() >> 4, orig.getZ() >> 4) == null) {
				continue;
			}
			BlockState worldState = clientWorld.getBlockState(orig);
			BlockState override = ab.getAppearanceOverride();
			BlockState state = override != null ? override : worldState;
			if (state.isAir()) {
				continue;
			}

			Vec3d anim = ab.getPosition();
			double minX = anim.x - 0.5;
			double minY = anim.y;
			double minZ = anim.z - 0.5;

			var model = drm.getModel(state);
			REUSABLE_RANDOM.setSeed(orig.asLong());
			PARTS_SCRATCH.clear();
			model.addParts(REUSABLE_RANDOM, PARTS_SCRATCH);
			if (PARTS_SCRATCH.isEmpty()) {
				continue;
			}

			VertexConsumer buffer = consumers.getBuffer(BlockRenderLayers.getMovingBlockLayer(state));

			matrices.push();
			matrices.translate(minX - cam.x, minY - cam.y, minZ - cam.z);
			matrices.translate(0.5, 0.5, 0.5);
			matrices.multiply(RotationAxis.POSITIVE_Y.rotationDegrees(ab.getRotationYaw()));
			matrices.multiply(RotationAxis.POSITIVE_X.rotationDegrees(ab.getRotationPitch()));
			float s = ab.getScale();
			matrices.scale(s, s, s);
			matrices.translate(-0.5, -0.5, -0.5);

			// cull=false：避免与邻近几何相交时背面被裁切发暗
			drm.renderBlock(state, orig, clientWorld, matrices, buffer, false, PARTS_SCRATCH);
			matrices.pop();
			rendered++;
		}

		VISIBLE_SCRATCH.clear();
		PARTS_SCRATCH.clear();
		clearCandidatePool();

		lastStats = new AnimatedBlockRenderPlanner.RenderStats(
			planned.totalCandidates(),
			planned.redundantSkipped(),
			planned.frustumCulled(),
			rendered,
			planned.budgetTruncated(),
			planned.maxDrawBudget()
		);
	}

	private static void clearCandidatePool() {
		for (int i = 0, n = CANDIDATE_POOL.size(); i < n; i++) {
			CANDIDATE_POOL.get(i).clear();
		}
	}

	private static AnimatedBlockRenderPlanner.@Nullable ViewFrustum buildViewFrustum(
		MinecraftClient mc,
		Camera camera,
		Vec3d camPos
	) {
		if (!camera.isReady()) {
			return null;
		}
		Vector3fc fwd = camera.getHorizontalPlane();
		Vector3fc up = camera.getVerticalPlane();
		Vector3fc side = camera.getDiagonalPlane();
		int fbW = mc.getWindow() != null ? Math.max(1, mc.getWindow().getFramebufferWidth()) : 16;
		int fbH = mc.getWindow() != null ? Math.max(1, mc.getWindow().getFramebufferHeight()) : 9;
		double aspect = (double) fbW / fbH;
		double baseFov = mc.options != null ? mc.options.getFov().getValue().doubleValue() : 70.0;
		double conservativeFov = Math.min(165.0, baseFov * FOV_DYNAMIC_MARGIN_SCALE + FOV_SAFETY_PAD_DEG);
		double farPlane = mc.options != null
			? mc.options.getClampedViewDistance() * 16.0 + FAR_PLANE_EXTRA_BLOCKS
			: 256.0;

		return AnimatedBlockRenderPlanner.ViewFrustum.fromBasis(
			camPos.x, camPos.y, camPos.z,
			fwd.x(), fwd.y(), fwd.z(),
			up.x(), up.y(), up.z(),
			side.x(), side.y(), side.z(),
			conservativeFov,
			aspect,
			farPlane
		);
	}
}
