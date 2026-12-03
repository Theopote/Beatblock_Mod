package com.beatblock.video;

import org.jspecify.annotations.Nullable;

import java.util.List;

/**
 * Resolves {@link VideoExportRangeMode} into concrete half-open {@code [startSeconds, endSeconds)}
 * export bounds from Timeline duration, toolbar loop region, and Timeline markers.
 */
public final class VideoExportRangeResolver {

	public record MarkerPoint(String id, String name, double timeSeconds) {
		public MarkerPoint {
			id = id != null ? id : "";
			name = name != null ? name : "";
			timeSeconds = Double.isFinite(timeSeconds) ? Math.max(0.0, timeSeconds) : 0.0;
		}
	}

	public record ResolvedRange(
		double startSeconds,
		double endSeconds,
		boolean valid,
		@Nullable String unavailableReasonKey
	) {
		public static ResolvedRange ok(double start, double end) {
			return new ResolvedRange(start, end, true, null);
		}

		public static ResolvedRange unavailable(double fallbackStart, double fallbackEnd, String reasonKey) {
			return new ResolvedRange(fallbackStart, fallbackEnd, false, reasonKey);
		}
	}

	private VideoExportRangeResolver() {}

	public static ResolvedRange resolve(
		VideoExportRangeMode mode,
		double timelineDurationSeconds,
		boolean hasLoopRange,
		double loopInSeconds,
		double loopOutSeconds,
		@Nullable List<MarkerPoint> sortedMarkers,
		int startMarkerIndex,
		int endMarkerIndex,
		double customStartSeconds,
		double customEndSeconds
	) {
		double duration = Double.isFinite(timelineDurationSeconds) && timelineDurationSeconds > 0.0
			? timelineDurationSeconds
			: 0.0;
		VideoExportRangeMode effectiveMode = mode != null ? mode : VideoExportRangeMode.ENTIRE_TIMELINE;

		return switch (effectiveMode) {
			case ENTIRE_TIMELINE -> ResolvedRange.ok(0.0, duration > 0.0 ? duration : 60.0);
			case CURRENT_LOOP -> resolveLoop(duration, hasLoopRange, loopInSeconds, loopOutSeconds);
			case BETWEEN_MARKERS -> resolveMarkers(duration, sortedMarkers, startMarkerIndex, endMarkerIndex);
			case CUSTOM -> {
				double start = Double.isFinite(customStartSeconds) ? Math.max(0.0, customStartSeconds) : 0.0;
				double end = Double.isFinite(customEndSeconds) ? Math.max(0.0, customEndSeconds) : duration;
				yield ResolvedRange.ok(start, end);
			}
		};
	}

	private static ResolvedRange resolveLoop(
		double duration,
		boolean hasLoopRange,
		double loopInSeconds,
		double loopOutSeconds
	) {
		if (!hasLoopRange || !Double.isFinite(loopInSeconds) || !Double.isFinite(loopOutSeconds)) {
			return ResolvedRange.unavailable(0.0, duration, "beatblock.export.range_mode.loop_unavailable");
		}
		double start = Math.max(0.0, loopInSeconds);
		double end = duration > 0.0 ? Math.min(duration, loopOutSeconds) : loopOutSeconds;
		if (end <= start) {
			return ResolvedRange.unavailable(0.0, duration, "beatblock.export.range_mode.loop_unavailable");
		}
		return ResolvedRange.ok(start, end);
	}

	private static ResolvedRange resolveMarkers(
		double duration,
		@Nullable List<MarkerPoint> sortedMarkers,
		int startMarkerIndex,
		int endMarkerIndex
	) {
		if (sortedMarkers == null || sortedMarkers.size() < 2) {
			return ResolvedRange.unavailable(0.0, duration, "beatblock.export.range_mode.markers_need_two");
		}
		int sIdx = Math.max(0, Math.min(startMarkerIndex, sortedMarkers.size() - 1));
		int eIdx = Math.max(0, Math.min(endMarkerIndex, sortedMarkers.size() - 1));
		double start = sortedMarkers.get(sIdx).timeSeconds();
		double end = sortedMarkers.get(eIdx).timeSeconds();
		if (duration > 0.0) {
			start = Math.min(start, duration);
			end = Math.min(end, duration);
		}
		if (end <= start) {
			return ResolvedRange.unavailable(start, end, "beatblock.export.range_mode.markers_order_invalid");
		}
		return ResolvedRange.ok(start, end);
	}
}
