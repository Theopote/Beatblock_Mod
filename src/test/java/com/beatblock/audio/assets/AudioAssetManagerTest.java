package com.beatblock.audio.assets;

import com.beatblock.audio.AudioAnalysisService;
import com.beatblock.runtime.BeatBlockContext;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AudioAssetManagerTest {

	private AudioAssetManager manager;

	@BeforeEach
	void setUp() {
		manager = AudioAssetManager.getInstance();
	}

	@AfterEach
	void tearDown() {
		for (AudioAsset asset : manager.getAssets()) {
			manager.remove(asset.getId());
		}
		AudioAssetManager.resetContextBindingForTests();
	}

	@Test
	void startAnalysisFailsWhenContextHasNoAnalyzer() {
		manager.bindContext(() -> BeatBlockContext.builder().build());
		AudioAsset asset = new AudioAsset(Path.of("sample.mp3"));

		manager.startAnalysis(asset);

		assertEquals(AudioAssetStatus.FAILED, asset.getStatus());
		assertEquals(com.beatblock.ui.i18n.BBTexts.get("beatblock.audio.analyzer_uninitialized"),
			asset.getErrorMessage());
	}

	@Test
	void clearCacheAndReanalyzeRequiresAnalyzer() {
		manager.bindContext(() -> BeatBlockContext.builder().build());
		AudioAsset asset = new AudioAsset(Path.of("sample.mp3"));

		String result = manager.clearCacheAndReanalyze(asset);

		assertEquals(com.beatblock.ui.i18n.BBTexts.get("beatblock.audio.analyzer_uninitialized"), result);
	}

	@Test
	void startAnalysisUsesDemucsFlagFromInjectedContext() {
		AudioAnalysisService service = AudioAnalysisService.createForTesting();
		service.setUseDemucs(false);
		manager.bindContext(() -> BeatBlockContext.builder().externalAudioAnalyzer(service).build());
		AudioAsset asset = new AudioAsset(Path.of("sample.mp3"));

		manager.startAnalysis(asset);

		assertEquals(AudioAnalysisMode.BASIC, asset.getRequestedAnalysisMode());
		assertTrue(
			asset.getStatus() == AudioAssetStatus.QUEUED || asset.getStatus() == AudioAssetStatus.ANALYZING,
			"unexpected status: " + asset.getStatus()
		);
	}

	@Test
	void looksLikeUnsupportedAudioFormatDoesNotMatchPythonTraceback() {
		String traceback = """
			ERROR 分析异常：Traceback (most recent call last):
			  File "analyze.py", line 822, in main
			    print(f"ERROR 分析异常：{traceback.format_exc()}", flush=True)
			ModuleNotFoundError: No module named 'librosa'
			""";
		assertEquals(false, AudioAssetManager.looksLikeUnsupportedAudioFormat(Path.of("song.mp3"), traceback));
	}

	@Test
	void looksLikeUnsupportedAudioFormatMatchesDecodeFailure() {
		assertTrue(AudioAssetManager.looksLikeUnsupportedAudioFormat(
			Path.of("song.mp3"),
			"could not load audio file: invalid format"
		));
	}

	@Test
	void differentProjectRelativeAudioPathsRemainDistinct(@TempDir Path root) throws Exception {
		manager.bindContext(() -> BeatBlockContext.builder().build());
		Path projectA = root.resolve("project-a");
		Path projectB = root.resolve("project-b");
		Files.createDirectories(projectA);
		Files.createDirectories(projectB);
		Files.writeString(projectA.resolve("song.wav"), "a");
		Files.writeString(projectB.resolve("song.wav"), "b");

		AudioAsset assetA = manager.addFromEmbeddedPath("song.wav", projectA);
		AudioAsset assetB = manager.addFromEmbeddedPath("song.wav", projectB);

		assertNotNull(assetA);
		assertNotNull(assetB);
		assertNotEquals(assetA.getId(), assetB.getId(), "same relative name must not reuse across projects");
		assertNotEquals(assetA.getPath(), assetB.getPath());
	}
}
