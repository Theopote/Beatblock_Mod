package com.beatblock.client;

import com.beatblock.audio.StemMixer;
import com.beatblock.automap.vfx.ActiveGlobalEffectState;
import com.beatblock.runtime.BeatBlockContext;
import com.beatblock.testutil.MinecraftTestBootstrap;
import com.beatblock.timeline.playback.CompiledGlobalEvent;
import com.beatblock.timeline.playback.GlobalEventPayload;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * BB-296 — AudioMix release failure must keep session baseline until apply succeeds or identity changes.
 */
class Phase166AudioReleaseRegressionTest {

	@BeforeAll
	static void bootstrap() {
		MinecraftTestBootstrap.ensureInitialized();
	}

	@Test
	void failedApplyResolvedGainsKeepsBaselineForRetry() {
		StemMixer mixer = new StemMixer();
		assertTrue(mixer.applyResolvedGains(0.75f, Map.of()));
		PresentationStateCoordinator presentation = new PresentationStateCoordinator(
			() -> BeatBlockContext.builder().stemMixer(mixer).build(),
			() -> false
		);
		long[] now = {1_000L};
		presentation.setClockMsForTest(() -> now[0]);
		CompiledGlobalEvent master = new CompiledGlobalEvent(
			"m", 1.0, new GlobalEventPayload.AudioMix("Master", "master", 0.2f, 0));
		presentation.applyResolved(ActiveGlobalEffectState.resolve(List.of(master), 2.0), 2.0,
			PresentationStateCoordinator.ApplyScope.FULL);
		assertEquals(0.2f, mixer.masterGain(), 1e-6);
		assertTrue(presentation.hasAudioBaselineForTest());

		mixer.setForceApplyGainsFailureForTest(true);
		presentation.applyResolved(ActiveGlobalEffectState.empty(), 3.0,
			PresentationStateCoordinator.ApplyScope.FULL);
		assertTrue(presentation.hasPendingAudioReleaseForTest());
		assertTrue(presentation.hasAudioBaselineForTest());
		assertEquals(0.2f, mixer.masterGain(), 1e-6, "failed release must not discard show gains yet");

		mixer.setForceApplyGainsFailureForTest(false);
		now[0] = 1_000L + 10_000L; // past backoff so empty-mix path may retry via gate
		presentation.applyResolved(ActiveGlobalEffectState.empty(), 4.0,
			PresentationStateCoordinator.ApplyScope.FULL);
		assertFalse(presentation.hasPendingAudioReleaseForTest());
		assertFalse(presentation.hasAudioBaselineForTest());
		assertEquals(0.75f, mixer.masterGain(), 1e-6, "retry restores session baseline");
	}

	@Test
	void clearAfterIsolationReleasedKeepsPendingAudioReleaseUntilRetrySucceeds() {
		StemMixer mixer = new StemMixer();
		assertTrue(mixer.applyResolvedGains(0.8f, Map.of()));
		PresentationStateCoordinator presentation = new PresentationStateCoordinator(
			() -> BeatBlockContext.builder().stemMixer(mixer).build(),
			() -> false
		);
		CompiledGlobalEvent master = new CompiledGlobalEvent(
			"m", 1.0, new GlobalEventPayload.AudioMix("Master", "master", 0.3f, 0));
		presentation.applyResolved(ActiveGlobalEffectState.resolve(List.of(master), 2.0), 2.0,
			PresentationStateCoordinator.ApplyScope.FULL);
		assertEquals(0.3f, mixer.masterGain(), 1e-6);

		mixer.setForceApplyGainsFailureForTest(true);
		presentation.clearAfterIsolationReleased();
		assertTrue(presentation.hasPendingAudioReleaseForTest(), "Stop must not wipe pendingAudioRelease");
		assertTrue(presentation.hasAudioBaselineForTest(), "Stop must keep audio baseline for retry");
		assertEquals(0.3f, mixer.masterGain(), 1e-6);

		mixer.setForceApplyGainsFailureForTest(false);
		presentation.retryPendingAudioRelease();
		assertFalse(presentation.hasPendingAudioReleaseForTest());
		assertFalse(presentation.hasAudioBaselineForTest());
		assertEquals(0.8f, mixer.masterGain(), 1e-6, "post-Stop retry restores session baseline");
	}

	@Test
	void tickRetryRespectsBackoffAfterFailedAttempt() {
		// R4-03: OnTick must not bypass backoff the way explicit retryPendingAudioRelease does.
		StemMixer mixer = new StemMixer();
		assertTrue(mixer.applyResolvedGains(0.8f, Map.of()));
		PresentationStateCoordinator presentation = new PresentationStateCoordinator(
			() -> BeatBlockContext.builder().stemMixer(mixer).build(),
			() -> false
		);
		CompiledGlobalEvent master = new CompiledGlobalEvent(
			"m", 1.0, new GlobalEventPayload.AudioMix("Master", "master", 0.3f, 0));
		presentation.applyResolved(ActiveGlobalEffectState.resolve(List.of(master), 2.0), 2.0,
			PresentationStateCoordinator.ApplyScope.FULL);

		mixer.setForceApplyGainsFailureForTest(true);
		presentation.clearAfterIsolationReleased();
		assertTrue(presentation.hasPendingAudioReleaseForTest());

		mixer.setForceApplyGainsFailureForTest(false);
		// Immediate OnTick after a failed attempt is still inside backoff window.
		presentation.retryPendingAudioReleaseOnTick();
		assertTrue(presentation.hasPendingAudioReleaseForTest(),
			"OnTick must honor backoff and not restore yet");
		assertEquals(0.3f, mixer.masterGain(), 1e-6);

		presentation.retryPendingAudioRelease();
		assertFalse(presentation.hasPendingAudioReleaseForTest());
		assertEquals(0.8f, mixer.masterGain(), 1e-6);
	}

	@Test
	void discardBaselineDropsPendingAudioRelease() {
		StemMixer mixer = new StemMixer();
		assertTrue(mixer.applyResolvedGains(0.7f, Map.of()));
		PresentationStateCoordinator presentation = new PresentationStateCoordinator(
			() -> BeatBlockContext.builder().stemMixer(mixer).build(),
			() -> false
		);
		CompiledGlobalEvent master = new CompiledGlobalEvent(
			"m", 1.0, new GlobalEventPayload.AudioMix("Master", "master", 0.15f, 0));
		presentation.applyResolved(ActiveGlobalEffectState.resolve(List.of(master), 2.0), 2.0,
			PresentationStateCoordinator.ApplyScope.FULL);
		mixer.setForceApplyGainsFailureForTest(true);
		presentation.clearAfterIsolationReleased();
		assertTrue(presentation.hasPendingAudioReleaseForTest());

		presentation.discardBaseline();
		assertFalse(presentation.hasPendingAudioReleaseForTest());
		assertFalse(presentation.hasAudioBaselineForTest());
		assertEquals(0.7f, mixer.masterGain(), 1e-6,
			"discardBaseline restores logical session gains before abandon (R3-07)");
	}

	@Test
	void emptyMixDuringBackoffDoesNotBypassPendingReleaseGate() {
		// BB-310: empty AudioMix frames must not call releaseOwnedAudioChannels while pending+backoff.
		StemMixer mixer = new StemMixer();
		assertTrue(mixer.applyResolvedGains(0.8f, Map.of()));
		PresentationStateCoordinator presentation = new PresentationStateCoordinator(
			() -> BeatBlockContext.builder().stemMixer(mixer).build(),
			() -> false
		);
		long[] now = {1_000L};
		presentation.setClockMsForTest(() -> now[0]);

		CompiledGlobalEvent master = new CompiledGlobalEvent(
			"m", 1.0, new GlobalEventPayload.AudioMix("Master", "master", 0.3f, 0));
		presentation.applyResolved(ActiveGlobalEffectState.resolve(List.of(master), 2.0), 2.0,
			PresentationStateCoordinator.ApplyScope.FULL);

		mixer.setForceApplyGainsFailureForTest(true);
		// Stop path fails release then arms backoff via immediate retry attempt.
		presentation.clearAfterIsolationReleased();
		assertTrue(presentation.hasPendingAudioReleaseForTest());
		assertEquals(0.3f, mixer.masterGain(), 1e-6);

		mixer.setForceApplyGainsFailureForTest(false);
		// Still inside backoff window — empty mix must not force another release attempt.
		presentation.applyResolved(ActiveGlobalEffectState.empty(), 3.5,
			PresentationStateCoordinator.ApplyScope.FULL);
		assertTrue(presentation.hasPendingAudioReleaseForTest(),
			"empty mix during backoff must leave pending release intact");
		assertEquals(0.3f, mixer.masterGain(), 1e-6);

		now[0] = 1_000L + 10_000L;
		presentation.retryPendingAudioReleaseOnTick();
		assertFalse(presentation.hasPendingAudioReleaseForTest());
		assertEquals(0.8f, mixer.masterGain(), 1e-6);
	}

	@Test
	void reOwnAudioMixCancelsStalePendingRelease() {
		// BB-317: pending release for Mix A must not fire after Mix B re-owns the channel.
		StemMixer mixer = new StemMixer();
		assertTrue(mixer.applyResolvedGains(0.8f, Map.of()));
		PresentationStateCoordinator presentation = new PresentationStateCoordinator(
			() -> BeatBlockContext.builder().stemMixer(mixer).build(),
			() -> false
		);
		long[] now = {1_000L};
		presentation.setClockMsForTest(() -> now[0]);

		CompiledGlobalEvent mixA = new CompiledGlobalEvent(
			"a", 1.0, new GlobalEventPayload.AudioMix("Master", "master", 0.3f, 0));
		presentation.applyResolved(ActiveGlobalEffectState.resolve(List.of(mixA), 2.0), 2.0,
			PresentationStateCoordinator.ApplyScope.FULL);
		assertEquals(0.3f, mixer.masterGain(), 1e-6);

		mixer.setForceApplyGainsFailureForTest(true);
		presentation.applyResolved(ActiveGlobalEffectState.empty(), 3.0,
			PresentationStateCoordinator.ApplyScope.FULL);
		assertTrue(presentation.hasPendingAudioReleaseForTest());
		assertEquals(0.3f, mixer.masterGain(), 1e-6);

		mixer.setForceApplyGainsFailureForTest(false);
		CompiledGlobalEvent mixB = new CompiledGlobalEvent(
			"b", 1.0, new GlobalEventPayload.AudioMix("Master", "master", 0.5f, 0));
		presentation.applyResolved(ActiveGlobalEffectState.resolve(List.of(mixB), 4.0), 4.0,
			PresentationStateCoordinator.ApplyScope.FULL);
		assertEquals(0.5f, mixer.masterGain(), 1e-6);
		assertFalse(presentation.hasPendingAudioReleaseForTest(),
			"successful re-own must cancel stale pending release");

		now[0] = 1_000L + 60_000L;
		presentation.retryPendingAudioReleaseOnTick();
		assertEquals(0.5f, mixer.masterGain(), 1e-6,
			"expired stale retry must not restore Mix A baseline over Mix B");
	}

	@Test
	void resourceGenerationChangeDiscardsStaleBaselineWithoutWritingOldGains() {
		StemMixer mixer = new StemMixer();
		assertTrue(mixer.applyResolvedGains(0.9f, Map.of()));
		PresentationStateCoordinator presentation = new PresentationStateCoordinator(
			() -> BeatBlockContext.builder().stemMixer(mixer).build(),
			() -> false
		);
		CompiledGlobalEvent master = new CompiledGlobalEvent(
			"m", 1.0, new GlobalEventPayload.AudioMix("Master", "master", 0.25f, 0));
		presentation.applyResolved(ActiveGlobalEffectState.resolve(List.of(master), 2.0), 2.0,
			PresentationStateCoordinator.ApplyScope.FULL);
		assertEquals(0.25f, mixer.masterGain(), 1e-6);

		mixer.setForceApplyGainsFailureForTest(true);
		presentation.applyResolved(ActiveGlobalEffectState.empty(), 3.0,
			PresentationStateCoordinator.ApplyScope.FULL);
		assertTrue(presentation.hasPendingAudioReleaseForTest());

		mixer.clearStems(); // bumps resourceGeneration — stale baseline must drop
		mixer.setForceApplyGainsFailureForTest(false);
		assertTrue(mixer.applyResolvedGains(0.55f, Map.of()));
		presentation.applyResolved(ActiveGlobalEffectState.empty(), 4.0,
			PresentationStateCoordinator.ApplyScope.FULL);
		assertFalse(presentation.hasAudioBaselineForTest());
		assertFalse(presentation.hasPendingAudioReleaseForTest());
		assertEquals(0.55f, mixer.masterGain(), 1e-6,
			"replaced resource must not restore pre-replace baseline 0.9");
	}

}
