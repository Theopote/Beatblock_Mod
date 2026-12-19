package com.beatblock.timeline.rendering;

import com.beatblock.BeatBlock;
import com.beatblock.runtime.BeatBlockContext;
import com.beatblock.audio.AudioPathPolicy;
import com.beatblock.audio.StemMixer;
import com.beatblock.audio.assets.AudioAsset;
import com.beatblock.timeline.*;
import com.beatblock.timeline.rendering.visible.TimelineVisibleRow;
import com.beatblock.timeline.DynamicAnimationTrackSupport;
import com.beatblock.timeline.rendering.visible.TimelineVerticalCull;
import com.beatblock.timeline.rendering.visible.TimelineVisibleRowKind;
import com.beatblock.timeline.rendering.visible.TimelineVisibleRowModel;
import com.beatblock.timeline.rendering.visible.VisibleRowRange;
import com.beatblock.timeline.generation.AnimationDropTargetResolver;
import com.beatblock.timeline.editor.SelectionBox;
import com.beatblock.timeline.editor.InteractionState;
import com.beatblock.timeline.layer.BuildLayerDragDropHandler;
import com.beatblock.timeline.editor.SelectionState;
import com.beatblock.timeline.editor.TimelineClock;
import com.beatblock.timeline.editor.TimelineViewState;
import com.beatblock.ui.i18n.BBTexts;
import imgui.ImGui;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.nio.file.Path;
import java.util.function.Supplier;
import org.jspecify.annotations.Nullable;

/**
 * 时间线渲染入口：按 4 区域绘制（1.时间尺 2.轨道名 3.网格 4.内容/事件/播放头/框选）。
 */
public final class TimelineRenderer implements TimelineAudioDropHost {
	private static final Logger LOGGER = LoggerFactory.getLogger(TimelineRenderer.class);

	public static final int PLAYHEAD_COLOR = 0xFF_FF_66_66;
	private static final int SELECTED_BORDER_COLOR = 0xFF_FF_FF_00;
	private static final int ALIGNMENT_GUIDE_COLOR = 0xAA_FF_CC_44;
	/** 轨道槽交替背景（深色），使轨道行更明显 */
	private static final int ROW_BG_EVEN = 0xFF_28_28_2A;
	private static final int ROW_BG_ODD = 0xFF_1E_1E_20;
	/** 组头行专用背景与分段分隔线（增强三段式结构可读性） */
	private static final int GROUP_ROW_BG = 0xFF_2E_2B_33;
	private static final int GROUP_SEPARATOR_COLOR = 0x99_6E_7D_96;
	private static final int ANIMATION_CLIP_DEFAULT_COLOR = 0xFF_FF_CC_66;
	/** 左侧轨道列表与右侧内容区的竖线分隔（ABGR，供面板贯通绘制） */
	public static final int TIMELINE_DIVIDER_COLOR = 0x66_88_88_88;

	private final GridRenderer gridRenderer = new GridRenderer();
	private final TrackRenderer trackRenderer = new TrackRenderer();
	private final EventRenderer eventRenderer = new EventRenderer();
	private final WaveformRenderer waveformRenderer = new WaveformRenderer();
	private final TimelineDenseFeatureApplier denseFeatureApplier = new TimelineDenseFeatureApplier();
	private final TimelineRowContentRenderer rowContentRenderer =
		new TimelineRowContentRenderer(eventRenderer, waveformRenderer);
	private final TimelinePairedFeatureLaneSync pairedFeatureLaneSync = new TimelinePairedFeatureLaneSync();

	/** 当前帧音频组是否有拖拽悬停高亮（任意 row 0~4 悬停且有 audio payload 时置 true） */
	private boolean audioGroupDropHighlight;
	/** 当前帧建造图层拖放悬停的行索引，-1 表示无。 */
	private int buildLayerDropHighlightRow = -1;
	/** 已注册静音回调的 TrackListState 对象（避免重复注册）。 */
	private TimelineTrackListState registeredMuteListenerFor;
	/** 静音回调读取的最新轨快照（与本帧 render 一致）。 */
	private TimelineFrameTrackSnapshot muteListenerSnapshot = TimelineFrameTrackSnapshot.empty();
	private final Supplier<BeatBlockContext> contextSource;
	private final VisibleRowRange visibleRowRange = new VisibleRowRange();
	private float trackClipTopScreenY;
	private float trackClipBottomScreenY;
	private long lastRowRangeComputeNs;
	private @Nullable Timeline cachedEventCountTimeline;
	private int cachedTimelineEventCount = -1;
	private int eventCountFramesUntilRefresh;

	public TimelineRenderer() {
		this(BeatBlock::getContext);
	}

	TimelineRenderer(Supplier<BeatBlockContext> contextSource) {
		this.contextSource = contextSource != null ? contextSource : BeatBlock::getContext;
	}

	private BeatBlockContext ctx() {
		return contextSource.get();
	}

	/**
	 * 帧前业务副作用（特征回填、分析自动应用）。必须在 {@link #renderTrackArea} 之前、
	 * 且在布局使用的轨快照构建之前调用，避免渲染路径改写 Timeline。
	 */
	public void prepareFrame(@Nullable Timeline timeline) {
		eventRenderer.syncCameraKeyframeCache(timeline);
		if (timeline == null) {
			return;
		}
		denseFeatureApplier.applyPendingUpdates(ctx(), timeline);
		denseFeatureApplier.tryAutoApplyAnalyzedBeatmap(this, timeline);
	}

	public int cameraKeyframeCacheSize() {
		return eventRenderer.cameraKeyframeCacheSize();
	}

	public List<TimelineEvent> cachedCameraKeyframes(Clip clip) {
		return eventRenderer.cachedCameraKeyframes(clip);
	}

	/**
	 * 固定区域：只绘制时间刻度行（左侧「时间」标签 + 标尺），分界线与轨道区对齐，并占位。
	 *
	 * @param bpm 来自 Timeline.getBpm()；传 0 表示无 BPM 信息
	 */
	public void renderRulerRow(TimelineLayout layout, TimelineViewState viewState, double bpm, TimelineToolbarState toolbarState, Timeline timeline) {
		if (viewState == null || layout == null) return;
		ImGui.setCursorScreenPos(layout.trackHeaderLeft + 4f, layout.rulerTop + 4f);
		ImGui.textDisabled(BBTexts.get("beatblock.timeline.time_label"));
		gridRenderer.renderRuler(layout.startY, viewState, layout, bpm, toolbarState, timeline);
		drawDivider(layout, layout.rulerTop, layout.rulerTop + layout.rulerHeight);
		// 竖向分割线在 TimelinePanel 中自标尺顶贯通画到子窗口底，避免与滚动区重复/断层
		ImGui.setCursorPosY(layout.startY + TimelineLayout.RULER_HEIGHT);
	}

	/** 可滚动区域：轨道区（左侧轨道列表 + 竖线分隔 + 网格 + 一行一行轨道 + 播放头 + 框选）。 */
	public void renderTrackArea(
		Timeline timeline,
		TimelineViewState viewState,
		SelectionState selectionState,
		TimelineClock clock,
		SelectionBox selectionBox,
		InteractionState interactionState,
		TimelineTrackListState trackListState,
		TimelineLayout layout,
		TimelineToolbarState toolbarState
	) {
		renderTrackArea(
			timeline, viewState, selectionState, clock, selectionBox, interactionState,
			trackListState, layout, toolbarState, null);
	}

	/**
	 * @param trackSnapshot 本帧轨模型；null 时在内部构建（兼容旧调用）
	 */
	public void renderTrackArea(
		Timeline timeline,
		TimelineViewState viewState,
		SelectionState selectionState,
		TimelineClock clock,
		SelectionBox selectionBox,
		InteractionState interactionState,
		TimelineTrackListState trackListState,
		TimelineLayout layout,
		TimelineToolbarState toolbarState,
		@Nullable TimelineFrameTrackSnapshot trackSnapshot
	) {
		if (timeline == null || viewState == null || layout == null) return;

		TimelineFrameTrackSnapshot snapshot = trackSnapshot != null
			? trackSnapshot
			: TimelineFrameTrackSnapshot.build(timeline, null);
		muteListenerSnapshot = snapshot;
		List<TrackDefinition> audioSubTracks = snapshot.audioSubTracks();
		List<TrackDefinition> animationSubTracks = snapshot.animationSubTracks();
		List<TrackDefinition> buildLayerTracks = snapshot.buildLayerTracks();
		List<TrackDefinition> dynamicAnimationTracks = snapshot.dynamicAnimationTracks();

		// 首次（或 trackListState 更换后）注册静音/独奏变更回调
		if (registeredMuteListenerFor != trackListState) {
			registeredMuteListenerFor = trackListState;
			trackListState.setMuteChangeListener(() ->
				TimelineStemMuteSync.syncStemMuteState(ctx(), trackListState, muteListenerSnapshot.audioSubTracks()));
		}

		// 布局行数应由 Editor 在 attach 时用同一 snapshot 设好；此处兜底对齐
		layout.setActiveAudioSubRowCount(audioSubTracks.size());
		layout.setActiveAnimationSubRowCount(animationSubTracks.size());
		layout.setActiveDynamicAnimationRowCount(dynamicAnimationTracks.size());
		layout.setActiveBuildLayerRowCount(buildLayerTracks.size());
		if (trackListState != null) {
			trackListState.beginDocumentFrame(timeline, dynamicAnimationTracks);
		}
		pairedFeatureLaneSync.sync(trackListState, audioSubTracks, animationSubTracks);
		if (trackListState != null) {
			TimelineStemMuteSync.syncPrimaryPlayerMuteState(ctx(), trackListState, audioSubTracks);
		}
		if (trackListState != null && ctx().stemMixer() != null && Objects.requireNonNull(ctx().stemMixer()).hasStems()) {
			TimelineStemMuteSync.syncStemMuteState(ctx(), trackListState, audioSubTracks);
		}

		// 预留轨道区总高度，使子窗口滚动范围正确
		ImGui.dummy(0, layout.contentHeight);

		boolean sampleFrame = TimelinePerfSampler.isEnabled();
		sampleTrackChildClip();
		long rangeStart = sampleFrame ? System.nanoTime() : 0L;
		TimelineVerticalCull.fill(
			layout.visibleRowModel().layout(),
			visibleRowRange,
			layout.contentTop,
			trackClipTopScreenY,
			trackClipBottomScreenY);
		lastRowRangeComputeNs = rangeStart != 0L ? System.nanoTime() - rangeStart : 0L;

		if (interactionState != null && interactionState.isImpactMarkerPreviewActive()) {
			EventRenderer.setImpactMarkerPreview(
				interactionState.getImpactMarkerPreviewEventId(),
				interactionState.getImpactMarkerPreviewSeconds());
		} else {
			EventRenderer.clearImpactMarkerPreview();
		}

		// 轨道槽交替背景（仅视口附近的行），轨道与轨道之间靠 ROW_GAP 留白
		float x0 = layout.trackHeaderLeft;
		float x1 = layout.contentLeft + layout.contentWidth;
		TimelineVisibleRowModel visibleRows = layout.visibleRowModel();
		if (visibleRows.visibleRowCount() > 0) {
			for (int vis = visibleRowRange.firstInclusive; vis < visibleRowRange.lastExclusive; vis++) {
				float rowScreenY = layout.getVisibleRowScreenY(vis);
				float rowH = layout.getVisibleRowHeight(vis);
				TimelineVisibleRow row = visibleRows.rowsInOrder().get(visibleRows.layout().logicalIndexForVisible(vis));
				int bg = row.kind() == TimelineVisibleRowKind.GROUP_HEADER
					? GROUP_ROW_BG
					: ((vis % 2 == 0) ? ROW_BG_EVEN : ROW_BG_ODD);
				ImGui.getWindowDrawList().addRectFilled(x0, rowScreenY, x1, rowScreenY + rowH, bg);
			}
		} else {
			for (int i = 0; i < TimelineLayout.CONTENT_ROW_COUNT; i++) {
				if (!layout.isRowVisible(i)) continue;
				float rowScreenY = layout.getRowScreenY(i);
				float rowH = layout.getRowHeight(i);
				if (!TimelineVerticalCull.screenBandIntersects(
					rowScreenY, rowH, trackClipTopScreenY, trackClipBottomScreenY, TimelineLayout.ROW_STRIDE)) {
					continue;
				}
				int bg = TimelineTrackMeta.isGroupRow(i) ? GROUP_ROW_BG : ((layout.getVisibleIndex(i) % 2 == 0) ? ROW_BG_EVEN : ROW_BG_ODD);
				ImGui.getWindowDrawList().addRectFilled(x0, rowScreenY, x1, rowScreenY + rowH, bg);
			}
		}
		drawGroupSectionSeparators(layout, x0, x1);

		ChoreographySectionBandRenderer.renderContentBackground(timeline, viewState, layout);
		ChoreographyMusicalStructureRenderer.renderPhraseContentBackground(timeline, viewState, layout);
		ChoreographyMusicalStructureRenderer.renderBarGrid(timeline, viewState, layout);

		// 网格竖线（仅时间轴方向，不画行间线）
		gridRenderer.render(viewState, layout, layout.contentHeight);
		TimelineRowHoverHighlighter.drawRowHoverHighlight(layout);

		// 每帧重置拖放高亮标记
		audioGroupDropHighlight = false;
		buildLayerDropHighlightRow = -1;

		Map<String, Integer> dynamicCustomColors = buildDynamicCustomColorIndex(dynamicAnimationTracks);

		// 轨道名 + 内容区（可见行模型驱动，EE.2.2）。纵向裁剪只跳过提交，不改文档或播放状态。
		int drawnRows = 0;
		int modelRows = 0;
		if (visibleRows.visibleRowCount() > 0) {
			modelRows = visibleRows.visibleRowCount();
			for (int vis = visibleRowRange.firstInclusive; vis < visibleRowRange.lastExclusive; vis++) {
				int logical = visibleRows.layout().logicalIndexForVisible(vis);
				TimelineVisibleRow row = visibleRows.rowsInOrder().get(logical);
				int i = row.legacyRowIndex();
				float rowY = layout.getVisibleRowCursorY(vis);
				float rowHeight = row.rowHeightPx();
				boolean canControlPlayback = i >= 0
					&& (TimelineStemMuteSync.isPlayableAudioControlRow(i, audioSubTracks)
						|| isActiveDynamicAnimationRow(i, dynamicAnimationTracks));
				if (i < 0 && row.trackId() != null
					&& DynamicAnimationTrackSupport.isDynamicAnimationTrackId(row.trackId())) {
					canControlPlayback = true;
				}
				long headerStart = sampleFrame ? System.nanoTime() : 0L;
				trackRenderer.drawVisibleRowHeader(rowY, rowHeight, row, trackListState,
					layout.trackHeaderLeft, layout.trackHeaderWidth, canControlPlayback, timeline, clock);
				if (headerStart != 0L) {
					TimelinePerfSampler.recordHeaderRender(System.nanoTime() - headerStart);
				}
				drawnRows++;
				long contentStart = sampleFrame ? System.nanoTime() : 0L;
				if (row.trackId() != null && DynamicAnimationTrackSupport.isDynamicAnimationTrackId(row.trackId())) {
					float rowScreenY = layout.getVisibleRowScreenY(vis);
					Integer customColor = dynamicCustomColors.get(row.trackId());
					int color = customColor != null ? customColor : ANIMATION_CLIP_DEFAULT_COLOR;
					rowContentRenderer.renderDynamicAnimationTrackLane(
						this,
						row.trackId(),
						row.rowId(),
						i,
						rowY,
						rowHeight,
						rowScreenY,
						timeline,
						viewState,
						selectionState,
						layout,
						trackListState,
						toolbarState,
						interactionState,
						color);
				} else if (i >= 0) {
					rowContentRenderer.drawRowContent(
						this, i, rowY, timeline, viewState, selectionState, layout, trackListState,
						toolbarState, interactionState,
						audioSubTracks, animationSubTracks, buildLayerTracks, dynamicAnimationTracks);
				}
				if (contentStart != 0L) {
					TimelinePerfSampler.recordContentRender(System.nanoTime() - contentStart);
				}
			}
		} else {
			for (int i = 0; i < TimelineLayout.CONTENT_ROW_COUNT; i++) {
				if (!layout.isRowVisible(i)) continue;
				modelRows++;
				float rowY = layout.getRowCursorY(i);
				float rowHeight = layout.getRowHeight(i);
				float rowScreenY = layout.getRowScreenY(i);
				if (!TimelineVerticalCull.screenBandIntersects(
					rowScreenY, rowHeight, trackClipTopScreenY, trackClipBottomScreenY, TimelineLayout.ROW_STRIDE)) {
					continue;
				}
				boolean isGroup = TimelineTrackMeta.isGroupRow(i);
				String displayName = TimelineRowLabelResolver.resolveDisplayName(
					i, trackListState, audioSubTracks, animationSubTracks, buildLayerTracks, dynamicAnimationTracks);
				boolean canControlPlayback = TimelineStemMuteSync.isPlayableAudioControlRow(i, audioSubTracks)
					|| isActiveDynamicAnimationRow(i, dynamicAnimationTracks);
				String rowTypeLabel = TimelineRowLabelResolver.resolveTypeLabel(
					i, audioSubTracks, animationSubTracks, buildLayerTracks, dynamicAnimationTracks);
				long headerStart = sampleFrame ? System.nanoTime() : 0L;
				trackRenderer.drawTrackLabel(rowY, rowHeight, i, displayName, isGroup, trackListState,
					layout.trackHeaderLeft, layout.trackHeaderWidth, canControlPlayback, rowTypeLabel,
					timeline, clock);
				if (headerStart != 0L) {
					TimelinePerfSampler.recordHeaderRender(System.nanoTime() - headerStart);
				}
				drawnRows++;
				long contentStart = sampleFrame ? System.nanoTime() : 0L;
				rowContentRenderer.drawRowContent(
					this, i, rowY, timeline, viewState, selectionState, layout, trackListState,
					toolbarState, interactionState,
					audioSubTracks, animationSubTracks, buildLayerTracks, dynamicAnimationTracks);
				if (contentStart != 0L) {
					TimelinePerfSampler.recordContentRender(System.nanoTime() - contentStart);
				}
			}
		}
		if (sampleFrame) {
			int candidateRows = visibleRows.visibleRowCount() > 0
				? visibleRowRange.candidateCount()
				: drawnRows;
			int culledRows = Math.max(0, modelRows - drawnRows);
			TimelinePerfSampler.recordCullCounts(
				visibleRows.logicalRowCount() > 0 ? visibleRows.logicalRowCount() : modelRows,
				modelRows,
				candidateRows,
				culledRows,
				drawnRows,
				lastRowRangeComputeNs);
			TimelinePerfSampler.setTotalEvents(cachedEventCount(timeline));
		}

		// 建造图层拖放：Director 风格整画布 invisibleButton（置于所有轨道绘制之后）
		buildLayerDropHighlightRow = BuildLayerDragDropHandler.handleCanvasDragDropTarget(
			this,
			timeline,
			layout,
			viewState,
			toolbarState,
			interactionState,
			selectionState,
			trackListState,
			buildLayerTracks
		);

		// 音频组拖放高亮（在所有行内容绘制后叠加边框）
		TimelineAudioGroupDropHighlight.drawIfActive(layout, audioGroupDropHighlight);
		TimelineBuildLayerDropHighlight.drawIfActive(layout, buildLayerDropHighlightRow);
		audioGroupDropHighlight = false;
		buildLayerDropHighlightRow = -1;

		// 分割线：位于轨道背景/内容之上，但低于对齐辅助线与框选。
		drawDivider(layout, layout.contentTop, layout.contentTop + layout.contentHeight);

		drawAlignmentGuides(viewState, layout, interactionState);

		// 框选矩形
		if (selectionBox != null && selectionBox.isActive()) {
			ImGui.getWindowDrawList().addRect(selectionBox.getMinX(), selectionBox.getMinY(), selectionBox.getMaxX(), selectionBox.getMaxY(), SELECTED_BORDER_COLOR, 0f, 0, 1.5f);
		}

		// 播放头须在轨道内容最上层；子窗口 draw list 会盖住父窗口 overlay，故在轨道区末尾绘制。
		if (clock != null) {
			drawPlayheadLine(
				layout,
				viewState,
				clock.getCurrentTimeSeconds(),
				layout.contentTop,
				layout.contentTop + layout.contentHeight
			);
		}
	}

	private void sampleTrackChildClip() {
		float originY = ImGui.getWindowPosY();
		trackClipTopScreenY = originY + ImGui.getWindowContentRegionMin().y;
		trackClipBottomScreenY = originY + ImGui.getWindowContentRegionMax().y;
	}

	private int cachedEventCount(@Nullable Timeline timeline) {
		if (timeline == null) {
			cachedEventCountTimeline = null;
			cachedTimelineEventCount = 0;
			return 0;
		}
		if (timeline != cachedEventCountTimeline || cachedTimelineEventCount < 0 || eventCountFramesUntilRefresh <= 0) {
			cachedEventCountTimeline = timeline;
			cachedTimelineEventCount = countTimelineEvents(timeline);
			eventCountFramesUntilRefresh = 30;
		} else {
			eventCountFramesUntilRefresh--;
		}
		return cachedTimelineEventCount;
	}

	static int countTimelineEvents(@Nullable Timeline timeline) {
		if (timeline == null) {
			return 0;
		}
		int total = 0;
		for (Track track : timeline.getTracks()) {
			for (Clip clip : track.getClips()) {
				if (clip != null && clip.getEvents() != null) {
					total += clip.getEvents().size();
				}
			}
		}
		return total;
	}

	/** 在指定屏幕 Y 范围内绘制播放头竖线；超出可见时间范围时不绘制。 */
	public static void drawPlayheadLine(
		TimelineLayout layout,
		TimelineViewState viewState,
		double currentTimeSeconds,
		float y0,
		float y1
	) {
		if (layout == null || viewState == null || y1 <= y0) return;
		float playheadX = layout.contentLeft + viewState.timeToScreen(currentTimeSeconds);
		if (playheadX < layout.contentLeft - 2 || playheadX > layout.contentLeft + layout.contentWidth + 2) {
			return;
		}
		ImGui.getWindowDrawList().addLine(playheadX, y0, playheadX, y1, PLAYHEAD_COLOR, 2f);
	}

	private void drawDivider(TimelineLayout layout, float y0, float y1) {
		if (layout == null || y1 <= y0) return;
		ImGui.getWindowDrawList().addLine(layout.contentLeft, y0, layout.contentLeft, y1, TIMELINE_DIVIDER_COLOR, 1f);
	}

	private void drawGroupSectionSeparators(TimelineLayout layout, float x0, float x1) {
		if (layout == null) return;
		TimelineVisibleRowModel rows = layout.visibleRowModel();
		if (rows.visibleRowCount() > 0) {
			int firstGroupVis = firstGroupHeaderIndex(rows);
			for (int vis = visibleRowRange.firstInclusive; vis < visibleRowRange.lastExclusive; vis++) {
				TimelineVisibleRow row = rows.rowsInOrder().get(rows.layout().logicalIndexForVisible(vis));
				if (row.kind() != TimelineVisibleRowKind.GROUP_HEADER) {
					continue;
				}
				if (firstGroupVis < 0 || vis == firstGroupVis) {
					continue;
				}
				float y = layout.getVisibleRowScreenY(vis) - Math.max(1f, TimelineLayout.ROW_GAP * 0.5f);
				ImGui.getWindowDrawList().addLine(x0, y, x1, y, GROUP_SEPARATOR_COLOR, 1.2f);
			}
			return;
		}
		int[] groupRows = {
			TimelineTrackMeta.ROW_AUDIO_GROUP,
			TimelineTrackMeta.ROW_ANIMATION_GROUP,
			TimelineTrackMeta.ROW_ACTION_GROUP
		};
		for (int idx = 1; idx < groupRows.length; idx++) {
			int row = groupRows[idx];
			if (!layout.isRowVisible(row)) continue;
			float rowScreenY = layout.getRowScreenY(row);
			if (!TimelineVerticalCull.screenBandIntersects(
				rowScreenY, layout.getRowHeight(row), trackClipTopScreenY, trackClipBottomScreenY, TimelineLayout.ROW_STRIDE)) {
				continue;
			}
			float y = rowScreenY - Math.max(1f, TimelineLayout.ROW_GAP * 0.5f);
			ImGui.getWindowDrawList().addLine(x0, y, x1, y, GROUP_SEPARATOR_COLOR, 1.2f);
		}
	}

	private static int firstGroupHeaderIndex(TimelineVisibleRowModel rows) {
		List<TimelineVisibleRow> ordered = rows.rowsInOrder();
		for (int vis = 0; vis < rows.visibleRowCount(); vis++) {
			TimelineVisibleRow row = ordered.get(rows.layout().logicalIndexForVisible(vis));
			if (row.kind() == TimelineVisibleRowKind.GROUP_HEADER) {
				return vis;
			}
		}
		return -1;
	}

	private void drawAlignmentGuides(TimelineViewState viewState, TimelineLayout layout, InteractionState interactionState) {
		if (viewState == null || layout == null || interactionState == null) return;
		double[] guides = interactionState.getAlignmentGuideTimes();
		if (guides.length == 0) return;

		float y0 = layout.contentTop;
		float y1 = layout.contentTop + layout.contentHeight;
		float xLeft = layout.contentLeft;
		float xRight = layout.contentLeft + layout.contentWidth;
		for (double t : guides) {
			float x = xLeft + viewState.timeToScreen(t);
			if (x < xLeft - 1 || x > xRight + 1) continue;
			ImGui.getWindowDrawList().addLine(x, y0, x, y1, ALIGNMENT_GUIDE_COLOR, 1.5f);
		}
	}

	@Override
	public BeatBlockContext context() {
		return ctx();
	}

	@Override
	public void setAudioGroupDropHighlight(boolean highlight) {
		audioGroupDropHighlight = highlight;
	}

	@Override
	public void setBuildLayerDropHighlightRow(int rowIndex) {
		buildLayerDropHighlightRow = rowIndex;
	}

	@Override
	public void resetBeatmapAutoApplySignature() {
		denseFeatureApplier.clearPendingForProjectSwitch();
	}

	public void invalidateDenseAnalysisForAsset(@Nullable String assetId) {
		denseFeatureApplier.invalidateAsset(assetId);
	}

	@Override
	public void requestDenseFeatureEnrichment(Timeline timeline, AudioAsset asset) {
		denseFeatureApplier.requestEnrichment(ctx(), timeline, asset);
	}

	@Override
	public void bindStemAudioIfDemucs(com.beatblock.audio.beatmap.Beatmap beatmap) {
		bindStemAudioIfDemucsInternal(beatmap);
	}

	@Override
	public String resolveDefaultTargetObjectId() {
		return AnimationDropTargetResolver.soleRegisteredTargetOrEmpty(resolveRegisteredStageObjectIds());
	}

	@Override
	public List<String> resolvePreferredStageObjectIds() {
		// Layer panel selection → RuntimeStageObject ids (Animation Library drop preferred targets)
		var layers = ctx().buildLayerManager();
		if (layers == null) {
			return List.of();
		}
		return layers.getSelectedStageObjectIds();
	}

	@Override
	public List<String> resolveRegisteredStageObjectIds() {
		if (ctx().blockAnimationEngine() == null) {
			return List.of();
		}
		var sys = Objects.requireNonNull(ctx().blockAnimationEngine()).getStageObjectSystem();
		List<String> ids = new ArrayList<>();
		for (var obj : sys.getAll()) {
			if (obj != null && obj.getId() != null && !obj.getId().isBlank()) {
				ids.add(obj.getId());
			}
		}
		return ids;
	}

	@Override
	public void syncClockDuration() {
		if (ctx().timelineEditor() != null) {
			Objects.requireNonNull(ctx().timelineEditor()).syncClockDuration();
		}
	}

	/** 释放后台 dense 特征分析线程。 */
	public void shutdown() {
		releaseCameraKeyframeCache();
		denseFeatureApplier.shutdown();
	}

	public void releaseCameraKeyframeCache() {
		eventRenderer.releaseCameraKeyframeCache();
	}

	/**
	 * 若 beatmap 为 Demucs 茎分离模式，将各茎 WAV 加载进 ，
	 * 若非 Demucs 模式则清空 stemMixer。
	 */
	private void bindStemAudioIfDemucsInternal(com.beatblock.audio.beatmap.Beatmap beatmap) {
		if (ctx().stemMixer() == null) return;
		StemMixer mixer = Objects.requireNonNull(ctx().stemMixer());
		if (beatmap == null || !beatmap.meta.hasStemSeparation()) {
			mixer.clearStems();
			return;
		}
		if (beatmap.beatmapFilePath == null || beatmap.meta.stems() == null) return;

		Path beatmapDir = beatmap.beatmapFilePath.getParent();
		if (beatmapDir == null) return;

		// Validate every path before any mixer state is destroyed. Real-path checks
		// reject escaping symlinks/junctions as well as lexical ../ traversal.
		Map<String, Path> resolvedStems = new LinkedHashMap<>();
		for (Map.Entry<String, String> entry : beatmap.meta.stems().entrySet()) {
			String stemKey = entry.getKey();
			String relativePath = entry.getValue();
			if (stemKey == null || relativePath == null || relativePath.isBlank()) {
				LOGGER.warn("BeatBlock TimelineRenderer: invalid stem metadata key={} path={}", stemKey, relativePath);
				return;
			}
			try {
				resolvedStems.put(stemKey, AudioPathPolicy.resolveStem(relativePath, beatmapDir));
			} catch (Exception ex) {
				LOGGER.warn("BeatBlock TimelineRenderer: refused stem key={} path={} reason={}",
					stemKey, relativePath, ex.getMessage());
				return;
			}
		}

		mixer.loadStemsAsync(resolvedStems, beatmapDir, loaded -> {
			if (!loaded) {
				LOGGER.warn("BeatBlock TimelineRenderer: stem metadata present but no stems were replaced");
				return;
			}
			LOGGER.info("BeatBlock TimelineRenderer: StemMixer loaded {} stems", resolvedStems.size());
			var musicPlayer = ctx().musicPlayer();
			if (musicPlayer != null) {
				double syncTime = musicPlayer.getCurrentTimeSeconds();
				if (musicPlayer.isPlaying()) musicPlayer.pause();
				mixer.setCurrentTimeSeconds(syncTime);
			}
		});
	}

	/** EE-217: O(1) track color lookup while rendering visible dynamic rows. */
	private static Map<String, Integer> buildDynamicCustomColorIndex(List<TrackDefinition> dynamicAnimationTracks) {
		Map<String, Integer> map = new LinkedHashMap<>();
		if (dynamicAnimationTracks == null) {
			return map;
		}
		for (TrackDefinition td : dynamicAnimationTracks) {
			if (td.getKey() != null && td.hasCustomColor()) {
				map.put(td.getKey(), td.getColor());
			}
		}
		return map;
	}

	private static boolean isActiveDynamicAnimationRow(int rowIndex, List<TrackDefinition> dynamicAnimationTracks) {
		if (!TimelineTrackMeta.isDynamicAnimationSubRow(rowIndex)) return false;
		int slot = TimelineTrackMeta.dynamicAnimationSubRowSlot(rowIndex);
		return slot >= 0 && dynamicAnimationTracks != null && slot < dynamicAnimationTracks.size();
	}
}
