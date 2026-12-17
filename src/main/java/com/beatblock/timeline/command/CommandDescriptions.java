package com.beatblock.timeline.command;

import com.beatblock.ui.i18n.BBTexts;

/** 撤销/重做历史的人类可读描述。 */
public final class CommandDescriptions {

	private CommandDescriptions() {
	}

	public static String describe(Command command) {
		if (command == null) {
			return "";
		}
		if (command instanceof AddTimelineAnimationEventCommand) {
			return BBTexts.get("beatblock.undo.add_animation");
		}
		if (command instanceof UpdateAnimationEventCommand) {
			return BBTexts.get("beatblock.undo.update_animation");
		}
		if (command instanceof UpdateClipPropertiesCommand) {
			return BBTexts.get("beatblock.undo.update_clip");
		}
		if (command instanceof MoveEventCommand) {
			return BBTexts.get("beatblock.undo.move_event");
		}
		if (command instanceof MoveMarkerCommand) {
			return BBTexts.get("beatblock.undo.move_marker");
		}
		if (command instanceof CreateMarkerCommand) {
			return BBTexts.get("beatblock.undo.create_marker");
		}
		if (command instanceof UpdateMarkerCommand) {
			return BBTexts.get("beatblock.undo.update_marker");
		}
		if (command instanceof DeleteMarkerCommand) {
			return BBTexts.get("beatblock.undo.delete_marker");
		}
		if (command instanceof DeleteEventCommand
			|| command instanceof DeleteSelectedTimelineEntriesCommand) {
			return BBTexts.get("beatblock.undo.delete_event");
		}
		if (command instanceof AddEventCommand) {
			return BBTexts.get("beatblock.undo.add_event");
		}
		if (command instanceof ApplyClipDragCommand) {
			return BBTexts.get("beatblock.undo.move_clip");
		}
		if (command instanceof ClearAnimationTrackCommand) {
			return BBTexts.get("beatblock.undo.clear_track");
		}
		if (command instanceof CompositeCommand composite) {
			String label = composite.label();
			if (label != null && !label.isBlank()) {
				return label;
			}
			return BBTexts.get("beatblock.undo.composite", composite.commandCount());
		}
		if (command instanceof com.beatblock.timeline.command.layer.CreateLayerCommand) {
			return BBTexts.get("beatblock.undo.create_layer");
		}
		if (command instanceof com.beatblock.timeline.command.layer.DeleteLayerCommand) {
			return BBTexts.get("beatblock.undo.delete_layer");
		}
		if (command instanceof com.beatblock.timeline.command.layer.RenameLayerCommand) {
			return BBTexts.get("beatblock.undo.rename_layer");
		}
		if (command instanceof com.beatblock.timeline.command.layer.ToggleLayerVisibilityCommand) {
			return BBTexts.get("beatblock.undo.toggle_layer");
		}
		if (command instanceof com.beatblock.timeline.command.layer.BindLayerToTrackCommand) {
			return BBTexts.get("beatblock.undo.bind_layer");
		}
		if (command instanceof com.beatblock.timeline.command.layer.GroupLayersCommand) {
			return BBTexts.get("beatblock.undo.group_layers");
		}
		if (command instanceof com.beatblock.timeline.command.layer.UngroupLayersCommand) {
			return BBTexts.get("beatblock.undo.ungroup_layers");
		}
		if (command instanceof com.beatblock.timeline.command.layer.MergeLayersCommand) {
			return BBTexts.get("beatblock.undo.merge_layers");
		}
		if (command instanceof com.beatblock.timeline.command.layer.SetLayerColorCommand
			|| command instanceof com.beatblock.timeline.command.layer.SetGroupColorCommand) {
			return BBTexts.get("beatblock.undo.set_layer_color");
		}
		if (command instanceof com.beatblock.timeline.command.layer.RenameGroupCommand) {
			return BBTexts.get("beatblock.undo.rename_group");
		}
		if (command instanceof com.beatblock.timeline.command.layer.ReorderLayerCommand) {
			return BBTexts.get("beatblock.undo.reorder_layer");
		}
		if (command instanceof com.beatblock.timeline.command.layer.CreateBuildLayerTrackCommand) {
			return BBTexts.get("beatblock.undo.create_build_layer_track");
		}
		if (command instanceof com.beatblock.timeline.command.layer.DeleteBuildLayerTrackCommand) {
			return BBTexts.get("beatblock.undo.delete_build_layer_track");
		}
		if (command instanceof CreateQuickStartPerformanceCommand) {
			return BBTexts.get("beatblock.undo.quick_start_generate");
		}
		if (command instanceof SmartAutoMapGenerateCommand) {
			return BBTexts.get("beatblock.undo.smart_automap_generate");
		}
		if (command instanceof PasteTimelineEventsCommand) {
			return BBTexts.get("beatblock.undo.paste_events");
		}
		if (command instanceof DuplicateTimelineEventsCommand) {
			return BBTexts.get("beatblock.undo.duplicate_events");
		}
		if (command instanceof CutTimelineEventsCommand) {
			return BBTexts.get("beatblock.undo.cut_events");
		}
		if (command instanceof SplitClipCommand) {
			return BBTexts.get("beatblock.undo.split_clip");
		}
		if (command instanceof CreateCameraClipCommand) {
			return BBTexts.get("beatblock.undo.create_camera_shot");
		}
		if (command instanceof AddCameraKeyframeCommand) {
			return BBTexts.get("beatblock.undo.add_camera_keyframe");
		}
		if (command instanceof CreateGlobalEventCommand) {
			return BBTexts.get("beatblock.undo.create_global_event");
		}
		if (command instanceof ApplyEnvironmentPresetCommand preset) {
			return BBTexts.get("beatblock.undo.apply_environment_preset", preset.presetDisplayName());
		}
		if (command instanceof ApplyTimelineTracksCommand) {
			return BBTexts.get("beatblock.undo.apply_timeline_tracks");
		}
		if (command instanceof CreateStageObjectCommand) {
			return BBTexts.get("beatblock.undo.create_stage_object");
		}
		if (command instanceof com.beatblock.timeline.command.stageobject.DeleteStageObjectCommand) {
			return BBTexts.get("beatblock.undo.delete_stage_object");
		}
		if (command instanceof com.beatblock.timeline.command.layer.AttachBuildRevealCommand) {
			return BBTexts.get("beatblock.undo.attach_build_reveal");
		}
		if (command instanceof CopyEventsCommand) {
			return BBTexts.get("beatblock.undo.copy_events");
		}
		if (command instanceof CutEventsCommand) {
			return BBTexts.get("beatblock.undo.cut_events");
		}
		if (command instanceof PasteEventsCommand) {
			return BBTexts.get("beatblock.undo.paste_events");
		}
		if (command instanceof com.beatblock.timeline.command.track.CreateAnimationTrackCommand) {
			return BBTexts.get("beatblock.undo.create_animation_track");
		}
		if (command instanceof com.beatblock.timeline.command.track.DeleteTrackCommand) {
			return BBTexts.get("beatblock.undo.delete_track");
		}
		if (command instanceof com.beatblock.timeline.command.track.RenameTrackCommand) {
			return BBTexts.get("beatblock.undo.rename_track");
		}
		if (command instanceof com.beatblock.timeline.command.track.SetTrackFlagsCommand) {
			return BBTexts.get("beatblock.undo.set_track_flags");
		}
		if (command instanceof com.beatblock.timeline.command.track.ReorderTracksCommand) {
			return BBTexts.get("beatblock.undo.reorder_tracks");
		}
		return command.getClass().getSimpleName();
	}
}
