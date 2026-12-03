package com.beatblock.client.render;

import com.beatblock.engine.AnimatedBlock;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Vec3d;
import org.jspecify.annotations.Nullable;

import java.util.Comparator;
import java.util.List;
import java.util.Map;

/**
 * Pure-Java visibility culling, redundancy filtering, and distance-prioritized budget planning
 * for {@link BeatBlockAnimatedBlocksRenderer}.
 * <p>
 * Designed to avoid per-block heap allocations on the hot render path by reusing caller-owned
 * {@link Candidate} pools and primitive frustum plane math.
 */
public final class AnimatedBlockRenderPlanner {

	static final double REST_EPS_SQ = 1e-8;
	static final float ANGLE_EPS = 1e-2f;
	static final float SCALE_EPS = 1e-2f;
	private static final double HALF_DIAG_UNIT_CUBE = 0.8660254037844387; // sqrt(3) / 2
	private static final double BOUNDING_SPHERE_PAD = 0.05;
	private static final double MIN_NEAR_PLANE = 0.05;

	public static final int DEFAULT_DRAW_BUDGET = 2048;
	public static final int MIN_DRAW_BUDGET = 256;
	public static final int MAX_DRAW_BUDGET = 16384;

	private static final Comparator<Candidate> DISTANCE_THEN_POS = (a, b) -> {
		int cmp = Double.compare(a.distanceSq, b.distanceSq);
		if (cmp != 0) {
			return cmp;
		}
		return Long.compare(a.posLong, b.posLong);
	};

	/** Reusable mutable holder owned by the render thread to avoid per-frame allocations. */
	public static final class Candidate {
		@Nullable BlockPos orig;
		@Nullable AnimatedBlock block;
		double distanceSq;
		long posLong;

		void set(BlockPos orig, AnimatedBlock block, double distanceSq) {
			this.orig = orig;
			this.block = block;
			this.distanceSq = distanceSq;
			this.posLong = orig.asLong();
		}

		void clear() {
			this.orig = null;
			this.block = null;
			this.distanceSq = 0.0;
			this.posLong = 0L;
		}
	}

	/** Per-frame animated block rendering telemetry exposed to PerformanceMonitor. */
	public record RenderStats(
		int totalCandidates,
		int redundantSkipped,
		int frustumCulled,
		int renderedCount,
		int budgetTruncated,
		int maxDrawBudget
	) {
		public static RenderStats empty(int maxDrawBudget) {
			return new RenderStats(0, 0, 0, 0, 0, clampBudget(maxDrawBudget));
		}
	}

	/**
	 * Lightweight analytical perspective frustum for zero-allocation bounding-sphere culling.
	 * Uses symmetric |x| and |y| tests so side/up basis sign conventions never flip culling.
	 */
	public record ViewFrustum(
		double camX,
		double camY,
		double camZ,
		double fwdX,
		double fwdY,
		double fwdZ,
		double upX,
		double upY,
		double upZ,
		double sideX,
		double sideY,
		double sideZ,
		double tanHalfFovX,
		double secHalfFovX,
		double tanHalfFovY,
		double secHalfFovY,
		double nearPlane,
		double farPlane
	) {
		public static @Nullable ViewFrustum fromBasis(
			double camX,
			double camY,
			double camZ,
			double fwdX,
			double fwdY,
			double fwdZ,
			double upX,
			double upY,
			double upZ,
			double sideX,
			double sideY,
			double sideZ,
			double verticalFovDeg,
			double aspectRatio,
			double farPlane
		) {
			double fwdLen = Math.sqrt(fwdX * fwdX + fwdY * fwdY + fwdZ * fwdZ);
			double upLen = Math.sqrt(upX * upX + upY * upY + upZ * upZ);
			double sideLen = Math.sqrt(sideX * sideX + sideY * sideY + sideZ * sideZ);
			if (fwdLen < 1e-6 || upLen < 1e-6 || sideLen < 1e-6 || !Double.isFinite(aspectRatio) || aspectRatio <= 0.0) {
				return null;
			}
			double clampedFov = Math.max(20.0, Math.min(165.0, verticalFovDeg));
			double halfFovY = Math.toRadians(clampedFov * 0.5);
			double tanY = Math.tan(halfFovY);
			double cosY = Math.cos(halfFovY);
			if (cosY <= 1e-4) {
				return null;
			}
			double secY = 1.0 / cosY;
			double tanX = tanY * aspectRatio;
			double secX = Math.sqrt(1.0 + tanX * tanX);
			double clampedFar = Double.isFinite(farPlane) && farPlane > 1.0 ? farPlane : 512.0;

			return new ViewFrustum(
				camX, camY, camZ,
				fwdX / fwdLen, fwdY / fwdLen, fwdZ / fwdLen,
				upX / upLen, upY / upLen, upZ / upLen,
				sideX / sideLen, sideY / sideLen, sideZ / sideLen,
				tanX, secX, tanY, secY,
				MIN_NEAR_PLANE, clampedFar
			);
		}

		/** Builds a frustum from Minecraft yaw/pitch conventions (yaw=0 → +Z, pitch>0 → down). */
		public static @Nullable ViewFrustum fromYawPitch(
			double camX,
			double camY,
			double camZ,
			float yawDeg,
			float pitchDeg,
			double verticalFovDeg,
			double aspectRatio,
			double farPlane
		) {
			double yawRad = Math.toRadians(yawDeg);
			double pitchRad = Math.toRadians(pitchDeg);
			double cosP = Math.cos(pitchRad);
			double fwdX = -Math.sin(yawRad) * cosP;
			double fwdY = -Math.sin(pitchRad);
			double fwdZ = Math.cos(yawRad) * cosP;

			// side = normalize(fwd x worldUp)
			double sideX = -fwdZ;
			double sideY = 0.0;
			double sideZ = fwdX;
			double sideLen = Math.sqrt(sideX * sideX + sideZ * sideZ);
			if (sideLen < 1e-6) {
				sideX = 1.0;
				sideZ = 0.0;
			} else {
				sideX /= sideLen;
				sideZ /= sideLen;
			}
			// up = side x fwd
			double upX = sideY * fwdZ - sideZ * fwdY;
			double upY = sideZ * fwdX - sideX * fwdZ;
			double upZ = sideX * fwdY - sideY * fwdX;

			return fromBasis(
				camX, camY, camZ,
				fwdX, fwdY, fwdZ,
				upX, upY, upZ,
				sideX, sideY, sideZ,
				verticalFovDeg, aspectRatio, farPlane
			);
		}

		public boolean intersectsSphere(double cx, double cy, double cz, double radius) {
			double dx = cx - camX;
			double dy = cy - camY;
			double dz = cz - camZ;

			double z = dx * fwdX + dy * fwdY + dz * fwdZ;
			if (z + radius < nearPlane || z - radius > farPlane) {
				return false;
			}
			double effectiveZ = Math.max(0.0, z);
			double y = Math.abs(dx * upX + dy * upY + dz * upZ);
			if (y > effectiveZ * tanHalfFovY + radius * secHalfFovY) {
				return false;
			}
			double x = Math.abs(dx * sideX + dy * sideY + dz * sideZ);
			return x <= effectiveZ * tanHalfFovX + radius * secHalfFovX;
		}
	}

	private AnimatedBlockRenderPlanner() {}

	public static int clampBudget(int budget) {
		if (budget < MIN_DRAW_BUDGET) {
			return MIN_DRAW_BUDGET;
		}
		return Math.min(budget, MAX_DRAW_BUDGET);
	}

	public static double boundingSphereRadius(float scale) {
		double absScale = Double.isFinite(scale) ? Math.abs((double) scale) : 1.0;
		return HALF_DIAG_UNIT_CUBE * Math.max(1.0, absScale) + BOUNDING_SPHERE_PAD;
	}

	/**
	 * 与世界中该格方块重合且无旋转/缩放/外观覆盖时不再叠一层，避免深度冲突发黑。
	 * 存在外观覆盖（如踩点闪烁）时必须绘制，否则即便方块完全静止，闪烁效果也无法显示。
	 * 纯标量算术实现，避免每帧每个方块分配 {@link Vec3d}。
	 */
	public static boolean isRedundantWithWorldBlock(BlockPos orig, AnimatedBlock ab, Vec3d anim) {
		if (ab.getAppearanceOverride() != null) {
			return false;
		}
		double dx = anim.x - (orig.getX() + 0.5);
		double dy = anim.y - orig.getY();
		double dz = anim.z - (orig.getZ() + 0.5);
		if (dx * dx + dy * dy + dz * dz > REST_EPS_SQ) {
			return false;
		}
		if (Math.abs(ab.getRotationYaw()) > ANGLE_EPS || Math.abs(ab.getRotationPitch()) > ANGLE_EPS) {
			return false;
		}
		return Math.abs(ab.getScale() - 1f) <= SCALE_EPS;
	}

	/**
	 * Filters redundant and frustum-culled animated blocks, orders visible candidates front-to-back
	 * by squared distance to camera (deterministic tie-break on {@link BlockPos#asLong()}), and
	 * enforces {@code maxBudget}.
	 *
	 * @param frame        current animated blocks map
	 * @param frustum      optional analytical view frustum; null disables frustum culling
	 * @param camX         camera world X
	 * @param camY         camera world Y
	 * @param camZ         camera world Z
	 * @param maxBudget    maximum animated blocks to draw this frame
	 * @param pool         reusable {@link Candidate} pool owned by the caller
	 * @param visibleOut   output list populated with up to {@code maxBudget} candidates (cleared first)
	 * @return telemetry snapshot for this frame (renderedCount initialized to selected count)
	 */
	public static RenderStats planFrame(
		@Nullable Map<BlockPos, AnimatedBlock> frame,
		@Nullable ViewFrustum frustum,
		double camX,
		double camY,
		double camZ,
		int maxBudget,
		List<Candidate> pool,
		List<Candidate> visibleOut
	) {
		visibleOut.clear();
		int budget = clampBudget(maxBudget);
		if (frame == null || frame.isEmpty()) {
			return RenderStats.empty(budget);
		}

		int total = 0;
		int redundantSkipped = 0;
		int frustumCulled = 0;
		int poolIndex = 0;

		for (Map.Entry<BlockPos, AnimatedBlock> entry : frame.entrySet()) {
			BlockPos orig = entry.getKey();
			AnimatedBlock ab = entry.getValue();
			if (orig == null || ab == null) {
				continue;
			}
			total++;
			Vec3d anim = ab.getPosition();
			if (anim == null) {
				continue;
			}
			if (isRedundantWithWorldBlock(orig, ab, anim)) {
				redundantSkipped++;
				continue;
			}
			double cx = anim.x;
			double cy = anim.y + 0.5;
			double cz = anim.z;
			if (frustum != null && !frustum.intersectsSphere(cx, cy, cz, boundingSphereRadius(ab.getScale()))) {
				frustumCulled++;
				continue;
			}

			double dx = cx - camX;
			double dy = cy - camY;
			double dz = cz - camZ;
			double distSq = dx * dx + dy * dy + dz * dz;

			Candidate candidate;
			if (poolIndex < pool.size()) {
				candidate = pool.get(poolIndex);
			} else {
				candidate = new Candidate();
				pool.add(candidate);
			}
			poolIndex++;
			candidate.set(orig, ab, distSq);
			visibleOut.add(candidate);
		}

		int surviving = visibleOut.size();
		if (surviving > 1) {
			visibleOut.sort(DISTANCE_THEN_POS);
		}

		int truncated = 0;
		if (surviving > budget) {
			truncated = surviving - budget;
			for (int i = surviving - 1; i >= budget; i--) {
				visibleOut.remove(i);
			}
		}

		// Clear unused pool references beyond current frame so dead BlockPos/AnimatedBlock are not retained
		for (int i = poolIndex; i < pool.size(); i++) {
			pool.get(i).clear();
		}

		return new RenderStats(
			total,
			redundantSkipped,
			frustumCulled,
			visibleOut.size(),
			truncated,
			budget
		);
	}
}
