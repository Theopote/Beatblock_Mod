package com.beatblock.timeline.rendering.visible;

import com.beatblock.creator.timeline.CreatorTimelineProjection;
import com.beatblock.timeline.Timeline;
import com.beatblock.timeline.rendering.TimelineContentRowOrder;
import com.beatblock.timeline.rendering.TimelinePerfSampler;
import com.beatblock.timeline.rendering.TimelineLayout;
import com.beatblock.timeline.rendering.TimelineRowLabelResolver;
import com.beatblock.timeline.rendering.TimelineTrackListState;
import com.beatblock.timeline.rendering.TimelineTrackMeta;
import com.beatblock.timeline.rendering.TimelineTrackRowBindings;
import com.beatblock.timeline.rendering.TrackDefinition;
import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Builds document/registry-backed visible rows without reserving empty fixed slots. */
public final class TimelineVisibleRowBuilder {

	private TimelineVisibleRowBuilder() {}

	public static TimelineVisibleRowModel build(
		@Nullable Timeline timeline,
		@Nullable TimelineTrackListState trackListState,
		List<TrackDefinition> audioDefs,
		List<TrackDefinition> controlDefs,
		List<TrackDefinition> dynamicAnimDefs,
		List<TrackDefinition> buildLayerDefs
	) {
		long sampleStart = TimelinePerfSampler.isEnabled() ? System.nanoTime() : 0L;
		if (timeline == null) {
			TimelinePerfSampler.recordLayoutBuild(0L);
			return TimelineVisibleRowModel.empty();
		}
		List<TrackDefinition> audio = audioDefs != null ? audioDefs : List.of();
		List<TrackDefinition> control = controlDefs != null ? controlDefs : List.of();
		List<TrackDefinition> dynamic = dynamicAnimDefs != null ? dynamicAnimDefs : List.of();
		List<TrackDefinition> build = buildLayerDefs != null ? buildLayerDefs : List.of();
		TimelineTrackListState state = trackListState != null ? trackListState : new TimelineTrackListState();

		List<Integer> legacyOrder;
		Map<Integer, Integer> parentOverrides;
		if (CreatorTimelineProjection.isEnabled()) {
			legacyOrder = CreatorTimelineProjection.buildRowOrder(audio, control, build);
			parentOverrides = CreatorTimelineProjection.buildRowParents(audio, control);
		} else {
			legacyOrder = TimelineContentRowOrder.buildFeaturePairedRowOrder(audio, control, dynamic, build);
			parentOverrides = TimelineContentRowOrder.buildCustomRowParents(audio, control);
		}

		List<TimelineVisibleRow> rows = new ArrayList<>();
		Map<Integer, String> legacyGroupRowId = new HashMap<>();
		legacyGroupRowId.put(TimelineTrackMeta.ROW_AUDIO_GROUP, TimelineVisibleRowIds.groupForLegacyRow(TimelineTrackMeta.ROW_AUDIO_GROUP));
		legacyGroupRowId.put(TimelineTrackMeta.ROW_ANIMATION_GROUP, TimelineVisibleRowIds.groupForLegacyRow(TimelineTrackMeta.ROW_ANIMATION_GROUP));
		legacyGroupRowId.put(TimelineTrackMeta.ROW_ACTION_GROUP, TimelineVisibleRowIds.groupForLegacyRow(TimelineTrackMeta.ROW_ACTION_GROUP));

		for (int legacyIndex : legacyOrder) {
			TimelineVisibleRow row = rowForLegacyIndex(
				timeline, state, legacyIndex, audio, control, dynamic, build, parentOverrides, legacyGroupRowId);
			if (!shouldIncludeRow(row)) {
				continue;
			}
			rows.add(row);
		}

		for (int slot = TimelineTrackMeta.MAX_DYNAMIC_ANIMATION_ROWS; slot < dynamic.size(); slot++) {
			TrackDefinition def = dynamic.get(slot);
			String trackId = def.getKey();
			boolean alreadyBound = false;
			for (TimelineVisibleRow existing : rows) {
				if (trackId != null && trackId.equals(existing.trackId())) {
					alreadyBound = true;
					break;
				}
			}
			if (alreadyBound) {
				continue;
			}
			rows.add(dynamicAnimationRow(
				timeline, state, def, slot, -1, legacyGroupRowId.get(TimelineTrackMeta.ROW_ACTION_GROUP)));
		}

		TimelineVisibleRowModel model = TimelineVisibleRowModel.fromRows(
			rows,
			state,
			audio.size(),
			control.size(),
			dynamic.size(),
			build.size(),
			parentOverrides
		);
		if (sampleStart != 0L) {
			TimelinePerfSampler.recordLayoutBuild(System.nanoTime() - sampleStart);
		}
		return model;
	}

	private static boolean shouldIncludeRow(@Nullable TimelineVisibleRow row) {
		if (row == null) {
			return false;
		}
		if (row.trackId() != null) {
			return true;
		}
		if (row.kind() == TimelineVisibleRowKind.GROUP_HEADER) {
			return true;
		}
		return row.clipEditable() || !row.displayName().isBlank();
	}

	private static TimelineVisibleRow rowForLegacyIndex(
		Timeline timeline,
		TimelineTrackListState state,
		int legacyIndex,
		List<TrackDefinition> audioDefs,
		List<TrackDefinition> controlDefs,
		List<TrackDefinition> dynamicDefs,
		List<TrackDefinition> buildDefs,
		Map<Integer, Integer> parentOverrides,
		Map<Integer, String> legacyGroupRowId
	) {
		if (TimelineTrackMeta.isGroupRow(legacyIndex)) {
			String rowId = TimelineVisibleRowIds.groupForLegacyRow(legacyIndex);
			@Nullable String trackId = legacyIndex == TimelineTrackMeta.ROW_AUDIO_GROUP ? Timeline.TRACK_ID_AUDIO : null;
			return new TimelineVisibleRow(
				rowId,
				trackId,
				TimelineVisibleRowKind.GROUP_HEADER,
				null,
				0,
				TimelineRowLabelResolver.resolveDisplayName(legacyIndex, state, audioDefs, controlDefs, buildDefs, dynamicDefs),
				TimelineTrackMeta.getCategoryTypeLabel(legacyIndex),
				TimelineLayout.ROW_HEIGHT,
				false,
				false,
				legacyIndex
			);
		}

		if (TimelineTrackMeta.isDynamicAnimationSubRow(legacyIndex)) {
			int slot = TimelineTrackMeta.dynamicAnimationSubRowSlot(legacyIndex);
			if (slot < 0 || slot >= dynamicDefs.size()) {
				return null;
			}
			return dynamicAnimationRow(
				timeline,
				state,
				dynamicDefs.get(slot),
				slot,
				legacyIndex,
				legacyGroupRowId.get(TimelineTrackMeta.ROW_ACTION_GROUP));
		}

		if (TimelineTrackMeta.isAudioSubRow(legacyIndex)
			|| TimelineTrackMeta.isAnimationFeatureSubRow(legacyIndex)
			|| TimelineTrackMeta.isBuildLayerSubRow(legacyIndex)) {
			int parentLegacy = parentOverrides.getOrDefault(legacyIndex, TimelineTrackMeta.getParentRowIndex(legacyIndex));
			@Nullable String parentRowId = parentLegacy == TimelineTrackMeta.NO_PARENT
				? null
				: legacyGroupRowId.getOrDefault(parentLegacy, TimelineVisibleRowIds.groupForLegacyRow(parentLegacy));
			float h = TimelineTrackMeta.isAudioSubRow(legacyIndex) ? state.getAudioRowHeight() : TimelineLayout.ROW_HEIGHT;
			@Nullable String trackId = trackIdForLegacySubRow(legacyIndex, audioDefs, controlDefs, buildDefs, timeline, dynamicDefs);
			String rowId = rowIdForFeatureOrBuildSubRow(legacyIndex, audioDefs, controlDefs, trackId);
			return new TimelineVisibleRow(
				rowId,
				trackId,
				TimelineTrackMeta.isBuildLayerSubRow(legacyIndex)
					? TimelineVisibleRowKind.BUILD_LAYER_TRACK
					: TimelineVisibleRowKind.FEATURE_SUBTRACK,
				parentRowId,
				parentRowId != null ? 1 : 0,
				TimelineRowLabelResolver.resolveDisplayName(legacyIndex, state, audioDefs, controlDefs, buildDefs, dynamicDefs),
				TimelineRowLabelResolver.resolveTypeLabel(legacyIndex, audioDefs, controlDefs, buildDefs, dynamicDefs),
				h,
				false,
				TimelineTrackMeta.isBuildLayerSubRow(legacyIndex),
				legacyIndex
			);
		}

		@Nullable String trackId = TimelineTrackRowBindings.trackIdForRow(legacyIndex, timeline, dynamicDefs);
		@Nullable String parentRowId = null;
		int parentLegacy = TimelineTrackMeta.getParentRowIndex(legacyIndex);
		if (parentLegacy != TimelineTrackMeta.NO_PARENT) {
			parentRowId = legacyGroupRowId.getOrDefault(parentLegacy, TimelineVisibleRowIds.groupForLegacyRow(parentLegacy));
		}
		boolean clipEditable = legacyIndex == TimelineTrackMeta.ROW_ANIM_BLOCK
			|| legacyIndex == TimelineTrackMeta.ROW_ANIM_AUTO
			|| legacyIndex == TimelineTrackMeta.ROW_CAMERA
			|| legacyIndex == TimelineTrackMeta.ROW_GLOBAL_EVENT;
		String rowId = trackId != null ? TimelineVisibleRowIds.documentTrack(trackId) : TimelineVisibleRowIds.legacyRow(legacyIndex);
		return new TimelineVisibleRow(
			rowId,
			trackId,
			TimelineVisibleRowKind.DOCUMENT_TRACK,
			parentRowId,
			parentRowId != null ? 1 : 0,
			TimelineRowLabelResolver.resolveDisplayName(legacyIndex, state, audioDefs, controlDefs, buildDefs, dynamicDefs),
			TimelineTrackMeta.getCategoryTypeLabel(legacyIndex),
			TimelineLayout.ROW_HEIGHT,
			clipEditable,
			false,
			legacyIndex
		);
	}

	private static String rowIdForFeatureOrBuildSubRow(
		int legacyIndex,
		List<TrackDefinition> audioDefs,
		List<TrackDefinition> controlDefs,
		@Nullable String trackId
	) {
		if (TimelineTrackMeta.isAudioSubRow(legacyIndex)) {
			int slot = TimelineTrackMeta.audioSubRowSlot(legacyIndex);
			if (slot >= 0 && slot < audioDefs.size()) {
				return TimelineVisibleRowIds.audioFeature(audioDefs.get(slot).getKey());
			}
		}
		if (TimelineTrackMeta.isAnimationFeatureSubRow(legacyIndex)) {
			int slot = TimelineTrackMeta.animationFeatureSubRowSlot(legacyIndex);
			if (slot >= 0 && slot < controlDefs.size()) {
				String featureKey = Timeline.blockAnimationFeatureKeyFromTrackId(controlDefs.get(slot).getKey());
				if (featureKey != null && !featureKey.isBlank()) {
					return TimelineVisibleRowIds.animationControl(featureKey);
				}
			}
		}
		if (trackId != null) {
			return TimelineVisibleRowIds.documentTrack(trackId);
		}
		return TimelineVisibleRowIds.legacyRow(legacyIndex);
	}

	private static TimelineVisibleRow dynamicAnimationRow(
		Timeline timeline,
		TimelineTrackListState state,
		TrackDefinition def,
		int slot,
		int legacyIndex,
		@Nullable String actionGroupRowId
	) {
		String rowId = TimelineVisibleRowIds.documentTrack(def.getKey());
		String display = def.getDisplayName();
		if (state != null && legacyIndex >= 0) {
			String custom = state.getCustomNameOrNull(legacyIndex);
			if (custom != null && !custom.isBlank()) {
				display = custom.trim();
			}
		}
		return new TimelineVisibleRow(
			rowId,
			def.getKey(),
			TimelineVisibleRowKind.DOCUMENT_TRACK,
			actionGroupRowId,
			actionGroupRowId != null ? 1 : 0,
			display,
			TimelineTrackMeta.getCategoryTypeLabel(
				legacyIndex >= 0 ? legacyIndex : TimelineTrackMeta.ROW_DYNAMIC_ANIM_START),
			TimelineLayout.ROW_HEIGHT,
			true,
			true,
			legacyIndex
		);
	}

	private static @Nullable String trackIdForLegacySubRow(
		int legacyIndex,
		List<TrackDefinition> audioDefs,
		List<TrackDefinition> controlDefs,
		List<TrackDefinition> buildDefs,
		Timeline timeline,
		List<TrackDefinition> dynamicDefs
	) {
		if (TimelineTrackMeta.isAudioSubRow(legacyIndex)) {
			int slot = TimelineTrackMeta.audioSubRowSlot(legacyIndex);
			return slot >= 0 && slot < audioDefs.size() ? audioDefs.get(slot).getKey() : null;
		}
		if (TimelineTrackMeta.isAnimationFeatureSubRow(legacyIndex)) {
			int slot = TimelineTrackMeta.animationFeatureSubRowSlot(legacyIndex);
			return slot >= 0 && slot < controlDefs.size() ? controlDefs.get(slot).getKey() : null;
		}
		if (TimelineTrackMeta.isBuildLayerSubRow(legacyIndex)) {
			int slot = TimelineTrackMeta.buildLayerSubRowSlot(legacyIndex);
			if (slot >= 0 && slot < buildDefs.size()) {
				return buildDefs.get(slot).getKey();
			}
			var docTracks = com.beatblock.timeline.layer.BuildLayerTrackSupport.listTracks(timeline);
			if (slot >= 0 && slot < docTracks.size()) {
				return docTracks.get(slot).getId();
			}
		}
		return TimelineTrackRowBindings.trackIdForRow(legacyIndex, timeline, dynamicDefs);
	}

	/** @deprecated EE-201 — use {@link TimelineVisibleRowIds} */
	@Deprecated
	public static String rowIdForLegacy(int legacyRowIndex) {
		return TimelineVisibleRowIds.legacyRow(legacyRowIndex);
	}
}