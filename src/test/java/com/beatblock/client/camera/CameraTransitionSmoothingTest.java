package com.beatblock.client.camera;

import com.beatblock.automap.camera.CameraShotTransition;
import net.minecraft.util.math.Vec3d;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class CameraTransitionSmoothingTest {

	@Test
	void lerpAngleDegTakesShortestArcAcrossPlusMinus180AndNormalizes() {
		// Crossing +170 -> -170 is a +20 deg rotation, not -340 deg
		float mid = TimelineCameraEvaluator.lerpAngleDeg(170f, -170f, 0.5);
		assertEquals(-180f, mid, 1e-4f);

		float threeQuarters = TimelineCameraEvaluator.lerpAngleDeg(170f, -170f, 0.75);
		assertEquals(-175f, threeQuarters, 1e-4f);

		// Crossing -170 -> +170 is a -20 deg rotation
		float reverseQuarter = TimelineCameraEvaluator.lerpAngleDeg(-170f, 170f, 0.25);
		assertEquals(-175f, reverseQuarter, 1e-4f);

		// Result is always canonical in [-180, 180)
		for (int i = 0; i <= 20; i++) {
			float angle = TimelineCameraEvaluator.lerpAngleDeg(175f, -175f, i / 20.0);
			assertTrue(angle >= -180f && angle < 180f, "Out of canonical range: " + angle);
		}
	}

	@Test
	void blendIncomingTransitionStartsContinuouslyAtExactClipStartWithoutFlash() {
		var prev = new TimelineCameraEvaluator.CameraSample(new Vec3d(0, 64, 0), 170f, -10f);
		var curr = new TimelineCameraEvaluator.CameraSample(new Vec3d(10, 74, 0), -170f, 10f);

		// At exact clipStart (t = 0), must start at previous pose (zero 1-frame flash!)
		var atStart = TimelineCameraEvaluator.blendIncomingTransition(
			CameraShotTransition.SMOOTH_MOVE, 5.0, 5.0, curr, prev);
		assertEquals(0.0, atStart.position().x, 1e-6);
		assertEquals(170f, atStart.yawDeg(), 1e-4f);
		assertEquals(-10f, atStart.pitchDeg(), 1e-4f);

		// Midpoint should smoothly interpolate position and shortest-arc yaw
		double midTime = 5.0 + CameraShotTransition.SMOOTH_MOVE.blendSeconds() * 0.5;
		var atMid = TimelineCameraEvaluator.blendIncomingTransition(
			CameraShotTransition.SMOOTH_MOVE, 5.0, midTime, curr, prev);
		assertEquals(5.0, atMid.position().x, 1e-3);
		assertEquals(-180f, atMid.yawDeg(), 1e-3f);
		assertEquals(0f, atMid.pitchDeg(), 1e-3f);

		// After blend window, returns current pose exactly
		double afterTime = 5.0 + CameraShotTransition.SMOOTH_MOVE.blendSeconds() + 0.01;
		var after = TimelineCameraEvaluator.blendIncomingTransition(
			CameraShotTransition.SMOOTH_MOVE, 5.0, afterTime, curr, prev);
		assertEquals(10.0, after.position().x, 1e-6);
		assertEquals(-170f, after.yawDeg(), 1e-4f);
	}

	@Test
	void cutTransitionReturnsCurrentPoseImmediately() {
		var prev = new TimelineCameraEvaluator.CameraSample(new Vec3d(0, 64, 0), 0f, 0f);
		var curr = new TimelineCameraEvaluator.CameraSample(new Vec3d(20, 80, 0), 90f, 15f);
		var result = TimelineCameraEvaluator.blendIncomingTransition(
			CameraShotTransition.CUT, 2.0, 2.0, curr, prev);
		assertEquals(curr, result);
	}
}
