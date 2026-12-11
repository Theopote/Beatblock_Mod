package com.beatblock.client.export;

import com.beatblock.automap.vfx.ActiveGlobalEffectState;
import com.beatblock.automap.vfx.GlobalEffectActiveWindow;
import com.beatblock.automap.vfx.GlobalScreenEffectAppearance;
import com.beatblock.timeline.playback.CompiledGlobalEvent;
import com.beatblock.timeline.playback.GlobalEventPayload;
import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.OptionalDouble;

/**
 * Active screen VFX at a timeline time — thin view over {@link ActiveGlobalEffectState}
 * (typed {@link GlobalEventPayload} only). Fingerprint includes eventId + payload fields +
 * envelope sample progress (BB-270/271). Multi-channel AudioMix is sorted stably (BB-273).
 */
public record ExportVfxState(
	@Nullable CompiledGlobalEvent activeTint,
	@Nullable CompiledGlobalEvent activeFlash,
	@Nullable CompiledGlobalEvent activeEnvironmentLighting,
	@Nullable CompiledGlobalEvent activeWeather,
	Map<String, CompiledGlobalEvent> activeAudioMixByChannel,
	double timelineTimeSeconds
) {
	public ExportVfxState {
		activeAudioMixByChannel = activeAudioMixByChannel != null
			? Map.copyOf(activeAudioMixByChannel)
			: Map.of();
	}

	public ExportVfxState(
		@Nullable CompiledGlobalEvent activeTint,
		@Nullable CompiledGlobalEvent activeFlash
	) {
		this(activeTint, activeFlash, null, null, Map.of(), Double.NaN);
	}

	public ExportVfxState(
		@Nullable CompiledGlobalEvent activeTint,
		@Nullable CompiledGlobalEvent activeFlash,
		@Nullable CompiledGlobalEvent activeEnvironmentLighting
	) {
		this(activeTint, activeFlash, activeEnvironmentLighting, null, Map.of(), Double.NaN);
	}

	/**
	 * @deprecated BB-273: prefer {@link #activeAudioMixByChannel()}.
	 */
	@Deprecated
	public @Nullable CompiledGlobalEvent activeAudioMix() {
		if (activeAudioMixByChannel.isEmpty()) {
			return null;
		}
		CompiledGlobalEvent last = null;
		for (CompiledGlobalEvent event : activeAudioMixByChannel.values()) {
			last = event;
		}
		return last;
	}

	public static ExportVfxState resolve(List<CompiledGlobalEvent> events, double timelineTimeSeconds) {
		if (!Double.isFinite(timelineTimeSeconds)) {
			throw new IllegalArgumentException("timelineTimeSeconds must be finite");
		}
		ActiveGlobalEffectState active = ActiveGlobalEffectState.resolve(events, timelineTimeSeconds);
		return new ExportVfxState(
			active.screenTint(),
			active.screenFlash(),
			active.environmentLighting(),
			active.weather(),
			active.audioMixByChannel(),
			timelineTimeSeconds
		);
	}

	public String fingerprint() {
		return "tint=" + eventFingerprint(activeTint, timelineTimeSeconds)
			+ ";flash=" + eventFingerprint(activeFlash, timelineTimeSeconds)
			+ ";env=" + eventFingerprint(activeEnvironmentLighting, timelineTimeSeconds)
			+ ";weather=" + eventFingerprint(activeWeather, timelineTimeSeconds)
			+ ";audio=" + audioFingerprint(activeAudioMixByChannel, timelineTimeSeconds);
	}

	static String audioFingerprint(
		@Nullable Map<String, CompiledGlobalEvent> byChannel,
		double timeSeconds
	) {
		if (byChannel == null || byChannel.isEmpty()) {
			return "";
		}
		List<String> channels = new ArrayList<>(byChannel.keySet());
		Collections.sort(channels);
		StringBuilder sb = new StringBuilder();
		for (int i = 0; i < channels.size(); i++) {
			if (i > 0) {
				sb.append('|');
			}
			String channel = channels.get(i);
			sb.append(channel).append('=')
				.append(eventFingerprint(byChannel.get(channel), timeSeconds));
		}
		return sb.toString();
	}

	static String eventFingerprint(@Nullable CompiledGlobalEvent event, double timeSeconds) {
		if (event == null) {
			return "";
		}
		String id = event.id() != null && !event.id().isBlank() ? event.id() : event.name();
		return id + "@" + payloadFingerprint(event.payload(), event.timeSeconds(), timeSeconds);
	}

	static String payloadFingerprint(
		@Nullable GlobalEventPayload payload,
		double startSeconds,
		double timeSeconds
	) {
		if (payload == null) {
			return "null";
		}
		return switch (payload) {
			case GlobalEventPayload.ScreenTint tint -> String.format(
				Locale.ROOT,
				"tint:i=%.4f,rgb=%.3f/%.3f/%.3f,d=%.3f,p=%.4f",
				tint.intensity(), tint.r(), tint.g(), tint.b(), tint.durationSeconds(),
				envelopeProgressOrOne(startSeconds, tint.durationSeconds(), timeSeconds)
			);
			case GlobalEventPayload.ScreenFlash flash -> String.format(
				Locale.ROOT,
				"flash:rgb=%.3f/%.3f/%.3f,d=%.3f,p=%.4f",
				flash.r(), flash.g(), flash.b(), flash.durationSeconds(),
				envelopeProgressOrOne(startSeconds, Math.max(0.01, flash.durationSeconds()), timeSeconds)
			);
			case GlobalEventPayload.EnvironmentLighting lighting -> String.format(
				Locale.ROOT,
				"env:i=%.4f,rgb=%.3f/%.3f/%.3f,t=%.3f,a=%.4f",
				lighting.intensity(), lighting.r(), lighting.g(), lighting.b(), lighting.transitionSeconds(),
				lightingAlpha(lighting, startSeconds, timeSeconds)
			);
			case GlobalEventPayload.Lighting legacy -> String.format(
				Locale.ROOT,
				"lighting:i=%.4f,rgb=%.3f/%.3f/%.3f",
				legacy.intensity(), legacy.r(), legacy.g(), legacy.b()
			);
			case GlobalEventPayload.LocalVisualWeather weather -> String.format(
				Locale.ROOT,
				"weather:%s,t=%.3f",
				weather.weatherType(), weather.transitionSeconds()
			);
			case GlobalEventPayload.AudioMix mix -> String.format(
				Locale.ROOT,
				"audio:%s,v=%.4f,f=%.3f",
				mix.channel(), mix.volume(), mix.fadeSeconds()
			);
			default -> payload.getClass().getSimpleName();
		};
	}

	private static double envelopeProgressOrOne(double start, double duration, double time) {
		if (!Double.isFinite(time)) {
			return 0.0;
		}
		OptionalDouble progress = GlobalEffectActiveWindow.envelopeProgress(start, duration, time);
		return progress.isPresent() ? progress.getAsDouble() : 1.0;
	}

	private static double lightingAlpha(
		GlobalEventPayload.EnvironmentLighting lighting,
		double startSeconds,
		double timeSeconds
	) {
		if (!Double.isFinite(timeSeconds)) {
			return GlobalScreenEffectAppearance.environmentLighting(lighting)
				.map(GlobalScreenEffectAppearance.OverlayColor::alpha)
				.orElse(0.0);
		}
		return GlobalScreenEffectAppearance.environmentLighting(lighting, startSeconds, timeSeconds)
			.map(GlobalScreenEffectAppearance.OverlayColor::alpha)
			.orElse(0.0);
	}

	@Override
	public boolean equals(Object obj) {
		if (this == obj) {
			return true;
		}
		if (!(obj instanceof ExportVfxState other)) {
			return false;
		}
		return Objects.equals(fingerprint(), other.fingerprint());
	}

	@Override
	public int hashCode() {
		return Objects.hash(fingerprint());
	}
}
