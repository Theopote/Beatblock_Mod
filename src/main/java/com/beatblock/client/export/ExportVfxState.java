package com.beatblock.client.export;

import com.beatblock.automap.vfx.ActiveGlobalEffectState;
import com.beatblock.timeline.playback.CompiledGlobalEvent;
import org.jspecify.annotations.Nullable;

import java.util.List;
import java.util.Objects;

/**
 * Active screen VFX at a timeline time — thin view over {@link ActiveGlobalEffectState}
 * (typed {@link com.beatblock.timeline.playback.GlobalEventPayload} only).
 */
public record ExportVfxState(
	@Nullable CompiledGlobalEvent activeTint,
	@Nullable CompiledGlobalEvent activeFlash,
	@Nullable CompiledGlobalEvent activeEnvironmentLighting
) {
	public ExportVfxState(
		@Nullable CompiledGlobalEvent activeTint,
		@Nullable CompiledGlobalEvent activeFlash
	) {
		this(activeTint, activeFlash, null);
	}

	public static ExportVfxState resolve(List<CompiledGlobalEvent> events, double timelineTimeSeconds) {
		if (!Double.isFinite(timelineTimeSeconds)) {
			throw new IllegalArgumentException("timelineTimeSeconds must be finite");
		}
		ActiveGlobalEffectState active = ActiveGlobalEffectState.resolve(events, timelineTimeSeconds);
		return new ExportVfxState(active.screenTint(), active.screenFlash(), active.environmentLighting());
	}

	public String fingerprint() {
		String base = "tint=" + displayName(activeTint) + ";flash=" + displayName(activeFlash);
		String env = displayName(activeEnvironmentLighting);
		return env.isEmpty() ? base : base + ";env=" + env;
	}

	private static String displayName(@Nullable CompiledGlobalEvent event) {
		return event != null ? event.name() : "";
	}

	@Override
	public boolean equals(Object obj) {
		if (this == obj) {
			return true;
		}
		if (!(obj instanceof ExportVfxState other)) {
			return false;
		}
		return Objects.equals(displayName(activeEnvironmentLighting), displayName(other.activeEnvironmentLighting))
			&& Objects.equals(displayName(activeTint), displayName(other.activeTint))
			&& Objects.equals(displayName(activeFlash), displayName(other.activeFlash));
	}

	@Override
	public int hashCode() {
		return Objects.hash(displayName(activeEnvironmentLighting), displayName(activeTint), displayName(activeFlash));
	}
}
