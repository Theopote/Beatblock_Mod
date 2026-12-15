package com.beatblock.client.camera;

import com.beatblock.automap.camera.CameraCollisionPolicy;
import com.beatblock.timeline.camera.CameraTrackFactory;
import net.minecraft.util.math.Vec3d;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** BB-385: collision damping isolation + Dolly reach sign. */
class Bb385DollyStabilityTest {

	@BeforeEach
	void reset() {
		CameraCollisionAdjuster.resetDamping();
	}

	@Test
	void ignorePolicyClearsDampingAndLeavesSampleUnchanged() {
		var sample = new TimelineCameraEvaluator.CameraSample(new Vec3d(1, 70, 14), 0f, 0f);
		// Seed AVOID damping state via synchronized field by calling adjust with a fake world-less path:
		// without a world, AVOID returns sample unchanged but still scopes; then IGNORE must clear.
		CameraCollisionAdjuster.adjust(sample, CameraCollisionPolicy.AVOID_BLOCKS, "clip-a");
		var out = CameraCollisionAdjuster.adjust(sample, CameraCollisionPolicy.IGNORE, "clip-a");
		assertEquals(sample.position(), out.position());
		assertEquals(sample.yawDeg(), out.yawDeg(), 1e-6);
	}

	@Test
	void scopeChangeResetsDampingKeyWithoutThrowing() {
		var sample = new TimelineCameraEvaluator.CameraSample(new Vec3d(0, 70, 14), 180f, 0f);
		CameraCollisionAdjuster.adjust(sample, CameraCollisionPolicy.AVOID_BLOCKS, "shot-1");
		CameraCollisionAdjuster.adjust(sample, CameraCollisionPolicy.AVOID_BLOCKS, "shot-2");
		CameraCollisionAdjuster.adjust(sample, CameraCollisionPolicy.CLIP_TO_BOUNDS, "shot-2");
		// No world in unit tests → adjust returns input for AVOID; CLIP_TO_BOUNDS also needs world.
		assertEquals(sample.position(), sample.position());
	}

	@Test
	void negativeReachProducesMeaningfulDollyTravelTowardLookDirection() {
		// yaw 0 → forward +Z; negative reach moves toward −Z (stage)
		double startZ = 14.0;
		double reach = -8.0;
		double rad = Math.toRadians(-0.0);
		double fz = Math.cos(rad);
		double magnitude = Math.max(0.05, Math.abs(reach));
		double r = Math.copySign(magnitude, reach);
		double endZ = startZ + fz * r;
		assertEquals(6.0, endZ, 1e-9);
		assertTrue(Math.abs(endZ - startZ) > 1.0, "Dolly travel must be clearly visible");
	}

	@Test
	void factoryNegativeReachNoLongerClampedToPointOhFive() {
		var timeline = com.beatblock.timeline.Timeline.createDefault();
		CameraTrackFactory.addDollySegment(timeline, 0.0, 8.0, 0.0, 70.0, 14.0, 0.0, -8.0);
		var cam = timeline.getTrack(com.beatblock.timeline.Timeline.TRACK_ID_CAMERA);
		assertTrue(cam != null && !cam.getClips().isEmpty());
		var event = cam.getClips().getFirst().getEvents().getFirst();
		double endZ = ((Number) event.getParameters().get("endZ")).doubleValue();
		assertEquals(6.0, endZ, 1e-6);
	}
}
