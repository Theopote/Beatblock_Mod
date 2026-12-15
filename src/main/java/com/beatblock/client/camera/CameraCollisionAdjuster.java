package com.beatblock.client.camera;

import com.beatblock.automap.camera.CameraCollisionPolicy;
import net.minecraft.client.MinecraftClient;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.World;
import org.jspecify.annotations.Nullable;

import java.util.function.Predicate;

/**
 * 根据 {@link CameraCollisionPolicy} 调整摄像机采样位置，并对垂直避障偏移提供平滑阻尼，
 * 避免镜头掠过或退出固体方块时发生单帧闪跳。
 * <p>
 * BB-385: damping is scoped by camera clip + policy so Seek / shot changes / IGNORE
 * cannot leak offset into the next sample.
 */
final class CameraCollisionAdjuster {

	/** Fast exponential attack rate (1/s) when lifting camera out of solid blocks. */
	static final double AVOID_ATTACK_RATE = 24.0;
	/** Smooth exponential release rate (1/s) when settling back after clearing blocks. */
	static final double AVOID_RELEASE_RATE = 8.0;

	private static final Object DAMPING_LOCK = new Object();
	private static double dampedVerticalOffset;
	private static long lastAdjustNanoTime;
	private static String activeScopeKey = "";

	private CameraCollisionAdjuster() {}

	static void resetDamping() {
		synchronized (DAMPING_LOCK) {
			dampedVerticalOffset = 0.0;
			lastAdjustNanoTime = 0L;
			activeScopeKey = "";
		}
	}

	static TimelineCameraEvaluator.CameraSample adjust(
		TimelineCameraEvaluator.CameraSample sample,
		CameraCollisionPolicy policy
	) {
		return adjust(sample, policy, null);
	}

	/**
	 * @param scopeKey clip id (or other stable shot identity); when it or {@code policy} changes,
	 *                 damping state is cleared so prior AVOID offset cannot contaminate the new shot
	 */
	static TimelineCameraEvaluator.CameraSample adjust(
		TimelineCameraEvaluator.CameraSample sample,
		CameraCollisionPolicy policy,
		@Nullable String scopeKey
	) {
		if (sample == null) {
			return null;
		}
		if (policy == null || policy == CameraCollisionPolicy.IGNORE) {
			resetDamping();
			return sample;
		}
		String key = (scopeKey != null ? scopeKey : "") + "|" + policy.name();
		synchronized (DAMPING_LOCK) {
			if (!key.equals(activeScopeKey)) {
				dampedVerticalOffset = 0.0;
				lastAdjustNanoTime = 0L;
				activeScopeKey = key;
			}
		}
		World world = currentWorld();
		if (world == null) {
			return sample;
		}
		double deltaSeconds = nextDeltaSeconds();
		return switch (policy) {
			case AVOID_BLOCKS -> {
				Vec3d target = avoidBlocks(sample.position(), pos -> isSolid(world, pos));
				double targetOffset = target.y - sample.position().y;
				double smoothedOffset;
				synchronized (DAMPING_LOCK) {
					dampedVerticalOffset = smoothVerticalOffset(dampedVerticalOffset, targetOffset, deltaSeconds);
					smoothedOffset = dampedVerticalOffset;
				}
				yield new TimelineCameraEvaluator.CameraSample(
					new Vec3d(sample.position().x, sample.position().y + smoothedOffset, sample.position().z),
					sample.yawDeg(),
					sample.pitchDeg()
				);
			}
			case CLIP_TO_BOUNDS -> {
				double minY = world.getBottomY() + 1.0;
				double maxY = world.getTopYInclusive() - 1.0;
				yield new TimelineCameraEvaluator.CameraSample(
					clipToBounds(sample.position(), minY, maxY),
					sample.yawDeg(),
					sample.pitchDeg()
				);
			}
			default -> sample;
		};
	}

	static Vec3d avoidBlocks(Vec3d position, Predicate<BlockPos> isSolid) {
		if (position == null || isSolid == null) {
			return position;
		}
		BlockPos block = BlockPos.ofFloored(position);
		if (!isSolid.test(block)) {
			return position;
		}
		for (int dy = 1; dy <= 6; dy++) {
			BlockPos candidate = block.up(dy);
			if (!isSolid.test(candidate)) {
				return new Vec3d(position.x, candidate.getY() + 0.1, position.z);
			}
		}
		return position.add(0, 1.0, 0);
	}

	static Vec3d clipToBounds(Vec3d position, double minY, double maxY) {
		if (position == null) {
			return null;
		}
		double lo = Math.min(minY, maxY);
		double hi = Math.max(minY, maxY);
		return new Vec3d(position.x, Math.max(lo, Math.min(hi, position.y)), position.z);
	}

	/**
	 * Asymmetric exponential damper: lifts out of solid geometry quickly and relaxes smoothly back to 0.
	 */
	static double smoothVerticalOffset(double currentOffset, double targetOffset, double deltaSeconds) {
		if (deltaSeconds <= 0.0 || !Double.isFinite(deltaSeconds)) {
			return targetOffset;
		}
		double dt = Math.min(deltaSeconds, 0.25);
		double rate = targetOffset > currentOffset ? AVOID_ATTACK_RATE : AVOID_RELEASE_RATE;
		double alpha = 1.0 - Math.exp(-rate * dt);
		double next = currentOffset + (targetOffset - currentOffset) * alpha;
		if (Math.abs(targetOffset - next) < 1e-4) {
			return targetOffset;
		}
		return next;
	}

	private static double nextDeltaSeconds() {
		long now = System.nanoTime();
		synchronized (DAMPING_LOCK) {
			if (lastAdjustNanoTime == 0L) {
				lastAdjustNanoTime = now;
				return 1.0 / 60.0;
			}
			double dt = (now - lastAdjustNanoTime) / 1_000_000_000.0;
			lastAdjustNanoTime = now;
			// Reset damping if there was a long pause (>0.5s) between camera evaluations (e.g., seek/stop).
			if (dt > 0.5) {
				dampedVerticalOffset = 0.0;
				return 0.0;
			}
			return Math.max(0.0, dt);
		}
	}

	private static boolean isSolid(World world, BlockPos pos) {
		return !world.getBlockState(pos).getCollisionShape(world, pos).isEmpty();
	}

	private static World currentWorld() {
		MinecraftClient client = MinecraftClient.getInstance();
		return client != null ? client.world : null;
	}
}
