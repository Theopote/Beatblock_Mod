package com.beatblock.timeline.interaction;

import com.beatblock.audio.MusicPlayer;
import com.beatblock.timeline.IAudioPlayer;
import com.beatblock.timeline.Timeline;
import com.beatblock.timeline.TimelineEditor;
import com.beatblock.timeline.editing.TimelineEditSession;
import com.beatblock.timeline.editor.InteractionMode;
import com.beatblock.timeline.editor.InteractionState;
import com.beatblock.timeline.editor.SelectionBox;
import com.beatblock.timeline.editor.SelectionState;
import com.beatblock.timeline.editor.TimelineClock;
import com.beatblock.timeline.editor.TimelineViewState;
import com.beatblock.timeline.rendering.TimelineLayout;
import com.beatblock.timeline.rendering.TimelineToolbarState;
import com.beatblock.timeline.rendering.TimelineTrackListState;
import com.beatblock.client.BeatBlockClientDriver;
import com.beatblock.timeline.editing.TimelineSelectionNudge;
import imgui.ImGui;
import imgui.flag.ImGuiFocusedFlags;
import imgui.flag.ImGuiHoveredFlags;
import imgui.flag.ImGuiKey;
import imgui.flag.ImGuiMouseCursor;
import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;

/**
 * 时间线输入路由器：协调标尺/播放头擦洗（{@link PlayheadScrubInteraction}）、
 * 段落边界拖拽（{@link SectionBoundaryInteraction}）与轨道内容交互（{@link TimelineContentInteraction}）。
 */
public final class TimelineInteraction implements TimelineInteractionPopupHost {

	private @Nullable IAudioPlayer audioPlayer;
	private @Nullable MusicPlayer musicPlayer;
	private @Nullable TimelineEditor timelineEditor;
	private @Nullable TimelineEditSession editSession;
	private final List<TimelineInteractionClipboard.ClipboardEvent> clipboardEvents = new ArrayList<>();
	private final List<TimelineInteractionClipboard.ClipboardClip> clipboardClips = new ArrayList<>();
	private final TimelineInteractionPopupState popupState = new TimelineInteractionPopupState();
	private final TimelineContentInteraction contentInteraction = new TimelineContentInteraction();

	public TimelineInteraction() {
		popupState.contextTimeSeconds = 0;
	}

	public void setAudioPlayer(@Nullable IAudioPlayer audioPlayer) {
		this.audioPlayer = audioPlayer;
	}

	public void setMusicPlayer(@Nullable MusicPlayer musicPlayer) {
		this.musicPlayer = musicPlayer;
	}

	public void bindTimelineEditor(@Nullable TimelineEditor timelineEditor) {
		this.timelineEditor = timelineEditor;
	}

	public void bindEditSession(@Nullable TimelineEditSession editSession) {
		this.editSession = editSession;
	}

	/**
	 * Cancel an in-progress document-mutating gesture and restore the live Timeline
	 * to the gesture-start snapshot. Safe to call when no gesture is active.
	 */
	public void cancelLiveDocumentPreview(Timeline timeline, InteractionState interactionState) {
		contentInteraction.cancelLiveDocumentPreview(timeline, interactionState);
	}

	@Override
	public TimelineInteractionPopupState popupState() {
		return popupState;
	}

	@Override
	public List<TimelineInteractionClipboard.ClipboardEvent> clipboardEvents() {
		return clipboardEvents;
	}

	public List<TimelineInteractionClipboard.ClipboardClip> clipboardClips() {
		return clipboardClips;
	}

	public boolean hasClipboardPayload() {
		return !clipboardEvents.isEmpty() || !clipboardClips.isEmpty();
	}

	@Override
	public TimelineEditor timelineEditor() {
		return timelineEditor;
	}

	public void update(
		Timeline timeline,
		TimelineViewState viewState,
		InteractionState interactionState,
		SelectionState selectionState,
		TimelineClock clock,
		SelectionBox selectionBox,
		TimelineTrackListState trackListState,
		TimelineLayout layout,
		TimelineToolbarState toolbarState
	) {
		if (timeline == null || viewState == null || interactionState == null || selectionState == null || layout == null) {
			return;
		}
		float mx = ImGui.getMousePosX();
		float my = ImGui.getMousePosY();
		double duration = resolveDuration(timeline, viewState, layout);

		// 分割线拖动：允许在拖动手势中移出子窗口，仍继续调整宽度
		if (trackListState != null && interactionState.getMode() == InteractionMode.RESIZE_HEADER) {
			trackListState.setTrackHeaderWidth(interactionState.getResizeStartHeaderWidth() + (mx - interactionState.getMouseStartX()));
			if (ImGui.isMouseReleased(0)) {
				interactionState.setMode(InteractionMode.NONE);
			}
			return;
		}

		// 中键拖动平移时间轴：允许指针移出子窗口后仍继续平移
		if (TimelineViewPanInteraction.handleActive(viewState, interactionState, mx)) {
			return;
		}

		if (PlayheadScrubInteraction.handleActiveRulerDrag(
			timeline, timelineEditor, viewState, interactionState, toolbarState, clock, layout, duration, mx,
			() -> cancelLiveDocumentPreview(timeline, interactionState),
			this::seekClockAndMusic
		)) {
			return;
		}

		// 右键菜单等 popup 必须在 isWindowHovered 检查之前每帧调用，防止鼠标移入弹窗导致 ImGui 关闭它。
		TimelineInteractionPopups.renderAll(timeline, selectionState, trackListState, clock, this);

		if (ImGui.isMouseReleased(0)) {
			contentInteraction.finishOnMouseRelease(
				timeline, timelineEditor, viewState, interactionState, selectionState, selectionBox, layout,
				trackListState, mx, my
			);
			return;
		}

		// Esc / interrupted capture: revert live preview mutations (not a Command commit).
		if (TimelineGestureLifecycle.isLiveDocumentPreview(interactionState.getMode())
			&& (ImGui.isKeyPressed(ImGuiKey.Escape) || !ImGui.isMouseDown(0))) {
			cancelLiveDocumentPreview(timeline, interactionState);
			if (selectionBox != null) selectionBox.setActive(false);
			return;
		}

		boolean hovered = isHoveredForTimelineInput();
		boolean keyboardFocus = hovered || isFocusedForTimelineKeyboard();
		boolean alt = ImGui.getIO().getKeyAlt();

		if (contentInteraction.handleShortcutsAndWheel(
			timeline, viewState, selectionState, trackListState, layout, popupState, toolbarState,
			interactionState, mx, my, alt, keyboardFocus, hovered,
			() -> copySelectedEvents(timeline, selectionState),
			() -> cutSelectedEvents(timeline, selectionState, trackListState),
			anchor -> pasteClipboardEvents(timeline, selectionState, anchor, trackListState),
			() -> {
				if (editSession != null) {
					editSession.duplicateSelection();
				}
			},
			() -> {
				if (editSession == null) {
					return;
				}
				if (editSession.splitAtPlayhead()) {
					return;
				}
				String reason = editSession.splitRefuseReasonAtPlayhead();
				if (reason != null) {
					com.beatblock.ui.notification.ToastNotificationSystem.showError(
						com.beatblock.timeline.editing.SplitRefuseMessages.localize(reason));
				}
			},
			BeatBlockClientDriver::togglePlayback,
			delta -> nudgeSelectionOrPlayhead(
				timeline, viewState, selectionState, trackListState, interactionState, clock, layout, delta)
		)) {
			return;
		}

		if (!hovered) {
			return;
		}

		// Alt+middle 已由高度重置消费；无 Alt 时中键开始时间轴平移
		if (ImGui.isMouseClicked(2)
			&& TimelineViewPanInteraction.tryBegin(interactionState, layout, mx, my, alt)) {
			return;
		}

		contentInteraction.updateHoverCursors(timeline, trackListState, toolbarState, interactionState, viewState, layout, mx, my);

		if (PlayheadScrubInteraction.handleAltLoopOutRightClick(alt, toolbarState, viewState, layout, duration, mx, my)) {
			return;
		}
		if (!alt && layout.rulerContains(mx, my) && ImGui.isMouseClicked(1)) {
			PlayheadScrubInteraction.openMarkerContextOrCreatePopup(
				timeline, viewState, layout, popupState, duration, mx, my, null
			);
		}
		if (PlayheadScrubInteraction.handleRulerDoubleClickAddMarker(
			alt, timeline, timelineEditor, toolbarState, viewState, clock, layout, duration, mx, my, this::seekClockAndMusic
		)) {
			return;
		}
		if (ImGui.isMouseClicked(1)) {
			contentInteraction.handleRightClickContext(
				timeline, viewState, selectionState, layout, trackListState, popupState, mx, my);
		}

		if (ImGui.isMouseDown(0) && interactionState.getMode() != InteractionMode.NONE) {
			contentInteraction.handleActiveDrag(
				timeline, viewState, interactionState, clock, selectionBox, trackListState, layout, toolbarState,
				duration, mx, my, this::seekClockAndMusic
			);
			return;
		}

		if (ImGui.isMouseClicked(0)) {
			if (ImGui.getDragDropPayload() != null) return;
			if (trackListState != null && TimelineRulerHitTest.isMouseOverDivider(mx, my, layout)) {
				interactionState.setMode(InteractionMode.RESIZE_HEADER);
				interactionState.setMouseStart(mx, my);
				interactionState.setResizeStartHeaderWidth(trackListState.getTrackHeaderWidth());
				return;
			}
			if (layout.rulerContains(mx, my)) {
				if (!PlayheadScrubInteraction.handleRulerLoopOrMarkerLeftClick(
					alt, timeline, toolbarState, viewState, interactionState, clock, layout, mx, my, this::seekClockAndMusic
				)) {
					PlayheadScrubInteraction.beginLoopInOrScrubOnRulerClick(
						alt, toolbarState, viewState, interactionState, clock, layout, duration, mx, my, this::seekClockAndMusic
					);
				}
				return;
			}
			contentInteraction.handleLeftClick(
				timeline, viewState, interactionState, selectionState, clock, selectionBox, trackListState, layout,
				duration, mx, my, ImGui.getIO().getKeyCtrl(), ImGui.getIO().getKeyShift(), this::seekClockAndMusic
			);
		}
		if (interactionState.getMode() == InteractionMode.BOX_SELECT && ImGui.isMouseDown(0) && selectionBox != null) {
			TimelineBoxSelectHandler.updateEnd(selectionBox, mx, my);
		}
	}

	/**
	 * 仅处理固定标尺区域交互（主窗口上下文）：Scrub、Loop 句柄、Marker 与段落边界拖拽。
	 */
	public void updateRulerOnly(
		Timeline timeline,
		TimelineViewState viewState,
		InteractionState interactionState,
		SelectionState selectionState,
		TimelineClock clock,
		TimelineLayout layout,
		TimelineToolbarState toolbarState
	) {
		if (timeline == null || viewState == null || interactionState == null || selectionState == null || layout == null) {
			return;
		}
		float mx = ImGui.getMousePosX();
		float my = ImGui.getMousePosY();
		double duration = resolveDuration(timeline, viewState, layout);

		if (TimelineViewPanInteraction.handleActive(viewState, interactionState, mx)) {
			return;
		}
		if (PlayheadScrubInteraction.handleActiveRulerDrag(
			timeline, timelineEditor, viewState, interactionState, toolbarState, clock, layout, duration, mx,
			() -> cancelLiveDocumentPreview(timeline, interactionState),
			this::seekClockAndMusic
		)) {
			return;
		}
		if (interactionState.getMode() == InteractionMode.SECTION_BOUNDARY_DRAG) {
			SectionBoundaryInteraction.handleActiveDrag(timeline, timelineEditor, viewState, interactionState, layout, mx);
			return;
		}
		if (ImGui.isMouseReleased(0) && interactionState.getMode() == InteractionMode.SCRUB_TIME) {
			interactionState.setMode(InteractionMode.NONE);
			interactionState.clearActive();
			return;
		}

		if (!isHoveredForTimelineInput()) return;
		boolean alt = ImGui.getIO().getKeyAlt();
		float wheel = ImGui.getIO().getMouseWheel();
		float wheelH = ImGui.getIO().getMouseWheelH();
		if (layout.rulerContains(mx, my)) {
			TimelineWheelArbitration.Action rulerWheel = TimelineWheelArbitration.decide(
				ImGui.getIO().getKeyCtrl(), alt, ImGui.getIO().getKeyShift(), wheel, wheelH);
			if (rulerWheel == TimelineWheelArbitration.Action.TIME_ZOOM) {
				PlayheadScrubInteraction.applyZoomWheel(viewState, layout, mx, wheel);
				ImGui.getIO().setMouseWheel(0f);
			} else if (rulerWheel == TimelineWheelArbitration.Action.TIME_PAN) {
				float panWheel = wheelH != 0f ? wheelH : wheel;
				viewState.pan(panWheel * 48f);
				ImGui.getIO().setMouseWheel(0f);
				ImGui.getIO().setMouseWheelH(0f);
			} else if (rulerWheel == TimelineWheelArbitration.Action.TRACK_HEIGHT) {
				ImGui.getIO().setMouseWheel(0f);
			}
		}
		if (ImGui.isMouseClicked(2)
			&& TimelineViewPanInteraction.tryBegin(interactionState, layout, mx, my, alt)) {
			return;
		}

		PlayheadScrubInteraction.updateLoopHandleHoverCursor(toolbarState, interactionState, viewState, layout, mx, my);
		ChoreographySectionHitTest.Hit sectionHit = ChoreographySectionHitTest.hit(timeline, viewState, layout, mx, my);
		SectionBoundaryInteraction.renderHoverAndCursor(timeline, viewState, interactionState, layout, sectionHit, mx, my);

		if (PlayheadScrubInteraction.handleAltLoopOutRightClick(alt, toolbarState, viewState, layout, duration, mx, my)) {
			return;
		}
		if (!alt && layout.rulerContains(mx, my) && ImGui.isMouseClicked(1)) {
			PlayheadScrubInteraction.openMarkerContextOrCreatePopup(
				timeline, viewState, layout, popupState, duration, mx, my,
				() -> {
					if (!SectionBoundaryInteraction.tryOpenSectionContextOnRightClick(
						timeline, viewState, layout, sectionHit, mx, my
					)) {
						double t = Math.max(0, Math.min(viewState.screenToTime(mx - layout.contentLeft), duration));
						popupState.contextMarkerId = null;
						popupState.contextTimeSeconds = t;
						ImGui.openPopup(TimelineInteractionConstants.POPUP_MARKER_CREATE);
					}
				}
			);
		}
		if (PlayheadScrubInteraction.handleRulerDoubleClickAddMarker(
			alt, timeline, timelineEditor, toolbarState, viewState, clock, layout, duration, mx, my, this::seekClockAndMusic
		)) {
			return;
		}

		TimelineInteractionPopups.renderMarkerOnly(timeline, clock, this);

		if (ImGui.isMouseDown(0) && interactionState.getMode() == InteractionMode.SCRUB_TIME) {
			PlayheadScrubInteraction.applyPlayheadScrub(viewState.screenToTime(mx - layout.contentLeft), duration, clock, this::seekClockAndMusic);
			return;
		}

		if (ImGui.isMouseClicked(0) && layout.rulerContains(mx, my)) {
			if (PlayheadScrubInteraction.handleRulerLoopOrMarkerLeftClick(
				alt, timeline, toolbarState, viewState, interactionState, clock, layout, mx, my, this::seekClockAndMusic
			)) {
				return;
			}
			if (SectionBoundaryInteraction.tryHandleLeftClick(
				alt, timeline, viewState, interactionState, layout, sectionHit, mx, my
			)) {
				return;
			}
			PlayheadScrubInteraction.beginLoopInOrScrubOnRulerClick(
				alt, toolbarState, viewState, interactionState, clock, layout, duration, mx, my, this::seekClockAndMusic
			);
		}
	}

	/** 拖动/点击标尺或播放头时，同时更新时钟和音乐进度 */
	@Override
	public void seekClockAndMusic(TimelineClock clock, double timeSeconds) {
		if (timelineEditor != null) {
			timelineEditor.getPlaybackSession().seek(timeSeconds);
			return;
		}
		TimelinePlaybackSeeker.seek(clock, timeSeconds, audioPlayer, musicPlayer, null);
	}

	@Override
	public TimelineSelectionRef resolvePropertiesSelection(Timeline timeline, SelectionState selectionState) {
		return TimelineEventRefs.resolveFromSelection(timeline, selectionState);
	}

	@Override
	public boolean canDeleteContextClip(Timeline timeline, TimelineTrackListState trackListState) {
		return TimelineInteractionDeleteSupport.canDeleteContextClip(
			timeline, trackListState, popupState.contextTrackId, popupState.contextClipId
		);
	}

	@Override
	public void copySelectedEvents(Timeline timeline, SelectionState selectionState) {
		if (editSession != null) {
			editSession.copy();
			return;
		}
		TimelineInteractionClipboard.copy(
			clipboardEvents, clipboardClips, timeline, selectionState, null, false);
	}

	public String contextTrackIdForClipboard() {
		return popupState.contextTrackId;
	}

	public String contextClipIdForClipboard() {
		return popupState.contextClipId;
	}

	@Override
	public void pasteClipboardEvents(
		Timeline timeline,
		SelectionState selectionState,
		double anchorTimeSeconds,
		TimelineTrackListState trackListState
	) {
		if (editSession != null) {
			editSession.pasteAt(anchorTimeSeconds);
			return;
		}
		TimelineInteractionClipboard.paste(new TimelineInteractionClipboard.PasteRequest(
			timeline,
			selectionState,
			clipboardEvents,
			clipboardClips,
			anchorTimeSeconds,
			popupState.contextTrackId,
			popupState.contextClipId,
			trackListState
		));
	}

	public void cutSelectedEvents(Timeline timeline, SelectionState selectionState, TimelineTrackListState trackListState) {
		if (editSession != null) {
			editSession.cut();
		}
	}

	@Override
	public void deleteSelectedEntries(Timeline timeline, SelectionState selectionState, TimelineTrackListState trackListState) {
		if (editSession != null) {
			editSession.deleteSelection();
			return;
		}
		TimelineInteractionDeleteSupport.deleteSelectedEntries(timeline, selectionState, trackListState);
	}

	/**
	 * 时间线主窗口内、标尺行上的分割线：按下开始拖动轨道头宽度。应在 {@code renderRulerOnly} 之后、{@code beginChild} 之前调用。
	 */
	public void tryBeginDividerDragOnRuler(
		TimelineTrackListState trackListState,
		InteractionState interactionState,
		TimelineLayout parentLayout
	) {
		if (trackListState == null || interactionState == null || parentLayout == null) return;
		if (!ImGui.isWindowHovered()) return;
		float mx = ImGui.getMousePosX();
		float my = ImGui.getMousePosY();
		if (!TimelineRulerHitTest.isMouseOverRulerDivider(mx, my, parentLayout)) return;
		if (interactionState.getMode() == InteractionMode.NONE) {
			ImGui.setMouseCursor(ImGuiMouseCursor.ResizeEW);
		}
		if (ImGui.isMouseClicked(0) && interactionState.getMode() == InteractionMode.NONE) {
			interactionState.setMode(InteractionMode.RESIZE_HEADER);
			interactionState.setMouseStart(mx, my);
			interactionState.setResizeStartHeaderWidth(trackListState.getTrackHeaderWidth());
		}
	}

	private static double resolveDuration(Timeline timeline, TimelineViewState viewState, TimelineLayout layout) {
		double duration = timeline.getDurationSeconds();
		if (duration <= 0) duration = 60.0;
		if (layout.contentWidth > 0) {
			viewState.setViewEndTimeSeconds(viewState.screenToTime(layout.contentWidth));
		}
		return duration;
	}

	private static boolean isHoveredForTimelineInput() {
		return ImGui.isWindowHovered(
			ImGuiHoveredFlags.AllowWhenBlockedByActiveItem | ImGuiHoveredFlags.AllowWhenBlockedByPopup
		);
	}

	private static boolean isFocusedForTimelineKeyboard() {
		return ImGui.isWindowFocused(ImGuiFocusedFlags.RootAndChildWindows);
	}

	private void nudgeSelectionOrPlayhead(
		Timeline timeline,
		TimelineViewState viewState,
		SelectionState selectionState,
		@Nullable TimelineTrackListState trackListState,
		InteractionState interactionState,
		TimelineClock clock,
		TimelineLayout layout,
		double deltaSeconds
	) {
		if (interactionState != null && interactionState.getMode() != InteractionMode.NONE) {
			return;
		}
		if (editSession != null) {
			TimelineSelectionNudge.NudgeResult result = TimelineSelectionNudge.nudgeSelection(
				timeline, selectionState, trackListState, editSession.commands(), deltaSeconds);
			if (result != TimelineSelectionNudge.NudgeResult.NO_SELECTION) {
				// APPLIED or BLOCKED: never move the playhead as a fallback.
				return;
			}
		} else if (selectionState != null
			&& (!selectionState.getSelectedClips().isEmpty() || !selectionState.getSelectedEvents().isEmpty())) {
			return;
		}
		if (clock == null) {
			return;
		}
		double duration = resolveDuration(timeline, viewState, layout);
		double next = Math.max(0.0, Math.min(clock.getCurrentTimeSeconds() + deltaSeconds, duration));
		seekClockAndMusic(clock, next);
	}
}
