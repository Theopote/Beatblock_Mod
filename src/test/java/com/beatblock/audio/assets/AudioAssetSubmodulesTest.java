package com.beatblock.audio.assets;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AudioAssetSubmodulesTest {

	@TempDir
	Path tempDir;

	@Test
	void queueCoordinatorReordersAndNormalizesTickets() {
		AudioAssetQueueCoordinator coordinator = new AudioAssetQueueCoordinator();
		AudioAsset a = new AudioAsset(tempDir.resolve("a.wav"));
		AudioAsset b = new AudioAsset(tempDir.resolve("b.wav"));
		AudioAsset c = new AudioAsset(tempDir.resolve("c.wav"));
		List<AudioAsset> assets = new ArrayList<>(List.of(a, b, c));
		for (AudioAsset asset : assets) {
			asset.setStatus(AudioAssetStatus.QUEUED);
			asset.setQueueTicket(coordinator.allocateTicket());
		}

		assertEquals(3, coordinator.getQueuedCount(assets));
		assertEquals(1, coordinator.getQueuePosition(assets, a.getId()));
		assertEquals(2, coordinator.getQueuePosition(assets, b.getId()));
		assertEquals(3, coordinator.getQueuePosition(assets, c.getId()));
		assertFalse(coordinator.canMoveQueueUp(assets, a.getId()));
		assertTrue(coordinator.canMoveQueueDown(assets, a.getId()));

		coordinator.moveQueueUp(assets, c.getId());
		assertEquals(2, coordinator.getQueuePosition(assets, c.getId()));
		assertEquals(3, coordinator.getQueuePosition(assets, b.getId()));

		coordinator.moveQueueBefore(assets, b.getId(), a.getId());
		assertEquals(1, coordinator.getQueuePosition(assets, b.getId()));
		assertEquals(2, coordinator.getQueuePosition(assets, a.getId()));
		assertEquals(3, coordinator.getQueuePosition(assets, c.getId()));
	}

	@Test
	void pathNormalizerHandlesQuotesRelativePathsAndExtensions() {
		Path resolved = AudioAssetPathNormalizer.normalizeAudioPath("  \"songs/demo.FLAC\"  ", () -> tempDir);
		assertNotNull(resolved);
		assertEquals(tempDir.resolve("songs/demo.FLAC").toAbsolutePath().normalize(), resolved);
		assertTrue(AudioAssetPathNormalizer.isSupportedAudioFile(resolved));
		assertFalse(AudioAssetPathNormalizer.isSupportedAudioFile(tempDir.resolve("notes.txt")));
		assertEquals("MP3/WAV/OGG/FLAC", AudioAssetPathNormalizer.supportedExtensionsLabel());
	}

	@Test
	void assetImportRejectsUncBeforeFilesystemAccess() {
		assertNull(AudioAssetPathNormalizer.normalizeAudioPath("\\\\server\\share\\audio.wav", () -> tempDir));
		assertNull(AudioAssetPathNormalizer.normalizeAudioPath("//server/share/audio.wav", () -> tempDir));
		assertNull(AudioAssetPathNormalizer.normalizeAudioPath("smb://server/share/audio.wav", () -> tempDir));

		AudioAssetManager manager = AudioAssetManager.getInstance();
		int before = manager.getAssets().size();
		assertNull(manager.addFromPath("\\\\server\\share\\track.wav"));
		assertNull(manager.addFromPath("smb://server/share/track.wav"));
		assertEquals(before, manager.getAssets().size());
	}

	@Test
	void stepMapperUpdatesPhaseFinishedStepsAndClassifiesErrors() {
		AudioAsset asset = new AudioAsset(tempDir.resolve("track.mp3"));
		AudioAssetStepMapper.applyStepProgress(asset, "BEAT_DETECTION", 45);
		assertEquals(45, asset.getAnalysisProgressPercent());
		assertEquals(AudioAnalysisPhase.RHYTHM, asset.getAnalysisPhase());
		assertTrue(asset.getFinishedSteps().contains(AudioAnalysisStep.BEAT_DETECTION));
		assertTrue(asset.getFinishedSteps().contains(AudioAnalysisStep.BAND_SPLIT));

		assertTrue(AudioAssetStepMapper.looksLikeUnsupportedAudioFormat(
			tempDir.resolve("song.wma"), "decode error"));
		assertFalse(AudioAssetStepMapper.looksLikeUnsupportedAudioFormat(
			tempDir.resolve("song.wav"), "KeyError: 'beats'"));
	}
}
