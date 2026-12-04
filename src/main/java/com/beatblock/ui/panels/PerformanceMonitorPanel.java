package com.beatblock.ui.panels;

import com.beatblock.BeatBlock;
import com.beatblock.client.BeatBlockClientDriver;
import com.beatblock.ui.i18n.BBTexts;
import com.beatblock.ui.layout.BeatBlockDockPanelBegin;
import com.beatblock.ui.layout.BeatBlockDockSpaceLayoutBuilder;
import com.beatblock.ui.performance.PerformanceMonitor;
import imgui.ImGui;
import imgui.flag.ImGuiWindowFlags;
import imgui.type.ImBoolean;

/** 性能与诊断面板：FPS/内存/引擎指标，以及时间线动作执行状态。 */
public final class PerformanceMonitorPanel {

	private static final int WINDOW_FLAGS = ImGuiWindowFlags.NoCollapse;

	public void render(ImBoolean pOpen) {
		if (!pOpen.get()) {
			BeatBlockDockPanelBegin.markClosed(BeatBlockDockSpaceLayoutBuilder.performanceMonitorWindow());
			return;
		}
		if (!BeatBlockDockPanelBegin.begin(BeatBlockDockSpaceLayoutBuilder.performanceMonitorWindow(), pOpen, WINDOW_FLAGS)) {
			return;
		}
		try {
			var snap = PerformanceMonitor.snapshot(BeatBlock.getContext());

			ImGui.text(BBTexts.get("beatblock.performance.title"));
			ImGui.separator();
			ImGui.text(BBTexts.get("beatblock.performance.fps", snap.fps()));
			ImGui.text(BBTexts.get("beatblock.performance.memory", snap.heapUsedMb(), snap.heapMaxMb()));
			ImGui.text(BBTexts.get("beatblock.performance.uptime", snap.uptimeSeconds()));
			ImGui.spacing();
			ImGui.textDisabled(BBTexts.get("beatblock.performance.timeline_section"));
			ImGui.text(BBTexts.get("beatblock.performance.duration", snap.timelineDurationSeconds()));
			ImGui.text(BBTexts.get("beatblock.performance.manual_events", snap.manualAnimationEvents()));
			ImGui.text(BBTexts.get("beatblock.performance.auto_events", snap.autoAnimationEvents()));
			ImGui.textDisabled(BBTexts.get(
				"beatblock.performance.compile_cache",
				snap.compileCount(),
				snap.lastCompileMs(),
				snap.previewCompileCacheHitRate(),
				snap.previewCompileCacheHits(),
				snap.previewCompileCacheHits() + snap.previewCompileCacheMisses()
			));
			ImGui.spacing();
			ImGui.textDisabled(BBTexts.get("beatblock.performance.engine_section"));
			ImGui.text(BBTexts.get("beatblock.performance.stage_objects", snap.stageObjectCount()));
			ImGui.text(BBTexts.get("beatblock.performance.active_instances", snap.activeAnimationInstances()));
			ImGui.text(BBTexts.get("beatblock.performance.animated_blocks", snap.animatedBlocksThisFrame()));
			ImGui.textDisabled(BBTexts.get(
				"beatblock.performance.animated_blocks_render_detail",
				snap.animatedBlocksRendered(),
				snap.animatedBlockRenderBudget(),
				snap.animatedBlocksFrustumCulled()
			));
			if (snap.animatedBlocksTruncated() > 0) {
				ImGui.textColored(
					0.98f,
					0.68f,
					0.22f,
					1.0f,
					BBTexts.get(
						"beatblock.performance.animated_blocks_truncated",
						snap.animatedBlocksTruncated(),
						snap.animatedBlockRenderBudget()
					)
				);
			}
			ImGui.spacing();
			renderTimelineActionDiagnostics();
		} finally {
			BeatBlockDockPanelBegin.endWithRecord(BeatBlockDockSpaceLayoutBuilder.performanceMonitorWindow());
		}
	}

	private static void renderTimelineActionDiagnostics() {
		ImGui.textDisabled(BBTexts.get("beatblock.performance.timeline_actions_section"));
		ImGui.separator();
		BeatBlockClientDriver.TimelineActionExecutionReport report =
			BeatBlockClientDriver.getLastTimelineActionExecutionReport();
		if (report == null) {
			ImGui.textDisabled(BBTexts.get("beatblock.performance.no_execution_record"));
			return;
		}
		long ageMs = Math.max(0L, System.currentTimeMillis() - report.timestampMs());
		ImGui.textDisabled(BBTexts.get(
			"beatblock.performance.execution_summary",
			report.actionMode().name(),
			report.status(),
			report.mutationCount(),
			ageMs
		));
		if (report.detail() != null && !report.detail().isBlank()) {
			ImGui.textWrapped(BBTexts.get("beatblock.performance.execution_detail", report.detail()));
		}
		if (report.targetObjectId() != null && !report.targetObjectId().isBlank()) {
			ImGui.textDisabled(BBTexts.get("beatblock.performance.execution_target", report.targetObjectId()));
		}
		if (report.eventId() != null && !report.eventId().isBlank()) {
			ImGui.textDisabled(BBTexts.get("beatblock.performance.execution_event_id", report.eventId()));
		}
	}
}
