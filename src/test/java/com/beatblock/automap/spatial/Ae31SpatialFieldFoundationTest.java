package com.beatblock.automap.spatial;

import com.beatblock.automap.choreography.MotifAxis;
import com.beatblock.automap.choreography.MotifPhaseMode;
import com.beatblock.automap.choreography.SpatialMotifCompiler;
import com.beatblock.automap.choreography.SpatialMotifId;
import com.beatblock.automap.choreography.SpatialMotifLayout;
import com.beatblock.automap.choreography.SpatialMotifPhrase;
import com.beatblock.automap.choreography.grammar.SpatialPatternSpec;
import com.beatblock.test.WithBeatBlockContext;
import net.minecraft.util.math.Vec3d;
import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

@WithBeatBlockContext
class Ae31SpatialFieldFoundationTest {

	@Test
	void lineFixtureLinearPropagation() {
		List<SpatialParticipant> line = Ae31SpatialFixtures.line(5, 1.0);
		PropagationRequest req = PropagationRequest.byDistanceSpan(
			PropagationKind.LINEAR, MotifAxisKind.X, DistanceMetric.HORIZONTAL, 1.0, false);
		SpatialOffsetTable table = SpatialPropagator.compute(line, req);
		assertEquals(0.0, table.deltaOf("L0"), 1e-9);
		assertEquals(1.0, table.deltaOf("L4"), 1e-9);
	}

	@Test
	void gridFixtureColumnSync() {
		List<SpatialParticipant> grid = Ae31SpatialFixtures.grid(10, 10, 1.0);
		PropagationRequest req = PropagationRequest.byOrderStep(0.05, MotifAxisKind.X, false);
		SpatialOffsetTable table = SpatialPropagator.compute(grid, req);
		assertEquals(0.0, table.deltaOf("G0_0"), 1e-9);
		assertEquals(0.0, table.deltaOf("G0_9"), 1e-9);
		assertEquals(0.45, table.maxDeltaSeconds(), 1e-9);
	}

	@Test
	void ringFixtureRadialSymmetric() {
		List<SpatialParticipant> ring = Ae31SpatialFixtures.ring(8, 4.0);
		PropagationRequest req = PropagationRequest.byDistanceSpan(
			PropagationKind.RADIAL, MotifAxisKind.RADIAL, DistanceMetric.HORIZONTAL, 0.4, false);
		SpatialOffsetTable table = SpatialPropagator.compute(ring, req);
		assertEquals(0.0, table.maxDeltaSeconds(), 1e-6); // all same radius
	}

	@Test
	void irregularFixtureMatchesDistanceSpan() {
		SpatialOffsetTable table = SpatialPropagator.compute(
			Ae31SpatialFixtures.irregular(),
			PropagationRequest.byDistanceSpan(
				PropagationKind.LINEAR, MotifAxisKind.X, DistanceMetric.HORIZONTAL, 0.8, false));
		assertEquals(0.5, table.deltaOf("I3"), 1e-9);
		assertEquals(0.8, table.deltaOf("I4"), 1e-9);
	}

	@Test
	void rightToLeftReversesCascade() {
		Map<String, Vec3d> centers = Map.of(
			"a", new Vec3d(0, 0, 0),
			"b", new Vec3d(4, 0, 0)
		);
		SpatialMotifPhrase phrase = new SpatialMotifPhrase(
			1.0, SpatialMotifId.CASCADE, List.of("a", "b"), MotifAxis.X, 0.1, "pulse", 0.8f, 0.5, 0);
		List<SpatialMotifCompiler.ExpandedEvent> ltr =
			SpatialMotifCompiler.expand(phrase, new SpatialMotifLayout(centers), false);
		List<SpatialMotifCompiler.ExpandedEvent> rtl =
			SpatialMotifCompiler.expand(phrase, new SpatialMotifLayout(centers), true);
		assertEquals("a", ltr.get(0).targetObjectId());
		assertEquals("b", rtl.get(0).targetObjectId());
		assertTrue(SpatialPatternSpec.rightToLeft().reversed());
	}

	@Test
	void phaseModeSurvivesMotifExpandAlternateEnergy() {
		SpatialMotifPhrase phrase = new SpatialMotifPhrase(
			0.0, SpatialMotifId.ALTERNATE, List.of("a", "b", "c"), MotifAxis.X, 0.12, "pulse",
			MotifPhaseMode.ALTERNATE, 1.0f, 0.5, true, 4f, 0,
			com.beatblock.automap.choreography.ChoreographyTimingSnap.NONE);
		List<SpatialMotifCompiler.ExpandedEvent> events =
			SpatialMotifCompiler.expand(phrase, SpatialMotifLayout.synthetic(List.of("a", "b", "c"), MotifAxis.X));
		assertEquals(0.75f, events.get(1).energy(), 1e-6f);
	}

	@Test
	void effectiveTimingContract() {
		Map<String, Object> params = new HashMap<>();
		EffectiveTiming.writeInto(params, 0.5, 1.0, ImpactAlign.FIRST);
		assertEquals(1.5, EffectiveTiming.effectiveDurationOf(params, 0.5), 1e-9);
		assertEquals(0.5, EffectiveTiming.motionDurationOf(params, 0.5), 1e-9);
	}

	@Test
	void performancePrecomputeIsLinearScale() {
		int[] sizes = {100, 1000, 10_000};
		long[] nanos = new long[sizes.length];
		for (int s = 0; s < sizes.length; s++) {
			List<SpatialParticipant> parts = Ae31SpatialFixtures.line(sizes[s], 1.0);
			PropagationRequest req = PropagationRequest.byDistanceSpan(
				PropagationKind.LINEAR, MotifAxisKind.X, DistanceMetric.HORIZONTAL, 1.0, false);
			long t0 = System.nanoTime();
			for (int i = 0; i < 5; i++) {
				SpatialPropagator.compute(parts, req);
			}
			nanos[s] = (System.nanoTime() - t0) / 5;
		}
		// Soft bound: 10k should not be catastrophically worse than O(N^2) relative to 100.
		double ratio = (double) nanos[2] / Math.max(1, nanos[0]);
		assertTrue(ratio < 500.0, "10k/100 schedule ratio too high: " + ratio
			+ " (100=" + nanos[0] + "ns, 10k=" + nanos[2] + "ns)");
	}
}
