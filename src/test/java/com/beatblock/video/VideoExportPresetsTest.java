package com.beatblock.video;

import org.junit.jupiter.api.Test;

import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class VideoExportPresetsTest {

	@Test
	void indexOfReturnsRecommendedPresetIndex() {
		assertEquals(0, VideoExportPresets.indexOf(VideoExportPresets.getRecommended()));
		assertEquals(0, VideoExportPresets.indexOf(null));
	}

	@Test
	void comboPresetsEndsWithCustomAndIndexRoundTrips() {
		VideoExportPresets.PresetType[] presets = VideoExportPresets.comboPresets();
		assertTrue(presets.length > 1);
		assertEquals(VideoExportPresets.PresetType.CUSTOM, presets[presets.length - 1]);
		for (int i = 0; i < presets.length; i++) {
			assertEquals(i, VideoExportPresets.indexOf(presets[i]));
			assertEquals(presets[i], VideoExportPresets.presetAtIndex(i));
		}
		assertEquals(VideoExportPresets.getRecommended(), VideoExportPresets.presetAtIndex(-1));
		assertEquals(VideoExportPresets.getRecommended(), VideoExportPresets.presetAtIndex(presets.length + 5));
	}

	@Test
	void getAllPresetsExcludesCustomAndIsUnmodifiable() {
		List<VideoExportPresets.PresetType> all = VideoExportPresets.getAllPresets();
		assertFalse(all.contains(VideoExportPresets.PresetType.CUSTOM));
		assertThrows(UnsupportedOperationException.class, () -> all.add(VideoExportPresets.PresetType.CUSTOM));
		for (VideoExportPresets.PresetType preset : VideoExportPresets.PresetType.values()) {
			assertFalse(preset.getDisplayName().isBlank());
			assertFalse(preset.getDescription().isBlank());
			assertNull(VideoExportPresets.validateResolution(preset.getWidth(), preset.getHeight()));
			assertNull(VideoExportPresets.validateFps(preset.getFps()));
			assertTrue(VideoExportPresets.labelKey(preset).startsWith("beatblock.export.preset."));
			assertEquals(VideoExportPresets.labelKey(preset) + ".desc", VideoExportPresets.descriptionKey(preset));
		}
	}

	@Test
	void findByNameMatchesEnumNameAndDisplayNameCaseInsensitively() {
		assertEquals(
			VideoExportPresets.PresetType.YOUTUBE_4K,
			VideoExportPresets.findByName("youtube_4k")
		);
		assertEquals(
			VideoExportPresets.PresetType.TIKTOK_VERTICAL,
			VideoExportPresets.findByName(VideoExportPresets.PresetType.TIKTOK_VERTICAL.getDisplayName())
		);
		assertNull(VideoExportPresets.findByName(null));
		assertNull(VideoExportPresets.findByName("non-existent-preset"));
	}

	@Test
	void validateResolutionEnforcesBoundsAndH264EvenDimensions() {
		assertNull(VideoExportPresets.validateResolution(128, 128));
		assertNull(VideoExportPresets.validateResolution(1920, 1080));
		assertNull(VideoExportPresets.validateResolution(7680, 4320));

		assertNotNull(VideoExportPresets.validateResolution(126, 720));
		assertNotNull(VideoExportPresets.validateResolution(720, 120));
		assertNotNull(VideoExportPresets.validateResolution(7682, 4320));
		assertNotNull(VideoExportPresets.validateResolution(1920, 4322));
		assertNotNull(VideoExportPresets.validateResolution(1921, 1080));
		assertNotNull(VideoExportPresets.validateResolution(1920, 1081));
	}

	@Test
	void validateFpsAndEstimateFileSizeCoverBounds() {
		assertNull(VideoExportPresets.validateFps(1));
		assertNull(VideoExportPresets.validateFps(60));
		assertNull(VideoExportPresets.validateFps(120));
		assertNotNull(VideoExportPresets.validateFps(0));
		assertNotNull(VideoExportPresets.validateFps(-10));
		assertNotNull(VideoExportPresets.validateFps(121));

		double size720 = VideoExportPresets.estimateFileSize(1280, 720, 30, 10.0);
		double size1080 = VideoExportPresets.estimateFileSize(1920, 1080, 60, 10.0);
		assertEquals(0.0, VideoExportPresets.estimateFileSize(1920, 1080, 60, 0.0), 1e-9);
		assertTrue(size720 > 0.0);
		assertTrue(size1080 > size720);
	}

	@Test
	void fromPresetUsesEndTimeSecondsNotFrameCount() {
		VideoExportSettings settings = VideoExportPresets.fromPreset(
			VideoExportPresets.PresetType.YOUTUBE_1080P,
			Path.of("out/export.mp4"),
			10.0,
			15.0,
			true
		);

		assertEquals(10.0, settings.startTimeSeconds(), 1e-6);
		assertEquals(15.0, settings.endTimeSeconds(), 1e-6);
		assertEquals(5.0, settings.durationSeconds(), 1e-6);
		assertEquals(300, settings.totalFrames());
		assertEquals(5.0, settings.encodedDurationSeconds(), 1e-6);
	}

	@Test
	void fromPresetComputesFramesFromDuration() {
		VideoExportSettings settings = VideoExportPresets.fromPreset(
			VideoExportPresets.PresetType.TIKTOK_VERTICAL,
			Path.of("out/vertical.mp4"),
			0.0,
			5.0,
			false
		);

		assertEquals(5.0, settings.durationSeconds(), 1e-6);
		assertEquals(150, settings.totalFrames());
	}
}
