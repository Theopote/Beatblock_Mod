package com.beatblock.ui.panels;

import com.beatblock.client.export.ExportThroughputTracker;
import com.beatblock.client.export.VideoExportSummary;
import com.beatblock.ui.i18n.BBTexts;
import com.beatblock.ui.presenter.PresenterFactories;
import com.beatblock.ui.presenter.VideoExportPanelPresenter;
import com.beatblock.ui.util.NativeFileDialogs;
import com.beatblock.video.VideoExportPreferences;
import com.beatblock.video.VideoExportPresets;
import com.beatblock.video.VideoExportProgress;
import com.beatblock.video.VideoExportRangeMode;
import com.beatblock.video.VideoExportRangeResolver;
import com.beatblock.video.VideoExportService;
import imgui.ImGui;
import imgui.flag.ImGuiCond;
import imgui.type.ImBoolean;
import imgui.type.ImDouble;
import imgui.type.ImInt;
import imgui.type.ImString;

import java.util.List;
import java.util.Locale;

/**
 * 视频导出设置弹窗：输出路径、分辨率、帧率、时间范围、FFmpeg 状态与导出进度。
 */
public final class VideoExportDialog {

	private static final int PATH_CAPACITY = 512;
	private static final String POPUP_REPLACE = "beatblock.export.replace##confirm";

	private final VideoExportPanelPresenter presenter;
	private final ImString outputPath = new ImString(PATH_CAPACITY);
	private final ImInt platformPresetIndex = new ImInt(VideoExportPreferences.platformPresetIndex());
	private final ImInt resolutionIndex = new ImInt(VideoExportPreferences.resolutionPresetIndex());
	private final ImInt fpsIndex = new ImInt(VideoExportPreferences.fpsPresetIndex());
	private final ImInt rangeModeIndex = new ImInt(VideoExportRangeMode.ENTIRE_TIMELINE.ordinal());
	private final ImInt startMarkerIndex = new ImInt(0);
	private final ImInt endMarkerIndex = new ImInt(1);
	private final ImDouble startSeconds = new ImDouble(0.0);
	private final ImDouble endSeconds = new ImDouble(60.0);
	private final ImBoolean includeAudio = new ImBoolean(VideoExportPreferences.includeAudio());
	private String statusMessage = "";
	private boolean scrollToFeedback;
	private boolean wasExporting;
	private boolean open;

	public VideoExportDialog() {
		this(PresenterFactories.videoExportPanelPresenter());
	}

	VideoExportDialog(VideoExportPanelPresenter presenter) {
		this.presenter = presenter;
	}

	public void open() {
		open = true;
		scrollToFeedback = true;
		statusMessage = "";
		var service = presenter.activeService();
		if (service != null && service.isExporting()) return;
		presenter.refreshPreflight();
		var state = presenter.dialogState();
		outputPath.set(state.defaultOutputPath());
		rangeModeIndex.set(VideoExportRangeMode.ENTIRE_TIMELINE.ordinal());
		List<VideoExportRangeResolver.MarkerPoint> markers = presenter.availableMarkers();
		startMarkerIndex.set(0);
		endMarkerIndex.set(markers.size() >= 2 ? markers.size() - 1 : 0);
		startSeconds.set(state.defaultStartSeconds());
		endSeconds.set(state.defaultEndSeconds());
		platformPresetIndex.set(VideoExportPreferences.platformPresetIndex());
		resolutionIndex.set(VideoExportPreferences.resolutionPresetIndex());
		fpsIndex.set(VideoExportPreferences.fpsPresetIndex());
		includeAudio.set(VideoExportPreferences.includeAudio());
	}

	public void render() {
		if (!open) {
			return;
		}
		float maxWidth = Math.max(1f, ImGui.getMainViewport().getWorkSizeX() - 24f);
		float maxHeight = Math.max(1f, ImGui.getMainViewport().getWorkSizeY() - 24f);
		ImGui.setNextWindowSizeConstraints(Math.min(340f, maxWidth), Math.min(220f, maxHeight), maxWidth, maxHeight);
		ImGui.setNextWindowSize(Math.min(520f, maxWidth), Math.min(660f, maxHeight), ImGuiCond.FirstUseEver);
		if (!ImGui.begin(BBTexts.get("beatblock.export.title") + "###BeatBlockVideoExport")) {
			ImGui.end();
			return;
		}

		VideoExportRangeMode rangeMode = VideoExportRangeMode.fromIndex(rangeModeIndex.get());
		List<VideoExportRangeResolver.MarkerPoint> markers = presenter.availableMarkers();
		VideoExportRangeResolver.ResolvedRange resolvedRange = presenter.resolveRange(
			rangeMode,
			startMarkerIndex.get(),
			endMarkerIndex.get(),
			startSeconds.get(),
			endSeconds.get()
		);
		if (rangeMode != VideoExportRangeMode.CUSTOM && resolvedRange.valid()) {
			startSeconds.set(resolvedRange.startSeconds());
			endSeconds.set(resolvedRange.endSeconds());
		}

		var state = presenter.dialogState(
			outputPath.get(),
			startSeconds.get(),
			endSeconds.get(),
			platformPresetIndex.get(),
			resolutionIndex.get(),
			fpsIndex.get(),
			includeAudio.get()
		);
		var service = presenter.activeService();
		boolean exporting = service != null && service.isExporting();
		if (exporting != wasExporting) {
			scrollToFeedback = true;
			wasExporting = exporting;
		}
		boolean effectiveCanExport = state.canExport() && resolvedRange.valid();

		float footer = ImGui.getFrameHeightWithSpacing() + ImGui.getStyle().getItemSpacingY() * 2f;
		boolean visible = ImGui.beginChild("##exportBody", 0f, -footer, false);
		try {
			if (visible) {
				if (scrollToFeedback) {
					ImGui.setScrollY(0f);
					scrollToFeedback = false;
				}
				ImGui.pushTextWrapPos(0f);
				try {
					renderExportProgress(service, exporting);
					renderLastResult(service, exporting);
					if (!statusMessage.isBlank()) {
						ImGui.textColored(0.95f, 0.35f, 0.35f, 1f, statusMessage);
					}
					ImGui.beginDisabled(exporting);
					try {
						renderExportSettings(state, rangeMode, markers, resolvedRange);
					} finally {
						ImGui.endDisabled();
					}
					ImGui.separator();
					renderBlockedReason(state, exporting);
					renderFfmpegStatus(state.ffmpegStatus());
					renderPreflight(state);
					if (ImGui.collapsingHeader(BBTexts.get("beatblock.export.summary.section"))) {
						renderExportSummary(state.summary());
					}
				} finally {
					ImGui.popTextWrapPos();
				}
			}
		} finally {
			ImGui.endChild();
		}
		ImGui.separator();
		renderActionButtons(service, exporting, effectiveCanExport);
		renderReplaceConfirmPopup();

		ImGui.end();
	}

	private void renderExportSummary(VideoExportSummary.Snapshot summary) {
		ImGui.spacing();

		ImGui.textDisabled(BBTexts.get("beatblock.export.summary.range"));
		ImGui.text(summary.rangeSpanLabel());
		ImGui.text(summary.durationHumanLabel());
		ImGui.spacing();

		ImGui.textDisabled(BBTexts.get("beatblock.export.summary.video"));
		ImGui.text(summary.resolutionLabel());
		ImGui.text(summary.fpsLabel());
		ImGui.text(summary.framesLabel());
		ImGui.spacing();

		ImGui.textDisabled(BBTexts.get("beatblock.export.summary.camera"));
		ImGui.text(summary.cameraLabel());
		ImGui.spacing();

		ImGui.textDisabled(BBTexts.get("beatblock.export.summary.audio"));
		ImGui.text(summary.audioFileLabel());
		ImGui.text(summary.audioStatusLabel());
		ImGui.spacing();

		ImGui.textDisabled(BBTexts.get("beatblock.export.summary.vfx"));
		ImGui.text(summary.vfxLabel());
		ImGui.spacing();

		ImGui.textDisabled(BBTexts.get("beatblock.export.summary.output"));
		ImGui.textWrapped(summary.outputLabel());
		if (summary.estimatedSizeMb() != null) {
			ImGui.textDisabled(BBTexts.get("beatblock.export.estimate_size", summary.estimatedSizeMb()));
		}
	}

	private void renderExportSettings(
		VideoExportPanelPresenter.ExportDialogState state,
		VideoExportRangeMode rangeMode,
		List<VideoExportRangeResolver.MarkerPoint> markers,
		VideoExportRangeResolver.ResolvedRange resolvedRange
	) {
		ImGui.text(BBTexts.get("beatblock.export.output_path"));
		ImGui.setNextItemWidth(-96f);
		ImGui.inputText("##exportOutputPath", outputPath);
		ImGui.sameLine();
		boolean browseBusy = NativeFileDialogs.isDialogOpen();
		if (browseBusy) {
			ImGui.beginDisabled();
		}
		if (ImGui.button(BBTexts.get("beatblock.audio.browse") + "##exportBrowse", 84f, 0f)) {
			NativeFileDialogs.saveVideoFileAsync(
				outputPath.get(),
				chosen -> {
					outputPath.set(chosen);
					statusMessage = "";
				},
				err -> statusMessage = err
			);
		}
		if (browseBusy) {
			ImGui.endDisabled();
		}

		ImGui.text(BBTexts.get("beatblock.export.preset.section"));
		ImGui.setNextItemWidth(-1);
		if (ImGui.combo("##exportPlatformPreset", platformPresetIndex, platformPresetLabels())) {
			VideoExportPreferences.setPlatformPresetIndex(platformPresetIndex.get());
		}

		VideoExportPresets.PresetType selected = VideoExportPresets.presetAtIndex(platformPresetIndex.get());
		ImGui.textDisabled(BBTexts.get(VideoExportPresets.descriptionKey(selected)));

		boolean custom = selected == VideoExportPresets.PresetType.CUSTOM;
		if (custom) {
			ImGui.text(BBTexts.get("beatblock.export.resolution"));
			ImGui.setNextItemWidth(-1);
			if (ImGui.combo("##exportResolution", resolutionIndex, resolutionLabels())) {
				VideoExportPreferences.setResolutionPresetIndex(resolutionIndex.get());
			}
			if (resolutionIndex.get() > 0) {
				ImGui.textDisabled(BBTexts.get("beatblock.export.resolution.rescale_hint"));
			}

			ImGui.text(BBTexts.get("beatblock.export.fps"));
			ImGui.setNextItemWidth(-1);
			if (ImGui.combo("##exportFps", fpsIndex, fpsLabels())) {
				VideoExportPreferences.setFpsPresetIndex(fpsIndex.get());
			}
		} else {
			ImGui.textDisabled(BBTexts.get(
				"beatblock.export.preset.resolution_fps",
				selected.getWidth(),
				selected.getHeight(),
				selected.getFps()
			));
			ImGui.textDisabled(BBTexts.get("beatblock.export.resolution.rescale_hint"));
		}

		ImGui.text(BBTexts.get("beatblock.export.time_range"));
		ImGui.setNextItemWidth(-1);
		if (ImGui.combo("##exportRangeMode", rangeModeIndex, rangeModeLabels())) {
			VideoExportRangeMode nextMode = VideoExportRangeMode.fromIndex(rangeModeIndex.get());
			if (nextMode == VideoExportRangeMode.BETWEEN_MARKERS && markers.size() >= 2
				&& endMarkerIndex.get() <= startMarkerIndex.get()) {
				startMarkerIndex.set(0);
				endMarkerIndex.set(markers.size() - 1);
			}
		}

		switch (rangeMode) {
			case ENTIRE_TIMELINE -> ImGui.textDisabled(BBTexts.get(
				"beatblock.export.range_mode.entire_hint",
				0.0,
				state.timelineDurationSeconds()
			));
			case CURRENT_LOOP -> {
				if (resolvedRange.valid()) {
					ImGui.textDisabled(BBTexts.get(
						"beatblock.export.range_mode.loop_hint",
						resolvedRange.startSeconds(),
						resolvedRange.endSeconds()
					));
				} else if (resolvedRange.unavailableReasonKey() != null) {
					ImGui.textColored(0.95f, 0.55f, 0.25f, 1f, BBTexts.get(resolvedRange.unavailableReasonKey()));
				}
			}
			case BETWEEN_MARKERS -> {
				if (markers.size() >= 2) {
					String[] labels = markerLabels(markers);
					if (startMarkerIndex.get() >= labels.length) startMarkerIndex.set(0);
					if (endMarkerIndex.get() >= labels.length) endMarkerIndex.set(labels.length - 1);
					ImGui.text(BBTexts.get("beatblock.export.start_time"));
					ImGui.setNextItemWidth(-1f);
					ImGui.combo("##startMarker", startMarkerIndex, labels);
					ImGui.text(BBTexts.get("beatblock.export.end"));
					ImGui.setNextItemWidth(-1f);
					ImGui.combo("##endMarker", endMarkerIndex, labels);
				}
				if (!resolvedRange.valid() && resolvedRange.unavailableReasonKey() != null) {
					ImGui.textColored(0.95f, 0.55f, 0.25f, 1f, BBTexts.get(resolvedRange.unavailableReasonKey()));
				}
			}
			case CUSTOM -> {
				ImGui.text(BBTexts.get("beatblock.export.start_time"));
				ImGui.setNextItemWidth(-1f);
				ImGui.inputDouble("##start", startSeconds, 0.1, 1.0, "%.2f s");
				ImGui.text(BBTexts.get("beatblock.export.end"));
				ImGui.setNextItemWidth(-1f);
				ImGui.inputDouble("##end", endSeconds, 0.1, 1.0, "%.2f s");
				ImGui.textDisabled(BBTexts.get("beatblock.export.duration_hint", state.timelineDurationSeconds()));
			}
		}

		ImGui.spacing();
		ImGui.textDisabled(BBTexts.get("beatblock.export.scene_only_hint"));

		if (ImGui.checkbox(BBTexts.get("beatblock.export.include_audio"), includeAudio)) {
			VideoExportPreferences.setIncludeAudio(includeAudio.get());
		}
		if (includeAudio.get()) {
			if (state.audioSourceAvailable()) {
				ImGui.textDisabled(BBTexts.get(
					"beatblock.export.audio_source",
					state.audioSourcePath() != null ? state.audioSourcePath() : ""
				));
			} else {
				ImGui.textColored(0.95f, 0.55f, 0.25f, 1f, BBTexts.get("beatblock.export.audio_unavailable"));
			}
		}
	}

	private void renderPreflight(VideoExportPanelPresenter.ExportDialogState state) {
		ImGui.spacing();
		ImGui.text(BBTexts.get("beatblock.export.preflight.section"));
		var preflight = state.preflight();
		if (preflight.canExport()) {
			ImGui.textColored(0.2f, 0.85f, 0.35f, 1f, preflight.summary());
		} else {
			ImGui.textColored(0.95f, 0.35f, 0.35f, 1f, preflight.summary());
			for (var finding : preflight.blockers()) {
				ImGui.textColored(0.95f, 0.45f, 0.35f, 1f, "- " + finding.message());
			}
		}
		for (var notice : preflight.notices()) {
			ImGui.textDisabled("- " + notice.message());
		}
		if (ImGui.button(BBTexts.get("beatblock.export.preflight.view_problems") + "##exportPreflight")) {
			presenter.openPreflightProblems();
		}
		ImGui.sameLine();
		if (ImGui.button(BBTexts.get("beatblock.export.preflight.refresh") + "##exportPreflightRefresh")) {
			presenter.refreshPreflight(presenter.buildRequest(
				outputPath.get(),
				startSeconds.get(),
				endSeconds.get(),
				platformPresetIndex.get(),
				resolutionIndex.get(),
				fpsIndex.get(),
				includeAudio.get()
			));
		}
	}

	private void renderFfmpegStatus(VideoExportPanelPresenter.FfmpegStatus status) {
		ImGui.text(BBTexts.get("beatblock.export.ffmpeg.section"));
		if (status.available()) {
			ImGui.textColored(0.2f, 0.85f, 0.35f, 1f, BBTexts.get("beatblock.export.ffmpeg.ok"));
			if (status.executablePath() != null && !status.executablePath().isBlank()) {
				ImGui.textWrapped(BBTexts.get("beatblock.export.ffmpeg.path", status.executablePath()));
			}
		} else {
			ImGui.textColored(0.95f, 0.35f, 0.35f, 1f, BBTexts.get("beatblock.export.ffmpeg.missing"));
			ImGui.textWrapped(BBTexts.get("beatblock.export.ffmpeg.search_hint"));
			if (status.searchSummary() != null && !status.searchSummary().isBlank()) {
				ImGui.spacing();
				ImGui.textWrapped(status.searchSummary());
			}
		}
	}

	private void renderBlockedReason(VideoExportPanelPresenter.ExportDialogState state, boolean exporting) {
		if (exporting || state.canExport() || state.blockedReason() == null || state.blockedReason().isBlank()) {
			return;
		}
		ImGui.spacing();
		ImGui.textColored(0.95f, 0.55f, 0.25f, 1f, BBTexts.get("beatblock.export.blocked_hint"));
		ImGui.textWrapped(state.blockedReason());
	}

	private void renderExportProgress(VideoExportService service, boolean exporting) {
		if (service == null || !exporting) {
			return;
		}
		VideoExportProgress progress = service.activeProgress();
		if (progress == null) {
			return;
		}
		ImGui.spacing();
		ImGui.separator();
		ImGui.text(BBTexts.get("beatblock.export.progress.section"));
		ImGui.progressBar(progress.percent() / 100f, -1, 0, progress.message());
		ImGui.textDisabled(BBTexts.get("beatblock.export.progress.percent", progress.percent()));
		if (progress.totalFrames() > 0) {
			ImGui.sameLine();
			ImGui.textDisabled(BBTexts.get(
				"beatblock.export.progress.frames",
				progress.currentFrame(),
				progress.totalFrames()
			));
		}
		if (progress.renderFps() > 0.0) {
			ImGui.sameLine();
			ImGui.textDisabled(BBTexts.get(
				"beatblock.export.progress.throughput",
				progress.renderFps(),
				ExportThroughputTracker.formatEta(progress.etaSeconds())
			));
		}
	}

	private void renderLastResult(VideoExportService service, boolean exporting) {
		if (service == null || exporting) {
			return;
		}
		VideoExportService.VideoExportResult lastResult = service.lastResult();
		if (lastResult == null || lastResult.message() == null || lastResult.message().isBlank()) {
			return;
		}
		ImGui.textDisabled(BBTexts.get("beatblock.export.last_result"));
		if (lastResult.success()) {
			ImGui.textColored(0.2f, 0.85f, 0.35f, 1f, lastResult.message());
			if (lastResult.outputPath() != null) {
				if (ImGui.button(BBTexts.get("beatblock.export.open_folder") + "##exportOpenFolder")) {
					presenter.openOutputFolder(lastResult.outputPath());
				}
			}
		} else {
			ImGui.textColored(0.95f, 0.35f, 0.35f, 1f, lastResult.message());
		}
		ImGui.separator();
	}

	private void renderActionButtons(VideoExportService service, boolean exporting, boolean canExport) {
		if (exporting) {
			if (ImGui.button(BBTexts.get("beatblock.export.cancel_export"), 120, 0)) {
				presenter.cancelExport();
			}
			ImGui.sameLine();
			if (ImGui.button(BBTexts.get("beatblock.export.close") + "##exportVideo")) {
				open = false;
			}
			return;
		}

		if (!canExport) {
			ImGui.beginDisabled();
		}
		if (ImGui.button(BBTexts.get("beatblock.export.start_button"), 120, 0)) {
			if (presenter.requiresReplaceConfirm(outputPath.get())) {
				statusMessage = "";
				ImGui.openPopup(POPUP_REPLACE);
			} else {
				submitStartExport(false);
			}
		}
		if (!canExport) {
			ImGui.endDisabled();
		}
		ImGui.sameLine();
		if (ImGui.button(BBTexts.get("beatblock.export.close") + "##exportVideo")) {
			open = false;
		}
	}

	private void renderReplaceConfirmPopup() {
		if (!ImGui.beginPopupModal(POPUP_REPLACE)) {
			return;
		}
		ImGui.textWrapped(BBTexts.get("beatblock.export.replace_confirm_body", outputPath.get()));
		ImGui.spacing();
		if (ImGui.button(BBTexts.get("beatblock.export.replace_confirm") + "##exportReplaceOk", 140, 0)) {
			submitStartExport(true);
			ImGui.closeCurrentPopup();
		}
		ImGui.sameLine();
		if (ImGui.button(BBTexts.get("beatblock.common.cancel") + "##exportReplaceCancel", 120, 0)) {
			ImGui.closeCurrentPopup();
		}
		ImGui.endPopup();
	}

	private void submitStartExport(boolean replaceConfirmed) {
		var result = presenter.startExport(
			outputPath.get(),
			platformPresetIndex.get(),
			resolutionIndex.get(),
			fpsIndex.get(),
			startSeconds.get(),
			endSeconds.get(),
			includeAudio.get(),
			replaceConfirmed
		);
		scrollToFeedback = true;
		statusMessage = result.ok() ? "" : result.messageOrEmpty();
	}

	private static String[] platformPresetLabels() {
		VideoExportPresets.PresetType[] presets = VideoExportPresets.comboPresets();
		String[] labels = new String[presets.length];
		for (int i = 0; i < presets.length; i++) {
			labels[i] = BBTexts.get(VideoExportPresets.labelKey(presets[i]));
		}
		return labels;
	}

	private static String[] resolutionLabels() {
		return BBTexts.labels(
			"beatblock.export.resolution.native",
			"beatblock.export.resolution.720p",
			"beatblock.export.resolution.1080p",
			"beatblock.export.resolution.1440p"
		);
	}

	private static String[] fpsLabels() {
		return BBTexts.labels(
			"beatblock.export.fps.24",
			"beatblock.export.fps.30",
			"beatblock.export.fps.60"
		);
	}

	private static String[] rangeModeLabels() {
		VideoExportRangeMode[] modes = VideoExportRangeMode.values();
		String[] labels = new String[modes.length];
		for (int i = 0; i < modes.length; i++) {
			labels[i] = BBTexts.get(modes[i].labelKey());
		}
		return labels;
	}

	private static String[] markerLabels(List<VideoExportRangeResolver.MarkerPoint> markers) {
		String[] labels = new String[markers.size()];
		for (int i = 0; i < markers.size(); i++) {
			VideoExportRangeResolver.MarkerPoint m = markers.get(i);
			String name = m.name().isBlank() ? "#" + (i + 1) : m.name();
			labels[i] = String.format(Locale.ROOT, "%.2fs - %s", m.timeSeconds(), name);
		}
		return labels;
	}
}
