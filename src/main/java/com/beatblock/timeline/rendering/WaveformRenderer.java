package com.beatblock.timeline.rendering;

import com.beatblock.timeline.Timeline;
import com.beatblock.timeline.WaveformData;
import com.beatblock.timeline.editor.TimelineViewState;
import com.beatblock.ui.i18n.BBTexts;
import imgui.ImGui;

import java.util.List;

/**
 * 绘制音频波形轨：█████░░░████
 */
public final class WaveformRenderer {

	private static final int WAVEFORM_COLOR = 0xFF_66_AA_FF;
	private static final int BEAT_LINE_COLOR = 0x55_7F_77_DD;
	private static final int BEAT_HEAD_COLOR = 0xBB_7F_77_DD;
	private static final double EPS = 1e-6;

	private WaveformData cachedWaveform;
	private int cachedWaveformSampleCount = -1;
	private double cachedDuration = Double.NaN;
	private double cachedViewStart = Double.NaN;
	private double cachedViewEnd = Double.NaN;
	private float cachedZoom = Float.NaN;
	private float cachedTimelineWidth = Float.NaN;
	private int cachedRenderSamples = -1;
	private float[] cachedXs = new float[0];
	private float[] cachedSamples = new float[0];
	private int cachedCount;

	private static boolean nearlyEqual(double a, double b) {
		return Math.abs(a - b) <= EPS;
	}

	private void ensureCache(Timeline timeline, TimelineLayout layout, TimelineViewState view, WaveformData wf,
			double viewStart, double viewEnd) {
		double dur = timeline.getDurationSeconds();
		int renderSamples = (int) Math.min(layout.timelineWidth, 800);
		boolean cacheValid = cachedWaveform == wf
				&& cachedWaveformSampleCount == wf.getSampleCount()
				&& nearlyEqual(cachedDuration, dur)
				&& nearlyEqual(cachedViewStart, viewStart)
				&& nearlyEqual(cachedViewEnd, viewEnd)
				&& Math.abs(cachedZoom - view.getZoom()) <= EPS
				&& Math.abs(cachedTimelineWidth - layout.timelineWidth) <= EPS
				&& cachedRenderSamples == renderSamples;
		if (cacheValid) return;

		if (cachedXs.length < renderSamples) {
			cachedXs = new float[renderSamples];
			cachedSamples = new float[renderSamples];
		}
		cachedCount = 0;
		for (int i = 0; i < renderSamples; i++) {
			double t = viewStart + (viewEnd - viewStart) * (double) i / renderSamples;
			if (t < 0 || t > dur) continue;
			int idx = wf.timeToIndex(t);
			cachedXs[cachedCount] = view.timeToScreen(t);
			cachedSamples[cachedCount] = wf.getSample(idx);
			cachedCount++;
		}

		cachedWaveform = wf;
		cachedWaveformSampleCount = wf.getSampleCount();
		cachedDuration = dur;
		cachedViewStart = viewStart;
		cachedViewEnd = viewEnd;
		cachedZoom = view.getZoom();
		cachedTimelineWidth = layout.timelineWidth;
		cachedRenderSamples = renderSamples;
	}

	public void render(float rowY, float rowHeight, Timeline timeline, TimelineLayout layout, TimelineViewState view) {
		WaveformData wf = timeline.getWaveform();
		renderWaveform(rowY, rowHeight, wf, WAVEFORM_COLOR, timeline, layout, view, true);
	}

	/**
	 * 渲染指定的波形数据（用于茎波形轨）。
	 */
	public void renderStemWaveform(float rowY, float rowHeight, WaveformData wf, int color,
	                               Timeline timeline, TimelineLayout layout, TimelineViewState view) {
		renderWaveform(rowY, rowHeight, wf, color, timeline, layout, view, false);
	}

	/**
	 * 仅在指定片段时间范围内渲染波形（用于多段音频场景）。
	 */
	public void renderWaveformSegment(float rowY, float rowHeight, WaveformData wf, int color,
	                                  Timeline timeline, TimelineLayout layout, TimelineViewState view,
	                                  double clipStartSeconds, double clipEndSeconds) {
		renderWaveformSegment(
			rowY, rowHeight, wf, color, timeline, layout, view,
			clipStartSeconds, clipEndSeconds, 0.0);
	}

	public void renderWaveformSegment(float rowY, float rowHeight, WaveformData wf, int color,
	                                  Timeline timeline, TimelineLayout layout, TimelineViewState view,
	                                  double clipStartSeconds, double clipEndSeconds,
	                                  double sourceStartSeconds) {
		if (timeline == null || layout == null || view == null) return;
		if (wf == null || wf.getSampleCount() <= 0) return;
		if (clipEndSeconds <= clipStartSeconds) return;

		ImGui.setCursorPosY(rowY);
		float minX = layout.contentLeft;
		float minY = ImGui.getCursorScreenPosY();
		double viewStart = view.getViewStartTimeSeconds();
		double viewEnd = view.getViewEndTimeSeconds();
		double visibleStart = Math.max(viewStart, clipStartSeconds);
		double visibleEnd = Math.min(viewEnd, clipEndSeconds);
		if (visibleEnd <= visibleStart) return;

		float halfH = rowHeight * 0.42f;
		float centerY = minY + rowHeight * 0.5f;
		int renderSamples = (int) Math.min(layout.timelineWidth, 800);
		if (renderSamples <= 0) return;
		double sourceStart = Double.isFinite(sourceStartSeconds) && sourceStartSeconds > 0.0
			? sourceStartSeconds
			: 0.0;
		for (int i = 0; i < renderSamples; i++) {
			double t = visibleStart + (visibleEnd - visibleStart) * (double) i / renderSamples;
			double localT = sourceStart + (t - clipStartSeconds);
			if (localT < 0.0 || localT > wf.getDurationSeconds()) continue;
			int idx = wf.timeToIndex(localT);
			float s = wf.getSample(idx);
			float x = view.timeToScreen(t);
			if (x < -1 || x > layout.timelineWidth + 1) continue;
			float y0 = centerY;
			float y1 = y0 - s * halfH;
			ImGui.getWindowDrawList().addLine(minX + x, y0, minX + x, y1, color, 1f);
		}
	}

	private void renderWaveform(float rowY, float rowHeight, WaveformData wf, int color,
	                            Timeline timeline, TimelineLayout layout, TimelineViewState view,
	                            boolean showBeatOverlay) {
		if (timeline == null || layout == null || view == null) return;
		ImGui.setCursorPosY(rowY);
		float minX = layout.contentLeft;
		float minY = ImGui.getCursorScreenPosY();
		double viewStart = view.getViewStartTimeSeconds();
		double viewEnd = view.getViewEndTimeSeconds();
		if (wf != null && wf.getSampleCount() > 0) {
			ensureCache(timeline, layout, view, wf, viewStart, viewEnd);
			float halfH = rowHeight * 0.42f;
			float centerY = minY + rowHeight * 0.5f;
			for (int i = 0; i < cachedCount; i++) {
				float x = cachedXs[i];
				float s = cachedSamples[i];
				if (x < -1 || x > layout.timelineWidth + 1) continue;
				float y0 = centerY;
				float y1 = y0 - s * halfH;
				ImGui.getWindowDrawList().addLine(minX + x, y0, minX + x, y1, color, 1f);
			}
			if (showBeatOverlay) {
				renderBeatOverlay(minX, minY, rowHeight, timeline, view);
			}
		} else {
			cachedWaveform = null;
			cachedWaveformSampleCount = -1;
			cachedCount = 0;
			ImGui.textDisabled(BBTexts.get("beatblock.timeline.waveform_placeholder"));
		}
		ImGui.setCursorPosY(rowY + rowHeight);
	}

	private void renderBeatOverlay(float screenLeft, float rowTopY, float rowHeight, Timeline timeline, TimelineViewState view) {
		double bpm = timeline.getBpm();
		if (bpm <= 1e-6) return;

		double beatDur = 60.0 / bpm;
		double viewStart = view.getViewStartTimeSeconds();
		double viewEnd = view.getViewEndTimeSeconds();
		double duration = Math.max(timeline.getDurationSeconds(), viewEnd);

		float yStart = rowTopY + 4f;
		float yEnd = rowTopY + rowHeight - 4f;
		for (double t = 0.0; t <= duration + 1e-6; t += beatDur) {
			if (t < viewStart || t > viewEnd) continue;
			float x = screenLeft + view.timeToScreen(t);
			for (float y = yStart; y < yEnd; y += 5f) {
				float y2 = Math.min(y + 2f, yEnd);
				ImGui.getWindowDrawList().addLine(x, y, x, y2, BEAT_LINE_COLOR, 1f);
			}
			ImGui.getWindowDrawList().addRectFilled(x - 1f, rowTopY, x + 1f, rowTopY + 3f, BEAT_HEAD_COLOR);
		}
	}
}
