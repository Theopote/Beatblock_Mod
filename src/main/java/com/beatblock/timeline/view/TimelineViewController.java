package com.beatblock.timeline.view;

import com.beatblock.creator.timeline.CreatorTimelineProjection;
import com.beatblock.timeline.Timeline;
import com.beatblock.timeline.editor.TimelineViewState;
import com.beatblock.timeline.layer.BuildLayerTrackSupport;
import com.beatblock.timeline.rendering.TimelineContentRowOrder;
import com.beatblock.timeline.rendering.TimelineFrameTrackSnapshot;
import com.beatblock.timeline.rendering.TimelineLayout;
import com.beatblock.timeline.rendering.TimelineRenderer;
import com.beatblock.timeline.rendering.TimelineToolbarState;
import com.beatblock.timeline.rendering.TimelineTrackListState;
import com.beatblock.timeline.rendering.TimelineUiStateStore;
import com.beatblock.timeline.rendering.TrackDefinition;
import com.beatblock.timeline.rendering.visible.TimelineVisibleRowBuilder;
import com.beatblock.timeline.rendering.visible.TimelineVisibleRowModel;

import java.util.List;

/**
 * 时间线视图域：拥有缩放/滚动、轨道显示状态、帧布局和只读轨道快照。
 */
public final class TimelineViewController {

	private final Timeline timeline;
	private final TimelineViewState viewState;
	private final TimelineToolbarState toolbarState = new TimelineToolbarState();
	private final TimelineTrackListState trackListState = new TimelineTrackListState();
	private final TimelineUiStateStore uiStateStore = new TimelineUiStateStore();
	private final TimelineLayout frameLayout = new TimelineLayout();
	private TimelineFrameTrackSnapshot frameTrackSnapshot = TimelineFrameTrackSnapshot.empty();
	private TimelineVisibleRowModel frameVisibleRowModel = TimelineVisibleRowModel.empty();
	private boolean frameLayoutPrepared;
	private boolean trackAreaContextAttached;
	private float dividerScreenX;
	private float dividerTopScreenY;
	private float dividerContentBottomScreenY;

	public TimelineViewController(Timeline timeline, TimelineViewState viewState) {
		this.timeline = timeline;
		this.viewState = viewState;
		uiStateStore.loadTrackListState(timeline, trackListState);
		CreatorTimelineProjection.applyCreatorDefaults(trackListState);
	}

	public TimelineViewState viewState() { return viewState; }
	public TimelineToolbarState toolbarState() { return toolbarState; }
	public TimelineTrackListState trackListState() { return trackListState; }
	public TimelineFrameTrackSnapshot frameTrackSnapshot() { return frameTrackSnapshot; }
	public TimelineVisibleRowModel frameVisibleRowModel() { return frameVisibleRowModel; }
	public float dividerScreenX() { return dividerScreenX; }
	public float dividerTopScreenY() { return dividerTopScreenY; }
	public float dividerContentBottomScreenY() { return dividerContentBottomScreenY; }

	public void beginFrame(TimelineRenderer renderer) {
		frameLayout.beginFrame(trackListState.getTrackHeaderWidth());
		frameLayoutPrepared = true;
		trackAreaContextAttached = false;
		renderer.prepareFrame(timeline);
		frameTrackSnapshot = TimelineFrameTrackSnapshot.build(timeline, frameTrackSnapshot);
	}

	public TimelineLayout frameLayout(TimelineRenderer renderer) {
		if (!frameLayoutPrepared) beginFrame(renderer);
		return frameLayout;
	}

	public TimelineLayout trackAreaLayout(TimelineRenderer renderer) {
		TimelineLayout layout = frameLayout(renderer);
		if (!trackAreaContextAttached) {
			attachTrackAreaContext(layout);
			trackAreaContextAttached = true;
		}
		return layout;
	}

	public void updateRulerDivider(TimelineLayout layout) {
		dividerScreenX = layout.contentLeft;
		dividerTopScreenY = layout.rulerTop;
	}

	public void updateTrackAreaDivider(TimelineLayout layout) {
		dividerScreenX = layout.contentLeft;
		dividerContentBottomScreenY = layout.contentTop + layout.contentHeight;
	}

	public void finishTrackAreaFrame() {
		syncBuildLayerTrackNamesFromUi();
		uiStateStore.syncAndFlush(timeline, trackListState);
	}

	private void attachTrackAreaContext(TimelineLayout layout) {
		List<TrackDefinition> audioDefs = frameTrackSnapshot.audioSubTracks();
		List<TrackDefinition> controlDefs = frameTrackSnapshot.animationSubTracks();
		List<TrackDefinition> buildLayerDefs = frameTrackSnapshot.buildLayerTracks();
		List<TrackDefinition> dynamicAnimDefs = frameTrackSnapshot.dynamicAnimationTracks();
		layout.setActiveAudioSubRowCount(audioDefs.size());
		layout.setActiveAnimationSubRowCount(controlDefs.size());
		layout.setActiveDynamicAnimationRowCount(dynamicAnimDefs.size());
		layout.setActiveBuildLayerRowCount(buildLayerDefs.size());
		if (CreatorTimelineProjection.isEnabled()) {
			layout.setCustomRowOrder(CreatorTimelineProjection.buildRowOrder(audioDefs, controlDefs, buildLayerDefs));
			layout.setCustomRowParents(CreatorTimelineProjection.buildRowParents(audioDefs, controlDefs));
		} else {
			layout.setCustomRowOrder(TimelineContentRowOrder.buildFeaturePairedRowOrder(
				audioDefs, controlDefs, dynamicAnimDefs, buildLayerDefs));
			layout.setCustomRowParents(TimelineContentRowOrder.buildCustomRowParents(audioDefs, controlDefs));
		}
		frameVisibleRowModel = TimelineVisibleRowBuilder.build(
			timeline, trackListState, audioDefs, controlDefs, dynamicAnimDefs, buildLayerDefs);
		layout.attachTrackAreaFromVisibleRowModel(frameVisibleRowModel);
	}

	private void syncBuildLayerTrackNamesFromUi() {
		var tracks = BuildLayerTrackSupport.listTracks(timeline);
		for (int i = 0; i < tracks.size(); i++) {
			String custom = trackListState.getCustomNameOrNull(BuildLayerTrackSupport.rowForSlot(i));
			if (custom != null) tracks.get(i).setName(custom);
		}
	}
}
