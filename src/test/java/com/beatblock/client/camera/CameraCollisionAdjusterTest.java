package com.beatblock.client.camera;

import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Vec3d;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class CameraCollisionAdjusterTest {

	@Test
	void avoidBlocksLiftsCameraAboveSolidColumn() {
		Vec3d start = new Vec3d(2.5, 64.2, -3.5);
		Vec3d clear = CameraCollisionAdjuster.avoidBlocks(start, pos -> pos.getY() <= 65);
		assertEquals(2.5, clear.x, 1e-9);
		assertEquals(66.1, clear.y, 1e-9);
		assertEquals(-3.5, clear.z, 1e-9);

		Vec3d unobstructed = CameraCollisionAdjuster.avoidBlocks(start, pos -> false);
		assertEquals(start, unobstructed);
	}

	@Test
	void clipToBoundsClampsVerticalCoordinate() {
		Vec3d tooLow = CameraCollisionAdjuster.clipToBounds(new Vec3d(1, -100, 2), -63.0, 318.0);
		assertEquals(-63.0, tooLow.y, 1e-9);

		Vec3d tooHigh = CameraCollisionAdjuster.clipToBounds(new Vec3d(1, 500, 2), -63.0, 318.0);
		assertEquals(318.0, tooHigh.y, 1e-9);
	}

	@Test
	void smoothVerticalOffsetApproachesTargetMonotonicallyWithoutFramePop() {
		double dt = 1.0 / 60.0;
		double offset = 0.0;
		double target = 2.0;

		// Attack phase: rises monotonically toward 2.0
		double firstStep = CameraCollisionAdjuster.smoothVerticalOffset(offset, target, dt);
		assertTrue(firstStep > 0.0 && firstStep < target, "Should damp instead of snapping: " + firstStep);
		offset = firstStep;
		for (int i = 0; i < 30; i++) {
			double next = CameraCollisionAdjuster.smoothVerticalOffset(offset, target, dt);
			assertTrue(next >= offset && next <= target);
			offset = next;
		}
		assertTrue(offset > 1.95, "Attack should converge quickly, got " + offset);

		// Release phase: relaxes smoothly back to 0.0 slower than attack
		double releaseStep = CameraCollisionAdjuster.smoothVerticalOffset(target, 0.0, dt);
		double attackDelta = firstStep - 0.0;
		double releaseDelta = target - releaseStep;
		assertTrue(releaseDelta < attackDelta, "Release should be smoother than attack");
		assertTrue(releaseStep > 0.0 && releaseStep < target);
	}
}
