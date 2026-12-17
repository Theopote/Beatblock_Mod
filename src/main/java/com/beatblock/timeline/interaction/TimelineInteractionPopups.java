package com.beatblock.timeline.interaction;

import com.beatblock.BeatBlockClient;
import com.beatblock.automap.camera.CameraShotDraft;
import com.beatblock.automap.camera.CameraShotInsertionService;
import com.beatblock.automap.camera.CameraShotMovement;
import com.beatblock.automap.camera.CapturedCameraPose;
import com.beatblock.client.camera.CameraKeyframeActions;
import com.beatblock.timeline.Clip;
import com.beatblock.timeline.EventType;
import com.beatblock.timeline.Timeline;
import com.beatblock.timeline.TimelineEditor;
import com.beatblock.timeline.TimelineEvent;
import com.beatblock.timeline.TimelineMarker;
import com.beatblock.timeline.TimelineOperations;
import com.beatblock.timeline.Track;
import com.beatblock.timeline.DynamicAnimationTrackSupport;
import com.beatblock.timeline.command.layer.CreateBuildLayerTrackCommand;
import com.beatblock.timeline.command.layer.DeleteBuildLayerTrackCommand;
import com.beatblock.timeline.command.track.CreateAnimationTrackCommand;
import com.beatblock.timeline.command.track.DeleteTrackCommand;
import com.beatblock.timeline.command.track.SetTrackFlagsCommand;
import com.beatblock.timeline.command.track.SwapAdjacentDynamicTracksCommand;
import com.beatblock.timeline.rendering.visible.TimelineVisibleRowIds;
import com.beatblock.timeline.layer.BuildLayerTrackSupport;
import com.beatblock.timeline.camera.CameraPathMetadata;
import com.beatblock.timeline.camera.CameraSegmentKind;
import com.beatblock.timeline.camera.CameraTrackFactory;
import com.beatblock.timeline.editor.SelectionState;
import com.beatblock.timeline.editor.TimelineClock;
import com.beatblock.timeline.rendering.TimelineTrackListState;
import com.beatblock.ui.TimelinePanelVisibility;
import com.beatblock.ui.i18n.BBTexts;
import com.beatblock.ui.util.UiNumberFormatter;
import imgui.ImGui;

import static com.beatblock.timeline.interaction.TimelineInteractionConstants.POPUP_DELETE_CONFIRM;
import static com.beatblock.timeline.interaction.TimelineInteractionConstants.POPUP_EVENT_CONTEXT;
import static com.beatblock.timeline.interaction.TimelineInteractionConstants.POPUP_MARKER_CONTEXT;
import static com.beatblock.timeline.interaction.TimelineInteractionConstants.POPUP_MARKER_CREATE;

/** 时间线 ImGui 右键菜单与删除/标记弹窗。 */
public final class TimelineInteractionPopups {

	private TimelineInteractionPopups() {}

	public static void renderMarkerOnly(
		Timeline timeline,
		TimelineClock clock,
		TimelineInteractionPopupHost host
	) {
		renderMarkerContextPopup(timeline, clock, host);
		renderMarkerCreatePopup(timeline, host);
	}

	public static void renderAll(
		Timeline timeline,
		SelectionState selectionState,
		TimelineTrackListState trackListState,
		TimelineClock clock,
		TimelineInteractionPopupHost host
	) {
		renderContextMenu(timeline, selectionState, trackListState, host);
		renderMarkerContextPopup(timeline, clock, host);
		renderMarkerCreatePopup(timeline, host);
		renderDeleteConfirmPopup(timeline, selectionState, trackListState, host);
	}

	public static void openPropertiesPanel(
		Timeline timeline,
		SelectionState selectionState,
		TimelineTrackListState trackListState,
		TimelineInteractionPopupHost host
	) {
		TimelineSelectionRef target = host.resolvePropertiesSelection(timeline, selectionState);
		if (target == null) {
			return;
		}
		if (TimelineInteractiveTrackSlots.isTrackLocked(timeline, trackListState, target.track().getId())) {
			return;
		}
		TimelinePanelVisibility.openTimelineProperties();
		ImGui.closeCurrentPopup();
	}

	private static void renderContextMenu(
		Timeline timeline,
		SelectionState selectionState,
		TimelineTrackListState trackListState,
		TimelineInteractionPopupHost host
	) {
		if (!ImGui.beginPopup(POPUP_EVENT_CONTEXT)) {
			return;
		}
		TimelineInteractionPopupState state = host.popupState();
		boolean requestDeleteConfirmPopup = false;
		boolean hasSelection = selectionState != null
			&& (!selectionState.getSelectedEvents().isEmpty() || !selectionState.getSelectedClips().isEmpty());
		boolean canDeleteSelection = TimelineInteractionDeleteSupport.hasDeletableSelection(timeline, selectionState, trackListState);
		boolean canDeleteContextClip = host.canDeleteContextClip(timeline, trackListState);
		BeatBlockClient.LOGGER.debug("[TimelineInteraction.renderContextMenu] Menu opened: contextClipId={}, contextTrackId={}, canDeleteSelection={}, canDeleteContextClip={}", state.contextClipId, state.contextTrackId, canDeleteSelection, canDeleteContextClip);
		boolean canDeleteAny = canDeleteSelection || canDeleteContextClip;
		boolean hasClipboard = host.hasClipboardPayload();
		TimelineSelectionRef propertiesTarget = host.resolvePropertiesSelection(timeline, selectionState);
		boolean canOpenProperties = propertiesTarget != null
			&& !TimelineInteractiveTrackSlots.isTrackLocked(timeline, trackListState, propertiesTarget.track().getId());

		if (ImGui.menuItem(BBTexts.get("beatblock.common.copy"), "Ctrl+C", false, hasSelection)) {
			host.copySelectedEvents(timeline, selectionState);
		}
		if (ImGui.menuItem(BBTexts.get("beatblock.common.cut"), "Ctrl+X", false, hasSelection && host.timelineEditor() != null)) {
			host.timelineEditor().cutSelectedEvents();
		}
		if (ImGui.menuItem(BBTexts.get("beatblock.common.paste"), "Ctrl+V", false, hasClipboard)) {
			host.pasteClipboardEvents(timeline, selectionState, state.contextTimeSeconds, trackListState);
		}
		boolean canDuplicate = host.timelineEditor() != null && host.timelineEditor().getEditSession().canDuplicate();
		if (ImGui.menuItem(BBTexts.get("beatblock.common.duplicate"), "Ctrl+D", false, canDuplicate)) {
			host.timelineEditor().getEditSession().duplicateSelection();
		}
		boolean canSplit = host.timelineEditor() != null
			&& host.timelineEditor().getEditSession().canSplitAt(state.contextTimeSeconds);
		if (ImGui.menuItem(BBTexts.get("beatblock.common.split"), "Ctrl+E", false, canSplit)) {
			host.timelineEditor().getEditSession().splitAt(state.contextTimeSeconds);
		}
		renderBuildLayerTrackMenuItems(timeline, state, host);
		renderDynamicAnimationTrackMenuItems(timeline, trackListState, state, host);
		if (timeline != null && Timeline.TRACK_ID_CAMERA.equals(state.contextTrackId)
			&& !TimelineInteractiveTrackSlots.isTrackLocked(timeline, trackListState, state.contextTrackId)) {
			if (state.contextClipId != null) {
				if (ImGui.checkbox(BBTexts.get("beatblock.camera.show_path") + "##camCtxPathVis", state.contextCameraShowPath)) {
					CameraPathMetadata.setPathVisible(timeline, state.contextClipId, state.contextCameraShowPath.get());
				}
			}
			TimelineEventRef ctxEv = state.contextEventId != null
				? TimelineEventRefs.find(timeline, state.contextEventId) : null;
			if (ctxEv != null && ctxEv.event() != null && ctxEv.event().getType() == EventType.CAMERA_KEYFRAME) {
				if (ImGui.menuItem(BBTexts.get("beatblock.camera.delete_keyframe") + "##camDelKf")) {
					TimelineEditor editor = host.timelineEditor();
					if (editor != null) {
						editor.getCommandManager().execute(new com.beatblock.timeline.command.DeleteEventCommand(
							timeline,
							ctxEv.track().getId(),
							ctxEv.clip().getId(),
							ctxEv.event()
						));
						com.beatblock.timeline.editing.TimelineDocumentChangeNotifier.notifyDocumentEdited();
					} else {
						TimelineOperations.removeEvent(ctxEv.clip(), ctxEv.event().getId());
					}
					if (selectionState != null) {
						selectionState.deselectEvent(ctxEv.event().getId());
					}
					state.contextEventId = null;
					ImGui.closeCurrentPopup();
				}
			}
			boolean canAddPathKf = false;
			if (state.contextClipId != null) {
				Track camT = timeline.getTrack(Timeline.TRACK_ID_CAMERA);
				Clip ctxClip = camT != null ? camT.getClip(state.contextClipId) : null;
				if (ctxClip != null) {
					TimelineEvent seg = CameraTrackFactory.findSegmentHeadEvent(ctxClip);
					CameraSegmentKind k = seg != null
						? CameraSegmentKind.fromParam(seg.getParameters().get("kind"))
						: CameraSegmentKind.PATH;
					canAddPathKf = k == CameraSegmentKind.PATH;
				}
			}
			if (ImGui.menuItem(BBTexts.get("beatblock.timeline.interaction.add_path_keyframe") + "##camAddKfCtx", null, false, canAddPathKf)) {
				CameraKeyframeActions.addKeyframeAtTime(timeline, state.contextTimeSeconds);
			}
			if (ImGui.beginMenu(BBTexts.get("beatblock.timeline.interaction.add_segment_menu"))) {
				TimelineEditor editor = host.timelineEditor();
				double t = state.contextTimeSeconds;
				double[] a = TimelineContentHitTest.readCameraAnchorFive();
				if (ImGui.menuItem(BBTexts.get("beatblock.timeline.interaction.custom_path"))) {
					CameraShotInsertionService.insertManualDraft(timeline, editor,
						CameraShotDraft.fromLivePose(
							t, CameraShotInsertionService.DEFAULT_PATH_DURATION_SECONDS,
							CameraShotMovement.HOLD, CapturedCameraPose.fromAnchorFive(a)));
				}
				if (ImGui.menuItem(BBTexts.get("beatblock.timeline.interaction.dolly"))) {
					CameraShotInsertionService.insertManualDraft(timeline, editor,
						CameraShotDraft.fromLivePose(
							t, CameraShotInsertionService.DEFAULT_PROC_DURATION_SECONDS,
							CameraShotMovement.PUSH_IN, CapturedCameraPose.fromAnchorFive(a)));
				}
				if (ImGui.menuItem(BBTexts.get("beatblock.timeline.interaction.orbit"))) {
					double[] o = TimelineContentHitTest.readOrbitParamsFromView();
					CameraShotInsertionService.insertManualDraft(timeline, editor,
						CameraShotDraft.fromLivePose(
							t, CameraShotInsertionService.DEFAULT_PROC_DURATION_SECONDS,
							CameraShotMovement.ORBIT, CapturedCameraPose.fromOrbitParams(o)));
				}
				if (ImGui.menuItem(BBTexts.get("beatblock.timeline.interaction.crane"))) {
					CameraShotInsertionService.insertManualDraft(timeline, editor,
						CameraShotDraft.fromLivePose(
							t, CameraShotInsertionService.DEFAULT_PROC_DURATION_SECONDS,
							CameraShotMovement.PAN, CapturedCameraPose.fromAnchorFive(a)));
				}
				if (ImGui.menuItem(BBTexts.get("beatblock.timeline.interaction.shake"))) {
					CameraShotInsertionService.insertManualDraft(timeline, editor,
						CameraShotDraft.fromLivePose(
							t, CameraShotInsertionService.DEFAULT_PROC_DURATION_SECONDS,
							CameraShotMovement.SHAKE, CapturedCameraPose.fromAnchorFive(a)));
				}
				ImGui.endMenu();
			}
		}
		String deleteLabel = canDeleteAny
			? BBTexts.get("beatblock.timeline.interaction.delete")
			: BBTexts.get("beatblock.timeline.interaction.delete_locked");
		if (ImGui.menuItem(deleteLabel, "Del", false, canDeleteAny)) {
			if (selectionState != null && canDeleteContextClip && state.contextClipId != null) {
				selectionState.clearEvents();
				selectionState.clearClips();
				selectionState.selectClip(state.contextClipId);
			} else if (selectionState != null && !hasSelection && state.contextClipId != null) {
				selectionState.clearEvents();
				selectionState.clearClips();
				selectionState.selectClip(state.contextClipId);
			}
			requestDeleteConfirmPopup = true;
			ImGui.closeCurrentPopup();
		}
		ImGui.separator();
		String propertiesLabel = propertiesTarget != null && !canOpenProperties
			? BBTexts.get("beatblock.timeline.interaction.properties_locked")
			: BBTexts.get("beatblock.timeline.interaction.properties");
		if (ImGui.menuItem(propertiesLabel, null, false, canOpenProperties)) {
			openPropertiesPanel(timeline, selectionState, trackListState, host);
		}
		ImGui.endPopup();
		if (requestDeleteConfirmPopup) {
			ImGui.openPopup(POPUP_DELETE_CONFIRM);
		}
	}

	private static void renderBuildLayerTrackMenuItems(
		Timeline timeline,
		TimelineInteractionPopupState state,
		TimelineInteractionPopupHost host
	) {
		if (timeline == null || host.timelineEditor() == null) {
			return;
		}
		var commandManager = host.timelineEditor().getCommandManager();

		String contextTrackId = state.contextTrackId;
		boolean onBuildLayerTrack = BuildLayerTrackSupport.isBuildLayerTrackId(contextTrackId);

		boolean canCreate = BuildLayerTrackSupport.canCreateMoreTracks(timeline);
		boolean canDeleteEmpty = false;
		if (onBuildLayerTrack) {
			Track track = timeline.getTrack(contextTrackId);
			canDeleteEmpty = track != null
				&& track.getClips().isEmpty()
				&& BuildLayerTrackSupport.listTracks(timeline).size() > 1;
		}

		if (!canCreate && !canDeleteEmpty) {
			return;
		}

		ImGui.separator();
		if (canCreate
			&& ImGui.menuItem(BBTexts.get("beatblock.timeline.interaction.create_build_layer_track"))) {
			commandManager.execute(new CreateBuildLayerTrackCommand(timeline));
			com.beatblock.timeline.editing.TimelineDocumentChangeNotifier.notifyDocumentEdited();
			ImGui.closeCurrentPopup();
		}
		if (canDeleteEmpty
			&& ImGui.menuItem(BBTexts.get("beatblock.timeline.interaction.delete_build_layer_track"))) {
			commandManager.execute(new DeleteBuildLayerTrackCommand(timeline, contextTrackId));
			com.beatblock.timeline.editing.TimelineDocumentChangeNotifier.notifyDocumentEdited();
			ImGui.closeCurrentPopup();
		}
	}

	private static void renderDynamicAnimationTrackMenuItems(
		Timeline timeline,
		TimelineTrackListState trackListState,
		TimelineInteractionPopupState state,
		TimelineInteractionPopupHost host
	) {
		if (timeline == null || host.timelineEditor() == null || state.contextTrackId == null) {
			return;
		}
		String trackId = state.contextTrackId;
		Track track = timeline.getTrack(trackId);
		if (track == null || !DynamicAnimationTrackSupport.isDynamicAnimationTrack(track)) {
			return;
		}
		var commands = host.timelineEditor().getCommandManager();
		String rowId = TimelineVisibleRowIds.documentTrack(trackId);
		int legacyRow = -1;
		ImGui.separator();
		if (DynamicAnimationTrackSupport.canCreateMore(timeline)
			&& ImGui.menuItem(BBTexts.get("beatblock.timeline.interaction.add_animation_track"))) {
			commands.execute(new CreateAnimationTrackCommand(timeline));
			com.beatblock.timeline.editing.TimelineDocumentChangeNotifier.notifyDocumentEdited();
			ImGui.closeCurrentPopup();
		}
		if (ImGui.menuItem(BBTexts.get("beatblock.timeline.interaction.rename_animation_track"))) {
			if (trackListState != null) {
				trackListState.startEditingDocumentTrack(trackId, track.getName(), legacyRow);
			}
			ImGui.closeCurrentPopup();
		}
		boolean canUp = canSwapDynamicTrack(timeline, trackId, true);
		boolean canDown = canSwapDynamicTrack(timeline, trackId, false);
		if (ImGui.menuItem(BBTexts.get("beatblock.timeline.interaction.move_track_up"), "", false, canUp)) {
			commands.execute(new SwapAdjacentDynamicTracksCommand(timeline, trackId, true));
			com.beatblock.timeline.editing.TimelineDocumentChangeNotifier.notifyDocumentEdited();
			ImGui.closeCurrentPopup();
		}
		if (ImGui.menuItem(BBTexts.get("beatblock.timeline.interaction.move_track_down"), "", false, canDown)) {
			commands.execute(new SwapAdjacentDynamicTracksCommand(timeline, trackId, false));
			com.beatblock.timeline.editing.TimelineDocumentChangeNotifier.notifyDocumentEdited();
			ImGui.closeCurrentPopup();
		}
		if (trackListState != null) {
			boolean vis = trackListState.isRowVisibleById(rowId, legacyRow);
			if (ImGui.menuItem(vis
				? BBTexts.get("beatblock.timeline.interaction.hide_track_row")
				: BBTexts.get("beatblock.timeline.interaction.show_track_row"))) {
				trackListState.toggleRowVisibleById(rowId, legacyRow);
				ImGui.closeCurrentPopup();
			}
		}
		boolean muted = track.isMuted();
		if (ImGui.menuItem(muted
			? BBTexts.get("beatblock.timeline.interaction.unmute_track")
			: BBTexts.get("beatblock.timeline.interaction.mute_track"))) {
			commands.execute(new SetTrackFlagsCommand(timeline, trackId, flagsWithMuted(track, !muted)));
			ImGui.closeCurrentPopup();
		}
		boolean solo = track.isSoloed();
		if (ImGui.menuItem(solo
			? BBTexts.get("beatblock.timeline.interaction.unsolo_track")
			: BBTexts.get("beatblock.timeline.interaction.solo_track"))) {
			commands.execute(new SetTrackFlagsCommand(timeline, trackId, flagsWithSolo(track, !solo)));
			ImGui.closeCurrentPopup();
		}
		boolean locked = track.isLocked();
		if (ImGui.menuItem(locked
			? BBTexts.get("beatblock.timeline.interaction.unlock_track")
			: BBTexts.get("beatblock.timeline.interaction.lock_track"))) {
			commands.execute(new SetTrackFlagsCommand(timeline, trackId, flagsWithLocked(track, !locked)));
			ImGui.closeCurrentPopup();
		}
		ImGui.separator();
		if (ImGui.menuItem(BBTexts.get("beatblock.timeline.interaction.delete_animation_track"))) {
			commands.execute(new DeleteTrackCommand(timeline, trackId));
			com.beatblock.timeline.editing.TimelineDocumentChangeNotifier.notifyDocumentEdited();
			ImGui.closeCurrentPopup();
		}
	}

	private static SetTrackFlagsCommand.Flags flagsWithMuted(Track track, boolean muted) {
		return new SetTrackFlagsCommand.Flags(track.isEnabled(), muted, track.isSoloed(), track.isLocked());
	}

	private static SetTrackFlagsCommand.Flags flagsWithSolo(Track track, boolean solo) {
		return new SetTrackFlagsCommand.Flags(track.isEnabled(), track.isMuted(), solo, track.isLocked());
	}

	private static SetTrackFlagsCommand.Flags flagsWithLocked(Track track, boolean locked) {
		return new SetTrackFlagsCommand.Flags(track.isEnabled(), track.isMuted(), track.isSoloed(), locked);
	}

	private static boolean canSwapDynamicTrack(Timeline timeline, String trackId, boolean moveUp) {
		if (timeline == null || trackId == null) {
			return false;
		}
		var tracks = timeline.getTracks();
		int index = -1;
		for (int i = 0; i < tracks.size(); i++) {
			if (trackId.equals(tracks.get(i).getId())) {
				index = i;
				break;
			}
		}
		if (index < 0 || !DynamicAnimationTrackSupport.isDynamicAnimationTrack(tracks.get(index))) {
			return false;
		}
		int swap = moveUp ? index - 1 : index + 1;
		if (swap < 0 || swap >= tracks.size()) {
			return false;
		}
		return DynamicAnimationTrackSupport.isDynamicAnimationTrack(tracks.get(swap));
	}

	private static void renderDeleteConfirmPopup(
		Timeline timeline,
		SelectionState selectionState,
		TimelineTrackListState trackListState,
		TimelineInteractionPopupHost host
	) {
		if (!ImGui.beginPopupModal(POPUP_DELETE_CONFIRM)) {
			return;
		}
		int selectedEventCount = selectionState != null ? selectionState.getSelectedEvents().size() : 0;
		int selectedClipCount = selectionState != null ? selectionState.getSelectedClips().size() : 0;
		boolean hasDeletable = TimelineInteractionDeleteSupport.hasDeletableSelection(timeline, selectionState, trackListState);
		boolean canDeleteCtxClip = host.canDeleteContextClip(timeline, trackListState);
		boolean canDelete = hasDeletable || canDeleteCtxClip;

		ImGui.text(BBTexts.get("beatblock.timeline.interaction.delete_confirm_title"));
		ImGui.separator();
		ImGui.textWrapped(BBTexts.get("beatblock.timeline.interaction.delete_confirm_body",
			selectedClipCount, selectedEventCount));

		if (containsSelectedAudioTrackClip(timeline, selectionState)) {
			ImGui.spacing();
			ImGui.textColored(1f, 0.45f, 0.45f, 1f,
				BBTexts.get("beatblock.timeline.interaction.delete_audio_warning"));
		}

		ImGui.spacing();
		if (ImGui.button(BBTexts.get("beatblock.common.confirm_delete") + "##timelineDeleteConfirm", 150f, 0f)) {
			if (canDelete) {
				host.deleteSelectedEntries(timeline, selectionState, trackListState);
			}
			ImGui.closeCurrentPopup();
		}
		ImGui.sameLine();
		if (ImGui.button(BBTexts.get("beatblock.common.cancel") + "##timelineDeleteCancel", 120f, 0f)) {
			ImGui.closeCurrentPopup();
		}
		ImGui.endPopup();
	}

	private static void renderMarkerContextPopup(
		Timeline timeline,
		TimelineClock clock,
		TimelineInteractionPopupHost host
	) {
		if (!ImGui.beginPopup(POPUP_MARKER_CONTEXT)) {
			return;
		}
		TimelineInteractionPopupState state = host.popupState();
		int markerIndex = timeline != null ? timeline.findMarkerIndexById(state.contextMarkerId) : -1;
		if (timeline == null || markerIndex < 0 || markerIndex >= timeline.getMarkers().size()) {
			state.contextMarkerId = null;
			ImGui.textDisabled(BBTexts.get("beatblock.timeline.interaction.marker_gone"));
			if (ImGui.button(BBTexts.get("beatblock.common.close") + "##markerPopupClose")) {
				ImGui.closeCurrentPopup();
			}
			ImGui.endPopup();
			return;
		}

		TimelineMarker marker = timeline.getMarkers().get(markerIndex);
		ImGui.text(BBTexts.get("beatblock.timeline.interaction.marker"));
		ImGui.textDisabled(UiNumberFormatter.format(marker.getTimeSeconds()) + "s");
		ImGui.setNextItemWidth(180f);
		ImGui.inputText(BBTexts.get("beatblock.marker.name") + "##markerRename", state.markerNameBuffer);

		if (ImGui.button(BBTexts.get("beatblock.timeline.interaction.jump") + "##markerJump")) {
			if (clock != null) {
				host.seekClockAndMusic(clock, marker.getTimeSeconds());
			}
		}
		ImGui.sameLine();
		if (ImGui.button(BBTexts.get("beatblock.timeline.interaction.rename") + "##markerApply")) {
			String newName = state.markerNameBuffer.get() == null ? "" : state.markerNameBuffer.get().trim();
			if (com.beatblock.timeline.MarkerEditPolicy.isLocked(marker)) {
				ImGui.closeCurrentPopup();
			} else {
				TimelineMarker after = marker.withFields(marker.getTimeSeconds(), newName, marker.getType(), true);
				TimelineEditor editor = host.timelineEditor();
				if (editor != null) {
					editor.getCommandManager().execute(
						new com.beatblock.timeline.command.UpdateMarkerCommand(timeline, marker, after));
					com.beatblock.timeline.editing.TimelineDocumentChangeNotifier.notifyDocumentEdited();
				} else {
					timeline.replaceMarker(after);
				}
				state.contextMarkerId = null;
				ImGui.closeCurrentPopup();
			}
		}
		ImGui.sameLine();
		boolean structuralDelete = com.beatblock.timeline.MarkerEditPolicy.requiresStructuralConfirm(
			marker, com.beatblock.timeline.MarkerEditPolicy.StructuralAction.DELETE, null);
		boolean locked = com.beatblock.timeline.MarkerEditPolicy.isLocked(marker);
		if (locked) {
			ImGui.beginDisabled();
		}
		if (ImGui.button((structuralDelete
			? BBTexts.get("beatblock.common.confirm_delete")
			: BBTexts.get("beatblock.common.delete")) + "##markerDelete")) {
			if (!locked && com.beatblock.timeline.MarkerEditPolicy.allowsMutation(
				marker,
				com.beatblock.timeline.MarkerEditPolicy.StructuralAction.DELETE,
				null,
				structuralDelete
			)) {
				var delete = com.beatblock.timeline.command.DeleteMarkerCommand.of(timeline, state.contextMarkerId);
				TimelineEditor editor = host.timelineEditor();
				if (delete != null && editor != null) {
					editor.getCommandManager().execute(delete);
					com.beatblock.timeline.editing.TimelineDocumentChangeNotifier.notifyDocumentEdited();
				} else if (delete != null) {
					delete.execute();
				}
				state.contextMarkerId = null;
				ImGui.closeCurrentPopup();
			}
		}
		if (locked) {
			ImGui.endDisabled();
		}
		if (structuralDelete && ImGui.isItemHovered()) {
			ImGui.setTooltip(BBTexts.get("beatblock.marker.structural_delete_body"));
		}
		ImGui.sameLine();
		if (ImGui.button(BBTexts.get("beatblock.common.close") + "##markerClose")) {
			state.contextMarkerId = null;
			ImGui.closeCurrentPopup();
		}
		ImGui.endPopup();
	}

	private static void renderMarkerCreatePopup(Timeline timeline, TimelineInteractionPopupHost host) {
		if (!ImGui.beginPopup(POPUP_MARKER_CREATE)) {
			return;
		}
		TimelineInteractionPopupState state = host.popupState();
		ImGui.text(BBTexts.get("beatblock.timeline.interaction.add_marker_here"));
		ImGui.textDisabled(UiNumberFormatter.format(state.contextTimeSeconds) + "s");
		if (ImGui.button(BBTexts.get("beatblock.marker.add_generic") + "##markerCreateGeneric", 180f, 0f)) {
			if (timeline != null) {
				com.beatblock.timeline.marker.MarkerInsertionService.insertAtTime(
					timeline, host.timelineEditor(), state.contextTimeSeconds);
			}
			ImGui.closeCurrentPopup();
		}
		if (ImGui.button(BBTexts.get("beatblock.marker.add_section") + "##markerCreateSection", 180f, 0f)) {
			if (timeline != null) {
				int next = timeline.getMarkers().size() + 1;
				com.beatblock.timeline.marker.MarkerInsertionService.insertManual(
					timeline,
					host.timelineEditor(),
					new com.beatblock.timeline.marker.MarkerInsertionService.CreationRequest(
						state.contextTimeSeconds,
						"SECTION " + next,
						com.beatblock.timeline.MarkerType.SECTION
					)
				);
			}
			ImGui.closeCurrentPopup();
		}
		if (ImGui.button(BBTexts.get("beatblock.marker.add_drop") + "##markerCreateDrop", 180f, 0f)) {
			if (timeline != null) {
				com.beatblock.timeline.marker.MarkerInsertionService.insertManual(
					timeline,
					host.timelineEditor(),
					new com.beatblock.timeline.marker.MarkerInsertionService.CreationRequest(
						state.contextTimeSeconds,
						"Drop",
						com.beatblock.timeline.MarkerType.DROP
					)
				);
			}
			ImGui.closeCurrentPopup();
		}
		if (ImGui.button(BBTexts.get("beatblock.common.close") + "##markerCreateClose", 120f, 0f)) {
			ImGui.closeCurrentPopup();
		}
		ImGui.endPopup();
	}

	private static boolean containsSelectedAudioTrackClip(Timeline timeline, SelectionState selectionState) {
		if (timeline == null || selectionState == null || selectionState.getSelectedClips().isEmpty()) {
			return false;
		}
		Track audioTrack = timeline.getTrack(Timeline.TRACK_ID_AUDIO);
		if (audioTrack == null) {
			return false;
		}
		for (String clipId : selectionState.getSelectedClips()) {
			if (clipId != null && audioTrack.getClip(clipId) != null) {
				return true;
			}
		}
		return false;
	}
}
