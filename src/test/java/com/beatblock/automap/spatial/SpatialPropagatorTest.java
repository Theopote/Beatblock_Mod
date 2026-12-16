package com.beatblock.automap.spatial;

import net.minecraft.util.math.Vec3d;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SpatialPropagatorTest {

	@Test
	void byDistanceRespectsNonUniformSpacing() {
		List<SpatialParticipant> parts = List.of(
			SpatialParticipant.of("a", new Vec3d(0, 0, 0)),
			SpatialParticipant.of("b", new Vec3d(1, 0, 0)),
			SpatialParticipant.of("c", new Vec3d(2, 0, 0)),
			SpatialParticipant.of("d", new Vec3d(5, 0, 0)),
			SpatialParticipant.of("e", new Vec3d(8, 0, 0))
		);
		PropagationRequest req = PropagationRequest.byDistanceSpan(
			PropagationKind.LINEAR, MotifAxisKind.X, DistanceMetric.HORIZONTAL, 0.8, false);
		SpatialOffsetTable table = SpatialPropagator.compute(parts, req);
		Map<String, Double> d = table.deltaById();
		assertEquals(0.0, d.get("a"), 1e-9);
		assertEquals(0.1, d.get("b"), 1e-9);
		assertEquals(0.2, d.get("c"), 1e-9);
		assertEquals(0.5, d.get("d"), 1e-9);
		assertEquals(0.8, d.get("e"), 1e-9);
		assertEquals(0.8, table.maxDeltaSeconds(), 1e-9);
	}

	@Test
	void equalProjectionSharesDelay() {
		List<SpatialParticipant> parts = new ArrayList<>();
		for (int y = 0; y < 10; y++) {
			parts.add(SpatialParticipant.of("c0_" + y, new Vec3d(0, y, 0)));
			parts.add(SpatialParticipant.of("c1_" + y, new Vec3d(1, y, 0)));
		}
		PropagationRequest req = PropagationRequest.byOrderStep(0.05, MotifAxisKind.X, false);
		SpatialOffsetTable table = SpatialPropagator.compute(parts, req);
		assertEquals(0.0, table.deltaOf("c0_0"), 1e-9);
		assertEquals(0.0, table.deltaOf("c0_9"), 1e-9);
		assertEquals(0.05, table.deltaOf("c1_0"), 1e-9);
		assertEquals(0.05, table.deltaOf("c1_9"), 1e-9);
		assertEquals(0.05, table.maxDeltaSeconds(), 1e-9);
		assertEquals(0.55, table.effectiveDurationSeconds(0.5), 1e-9);
	}

	@Test
	void reverseFlipsLinearOrder() {
		List<SpatialParticipant> parts = List.of(
			SpatialParticipant.of("a", new Vec3d(0, 0, 0)),
			SpatialParticipant.of("b", new Vec3d(4, 0, 0))
		);
		PropagationRequest fwd = PropagationRequest.byOrderStep(0.1, MotifAxisKind.X, false);
		PropagationRequest rev = PropagationRequest.byOrderStep(0.1, MotifAxisKind.X, true);
		assertEquals(0.0, SpatialPropagator.compute(parts, fwd).deltaOf("a"), 1e-9);
		assertEquals(0.1, SpatialPropagator.compute(parts, fwd).deltaOf("b"), 1e-9);
		assertEquals(0.0, SpatialPropagator.compute(parts, rev).deltaOf("b"), 1e-9);
		assertEquals(0.1, SpatialPropagator.compute(parts, rev).deltaOf("a"), 1e-9);
	}

	@Test
	void simultaneousIsZeroSpan() {
		List<SpatialParticipant> parts = List.of(
			SpatialParticipant.of("a", new Vec3d(0, 0, 0)),
			SpatialParticipant.of("b", new Vec3d(3, 0, 0))
		);
		PropagationRequest req = new PropagationRequest(
			PropagationMode.BY_ORDER, PropagationKind.SIMULTANEOUS, MotifAxisKind.X,
			DistanceMetric.HORIZONTAL, 1.0, 0.1, false, ImpactAlign.FIRST, null);
		SpatialOffsetTable table = SpatialPropagator.compute(parts, req);
		assertEquals(0.0, table.maxDeltaSeconds(), 1e-9);
		assertTrue(table.offsets().stream().allMatch(o -> o.deltaSeconds() == 0.0));
	}
}
