package com.beatblock.phase166;

import com.beatblock.audio.Phase166TestStemMixers;
import com.beatblock.audio.StemMixer;
import com.beatblock.phase166.execution.ObservedExecutionState;
import com.beatblock.phase166.execution.ReferenceShowExecutionHarness;
import com.beatblock.testutil.MinecraftTestBootstrap;
import com.beatblock.timeline.playback.BuildProgressDigest;
import com.beatblock.timeline.playback.BuildWorldProgressSampler;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Phase 1.6.6 Wave B class B — real Playback / Seek / Loop execution paths.
 */
class Phase166ExecutionPathConsistencyTest {

	private static final double EPS = 1e-3;
	private static final double[] MATRIX = {
		0, 1.5, 5.5, 8.5, 9.5, 11.5, 13.0, 14.2, 15.0, 16.0, 18.0, 23.5, 26.0, 28.0, 30.0
	};

	private ReferenceShowV1.Fixture fixture;
	private StemMixer mixer;
	private ReferenceShowExecutionHarness harness;

	@BeforeAll
	static void bootstrap() {
		MinecraftTestBootstrap.ensureInitialized();
	}

	@BeforeEach
	void setUp() {
		fixture = ReferenceShowV1.create();
		mixer = Phase166TestStemMixers.offlineLoaded(fixture.stemPaths(), fixture.stemRoot());
		assertTrue(mixer.hasStems(), "bass/high stems must load via offline OpenAL");
		harness = new ReferenceShowExecutionHarness(fixture, mixer);
	}

	@Test
	void forwardSeekAndBackwardReconstructAgreeAtVerifyPoint() {
		double t = ReferenceShowV1.VERIFY_AT_SECONDS;
		ObservedExecutionState forward = harness.advanceContinuousTo(t);
		ObservedExecutionState jump = new ReferenceShowExecutionHarness(ReferenceShowV1.create(), reloadMixer())
			.seekReconstructTo(t);
		ObservedExecutionState backward = new ReferenceShowExecutionHarness(ReferenceShowV1.create(), reloadMixer())
			.advanceThenBackwardReconstruct(22.0, t);

		assertWorldAndProgressAgree(forward, jump);
		assertWorldAndProgressAgree(forward, backward);
		assertCameraAgree(forward, jump);
		assertCameraAgree(forward, backward);
		assertVfxStatefulAgree(forward, jump);
		assertAudioStateAgree(forward, jump);
		assertAudioStateAgree(forward, backward);
		assertEquals(0.8f, forward.masterGain(), 1e-5f);
		assertEquals(0.5f, forward.logicalStemGains().get(ReferenceShowV1.STEM_BASS), 1e-5f);
		assertEquals(0.6f, forward.logicalStemGains().get(ReferenceShowV1.STEM_HIGH), 1e-5f);
		assertEquals(0.4f, forward.effectiveStemGains().get(ReferenceShowV1.STEM_BASS), 1e-5f);
		assertEquals(0.48f, forward.effectiveStemGains().get(ReferenceShowV1.STEM_HIGH), 1e-5f);
		assertTrue(forward.expectedBuildProgress().containsKey("reveal-wall"));
		BuildProgressDigest reveal = forward.expectedBuildProgress().get("reveal-wall");
		assertEquals("ref-reveal", reveal.eventId());
		assertTrue(reveal.completedBlockCount() > 0 && reveal.completedBlockCount() < reveal.totalBlockCount());
		assertEquals(
			BuildWorldProgressSampler.RegionAlignment.VERIFIED,
			harness.verifyFullRegion(t).alignment());
	}

	@Test
	void realLoopThreeRoundsMatchAtVerifyPoint() {
		double t = ReferenceShowV1.VERIFY_AT_SECONDS;
		ObservedExecutionState fresh = harness.advanceContinuousTo(t);
		ObservedExecutionState afterLoops = new ReferenceShowExecutionHarness(
			ReferenceShowV1.create(), reloadMixer()).loopThenObserve(t, 3);

		assertWorldAndProgressAgree(fresh, afterLoops);
		assertCameraAgree(fresh, afterLoops);
		assertVfxStatefulAgree(fresh, afterLoops);
		assertAudioStateAgree(fresh, afterLoops);
		assertEquals(0.8f * 0.5f, afterLoops.effectiveStemGains().get(ReferenceShowV1.STEM_BASS), 1e-5f);
	}

	@Test
	void seekDoesNotRequireHistoricalImpulseParticles() {
		ObservedExecutionState forward = harness.advanceContinuousTo(17.0);
		assertEquals(1, forward.impulseTriggeredCount(),
			"Reference Show has exactly one ParticleBurst at 16s");
		ObservedExecutionState seek = new ReferenceShowExecutionHarness(ReferenceShowV1.create(), reloadMixer())
			.seekReconstructTo(17.0);
		assertEquals(0, seek.impulseTriggeredCount(), "RECONSTRUCT_STATE must not re-fire IMPULSE");
		assertWorldAndProgressAgree(forward, seek);
		assertAudioStateAgree(forward, seek);
	}

	@ParameterizedTest
	@ValueSource(doubles = {
		0, 1.5, 5.5, 8.5, 9.5, 11.5, 13.0, 14.2, 15.0, 16.0, 18.0, 23.5, 26.0, 28.0, 30.0
	})
	void timeMatrixForwardMatchesSeek(double t) {
		ObservedExecutionState forward = harness.advanceContinuousTo(t);
		ObservedExecutionState seek = new ReferenceShowExecutionHarness(ReferenceShowV1.create(), reloadMixer())
			.seekReconstructTo(t);
		assertWorldAndProgressAgree(forward, seek);
		assertCameraAgree(forward, seek);
		assertVfxStatefulAgree(forward, seek);
		assertAudioStateAgree(forward, seek);
		assertTimeSemantics(t, forward);
	}

	@Test
	void eventBoundaryEpsilonsMatchSemanticsTable() {
		assertTimeSemantics(3.0 - EPS, harness.advanceContinuousTo(3.0 - EPS));
		assertTimeSemantics(3.0 + EPS, new ReferenceShowExecutionHarness(ReferenceShowV1.create(), reloadMixer())
			.advanceContinuousTo(3.0 + EPS));
		assertTimeSemantics(8.0 - EPS, new ReferenceShowExecutionHarness(ReferenceShowV1.create(), reloadMixer())
			.advanceContinuousTo(8.0 - EPS));
		assertTimeSemantics(8.0 + EPS, new ReferenceShowExecutionHarness(ReferenceShowV1.create(), reloadMixer())
			.advanceContinuousTo(8.0 + EPS));
		assertTimeSemantics(10.0 - EPS, new ReferenceShowExecutionHarness(ReferenceShowV1.create(), reloadMixer())
			.advanceContinuousTo(10.0 - EPS));
		assertTimeSemantics(10.0 + EPS, new ReferenceShowExecutionHarness(ReferenceShowV1.create(), reloadMixer())
			.advanceContinuousTo(10.0 + EPS));
		assertTimeSemantics(14.0 - EPS, new ReferenceShowExecutionHarness(ReferenceShowV1.create(), reloadMixer())
			.advanceContinuousTo(14.0 - EPS));
		assertTimeSemantics(14.4 - EPS, new ReferenceShowExecutionHarness(ReferenceShowV1.create(), reloadMixer())
			.advanceContinuousTo(14.4 - EPS));
		assertTimeSemantics(14.4 + EPS, new ReferenceShowExecutionHarness(ReferenceShowV1.create(), reloadMixer())
			.advanceContinuousTo(14.4 + EPS));
		assertTimeSemantics(21.0 - EPS, new ReferenceShowExecutionHarness(ReferenceShowV1.create(), reloadMixer())
			.advanceContinuousTo(21.0 - EPS));
		assertTimeSemantics(21.0 + EPS, new ReferenceShowExecutionHarness(ReferenceShowV1.create(), reloadMixer())
			.advanceContinuousTo(21.0 + EPS));
		assertTimeSemantics(26.0 - EPS, new ReferenceShowExecutionHarness(ReferenceShowV1.create(), reloadMixer())
			.advanceContinuousTo(26.0 - EPS));
		assertTimeSemantics(26.0 + EPS, new ReferenceShowExecutionHarness(ReferenceShowV1.create(), reloadMixer())
			.advanceContinuousTo(26.0 + EPS));
	}

	private StemMixer reloadMixer() {
		return Phase166TestStemMixers.offlineLoaded(fixture.stemPaths(), fixture.stemRoot());
	}

	private static void assertWorldAndProgressAgree(ObservedExecutionState a, ObservedExecutionState b) {
		assertEquals(normalizeSolid(a.world()), normalizeSolid(b.world()),
			() -> "solid world blocks must match at t=" + a.timeSeconds()
				+ " forwardSolids=" + normalizeSolid(a.world()).size()
				+ " seekSolids=" + normalizeSolid(b.world()).size());
		assertEquals(a.expectedBuildProgress().keySet(), b.expectedBuildProgress().keySet());
		for (String key : a.expectedBuildProgress().keySet()) {
			BuildProgressDigest da = a.expectedBuildProgress().get(key);
			BuildProgressDigest db = b.expectedBuildProgress().get(key);
			assertEquals(da.eventId(), db.eventId(), key);
			assertEquals(da.completedBlockCount(), db.completedBlockCount(), key);
			assertEquals(da.totalBlockCount(), db.totalBlockCount(), key);
		}
	}

	/** Compare authoritative solids only — AIR / missing are equivalent for HashMap worlds. */
	private static Map<net.minecraft.util.math.BlockPos, net.minecraft.block.BlockState> normalizeSolid(
		Map<net.minecraft.util.math.BlockPos, net.minecraft.block.BlockState> world
	) {
		Map<net.minecraft.util.math.BlockPos, net.minecraft.block.BlockState> solids = new java.util.LinkedHashMap<>();
		if (world == null) {
			return solids;
		}
		for (var e : world.entrySet()) {
			if (e.getKey() != null && e.getValue() != null && !e.getValue().isAir()) {
				solids.put(e.getKey().toImmutable(), e.getValue());
			}
		}
		return solids;
	}

	private static void assertCameraAgree(ObservedExecutionState a, ObservedExecutionState b) {
		// Resolved samples only (BB-299) — not CameraRuntime / GPU applied pose. FOV not on CameraSample.
		if (a.camera() == null && b.camera() == null) {
			return;
		}
		assertNotNull(a.camera());
		assertNotNull(b.camera());
		assertEquals(a.camera().position().x, b.camera().position().x, 1e-6);
		assertEquals(a.camera().position().y, b.camera().position().y, 1e-6);
		assertEquals(a.camera().position().z, b.camera().position().z, 1e-6);
		assertEquals(a.camera().yawDeg(), b.camera().yawDeg(), 1e-3f);
		assertEquals(a.camera().pitchDeg(), b.camera().pitchDeg(), 1e-3f);
	}

	/** BB-300: compare Observed mixer state between paths. */
	private static void assertAudioStateAgree(ObservedExecutionState a, ObservedExecutionState b) {
		assertEquals(a.masterGain(), b.masterGain(), 1e-5f, "masterGain at t=" + a.timeSeconds());
		assertEquals(a.logicalStemGains(), b.logicalStemGains(), "logicalStemGains at t=" + a.timeSeconds());
		assertEquals(a.effectiveStemGains(), b.effectiveStemGains(), "effectiveStemGains at t=" + a.timeSeconds());
	}

	private static void assertVfxStatefulAgree(ObservedExecutionState a, ObservedExecutionState b) {
		assertEquals(
			a.vfx().activeAudioMixByChannel().keySet(),
			b.vfx().activeAudioMixByChannel().keySet());
		assertEquals(a.vfx().activeEnvironmentLighting() != null, b.vfx().activeEnvironmentLighting() != null);
		assertEquals(a.vfx().activeWeather() != null, b.vfx().activeWeather() != null);
		assertEquals(a.vfx().activeTint() != null, b.vfx().activeTint() != null);
		assertEquals(a.vfx().activeFlash() != null, b.vfx().activeFlash() != null);
	}

	private static void assertTimeSemantics(double t, ObservedExecutionState state) {
		Map<String, BuildProgressDigest> progress = state.expectedBuildProgress();
		if (t < 0.5 - EPS) {
			assertTrue(progress.isEmpty() || progress.values().stream().allMatch(d -> d.completedBlockCount() == 0));
		}
		if (t >= 3.0 + EPS && t < 8.0 - EPS) {
			assertTrue(progress.containsKey("place-wall"), "place BUILD active at " + t);
			assertEquals("ref-place", progress.get("place-wall").eventId());
		}
		if (t >= 8.0 + EPS && t < 10.0) {
			assertTrue(progress.containsKey("place-wall"));
			assertEquals(progress.get("place-wall").totalBlockCount(),
				progress.get("place-wall").completedBlockCount());
		}
		if (t >= 10.0 + EPS && t < 18.0 - EPS) {
			assertTrue(progress.containsKey("reveal-wall"), "reveal active at " + t);
			assertEquals("ref-reveal", progress.get("reveal-wall").eventId());
		}
		if (Math.abs(t - 15.0) < 0.05) {
			assertNull(state.vfx().activeFlash(), "15s Flash already ended");
			assertNotNull(state.vfx().activeTint(), "15s Reveal window Tint still active");
			assertTrue(progress.containsKey("reveal-wall"));
			assertTrue(progress.get("reveal-wall").completedBlockCount()
				< progress.get("reveal-wall").totalBlockCount());
		}
		if (t >= 14.0 + EPS && t < 14.4 - EPS) {
			assertNotNull(state.vfx().activeFlash(), "Flash active inside envelope at " + t);
		}
		if (t >= 14.4 + EPS) {
			assertNull(state.vfx().activeFlash(), "Flash ended at " + t);
		}
		if (t >= 21.0 + EPS && t < 26.0 - EPS) {
			assertTrue(progress.containsKey("dissolve-wall"), "DISSOLVE mid at " + t);
			assertEquals("ref-dissolve", progress.get("dissolve-wall").eventId());
		}
		if (Math.abs(t - 23.5) < 0.05) {
			assertTrue(progress.containsKey("dissolve-wall"));
			BuildProgressDigest d = progress.get("dissolve-wall");
			assertTrue(d.completedBlockCount() > 0 && d.completedBlockCount() < d.totalBlockCount());
		}
		if (t >= 8.0 && t < 28.0) {
			assertTrue(state.vfx().activeAudioMixByChannel().containsKey("master"),
				"Master AudioMix from 8s until EnvironmentReset");
			assertEquals(0.8f, state.masterGain(), 1e-5f);
		}
		if (t >= 9.0 && t < 28.0) {
			assertTrue(state.vfx().activeAudioMixByChannel().containsKey("bass"));
		}
		if (t >= 9.5 && t < 28.0) {
			assertTrue(state.vfx().activeAudioMixByChannel().containsKey("high"));
		}
		if (t >= 11.0 && t < 28.0) {
			assertNotNull(state.vfx().activeWeather());
		}
		if (t >= 28.0) {
			assertNull(state.vfx().activeTint(), "EnvironmentReset clears tint at " + t);
			assertNull(state.vfx().activeFlash());
			assertTrue(state.vfx().activeAudioMixByChannel().isEmpty(),
				"EnvironmentReset clears sticky AudioMix at " + t);
		}
		if (t >= 0.0 && t <= 6.0) {
			assertNotNull(state.camera(), "camera clip 0–6 at " + t);
		}
		// Camera gap 6–9s: resolver sample must release (null) — BB-300.
		if (t > 6.0 + EPS && t < 9.0 - EPS) {
			assertNull(state.camera(), "camera gap 6–9 must release at " + t);
		}
		if (t >= 9.0 && t <= 20.0) {
			assertNotNull(state.camera(), "camera clip 9–20 at " + t);
		}
		assertTrue(MATRIX.length >= 15);
	}
}
