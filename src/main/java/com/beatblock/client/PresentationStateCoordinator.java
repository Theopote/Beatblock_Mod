package com.beatblock.client;

import com.beatblock.automap.vfx.ActiveGlobalEffectState;
import com.beatblock.automap.vfx.EnvironmentLightingRuntime;
import com.beatblock.client.export.ExportVfxState;
import com.beatblock.client.render.GlobalVisualEffectOverlay;
import com.beatblock.runtime.BeatBlockContext;
import com.beatblock.timeline.playback.CompiledGlobalEvent;
import com.beatblock.timeline.playback.CompiledTimelineSnapshot;
import com.beatblock.timeline.playback.GlobalEventExecutor;
import com.beatblock.timeline.playback.GlobalEventPayload;
import net.minecraft.client.MinecraftClient;
import net.minecraft.particle.ParticleEffect;
import net.minecraft.particle.ParticleTypes;
import org.jetbrains.annotations.NotNull;
import org.jspecify.annotations.Nullable;

import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.BooleanSupplier;
import java.util.function.Supplier;

/**
 * Client presentation surface for global VFX / weather / stem mix.
 * Separated from {@link BeatBlockClientDriver} so playback orchestration does not own overlay details.
 * <p>
 * BB-273–276: single {@link #applyResolved} path for Preview / Formal / Export overlays,
 * with {@link PresentationBaseline} ownership for weather and AudioMix channels.
 */
public final class PresentationStateCoordinator {

	private final Supplier<BeatBlockContext> contextSource;
	private final BooleanSupplier exportIsolated;
	private final GlobalEventExecutor globalEventExecutor;
	private final PresentationBaseline baseline = new PresentationBaseline();

	public PresentationStateCoordinator(
		Supplier<BeatBlockContext> contextSource,
		BooleanSupplier exportIsolated
	) {
		this.contextSource = contextSource != null ? contextSource : () -> null;
		this.exportIsolated = exportIsolated != null ? exportIsolated : () -> false;
		this.globalEventExecutor = createGlobalEventExecutor();
	}

	public GlobalEventExecutor globalEventExecutor() {
		return globalEventExecutor;
	}

	/**
	 * Clear screen overlays + environment lighting + weather + audio mix before reconstruct.
	 * Gated by export isolation so export failure retains journal recovery responsibility (BB-271).
	 */
	public void clear() {
		if (exportIsolated.getAsBoolean()) {
			return;
		}
		clearPresentationSurfaces();
	}

	/**
	 * Force-clear presentation surfaces for Stop / UI Close / Project Switch / Export End
	 * after isolation has been released. Does not touch journal recovery.
	 */
	public void clearAfterIsolationReleased() {
		clearPresentationSurfaces();
	}

	/** Discard baseline ownership after world / project switch (BB-275). */
	public void discardBaseline() {
		baseline.reset();
	}

	private void clearPresentationSurfaces() {
		GlobalVisualEffectOverlay.clear();
		EnvironmentLightingRuntime.clear();
		releaseWeatherToBaselineOrLeave();
		releaseOwnedAudioChannels();
		baseline.reset();
	}

	/**
	 * Sample-at-time sync for continuous/envelope screen VFX, sticky environment lighting,
	 * weather, and audio mix (seek + forward expiry). Particle impulses are never reconstructed.
	 */
	public void syncStateful(@Nullable CompiledTimelineSnapshot program, double timeSeconds) {
		if (exportIsolated.getAsBoolean()) {
			return;
		}
		if (program == null) {
			applyResolved(ActiveGlobalEffectState.empty(), timeSeconds, ApplyScope.FULL);
			return;
		}
		ActiveGlobalEffectState active = ActiveGlobalEffectState.resolve(program.globalEvents(), timeSeconds);
		applyResolved(active, timeSeconds, ApplyScope.FULL);
	}

	public GlobalEventExecutor.ExecutionResult executeCompiledGlobal(@Nullable CompiledGlobalEvent event) {
		if (event == null || exportIsolated.getAsBoolean()) {
			return new GlobalEventExecutor.ExecutionResult(false, "skipped", "export-isolated-or-null");
		}
		return globalEventExecutor.execute(event);
	}

	/**
	 * Restore editor overlay lighting/tint/flash from a frozen export VFX snapshot.
	 * Weather and AudioMix are owned by {@link com.beatblock.client.export.ExportPresentationSnapshot}
	 * during export restore — this method does not write them (BB-275/276).
	 */
	public void restoreExportVfxOverlays(@Nullable ExportVfxState vfx, double timelineTimeSeconds) {
		if (vfx == null) {
			applyResolved(ActiveGlobalEffectState.empty(), timelineTimeSeconds, ApplyScope.OVERLAYS_ONLY);
			return;
		}
		ActiveGlobalEffectState active = new ActiveGlobalEffectState(
			vfx.activeEnvironmentLighting(),
			vfx.activeTint(),
			vfx.activeFlash(),
			vfx.activeWeather(),
			vfx.activeAudioMixByChannel()
		);
		applyResolved(active, timelineTimeSeconds, ApplyScope.OVERLAYS_ONLY);
	}

	/**
	 * Apply a resolved presentation state. {@link ApplyScope#FULL} owns weather + audio;
	 * {@link ApplyScope#OVERLAYS_ONLY} updates lighting/tint/flash only.
	 */
	public void applyResolved(
		@Nullable ActiveGlobalEffectState active,
		double timeSeconds,
		ApplyScope scope
	) {
		ActiveGlobalEffectState state = active != null ? active : ActiveGlobalEffectState.empty();
		applyLighting(state.environmentLighting(), timeSeconds, scope);
		applyTint(state.screenTint());
		applyFlash(state.screenFlash(), timeSeconds);
		if (scope == ApplyScope.FULL) {
			applyWeatherOwnership(state.weather());
			applyAudioMixOwnership(state.audioMixByChannel());
		}
	}

	public enum ApplyScope {
		/** Preview / Formal: lighting, overlays, weather, audio. */
		FULL,
		/** Export editor restore: lighting + overlays only (snapshot owns weather/audio). */
		OVERLAYS_ONLY
	}

	public void restoreClientWeather(float rainGradient, float thunderGradient) {
		MinecraftClient client = MinecraftClient.getInstance();
		if (client == null || client.world == null) {
			return;
		}
		client.world.setRainGradient(Math.max(0f, Math.min(1f, rainGradient)));
		client.world.setThunderGradient(Math.max(0f, Math.min(1f, thunderGradient)));
	}

	public void syncEnvironmentLighting(GlobalEventPayload.EnvironmentLighting lighting) {
		EnvironmentLightingRuntime.sync(lighting);
		GlobalVisualEffectOverlay.syncEnvironmentLighting(lighting);
	}

	private void applyLighting(
		@Nullable CompiledGlobalEvent lightingEvent,
		double timeSeconds,
		ApplyScope scope
	) {
		if (lightingEvent != null
			&& lightingEvent.payload() instanceof GlobalEventPayload.EnvironmentLighting lighting) {
			EnvironmentLightingRuntime.sync(lighting);
			GlobalVisualEffectOverlay.syncEnvironmentLighting(
				lighting, lightingEvent.timeSeconds(), timeSeconds);
			return;
		}
		if (lightingEvent != null
			&& lightingEvent.payload() instanceof GlobalEventPayload.Lighting legacy) {
			var lighting = new GlobalEventPayload.EnvironmentLighting(
				legacy.name(), legacy.intensity(), legacy.r(), legacy.g(), legacy.b(), 0);
			EnvironmentLightingRuntime.sync(lighting);
			GlobalVisualEffectOverlay.syncEnvironmentLighting(lighting);
			return;
		}
		// OVERLAYS_ONLY (export restore): leave EnvironmentLightingRuntime alone so
		// ExportPresentationSnapshot.syncEnvironmentLighting is not wiped (BB-276).
		if (scope == ApplyScope.FULL) {
			EnvironmentLightingRuntime.clear();
			GlobalVisualEffectOverlay.syncEnvironmentLighting(null);
		}
	}

	private void applyTint(@Nullable CompiledGlobalEvent tintEvent) {
		if (tintEvent != null && tintEvent.payload() instanceof GlobalEventPayload.ScreenTint tint) {
			GlobalVisualEffectOverlay.syncScreenTint(tint);
		} else {
			GlobalVisualEffectOverlay.clearScreenTint();
		}
	}

	private void applyFlash(@Nullable CompiledGlobalEvent flashEvent, double timeSeconds) {
		if (flashEvent != null && flashEvent.payload() instanceof GlobalEventPayload.ScreenFlash flash) {
			GlobalVisualEffectOverlay.syncScreenFlash(flash, flashEvent.timeSeconds(), timeSeconds);
		} else {
			GlobalVisualEffectOverlay.clearScreenFlash();
		}
	}

	private void applyWeatherOwnership(@Nullable CompiledGlobalEvent weatherEvent) {
		if (weatherEvent != null
			&& weatherEvent.payload() instanceof GlobalEventPayload.LocalVisualWeather weather) {
			ensureWeatherBaseline();
			baseline.weatherOwned = true;
			applyClientVisualWeather(weather);
			return;
		}
		// No active weather event: release ownership if we had taken it; otherwise leave world alone.
		releaseWeatherToBaselineOrLeave();
	}

	private void applyAudioMixOwnership(Map<String, CompiledGlobalEvent> byChannel) {
		Map<String, CompiledGlobalEvent> active = byChannel != null ? byChannel : Map.of();
		Set<String> nextOwned = new LinkedHashSet<>();
		for (Map.Entry<String, CompiledGlobalEvent> entry : active.entrySet()) {
			CompiledGlobalEvent event = entry.getValue();
			if (event == null || !(event.payload() instanceof GlobalEventPayload.AudioMix mix)) {
				continue;
			}
			String channel = ActiveGlobalEffectState.normalizeChannel(mix.channel());
			ensureAudioBaseline();
			baseline.ownedAudioChannels.add(channel);
			nextOwned.add(channel);
			applyGlobalAudioMix(mix);
		}
		// Channels previously owned but no longer active → restore baseline gain.
		Set<String> release = new LinkedHashSet<>(baseline.ownedAudioChannels);
		release.removeAll(nextOwned);
		for (String channel : release) {
			restoreAudioChannel(channel);
			baseline.ownedAudioChannels.remove(channel);
		}
	}

	private void ensureWeatherBaseline() {
		if (baseline.weatherCaptured) {
			return;
		}
		MinecraftClient client = MinecraftClient.getInstance();
		if (client == null || client.world == null) {
			return;
		}
		baseline.baselineRain = client.world.getRainGradient(0f);
		baseline.baselineThunder = client.world.getThunderGradient(0f);
		baseline.weatherCaptured = true;
	}

	private void ensureAudioBaseline() {
		if (baseline.audioCaptured) {
			return;
		}
		BeatBlockContext ctx = contextSource.get();
		var mixer = ctx != null ? ctx.stemMixer() : null;
		if (mixer == null) {
			return;
		}
		baseline.stemGains = new LinkedHashMap<>(mixer.snapshotStemGains());
		baseline.audioCaptured = true;
	}

	private void releaseWeatherToBaselineOrLeave() {
		if (!baseline.weatherOwned) {
			return;
		}
		if (baseline.weatherCaptured) {
			restoreClientWeather(baseline.baselineRain, baseline.baselineThunder);
		}
		baseline.weatherOwned = false;
	}

	private void releaseOwnedAudioChannels() {
		if (baseline.ownedAudioChannels.isEmpty()) {
			return;
		}
		for (String channel : new LinkedHashSet<>(baseline.ownedAudioChannels)) {
			restoreAudioChannel(channel);
		}
		baseline.ownedAudioChannels.clear();
	}

	private void restoreAudioChannel(String channel) {
		BeatBlockContext ctx = contextSource.get();
		var mixer = ctx != null ? ctx.stemMixer() : null;
		if (mixer == null || baseline.stemGains == null) {
			return;
		}
		if ("master".equals(channel)) {
			for (Map.Entry<String, Float> entry : baseline.stemGains.entrySet()) {
				if (entry.getValue() != null) {
					mixer.setStemVolume(entry.getKey(), entry.getValue());
				}
			}
			return;
		}
		Float gain = lookupGainIgnoreCase(baseline.stemGains, channel);
		if (gain != null) {
			mixer.setStemVolume(channel, gain);
		}
	}

	private static @Nullable Float lookupGainIgnoreCase(Map<String, Float> gains, String channel) {
		Float direct = gains.get(channel);
		if (direct != null) {
			return direct;
		}
		for (Map.Entry<String, Float> entry : gains.entrySet()) {
			if (entry.getKey() != null && entry.getKey().equalsIgnoreCase(channel)) {
				return entry.getValue();
			}
		}
		return null;
	}

	private GlobalEventExecutor createGlobalEventExecutor() {
		return new GlobalEventExecutor(new GlobalEventExecutor.Backend() {
			@Override
			public boolean applyEnvironmentLighting(GlobalEventPayload.@NotNull EnvironmentLighting payload) {
				boolean ok = EnvironmentLightingRuntime.apply(payload);
				GlobalVisualEffectOverlay.syncEnvironmentLighting(payload);
				return ok;
			}

			@Override
			public boolean applyScreenTint(GlobalEventPayload.@NotNull ScreenTint payload) {
				return GlobalVisualEffectOverlay.applyScreenTint(payload);
			}

			@Override
			public boolean applyLocalVisualWeather(GlobalEventPayload.@NotNull LocalVisualWeather payload) {
				ensureWeatherBaseline();
				baseline.weatherOwned = true;
				return applyClientVisualWeather(payload);
			}

			@Override
			public boolean emitParticleBurst(GlobalEventPayload.@NotNull ParticleBurst payload) {
				return emitGlobalParticles(payload);
			}

			@Override
			public boolean applyScreenFlash(GlobalEventPayload.@NotNull ScreenFlash payload) {
				return GlobalVisualEffectOverlay.applyScreenFlash(payload);
			}

			@Override
			public boolean applyAudioMix(GlobalEventPayload.@NotNull AudioMix payload) {
				ensureAudioBaseline();
				baseline.ownedAudioChannels.add(ActiveGlobalEffectState.normalizeChannel(payload.channel()));
				return applyGlobalAudioMix(payload);
			}

			@Override
			public boolean applyEnvironmentReset(GlobalEventPayload.@NotNull EnvironmentReset payload) {
				return applyEnvironmentResetPresentation(payload);
			}
		});
	}

	private boolean applyClientVisualWeather(GlobalEventPayload.LocalVisualWeather payload) {
		MinecraftClient client = MinecraftClient.getInstance();
		if (client == null || client.world == null) return false;
		String weather = payload.weatherType().toLowerCase(Locale.ROOT);
		boolean rain = "rain".equals(weather) || "thunder".equals(weather) || "storm".equals(weather);
		boolean thunder = "thunder".equals(weather) || "storm".equals(weather);
		client.world.setRainGradient(rain ? 1.0f : 0.0f);
		client.world.setThunderGradient(thunder ? 1.0f : 0.0f);
		return true;
	}

	/**
	 * Live EnvironmentReset impulse: clear overlays/lighting and release weather/audio to baseline.
	 * ScreenFlash is envelope-managed and not cleared here (matches ActiveGlobalEffectState).
	 */
	private boolean applyEnvironmentResetPresentation(GlobalEventPayload.EnvironmentReset payload) {
		EnvironmentLightingRuntime.clear();
		GlobalVisualEffectOverlay.syncEnvironmentLighting(null);
		GlobalVisualEffectOverlay.clearScreenTint();
		releaseWeatherToBaselineOrLeave();
		releaseOwnedAudioChannels();
		return true;
	}

	private boolean emitGlobalParticles(GlobalEventPayload.ParticleBurst payload) {
		MinecraftClient client = MinecraftClient.getInstance();
		if (client == null || client.world == null) return false;
		net.minecraft.util.math.Vec3d origin = com.beatblock.automap.vfx.VfxParticleSubjectSupport.emissionOrigin(payload);
		ParticleEffect particle = switch (payload.particleType().toLowerCase(Locale.ROOT)) {
			case "flame", "minecraft:flame" -> ParticleTypes.FLAME;
			case "crit", "minecraft:crit" -> ParticleTypes.CRIT;
			case "firework", "minecraft:firework" -> ParticleTypes.FIREWORK;
			case "end_rod", "minecraft:end_rod" -> ParticleTypes.END_ROD;
			default -> ParticleTypes.POOF;
		};
		for (int i = 0; i < payload.count(); i++) {
			double angle = i * 2.399963229728653;
			double radius = payload.spread() * (0.5 + (i % 4) * 0.125);
			double px = origin.x + Math.cos(angle) * radius;
			double py = origin.y + payload.spread() * 0.05 * (i % 3);
			double pz = origin.z + Math.sin(angle) * radius;
			double vx = Math.cos(angle) * payload.speed();
			double vy = payload.speed() * (0.4 + (i % 5) * 0.12);
			double vz = Math.sin(angle) * payload.speed();
			client.world.addParticleClient(particle, px, py, pz, vx, vy, vz);
		}
		return true;
	}

	private boolean applyGlobalAudioMix(GlobalEventPayload.AudioMix payload) {
		BeatBlockContext ctx = contextSource.get();
		var mixer = ctx != null ? ctx.stemMixer() : null;
		return mixer != null && mixer.setStemVolume(payload.channel(), payload.volume());
	}

	/** Session baseline for weather / AudioMix ownership (BB-274/275). */
	private static final class PresentationBaseline {
		boolean weatherCaptured;
		boolean weatherOwned;
		float baselineRain;
		float baselineThunder;
		boolean audioCaptured;
		@Nullable Map<String, Float> stemGains;
		final Set<String> ownedAudioChannels = new LinkedHashSet<>();

		void reset() {
			weatherCaptured = false;
			weatherOwned = false;
			baselineRain = 0f;
			baselineThunder = 0f;
			audioCaptured = false;
			stemGains = null;
			ownedAudioChannels.clear();
		}
	}
}
