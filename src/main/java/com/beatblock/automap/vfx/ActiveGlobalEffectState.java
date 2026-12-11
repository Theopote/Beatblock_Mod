package com.beatblock.automap.vfx;

import com.beatblock.timeline.playback.CompiledGlobalEvent;
import com.beatblock.timeline.playback.GlobalEventPayload;
import org.jspecify.annotations.Nullable;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Global VFX active at a timeline time — seek reconstruct + scrub/export sampling.
 * Impulse particles are omitted; finite envelopes include ScreenTint and ScreenFlash.
 * <p>
 * BB-273: AudioMix is resolved per channel so Seek rebuilds every controlled stem,
 * not only the last AudioMix event on the timeline.
 */
public record ActiveGlobalEffectState(
	@Nullable CompiledGlobalEvent environmentLighting,
	@Nullable CompiledGlobalEvent screenTint,
	@Nullable CompiledGlobalEvent screenFlash,
	@Nullable CompiledGlobalEvent weather,
	Map<String, CompiledGlobalEvent> audioMixByChannel
) {
	public ActiveGlobalEffectState {
		audioMixByChannel = audioMixByChannel != null
			? Map.copyOf(audioMixByChannel)
			: Map.of();
	}

	public static ActiveGlobalEffectState empty() {
		return new ActiveGlobalEffectState(null, null, null, null, Map.of());
	}

	/**
	 * @deprecated BB-273: prefer {@link #audioMixByChannel()}. Returns an arbitrary
	 * channel event when multiple channels are active (insertion-order last).
	 */
	@Deprecated
	public @Nullable CompiledGlobalEvent audioMix() {
		if (audioMixByChannel.isEmpty()) {
			return null;
		}
		CompiledGlobalEvent last = null;
		for (CompiledGlobalEvent event : audioMixByChannel.values()) {
			last = event;
		}
		return last;
	}

	public static ActiveGlobalEffectState resolve(
		@Nullable List<CompiledGlobalEvent> events,
		double timelineTimeSeconds
	) {
		if (!Double.isFinite(timelineTimeSeconds)) {
			throw new IllegalArgumentException("timelineTimeSeconds must be finite");
		}
		if (events == null || events.isEmpty()) {
			return empty();
		}

		CompiledGlobalEvent lighting = null;
		CompiledGlobalEvent tint = null;
		CompiledGlobalEvent flash = null;
		CompiledGlobalEvent weather = null;
		Map<String, CompiledGlobalEvent> audioByChannel = new LinkedHashMap<>();

		for (CompiledGlobalEvent event : events) {
			if (event == null || event.timeSeconds() > timelineTimeSeconds) {
				break;
			}
			switch (event.payload()) {
				case GlobalEventPayload.EnvironmentLighting ignored -> lighting = event;
				case GlobalEventPayload.Lighting ignored -> lighting = event;
				case GlobalEventPayload.LocalVisualWeather ignored -> weather = event;
				case GlobalEventPayload.AudioMix mix -> {
					String channel = normalizeChannel(mix.channel());
					audioByChannel.put(channel, event);
				}
				case GlobalEventPayload.EnvironmentReset ignored -> {
					lighting = null;
					weather = null;
					tint = null;
					audioByChannel.clear();
				}
				case GlobalEventPayload.ScreenTint tintPayload ->
					tint = GlobalEffectActiveWindow.inDurationWindow(
						event.timeSeconds(), tintPayload.durationSeconds(), timelineTimeSeconds)
						? event : null;
				case GlobalEventPayload.ScreenFlash flashPayload ->
					flash = GlobalEffectActiveWindow.inDurationWindow(
						event.timeSeconds(), Math.max(0.01, flashPayload.durationSeconds()), timelineTimeSeconds)
						? event : null;
				default -> {
				}
			}
		}
		return new ActiveGlobalEffectState(lighting, tint, flash, weather, audioByChannel);
	}

	public static String normalizeChannel(@Nullable String channel) {
		if (channel == null || channel.isBlank()) {
			return "master";
		}
		return channel.trim().toLowerCase(Locale.ROOT);
	}
}
