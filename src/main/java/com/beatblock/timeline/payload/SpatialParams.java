package com.beatblock.timeline.payload;

import com.beatblock.automap.spatial.ImpactAlign;
import com.beatblock.timeline.binding.SpatialDispatchMode;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

import java.util.Map;

/**
 * 空间调度：是否继承 GroupSpec、显式 spatialMode、逐步延迟、反向与 Impact 对齐（AE.3.1）。
 * {@code sequentialDelaySeconds < 0} 表示未显式指定（运行时按时长推导）。
 */
public record SpatialParams(
	boolean inheritGroupSpatial,
	@NonNull SpatialDispatchMode mode,
	double sequentialDelaySeconds,
	boolean reverse,
	double propagationSpanSeconds,
	@NonNull ImpactAlign impactAlign
) {

	public static final SpatialParams DEFAULT =
		new SpatialParams(true, SpatialDispatchMode.ALL, -1.0, false, -1.0, ImpactAlign.FIRST);

	public SpatialParams {
		mode = mode != null ? mode : SpatialDispatchMode.ALL;
		impactAlign = impactAlign != null ? impactAlign : ImpactAlign.FIRST;
	}

	public SpatialParams(
		boolean inheritGroupSpatial,
		@NonNull SpatialDispatchMode mode,
		double sequentialDelaySeconds
	) {
		this(inheritGroupSpatial, mode, sequentialDelaySeconds, false, -1.0, ImpactAlign.FIRST);
	}

	public boolean hasExplicitDelay() {
		return sequentialDelaySeconds >= 0.0;
	}

	public boolean hasExplicitSpan() {
		return propagationSpanSeconds >= 0.0;
	}

	public static @NonNull SpatialParams fromMap(@Nullable Map<String, Object> map) {
		boolean inherit = ParamValues.bool(map, "inheritGroupSpatial", true);
		SpatialDispatchMode mode = SpatialDispatchMode.fromValue(ParamValues.get(map, "spatialMode"));
		double delay = -1.0;
		if (map != null && map.containsKey("sequentialDelaySeconds")) {
			delay = Math.max(0.0, ParamValues.number(map, "sequentialDelaySeconds", 0.0));
		}
		boolean reverse = ParamValues.bool(map, "spatialReverse", false);
		double span = -1.0;
		if (map != null && map.containsKey("propagationSpanSeconds")) {
			span = Math.max(0.0, ParamValues.number(map, "propagationSpanSeconds", 0.0));
		}
		ImpactAlign align = ImpactAlign.fromValue(ParamValues.get(map, "impactAlign"));
		return new SpatialParams(inherit, mode, delay, reverse, span, align);
	}

	public void writeInto(@NonNull Map<String, Object> target) {
		target.put("inheritGroupSpatial", inheritGroupSpatial);
		if (reverse) {
			target.put("spatialReverse", true);
		}
		if (hasExplicitSpan()) {
			target.put("propagationSpanSeconds", propagationSpanSeconds);
		}
		if (impactAlign != ImpactAlign.FIRST) {
			target.put("impactAlign", impactAlign.name());
		}
		if (inheritGroupSpatial) {
			// 与 AnimationEventPropertiesEditor 一致：继承时不写 spatialMode 字段
			return;
		}
		target.put("spatialMode", mode.name());
		if (hasExplicitDelay()) {
			target.put("sequentialDelaySeconds", sequentialDelaySeconds);
		}
	}
}
