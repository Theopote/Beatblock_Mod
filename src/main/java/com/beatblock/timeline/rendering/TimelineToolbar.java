package com.beatblock.timeline.rendering;

import com.beatblock.creator.timeline.CreatorTimelineProjection;
import com.beatblock.timeline.TimelineEditor;
import com.beatblock.ui.i18n.BBTexts;
import com.beatblock.ui.presenter.PresenterFactories;
import com.beatblock.ui.presenter.TimelineBindingEditorPresenter;
import com.beatblock.ui.presenter.TimelineToolbarActionsPresenter;
import com.beatblock.ui.presenter.TimelineToolbarConfigPresenter;
import com.beatblock.ui.presenter.TimelineToolbarFeedbackPresenter;
import com.beatblock.ui.presenter.TimelineTransportPresenter;
import imgui.ImGui;
import imgui.type.ImInt;

/**
 * 时间线顶部工具栏：播放控制、吸附选项、Beat 网格、Auto Map。
 * 参考专业 DCC（Blender / Unreal Sequencer）的 transport + 吸附条。
 */
public final class TimelineToolbar {

	private final ImInt zoomComboIndex = new ImInt(2);
	private final ImInt speedComboIndex = new ImInt(2);
	private final ImInt actionRollbackComboIndex = new ImInt(0);

	private final TimelineTransportPresenter transport;
	private final TimelineToolbarTransportStrip transportStrip;
	private final TimelineToolbarActionRollbackControls actionRollbackControls;
	private final TimelineToolbarRecordControls recordControls;
	private final TimelineToolbarSectionEditControls sectionEditControls;
	private final TimelineToolbarSnapGridControls snapGridControls;
	private final TimelineToolbarViewControls viewControls;
	private final TimelineToolbarLoopSpeedControls loopSpeedControls;
	private final TimelineToolbarOverflowMenu overflowMenu;
	private final TimelineToolbarPreviewControls previewControls;
	private final TimelineToolbarAddControls addControls;
	private final TimelineToolbarDynamicAnimationTrackControls dynamicAnimationTrackControls;
	private final TimelineDemucsMappingControls demucsControls;

	public TimelineToolbar() {
		this(
			PresenterFactories.timelineTransportPresenter(),
			PresenterFactories.timelineToolbarActionsPresenter(),
			PresenterFactories.timelineToolbarConfigPresenter(),
			PresenterFactories.timelineBindingEditorPresenter(),
			PresenterFactories.timelineToolbarFeedbackPresenter()
		);
	}

	TimelineToolbar(
		TimelineTransportPresenter transport,
		TimelineToolbarActionsPresenter actions,
		TimelineToolbarConfigPresenter config,
		TimelineBindingEditorPresenter binding,
		TimelineToolbarFeedbackPresenter feedback
	) {
		this.transport = transport;
		this.transportStrip = new TimelineToolbarTransportStrip(transport);
		var trackHeightControls = new TimelineToolbarTrackHeightControls();
		this.actionRollbackControls = new TimelineToolbarActionRollbackControls(config, actionRollbackComboIndex);
		this.recordControls = new TimelineToolbarRecordControls(PresenterFactories.timelineRecordModePresenter());
		this.sectionEditControls = new TimelineToolbarSectionEditControls();
		this.snapGridControls = new TimelineToolbarSnapGridControls();
		this.viewControls = new TimelineToolbarViewControls(zoomComboIndex, trackHeightControls);
		this.loopSpeedControls = new TimelineToolbarLoopSpeedControls(transport, speedComboIndex, actionRollbackControls);
		this.demucsControls = new TimelineDemucsMappingControls(config);
		this.previewControls = new TimelineToolbarPreviewControls(transport);
		this.addControls = new TimelineToolbarAddControls();
		this.dynamicAnimationTrackControls = new TimelineToolbarDynamicAnimationTrackControls();
		this.overflowMenu = new TimelineToolbarOverflowMenu(
			loopSpeedControls,
			snapGridControls,
			viewControls,
			recordControls,
			sectionEditControls,
			demucsControls
		);
	}

	public void render(TimelineEditor editor, TimelineToolbarState toolbarState) {
		if (editor == null) return;

		// Performance check problem list → jump to event/time
		transport.consumePerformanceCheckJump(editor);

		boolean shiftHeld = ImGui.getIO().getKeyShift();
		var transportState = transport.viewState(editor, shiftHeld);
		double seekStep = transportState.seekStep();
		double stepSeek = transportState.stepSeek();
		double now = transportState.currentTimeSeconds();

		transportStrip.render(editor, transportState, stepSeek);

		// Measure the space left after the live timecode. Compact controls are also in More.
		boolean creator = CreatorTimelineProjection.isEnabled();
		float right = ImGui.getCursorScreenPosX() + ImGui.getContentRegionAvailX();
		float remaining = right - ImGui.getItemRectMaxX();
		float line = ImGui.getTextLineHeight();
		boolean full = remaining >= line * (creator ? 60f : 85f);
		if (creator) {
			if (full || remaining >= line * 40f) {
				TimelineToolbarImGui.nextGroupOrWrap(line * 25f);
				snapGridControls.renderInline(toolbarState);
			}
			if (full) {
				TimelineToolbarImGui.nextGroupOrWrap(line * 12f);
				loopSpeedControls.renderLoopInlineOnly(toolbarState, seekStep, now);
				TimelineToolbarImGui.nextGroupOrWrap(line * 10f);
				viewControls.renderZoomInlineOnly(editor);
			}
			nextButton(transportState.playing() ? "beatblock.timeline.preview_stop" : "beatblock.timeline.preview");
			previewControls.render(editor);
			nextButton("beatblock.creator.add.button");
			addControls.render(editor);
		} else {
			if (full) {
				TimelineToolbarImGui.nextGroupOrWrap(line * 30f);
				loopSpeedControls.renderInline(editor, toolbarState, seekStep, now);
			}
			if (full || remaining >= line * 45f) {
				TimelineToolbarImGui.nextGroupOrWrap(line * 25f);
				snapGridControls.renderInline(toolbarState);
			}
			if (full) {
				TimelineToolbarImGui.nextGroupOrWrap(line * 24f);
				viewControls.renderInline(editor);
			}
			TimelineToolbarImGui.nextGroupOrWrap(TimelineLayout.ROW_HEIGHT);
			recordControls.renderInline(editor, toolbarState, transportState.playing());
			if (com.beatblock.automap.choreography.ChoreographyPlanStore.hasPlan(editor.getTimeline())) {
				nextButton("beatblock.section_edit.toolbar");
				sectionEditControls.renderInline(editor);
			}
			nextButton("beatblock.timeline.track_menu");
			dynamicAnimationTrackControls.render(editor);
		}
		nextButton("beatblock.timeline.more");
		overflowMenu.renderButtonAndPopup(editor, toolbarState, seekStep);
	}

	private static void nextButton(String key) {
		TimelineToolbarImGui.nextGroupOrWrap(ImGui.calcTextSize(BBTexts.get(key)).x
			+ 2f * ImGui.getStyle().getFramePaddingX());
	}
}
