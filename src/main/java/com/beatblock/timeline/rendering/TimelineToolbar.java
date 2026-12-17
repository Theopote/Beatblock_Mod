package com.beatblock.timeline.rendering;

import com.beatblock.creator.timeline.CreatorTimelineProjection;
import com.beatblock.timeline.TimelineEditor;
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
		TimelineToolbarImGui.nextGroupOrWrap(0);

		boolean creatorToolbar = CreatorTimelineProjection.isEnabled();
		if (creatorToolbar) {
			snapGridControls.renderInline(toolbarState);
			TimelineToolbarImGui.nextGroupOrWrap(0);
			loopSpeedControls.renderLoopInlineOnly(toolbarState, seekStep, now);
			TimelineToolbarImGui.nextGroupOrWrap(0);
			viewControls.renderZoomInlineOnly(editor);
			TimelineToolbarImGui.nextGroupOrWrap(0);
			previewControls.render(editor);
			TimelineToolbarImGui.nextGroupOrWrap(0);
			addControls.render(editor);
			TimelineToolbarImGui.nextGroupOrWrap(0);
		} else {
			loopSpeedControls.renderInline(editor, toolbarState, seekStep, now);
			TimelineToolbarImGui.nextGroupOrWrap(0);
			snapGridControls.renderInline(toolbarState);
			viewControls.renderInline(editor);
			TimelineToolbarImGui.nextGroupOrWrap(0);
			recordControls.renderInline(editor, toolbarState, transportState.playing());
			TimelineToolbarImGui.nextGroupOrWrap(0);
			sectionEditControls.renderInline(editor);
			TimelineToolbarImGui.nextGroupOrWrap(0);
			dynamicAnimationTrackControls.render(editor);
			TimelineToolbarImGui.nextGroupOrWrap(0);
		}
		overflowMenu.renderButtonAndPopup(editor, toolbarState, seekStep);
	}
}
