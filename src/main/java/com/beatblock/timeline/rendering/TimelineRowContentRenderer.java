package com.beatblock.timeline.rendering;

import com.beatblock.audio.assets.AudioAsset;
import com.beatblock.creator.timeline.CreatorTimelineProjection;
import com.beatblock.timeline.Clip;
import com.beatblock.timeline.DynamicAnimationTrackSupport;
import com.beatblock.timeline.FeatureEvent;
import com.beatblock.timeline.Timeline;
import com.beatblock.timeline.Track;
import com.beatblock.timeline.WaveformData;
import com.beatblock.timeline.editor.InteractionState;
import com.beatblock.timeline.editor.SelectionState;
import com.beatblock.timeline.editor.TimelineViewState;
import imgui.ImGui;

import java.util.List;

/** 时间线各行内容区绘制（波形/片段条/动画事件/拖放目标）。 */
public final class TimelineRowContentRenderer {

	private static final int SELECTED_BORDER_COLOR = 0xFF_FF_FF_00;
	private static final int FREQ_MID_COLOR = 0xFF_57_C4_A0;
	private static final int ANIMATION_CLIP_DEFAULT_COLOR = 0xFF_FF_CC_66;
	private static final int AUDIO_CLIP_FILL_COLOR = 0xAA_57_C4_A0;
	private static final int AUDIO_CLIP_BORDER_COLOR = 0xFF_7F_D9_BB;

	private final EventRenderer eventRenderer;
	private final WaveformRenderer waveformRenderer;
	private final TimelineVisibleTimeWindow audioClipWindow = new TimelineVisibleTimeWindow();

	public TimelineRowContentRenderer(EventRenderer eventRenderer, WaveformRenderer waveformRenderer) {
		this.eventRenderer = eventRenderer;
		this.waveformRenderer = waveformRenderer;
	}

	public void drawRowContent(
		TimelineAudioDropHost dropHost,
		int rowIndex,
		float rowY,
		Timeline timeline,
		TimelineViewState viewState,
		SelectionState selectionState,
		TimelineLayout layout,
		TimelineTrackListState trackListState,
		TimelineToolbarState toolbarState,
		InteractionState interactionState,
		List<TrackDefinition> audioSubTracks,
		List<TrackDefinition> animationSubTracks,
		List<TrackDefinition> buildLayerTracks,
		List<TrackDefinition> dynamicAnimationTracks
	) {
		float rowHeight = layout.getRowHeight(rowIndex);
		float rowScreenY = layout.getRowScreenY(rowIndex);
		if (interactionState != null && interactionState.isImpactMarkerPreviewActive()) {
			EventRenderer.setImpactMarkerPreview(
				interactionState.getImpactMarkerPreviewEventId(),
				interactionState.getImpactMarkerPreviewSeconds());
		} else {
			EventRenderer.clearImpactMarkerPreview();
		}

		if (trackListState != null && !trackListState.isVisible(rowIndex)) {
			return;
		}

		if (rowIndex == TimelineTrackMeta.ROW_AUDIO_GROUP) {
			TimelineAudioDropHandler.renderAudioGroupDropTarget(
				dropHost, rowIndex, rowHeight, timeline, layout, trackListState);
			ImGui.pushClipRect(layout.contentLeft, rowScreenY, layout.contentLeft + layout.contentWidth,
				rowScreenY + rowHeight, true);
			renderAudioRootTrackClips(rowY, rowHeight, timeline, layout, viewState, selectionState);
			ImGui.popClipRect();
			return;
		}

		if (TimelineTrackMeta.isAudioSubRow(rowIndex)) {
			int slot = TimelineTrackMeta.audioSubRowSlot(rowIndex);
			if (slot < 0 || slot >= audioSubTracks.size()) return;
			TrackDefinition td = audioSubTracks.get(slot);
			TimelineAudioDropHandler.renderAudioGroupDropTarget(
				dropHost, rowIndex, rowHeight, timeline, layout, trackListState);
			ImGui.pushClipRect(layout.contentLeft, rowScreenY, layout.contentLeft + layout.contentWidth,
				rowScreenY + rowHeight, true);
			renderAudioSubTrack(td, rowY, rowHeight, timeline, layout, viewState);
			ImGui.popClipRect();
			return;
		}

		if (TimelineTrackMeta.isAnimationFeatureSubRow(rowIndex)) {
			int slot = TimelineTrackMeta.animationFeatureSubRowSlot(rowIndex);
			if (slot < 0 || slot >= animationSubTracks.size()) {
				return;
			}
			ImGui.pushClipRect(layout.contentLeft, rowScreenY, layout.contentLeft + layout.contentWidth,
				rowScreenY + rowHeight, true);
			TrackDefinition td = animationSubTracks.get(slot);
			eventRenderer.renderAnimationEventBlocks(
				rowY,
				timeline.getAnimationEvents(td.getKey()),
				layout,
				viewState,
				selectionState,
				td.hasCustomColor() ? td.getColor() : ANIMATION_CLIP_DEFAULT_COLOR
			);
			ImGui.popClipRect();
			return;
		}

		ImGui.pushClipRect(layout.contentLeft, rowScreenY, layout.contentLeft + layout.contentWidth,
			rowScreenY + rowHeight, true);
		if (rowIndex == TimelineTrackMeta.ROW_ANIM_BLOCK) {
			TimelineAudioDropHandler.renderAnimationTrackDropTarget(
				dropHost, rowIndex, rowHeight, timeline, layout,
				viewState, toolbarState, interactionState, selectionState);
			eventRenderer.renderAnimationEventBlocks(
				rowY, timeline.getBlockAnimationEvents(), layout, viewState, selectionState);
			if (CreatorTimelineProjection.mergesAutoOntoPerformanceRow(rowIndex)) {
				eventRenderer.renderAnimationEventBlocks(
					rowY, timeline.getAutoAnimationEvents(), layout, viewState, selectionState);
			}
		} else if (rowIndex == TimelineTrackMeta.ROW_ANIM_AUTO) {
			TimelineAudioDropHandler.renderAnimationTrackDropTarget(
				dropHost, rowIndex, rowHeight, timeline, layout,
				viewState, toolbarState, interactionState, selectionState);
			eventRenderer.renderAnimationEventBlocks(
				rowY, timeline.getAutoAnimationEvents(), layout, viewState, selectionState);
		} else if (TimelineTrackMeta.isDynamicAnimationSubRow(rowIndex)) {
			int slot = TimelineTrackMeta.dynamicAnimationSubRowSlot(rowIndex);
			if (slot < 0 || dynamicAnimationTracks == null || slot >= dynamicAnimationTracks.size()) {
				ImGui.popClipRect();
				return;
			}
			TrackDefinition td = dynamicAnimationTracks.get(slot);
			renderDynamicAnimationTrackLane(
				dropHost,
				td.getKey(),
				null,
				rowIndex,
				rowY,
				rowHeight,
				rowScreenY,
				timeline,
				viewState,
				selectionState,
				layout,
				trackListState,
				toolbarState,
				interactionState,
				td.hasCustomColor() ? td.getColor() : ANIMATION_CLIP_DEFAULT_COLOR);
		} else if (TimelineTrackMeta.isBuildLayerSubRow(rowIndex)) {
			int slot = TimelineTrackMeta.buildLayerSubRowSlot(rowIndex);
			if (slot < 0 || slot >= buildLayerTracks.size()) {
				ImGui.popClipRect();
				return;
			}
			TrackDefinition td = buildLayerTracks.get(slot);
			eventRenderer.renderAnimationEventBlocks(
				rowY,
				timeline.getAnimationEvents(td.getKey()),
				layout,
				viewState,
				selectionState,
				td.hasCustomColor() ? td.getColor() : 0xFF_66_CC_88
			);
		} else if (rowIndex == TimelineTrackMeta.ROW_CAMERA) {
			eventRenderer.renderCameraTrackRow(rowY, timeline, layout, viewState, selectionState);
		} else if (rowIndex == TimelineTrackMeta.ROW_GLOBAL_EVENT) {
			eventRenderer.renderGlobalEventRow(rowY, timeline.getGlobalEvents(), layout, viewState);
		}
		ImGui.popClipRect();
	}

	/**
	 * EE.2.4: dynamic animation document tracks without a legacy row slot (33+).
	 */
	public void drawDocumentDynamicAnimationRow(
		TimelineAudioDropHost dropHost,
		String trackId,
		String stableRowId,
		float rowCursorY,
		float rowHeight,
		float rowScreenY,
		Timeline timeline,
		TimelineViewState viewState,
		SelectionState selectionState,
		TimelineLayout layout,
		TimelineTrackListState trackListState,
		TimelineToolbarState toolbarState,
		InteractionState interactionState
	) {
		renderDynamicAnimationTrackLane(
			dropHost,
			trackId,
			stableRowId,
			-1,
			rowCursorY,
			rowHeight,
			rowScreenY,
			timeline,
			viewState,
			selectionState,
			layout,
			trackListState,
			toolbarState,
			interactionState,
			ANIMATION_CLIP_DEFAULT_COLOR);
	}

	/** Shared lane draw for legacy-slot and extension dynamic animation tracks (EE.2.4). */
	void renderDynamicAnimationTrackLane(
		TimelineAudioDropHost dropHost,
		String trackId,
		@org.jspecify.annotations.Nullable String stableRowId,
		int legacyRowIndexOrMinusOne,
		float rowCursorY,
		float rowHeight,
		float rowScreenY,
		Timeline timeline,
		TimelineViewState viewState,
		SelectionState selectionState,
		TimelineLayout layout,
		@org.jspecify.annotations.Nullable TimelineTrackListState trackListState,
		TimelineToolbarState toolbarState,
		InteractionState interactionState,
		int barColor
	) {
		if (trackId == null || !DynamicAnimationTrackSupport.isDynamicAnimationTrackId(trackId)) {
			return;
		}
		if (trackListState != null) {
			int legacyFallback = legacyRowIndexOrMinusOne;
			if (stableRowId != null && !trackListState.isRowVisibleById(stableRowId, legacyFallback)) {
				return;
			}
			if (legacyFallback >= 0 && !trackListState.isVisible(legacyFallback)) {
				return;
			}
		}
		if (rowScreenY < 0) {
			return;
		}
		TimelineAudioDropHandler.renderAnimationTrackDropTargetAtScreen(
			dropHost,
			legacyRowIndexOrMinusOne,
			trackId,
			stableRowId,
			rowScreenY,
			rowHeight,
			timeline,
			layout,
			viewState,
			toolbarState,
			interactionState,
			selectionState);
		ImGui.pushClipRect(layout.contentLeft, rowScreenY, layout.contentLeft + layout.contentWidth,
			rowScreenY + rowHeight, true);
		eventRenderer.renderAnimationEventBlocks(
			rowCursorY,
			timeline.getAnimationEvents(trackId),
			layout,
			viewState,
			selectionState,
			barColor);
		ImGui.popClipRect();
	}

	private void renderAudioSubTrack(
		TrackDefinition td,
		float rowY,
		float rowHeight,
		Timeline timeline,
		TimelineLayout layout,
		TimelineViewState viewState
	) {
		switch (td.getVisualType()) {
			case WAVEFORM -> {
				String key = td.getKey();
				String stemKey = key != null && key.startsWith("stem_wf_")
					? key.substring("stem_wf_".length())
					: null;
				int color = td.hasCustomColor() ? td.getColor() : 0xFF_66_AA_FF;
				Track audioTrack = timeline.getTrack(Timeline.TRACK_ID_AUDIO);
				boolean renderedSegment = false;
				if (audioTrack != null && !audioTrack.getClips().isEmpty()) {
					for (Clip clip : audioTrack.getClips()) {
						if (clip == null) continue;
						WaveformData clipWaveform = resolveClipWaveformData(timeline, clip, stemKey);
						if (clipWaveform == null) continue;
						long waveformStart = TimelinePerfSampler.isEnabled() ? System.nanoTime() : 0L;
						waveformRenderer.renderWaveformSegment(
							rowY,
							rowHeight,
							clipWaveform,
							color,
							timeline,
							layout,
							viewState,
							clip.getStartTimeSeconds(),
							clip.getEndTimeSeconds(),
							TimelineAudioBindingSupport.getSourceStartSeconds(timeline, clip.getId())
						);
						if (waveformStart != 0L) {
							TimelinePerfSampler.recordWaveformRender(System.nanoTime() - waveformStart);
						}
						renderedSegment = true;
					}
				}
				if (!renderedSegment) {
					long waveformStart = TimelinePerfSampler.isEnabled() ? System.nanoTime() : 0L;
					if (stemKey != null) {
						WaveformData stemWf = timeline.getStemWaveform(stemKey);
						waveformRenderer.renderStemWaveform(rowY, rowHeight, stemWf, color, timeline, layout, viewState);
					} else {
						waveformRenderer.render(rowY, rowHeight, timeline, layout, viewState);
					}
					if (waveformStart != 0L) {
						TimelinePerfSampler.recordWaveformRender(System.nanoTime() - waveformStart);
					}
				} else {
					ImGui.setCursorPosY(rowY + rowHeight);
				}
			}
			case IMPULSE -> {
				int color = td.hasCustomColor() ? td.getColor() : FREQ_MID_COLOR;
				List<FeatureEvent> events = timeline.getFeatureEvents(td.getKey());
				eventRenderer.renderFeatureBars(rowY, rowHeight, events, layout, viewState, color,
					timeline.getBpm(), 0.20f, 0.9f);
			}
			default -> { }
		}
	}

	static WaveformData resolveClipWaveformData(Timeline timeline, Clip clip, String stemKey) {
		if (timeline == null || clip == null) return null;
		Object clipAssetIdObj = timeline.getMetadata("clipAudioAssetId_" + clip.getId());
		String clipAssetId = clipAssetIdObj != null ? String.valueOf(clipAssetIdObj) : null;
		Object clipPathObj = timeline.getMetadata("clipAudioPath_" + clip.getId());
		String clipAudioKey = clipPathObj != null
			? TimelineAudioFeatureFillSupport.normalizeAudioPath(clipPathObj.toString())
			: null;
		if ((clipAssetId == null || clipAssetId.isBlank()) && clipAudioKey == null) return null;

		AudioAsset asset = TimelineAudioFeatureFillSupport.findAssetByIdOrKey(clipAssetId, clipAudioKey);
		if (asset == null) return null;
		com.beatblock.audio.beatmap.Beatmap beatmap = asset.getBeatmap();
		if (beatmap == null) return null;

		com.beatblock.audio.beatmap.WaveformPreview preview = stemKey == null
			? beatmap.waveformPreview
			: beatmap.stemWaveforms.get(stemKey);
		if (preview == null) return null;
		float[] rawData = preview.data();
		if (rawData == null || rawData.length == 0) return null;

		float[] peaks = rawData.clone();
		float max = 0f;
		for (float p : peaks) if (p > max) max = p;
		if (max > 1e-6f && max != 1f) {
			for (int i = 0; i < peaks.length; i++) peaks[i] /= max;
		}
		double duration = TimelineAudioDropHandler.resolveAssetDurationSeconds(asset, timeline);
		int sampleRate = beatmap.meta != null ? beatmap.meta.sampleRate() : 44100;
		return new WaveformData(peaks, duration, sampleRate);
	}

	private void renderAudioRootTrackClips(
		float rowY,
		float rowHeight,
		Timeline timeline,
		TimelineLayout layout,
		TimelineViewState viewState,
		SelectionState selectionState
	) {
		if (timeline == null || layout == null || viewState == null) return;
		Track audioTrack = timeline.getTrack(Timeline.TRACK_ID_AUDIO);
		if (audioTrack == null || audioTrack.getClips().isEmpty()) return;

		ImGui.setCursorPosY(rowY);
		float baseX = layout.contentLeft;
		float baseY = ImGui.getCursorScreenPosY();
		TimelineEventTimeCull.fill(audioClipWindow, viewState, layout.contentWidth, TimelineEventTimeCull.PIXEL_PAD);
		boolean sampleEvents = TimelinePerfSampler.isEnabled();
		int totalAudioClips = audioTrack.getClips().size();
		int visitedAudioClips = 0;
		int candidateAudioClips = 0;
		int submittedAudioClips = 0;

		for (Clip clip : audioTrack.getClips()) {
			if (clip == null) continue;
			if (sampleEvents) {
				visitedAudioClips++;
			}
			double start = clip.getStartTimeSeconds();
			double end = clip.getEndTimeSeconds();
			if (!audioClipWindow.intersects(start, end)) continue;
			if (sampleEvents) {
				candidateAudioClips++;
			}

			float x0 = baseX + viewState.timeToScreen(start);
			float x1 = baseX + viewState.timeToScreen(end);
			if (x1 < layout.contentLeft || x0 > layout.contentLeft + layout.contentWidth) continue;
			x0 = Math.max(x0, layout.contentLeft);
			x1 = Math.min(x1, layout.contentLeft + layout.contentWidth);
			if (x1 <= x0) continue;
			if (sampleEvents) {
				submittedAudioClips++;
			}

			float y0 = baseY + 2f;
			float y1 = baseY + Math.max(6f, rowHeight - 2f);
			ImGui.getWindowDrawList().addRectFilled(x0, y0, x1, y1, AUDIO_CLIP_FILL_COLOR, 3f);
			ImGui.getWindowDrawList().addRect(x0, y0, x1, y1, AUDIO_CLIP_BORDER_COLOR, 3f, 0, 1.2f);

			if (selectionState != null && selectionState.isClipSelected(clip.getId())) {
				ImGui.getWindowDrawList().addRect(x0 - 1f, y0 - 1f, x1 + 1f, y1 + 1f, SELECTED_BORDER_COLOR, 3f, 0, 2f);
			}

			Object labelObj = timeline.getMetadata("clipLabel_" + clip.getId());
			if (labelObj != null && x1 - x0 > 16f) {
				float textY = y0 + Math.max(2f, (y1 - y0 - 13f) / 2f);
				float maxTextWidth = Math.max(0f, x1 - x0 - 10f);
				String label = fitLabelWithEllipsis(labelObj.toString(), maxTextWidth);
				if (!label.isEmpty()) {
					ImGui.getWindowDrawList().addText(x0 + 5f, textY, 0xFF_FF_FF_BB, label);
				}
			}
		}

		if (sampleEvents) {
			TimelinePerfSampler.addTypedEventCullCounts(
				TimelinePerfSampler.EventCullKind.AUDIO,
				totalAudioClips,
				visitedAudioClips,
				candidateAudioClips,
				submittedAudioClips,
				TimelinePerfSampler.NOT_MEASURED,
				TimelinePerfSampler.NOT_MEASURED);
		}

		ImGui.setCursorPosY(rowY + rowHeight);
	}

	static String fitLabelWithEllipsis(String raw, float maxWidth) {
		if (raw == null || raw.isBlank() || maxWidth <= 4f) return "";
		if (ImGui.calcTextSize(raw).x <= maxWidth) return raw;
		final String ellipsis = "...";
		float ellipsisW = ImGui.calcTextSize(ellipsis).x;
		if (ellipsisW >= maxWidth) return "";
		int keep = raw.length();
		while (keep > 0) {
			String candidate = raw.substring(0, keep) + ellipsis;
			if (ImGui.calcTextSize(candidate).x <= maxWidth) return candidate;
			keep--;
		}
		return "";
	}
}
