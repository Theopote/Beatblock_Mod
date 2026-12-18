package com.beatblock.timeline.interaction;

import com.beatblock.creator.timeline.CreatorTimelineProjection;
import com.beatblock.timeline.DynamicAnimationTrackSupport;
import com.beatblock.timeline.Timeline;
import com.beatblock.timeline.Track;
import com.beatblock.timeline.rendering.TimelineLayout;
import com.beatblock.timeline.rendering.TimelineTrackListState;
import com.beatblock.timeline.rendering.TimelineTrackMeta;
import com.beatblock.timeline.rendering.TimelineTrackRowBindings;
import com.beatblock.timeline.rendering.TrackDefinition;
import com.beatblock.timeline.rendering.TrackRegistry;
import com.beatblock.timeline.rendering.visible.TimelineVisibleRow;
import com.beatblock.timeline.rendering.visible.TimelineVisibleRowModel;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** 交互轨道槽位与锁定状态查询。 */
public final class TimelineInteractiveTrackSlots {

	private TimelineInteractiveTrackSlots() {}

	/**
	 * @param rowIndex legacy content row ({@code CONTENT_ROW_COUNT} slot), or {@code -1} when using visible row geometry
	 * @param visibleRowIndex index into {@link TimelineLayout#getVisibleRowScreenY(int)}, or {@code -1}
	 * @param rowId stable UI id for ImGui / visibility ({@code doc:…} etc.)
	 */
	public record InteractiveTrackSlot(String trackId, int rowIndex, int visibleRowIndex, String rowId) {

		public InteractiveTrackSlot(String trackId, int rowIndex) {
			this(trackId, rowIndex, -1, null);
		}

		public boolean usesVisibleRowGeometry() {
			return rowIndex < 0 && visibleRowIndex >= 0;
		}
	}

	/** EE.2.4: shared content-area geometry for hit-test, box select, and context menu. */
	public static TimelineLayout.ContentRowGeometry slotContentGeometry(
		TimelineLayout layout,
		@org.jspecify.annotations.Nullable TimelineTrackListState trackListState,
		InteractiveTrackSlot slot
	) {
		if (layout == null || slot == null) {
			return new TimelineLayout.ContentRowGeometry(-1f, TimelineLayout.ROW_HEIGHT, false);
		}
		return layout.contentGeometryForSlot(
			slot.rowIndex(), slot.visibleRowIndex(), slot.rowId(), trackListState);
	}

	public static List<InteractiveTrackSlot> build(Timeline timeline) {
		return build(timeline, TimelineTrackRowBindings.buildDynamicAnimationTrackDefinitions(timeline));
	}

	/** EE.2.4: legacy slots plus extension dynamic animation rows from the visible row model. */
	public static List<InteractiveTrackSlot> buildForLayout(Timeline timeline, TimelineLayout layout) {
		List<TrackDefinition> dynamic = TimelineTrackRowBindings.buildDynamicAnimationTrackDefinitions(timeline);
		List<InteractiveTrackSlot> slots = new ArrayList<>(build(timeline, dynamic));
		if (layout == null || timeline == null) {
			return slots;
		}
		TimelineVisibleRowModel model = layout.visibleRowModel();
		if (model == null || model.visibleRowCount() <= 0) {
			return slots;
		}
		Set<String> seen = new HashSet<>();
		for (InteractiveTrackSlot slot : slots) {
			if (slot.trackId() != null) {
				seen.add(slot.trackId());
			}
		}
		for (int vis = 0; vis < model.visibleRowCount(); vis++) {
			int logical = model.layout().logicalIndexForVisible(vis);
			if (logical < 0 || logical >= model.rowsInOrder().size()) {
				continue;
			}
			TimelineVisibleRow row = model.rowsInOrder().get(logical);
			String trackId = row.trackId();
			if (trackId == null || !DynamicAnimationTrackSupport.isDynamicAnimationTrackId(trackId)) {
				continue;
			}
			if (row.hasLegacyRowIndex()) {
				continue;
			}
			if (!seen.add(trackId)) {
				continue;
			}
			slots.add(new InteractiveTrackSlot(trackId, -1, vis, row.rowId()));
		}
		return slots;
	}

	public static List<InteractiveTrackSlot> build(
		Timeline timeline,
		List<TrackDefinition> dynamicAnimationTracks
	) {
		List<InteractiveTrackSlot> slots = new ArrayList<>();
		slots.add(new InteractiveTrackSlot(Timeline.TRACK_ID_AUDIO, TimelineTrackMeta.ROW_AUDIO_GROUP));
		if (timeline != null) {
			List<TrackDefinition> defs = TrackRegistry.buildBlockAnimationControlTracks(timeline);
			for (int i = 0; i < defs.size() && i < TimelineTrackMeta.MAX_ANIMATION_SUB_ROWS; i++) {
				slots.add(new InteractiveTrackSlot(defs.get(i).getKey(), TimelineTrackMeta.ROW_ANIM_FEATURES_START + i));
			}
		}
		slots.add(new InteractiveTrackSlot(Timeline.TRACK_ID_ANIMATION_BLOCK, TimelineTrackMeta.ROW_ANIM_BLOCK));
		int autoRow = CreatorTimelineProjection.isEnabled()
			? TimelineTrackMeta.ROW_ANIM_BLOCK
			: TimelineTrackMeta.ROW_ANIM_AUTO;
		slots.add(new InteractiveTrackSlot(Timeline.TRACK_ID_ANIMATION_AUTO, autoRow));
		if (dynamicAnimationTracks != null) {
			for (int i = 0; i < dynamicAnimationTracks.size() && i < TimelineTrackMeta.MAX_DYNAMIC_ANIMATION_ROWS; i++) {
				slots.add(new InteractiveTrackSlot(
					dynamicAnimationTracks.get(i).getKey(),
					TimelineTrackMeta.ROW_DYNAMIC_ANIM_START + i));
			}
		}
		if (timeline != null) {
			List<TrackDefinition> buildDefs = TrackRegistry.buildBuildLayerTracks(timeline);
			for (int i = 0; i < buildDefs.size() && i < TimelineTrackMeta.MAX_BUILD_LAYER_ROWS; i++) {
				slots.add(new InteractiveTrackSlot(
					buildDefs.get(i).getKey(),
					TimelineTrackMeta.ROW_BUILD_LAYER_START + i));
			}
		}
		slots.add(new InteractiveTrackSlot(Timeline.TRACK_ID_CAMERA, TimelineTrackMeta.ROW_CAMERA));
		slots.add(new InteractiveTrackSlot(Timeline.TRACK_ID_GLOBAL, TimelineTrackMeta.ROW_GLOBAL_EVENT));
		return slots;
	}

	public static int logicalRowForTrackId(Timeline timeline, String trackId) {
		return logicalRowForTrackId(timeline, trackId,
			TimelineTrackRowBindings.buildDynamicAnimationTrackDefinitions(timeline));
	}

	public static int logicalRowForTrackId(
		Timeline timeline,
		String trackId,
		List<TrackDefinition> dynamicAnimationTracks
	) {
		if (trackId == null || trackId.isBlank()) return -1;
		for (InteractiveTrackSlot slot : build(timeline, dynamicAnimationTracks)) {
			if (trackId.equals(slot.trackId())) {
				return slot.rowIndex();
			}
		}
		return -1;
	}

	public static boolean isTrackLocked(
		Timeline timeline,
		TimelineTrackListState trackListState,
		String trackId
	) {
		if (trackListState == null || trackId == null || trackId.isBlank()) return false;
		Track doc = timeline != null ? timeline.getTrack(trackId) : null;
		if (doc != null && com.beatblock.timeline.DynamicAnimationTrackSupport.isDynamicAnimationTrack(doc)) {
			return doc.isLocked();
		}
		int logicalRow = logicalRowForTrackId(timeline, trackId);
		if (logicalRow < 0) return false;
		return trackListState.isLocked(logicalRow);
	}
}
