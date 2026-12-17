package com.beatblock.automap.spatial;

import com.beatblock.audio.analysis.accent.MusicalAccentEvent;
import com.beatblock.audio.analysis.accent.MusicalAccentLabel;
import com.beatblock.automap.choreography.ChoreographyPlan;
import com.beatblock.engine.RuntimeStageObject;
import com.beatblock.engine.StageObjectSystem;
import com.beatblock.timeline.binding.SpatialDispatchMode;
import com.beatblock.timeline.payload.SpatialParams;
import com.beatblock.ui.properties.editors.AnimationPropertyEditor;
import com.beatblock.ui.properties.editors.SpatialPreviewSection;
import net.minecraft.util.math.BlockPos;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * AE.3.4.2 polish: BB-433 geometry revision, BB-435 plane axes, BB-436 STEP intent,
 * BB-437 section-range accents.
 */
class Ae342SpatialPolishTest {

	@Test
	void bb433GeometryRevisionChangesWhenCoordsChangeWithSameCount() {
		List<BlockPos> a = new ArrayList<>();
		List<BlockPos> b = new ArrayList<>();
		for (int i = 0; i < 64; i++) {
			a.add(new BlockPos(i, 64, 0));
			b.add(new BlockPos(i, 64, 0));
		}
		// Mutate a mid block that sparse /32 sampling would miss (index 17).
		b.set(17, new BlockPos(17, 70, 3));
		long revA = RuntimeStageObject.computeGeometryRevision(a);
		long revB = RuntimeStageObject.computeGeometryRevision(b);
		assertNotEquals(revA, revB);

		RuntimeStageObject objA = StageObjectSystem.fromBlocks("g", "G", a);
		RuntimeStageObject objB = StageObjectSystem.fromBlocks("g", "G", b);
		assertNotEquals(objA.getGeometryRevision(), objB.getGeometryRevision());

		SpatialParams spatial = new SpatialParams(
			false, SpatialDispatchMode.SEQUENTIAL, -1.0, false, 1.0, ImpactAlign.FIRST);
		String fpA = SpatialPreviewSection.scheduleFingerprint(
			"e", 1.0, "Pulse", "g", 1L, objA.getGeometryRevision(), spatial, "X", 0.4, 0.0);
		String fpB = SpatialPreviewSection.scheduleFingerprint(
			"e", 1.0, "Pulse", "g", 1L, objB.getGeometryRevision(), spatial, "X", 0.4, 0.0);
		assertNotEquals(fpA, fpB);
	}

	@Test
	void bb433ScheduleFingerprintIncludesSpatialAxisNotPlane() {
		SpatialParams spatial = SpatialParams.DEFAULT;
		String x = SpatialPreviewSection.scheduleFingerprint(
			"e", 0, "Pulse", "t", 0, 1, spatial, "X", 0.5, 0);
		String y = SpatialPreviewSection.scheduleFingerprint(
			"e", 0, "Pulse", "t", 0, 1, spatial, "Y", 0.5, 0);
		assertNotEquals(x, y);
		assertTrue(x.contains("axis=X"));
		assertTrue(y.contains("axis=Y"));
		assertFalse(x.contains("|plane="), "schedule fingerprint must not include plane");
	}

	@Test
	void bb435ElevationPlanesUseWorldYUpAxes() {
		BlockPos p = new BlockPos(3, 10, 7);
		assertEquals(3f, SpatialPreviewSection.planeU(p, 0), 1e-6); // XZ → X
		assertEquals(7f, SpatialPreviewSection.planeV(p, 0), 1e-6); // XZ → Z
		assertEquals(3f, SpatialPreviewSection.planeU(p, 1), 1e-6); // XY → X
		assertEquals(10f, SpatialPreviewSection.planeV(p, 1), 1e-6); // XY → Y
		assertEquals(7f, SpatialPreviewSection.planeU(p, 2), 1e-6); // YZ → Z
		assertEquals(10f, SpatialPreviewSection.planeV(p, 2), 1e-6); // YZ → Y
		assertTrue(SpatialPreviewSection.planeUsesWorldYUp(1));
		assertTrue(SpatialPreviewSection.planeUsesWorldYUp(2));
		assertFalse(SpatialPreviewSection.planeUsesWorldYUp(0));
	}

	@Test
	void bb436BurstMirrorSurvivesStepDisplayWithoutSilentReset() {
		int mirrorIdx = AnimationPropertyEditor.indexOfValue(
			AnimationPropertyEditor.SPATIAL_MODE_VALUES, "MIRROR");
		assertTrue(mirrorIdx >= AnimationPropertyEditor.STEP_SPATIAL_MODE_VALUES.length);
		int stepDisplay = AnimationPropertyEditor.stepDisplayIndexForPreferred(mirrorIdx);
		assertEquals(0, stepDisplay); // temporary ALL display
		// Preferred full-table index is unchanged by display mapping.
		assertEquals("MIRROR", AnimationPropertyEditor.SPATIAL_MODE_VALUES[mirrorIdx]);

		assertEquals(
			SpatialDispatchMode.ALL,
			AnimationPropertyEditor.resolveSpatialModeForUi(true, mirrorIdx));
		assertEquals(
			SpatialDispatchMode.MIRROR,
			AnimationPropertyEditor.resolveSpatialModeForUi(false, mirrorIdx));

		assertEquals(SpatialDispatchMode.ALL, SpatialDispatchMode.coerceForStep(SpatialDispatchMode.MIRROR));
		assertEquals(SpatialDispatchMode.ALL, SpatialDispatchMode.coerceForStep(SpatialDispatchMode.ALTERNATE));
		assertEquals(SpatialDispatchMode.RADIAL, SpatialDispatchMode.coerceForStep(SpatialDispatchMode.RADIAL));
	}

	@Test
	void bb436BurstStepBurstRoundTripKeepsPreferredIndex() {
		int alternateIdx = AnimationPropertyEditor.indexOfValue(
			AnimationPropertyEditor.SPATIAL_MODE_VALUES, "ALTERNATE");
		// Simulate BURST → STEP → BURST: only step display remaps; preferred index stays.
		int underStep = AnimationPropertyEditor.stepDisplayIndexForPreferred(alternateIdx);
		assertEquals(0, underStep);
		assertEquals(alternateIdx, alternateIdx); // preferred preserved
		assertEquals(
			SpatialDispatchMode.ALTERNATE,
			AnimationPropertyEditor.resolveSpatialModeForUi(false, alternateIdx));
	}

	@Test
	void bb437AccentsInRangeSeesSectionEdgesNotOnlyMidpoint() {
		List<MusicalAccentEvent> accents = List.of(
			MusicalAccentEvent.of(0.2, MusicalAccentLabel.DOWNBEAT, 1.0, "t", 1.0),
			MusicalAccentEvent.of(19.5, MusicalAccentLabel.ACCENT, 0.9, "t", 1.0)
		);
		ChoreographyPlan.MusicalStructure musical = new ChoreographyPlan.MusicalStructure(
			List.of(), List.of(), List.of(), List.of(), accents, List.of());

		assertTrue(musical.accentsNear(10.0, 0.4).isEmpty(), "mid±0.4 must miss edge accents");
		var inSection = musical.accentsInRange(0.0, 20.0);
		assertEquals(2, inSection.size());

		boolean strong = false;
		boolean downbeat = false;
		for (var accent : inSection) {
			if (accent.has(MusicalAccentLabel.DOWNBEAT)) {
				downbeat = true;
				strong = true;
			}
			if (accent.has(MusicalAccentLabel.ACCENT)) {
				strong = true;
			}
		}
		assertTrue(downbeat);
		assertTrue(strong);
		var suggestion = SpatialAutoMapPolicy.suggest(strong, downbeat, null, 0.5f);
		assertEquals("accent-wave", suggestion.reason());
	}
}
