package com.beatblock.timeline.rendering;

import com.beatblock.ui.i18n.BBTexts;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

class TimelineRowLabelResolverTest {

	private static TrackDefinition waveform(String key, String displayName) {
		return new TrackDefinition(key, displayName, TrackDefinition.VisualType.WAVEFORM, TrackDefinition.GROUP_NONE);
	}

	private static TrackDefinition impulse(String key) {
		return new TrackDefinition(key, key, TrackDefinition.VisualType.IMPULSE, TrackDefinition.GROUP_NONE);
	}

	private static TrackDefinition animControl(String trackId, String displayName) {
		return new TrackDefinition(trackId, displayName, TrackDefinition.VisualType.ANIMATION_CLIP, TrackDefinition.GROUP_RHYTHM);
	}

	@Test
	void customDisplayNameOverridesDefault() {
		TimelineTrackListState state = new TimelineTrackListState();
		int row = TimelineTrackMeta.ROW_CAMERA;
		state.setCustomName(row, "我的相机");

		String name = TimelineRowLabelResolver.resolveDisplayName(row, state, List.of(), List.of(), List.of());

		assertEquals("我的相机", name);
	}

	@Test
	void impulseAudioSubRowUsesLocalizedFeatureSuffix() {
		List<TrackDefinition> audio = List.of(waveform("waveform", "主混音"), impulse("kick"));
		int kickRow = TimelineTrackMeta.ROW_AUDIO_SUBS_START + 1;

		assertEquals(TrackRegistry.localizedName("kick")
			+ com.beatblock.ui.i18n.BBTexts.get("beatblock.track.feature_suffix"), TimelineRowLabelResolver.resolveDisplayName(
			kickRow, null, audio, List.of(), List.of()));
		assertEquals(BBTexts.get("beatblock.creator.track.type.music"), TimelineRowLabelResolver.resolveTypeLabel(kickRow, audio, List.of(), List.of()));
	}

	@Test
	void stemWaveformRowTypeLabelIsAudio() {
		List<TrackDefinition> audio = List.of(waveform("waveform", "主混音"), waveform("stem_wf_drums", "Drums"));
		int stemRow = TimelineTrackMeta.ROW_AUDIO_SUBS_START + 1;

		assertEquals(BBTexts.get("beatblock.creator.track.type.music"), TimelineRowLabelResolver.resolveTypeLabel(stemRow, audio, List.of(), List.of()));
	}

	@Test
	void animationFeatureSubRowUsesControlSuffix() {
		List<TrackDefinition> anim = List.of(
			animControl("animation_block_feature_kick", "Kick Control"));
		int row = TimelineTrackMeta.ROW_ANIM_FEATURES_START;

		assertEquals(TrackRegistry.localizedName("kick")
			+ com.beatblock.ui.i18n.BBTexts.get("beatblock.track.control_suffix"),
			TimelineRowLabelResolver.resolveDisplayName(row, null, List.of(), anim, List.of()));
		assertEquals(BBTexts.get("beatblock.creator.track.type.music"), TimelineRowLabelResolver.resolveTypeLabel(row, List.of(), anim, List.of()));
	}

	@Test
	void audioGroupTypeLabel() {
		assertEquals(BBTexts.get("beatblock.creator.track.type.music"), TimelineRowLabelResolver.resolveTypeLabel(
			TimelineTrackMeta.ROW_AUDIO_GROUP, List.of(), List.of(), List.of()));
	}
}
