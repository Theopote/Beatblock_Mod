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

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.BooleanSupplier;
import java.util.function.LongSupplier;
import java.util.function.Supplier;

/**
 * Client presentation surface for global VFX / weather / stem mix.
 * Separated from {@link BeatBlockClientDriver} so playback orchestration does not own overlay details.
 * <p>
 * BB-273–276: single {@link #applyResolved} path for Preview / Formal / Export overlays,
 * with {@link PresentationBaseline} ownership for weather and AudioMix channels.
 */
public final class PresentationStateCoordinator {

	private static final long AUDIO_RELEASE_RETRY_BASE_MS = 250L;
	private static final long AUDIO_RELEASE_RETRY_MAX_MS = 5_000L;

	private final Supplier<BeatBlockContext> contextSource;
	private final BooleanSupplier exportIsolated;
	private final GlobalEventExecutor globalEventExecutor;
	private final PresentationBaseline baseline = new PresentationBaseline();
	/** R3-06: backoff so OpenAL soft-fail does not rebuild every client tick. */
	private long nextAudioReleaseRetryAtMs;
	private int audioReleaseRetryAttempt;
	/** BB-310/317: injectable monotonic elapsed-ms clock (defaults to nanoTime-based). */
	private LongSupplier clockMs = MONOTONIC_ELAPSED_MS;

	private static final long MONOTONIC_EPOCH_NANOS = System.nanoTime();
	private static final LongSupplier MONOTONIC_ELAPSED_MS = () ->
		(System.nanoTime() - MONOTONIC_EPOCH_NANOS) / 1_000_000L;

	public PresentationStateCoordinator(
		Supplier<BeatBlockContext> contextSource,
		BooleanSupplier exportIsolated
	) {
		this.contextSource = contextSource != null ? contextSource : () -> null;
		this.exportIsolated = exportIsolated != null ? exportIsolated : () -> false;
		this.globalEventExecutor = createGlobalEventExecutor();
	}

	/** Package-visible test hook for AudioMix backoff (BB-310). */
	void setClockMsForTest(LongSupplier clockMs) {
		this.clockMs = clockMs != null ? clockMs : MONOTONIC_ELAPSED_MS;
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
	 * <p>BB-297: soft-failed AudioMix release keeps baseline; retry once after clear.
	 */
	public void clearAfterIsolationReleased() {
		clearPresentationSurfaces();
		// One immediate attempt after Stop; further tick retries use backoff (R3-06).
		nextAudioReleaseRetryAtMs = 0L;
		retryPendingAudioReleaseIfNeeded();
	}

	/**
	 * Discard baseline ownership after world / project switch (BB-275).
	 * Best-effort restores logical mixer gains before abandoning so show gains cannot
	 * become the next project's captured baseline (R3-07).
	 */
	public void discardBaseline() {
		abandonAudioOwnershipRestoringLogicalGains();
		baseline.reset();
		audioReleaseRetryAttempt = 0;
		nextAudioReleaseRetryAtMs = 0L;
	}

	/**
	 * Explicit retry (tests / Stop recovery): bypasses tick backoff.
	 */
	public void retryPendingAudioRelease() {
		nextAudioReleaseRetryAtMs = 0L;
		retryPendingAudioReleaseIfNeeded();
	}

	/**
	 * Client-tick retry that respects exponential backoff (R4-03 / R3-06).
	 * Must be used from ordinary tick — not {@link #retryPendingAudioRelease()}.
	 */
	public void retryPendingAudioReleaseOnTick() {
		retryPendingAudioReleaseIfNeeded();
	}

	/** Package-visible Wave B regression probe (BB-296). */
	boolean hasPendingAudioReleaseForTest() {
		return baseline.pendingAudioRelease;
	}

	/** Package-visible Wave B regression probe (BB-296). */
	boolean hasAudioBaselineForTest() {
		return baseline.audioCaptured;
	}

	private void clearPresentationSurfaces() {
		GlobalVisualEffectOverlay.clear();
		EnvironmentLightingRuntime.clear();
		releaseWeatherToBaselineOrLeave();
		if (EditorWeatherIsolation.isActive()) {
			EditorWeatherIsolation.setPresentationClear();
		}
		releaseOwnedAudioChannels();
		if (baseline.pendingAudioRelease) {
			// BB-297: release soft-failed — keep audio capture + pending; drop weather only.
			baseline.discardWeather();
			return;
		}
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
		if (EditorWeatherIsolation.isActive()) {
			EditorWeatherIsolation.setPresentation(rainGradient, thunderGradient);
			return;
		}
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
			if (!ensureWeatherBaseline()) {
				return;
			}
			if (applyClientVisualWeather(weather)) {
				baseline.weatherOwned = true;
			}
			return;
		}
		releaseWeatherToBaselineOrLeave();
	}

	/**
	 * BB-281/282/285: synthesize mix for show-owned channels only; apply once.
	 * No AudioMix and no prior ownership → do not capture baseline or touch the mixer.
	 */
	private void applyAudioMixOwnership(Map<String, CompiledGlobalEvent> byChannel) {
		Map<String, CompiledGlobalEvent> active = byChannel != null ? byChannel : Map.of();
		BeatBlockContext ctx = contextSource.get();
		var mixer = ctx != null ? ctx.stemMixer() : null;
		if (mixer == null) {
			return;
		}
		retryPendingAudioReleaseIfNeeded();
		// BB-310: while pending release is still in backoff, do not bypass the gate
		// with a second releaseOwnedAudioChannels() on empty AudioMix frames.
		if (active.isEmpty()) {
			if (baseline.pendingAudioRelease) {
				return;
			}
			if (!baseline.ownedAudioChannels.isEmpty()) {
				releaseOwnedAudioChannels();
			}
			return;
		}
		if (!ensureAudioBaseline(mixer)) {
			return;
		}
		if (!baseline.audioIdentityMatches(mixer)) {
			baseline.discardAudio();
			if (!ensureAudioBaseline(mixer)) {
				return;
			}
		}

		Set<String> nextOwned = new LinkedHashSet<>();
		List<String> channels = new ArrayList<>(active.keySet());
		channels.sort(String::compareTo);
		for (String channelKey : channels) {
			CompiledGlobalEvent event = active.get(channelKey);
			if (event == null || !(event.payload() instanceof GlobalEventPayload.AudioMix mix)) {
				continue;
			}
			nextOwned.add(ActiveGlobalEffectState.normalizeChannel(mix.channel()));
		}
		if (nextOwned.isEmpty()) {
			if (!baseline.ownedAudioChannels.isEmpty()) {
				releaseOwnedAudioChannels();
			}
			return;
		}

		// Start from live mixer values so uncontrolled channels are never rewritten (BB-285).
		float master = mixer.masterGain();
		Map<String, Float> stemUpdates = new LinkedHashMap<>();

		// Channels that drop out of ownership this frame restore to session baseline.
		for (String previouslyOwned : baseline.ownedAudioChannels) {
			if (nextOwned.contains(previouslyOwned)) {
				continue;
			}
			if ("master".equals(previouslyOwned)) {
				float b = lookupGainIgnoreCase(baseline.stemGains, "master");
				if (Float.isFinite(b)) {
					master = b;
				}
			} else {
				float b = lookupGainIgnoreCase(baseline.stemGains, previouslyOwned);
				if (Float.isFinite(b)) {
					stemUpdates.put(previouslyOwned, b);
				}
			}
		}

		for (String channelKey : channels) {
			CompiledGlobalEvent event = active.get(channelKey);
			if (event == null || !(event.payload() instanceof GlobalEventPayload.AudioMix mix)) {
				continue;
			}
			String channel = ActiveGlobalEffectState.normalizeChannel(mix.channel());
			if ("master".equals(channel)) {
				master = mix.volume();
			} else {
				stemUpdates.put(channel, mix.volume());
			}
		}

		if (mixer.applyResolvedGains(master, stemUpdates)) {
			baseline.ownedAudioChannels.clear();
			baseline.ownedAudioChannels.addAll(nextOwned);
			// BB-317: re-owning AudioMix cancels stale pending release retries.
			baseline.pendingAudioRelease = false;
			audioReleaseRetryAttempt = 0;
			nextAudioReleaseRetryAtMs = 0L;
		}
	}

	private boolean ensureWeatherBaseline() {
		if (EditorWeatherIsolation.isActive()) {
			return true;
		}
		MinecraftClient client = MinecraftClient.getInstance();
		if (client == null || client.world == null) {
			return false;
		}
		int worldId = System.identityHashCode(client.world);
		if (baseline.weatherCaptured && baseline.worldIdentity != worldId) {
			baseline.discardWeather();
		}
		if (baseline.weatherCaptured) {
			return true;
		}
		baseline.baselineRain = client.world.getRainGradient(0f);
		baseline.baselineThunder = client.world.getThunderGradient(0f);
		baseline.worldIdentity = worldId;
		baseline.weatherCaptured = true;
		return true;
	}

	private boolean ensureAudioBaseline(com.beatblock.audio.StemMixer mixer) {
		if (baseline.audioCaptured && baseline.audioIdentityMatches(mixer)) {
			return true;
		}
		if (baseline.audioCaptured) {
			baseline.discardAudio();
		}
		baseline.stemGains = new LinkedHashMap<>(mixer.snapshotStemGains());
		baseline.mixerIdentity = System.identityHashCode(mixer);
		baseline.mixerGeneration = mixer.resourceGeneration();
		baseline.audioCaptured = true;
		return true;
	}

	private void releaseWeatherToBaselineOrLeave() {
		if (EditorWeatherIsolation.isActive()) {
			// Stop / event end returns to the editor default clear, not native weather.
			EditorWeatherIsolation.setPresentationClear();
			baseline.weatherOwned = false;
			baseline.weatherCaptured = false;
			baseline.worldIdentity = 0;
			return;
		}
		if (!baseline.weatherOwned) {
			return;
		}
		MinecraftClient client = MinecraftClient.getInstance();
		if (client != null && client.world != null
			&& baseline.weatherCaptured
			&& baseline.worldIdentity == System.identityHashCode(client.world)) {
			restoreClientWeather(baseline.baselineRain, baseline.baselineThunder);
		}
		baseline.weatherOwned = false;
		baseline.weatherCaptured = false;
		baseline.worldIdentity = 0;
	}

	private void releaseOwnedAudioChannels() {
		if (!baseline.audioCaptured || baseline.stemGains == null) {
			baseline.ownedAudioChannels.clear();
			baseline.pendingAudioRelease = false;
			return;
		}
		BeatBlockContext ctx = contextSource.get();
		var mixer = ctx != null ? ctx.stemMixer() : null;
		if (mixer == null || !baseline.audioIdentityMatches(mixer)) {
			// Mixer gone or logical resource replaced — drop stale ownership (BB-296).
			baseline.ownedAudioChannels.clear();
			baseline.discardAudio();
			baseline.pendingAudioRelease = false;
			return;
		}
		if (baseline.ownedAudioChannels.isEmpty()) {
			baseline.discardAudio();
			baseline.pendingAudioRelease = false;
			return;
		}
		// Restore only channels the show actually owned (BB-285).
		float master = mixer.masterGain();
		Map<String, Float> stems = new LinkedHashMap<>();
		for (String channel : baseline.ownedAudioChannels) {
			if ("master".equals(channel)) {
				float b = lookupGainIgnoreCase(baseline.stemGains, "master");
				if (Float.isFinite(b)) {
					master = b;
				}
			} else {
				float b = lookupGainIgnoreCase(baseline.stemGains, channel);
				if (Float.isFinite(b)) {
					stems.put(channel, b);
				}
			}
		}
		if (!mixer.applyResolvedGains(master, stems)) {
			// Same mixer temporarily unavailable — keep baseline for a later retry (BB-296).
			baseline.pendingAudioRelease = true;
			return;
		}
		baseline.ownedAudioChannels.clear();
		baseline.discardAudio();
		baseline.pendingAudioRelease = false;
	}

	/** Retry a soft-failed AudioMix release after backend becomes ready again (BB-296). */
	private void retryPendingAudioReleaseIfNeeded() {
		if (!baseline.pendingAudioRelease) {
			audioReleaseRetryAttempt = 0;
			nextAudioReleaseRetryAtMs = 0L;
			return;
		}
		long now = clockMs.getAsLong();
		if (now < nextAudioReleaseRetryAtMs) {
			return;
		}
		releaseOwnedAudioChannels();
		if (baseline.pendingAudioRelease) {
			audioReleaseRetryAttempt = Math.min(audioReleaseRetryAttempt + 1, 6);
			long delay = Math.min(
				AUDIO_RELEASE_RETRY_MAX_MS,
				AUDIO_RELEASE_RETRY_BASE_MS << Math.min(4, audioReleaseRetryAttempt - 1));
			nextAudioReleaseRetryAtMs = now + delay;
		} else {
			audioReleaseRetryAttempt = 0;
			nextAudioReleaseRetryAtMs = 0L;
		}
	}

	/** Project-switch abandon: restore logical gains even when OpenAL apply soft-fails. */
	private void abandonAudioOwnershipRestoringLogicalGains() {
		if (!baseline.audioCaptured || baseline.stemGains == null) {
			return;
		}
		BeatBlockContext ctx = contextSource.get();
		var mixer = ctx != null ? ctx.stemMixer() : null;
		if (mixer == null || !baseline.audioIdentityMatches(mixer)) {
			return;
		}
		if (baseline.ownedAudioChannels.isEmpty()) {
			return;
		}
		float master = mixer.masterGain();
		Map<String, Float> stems = new LinkedHashMap<>();
		for (String channel : baseline.ownedAudioChannels) {
			if ("master".equals(channel)) {
				float b = lookupGainIgnoreCase(baseline.stemGains, "master");
				if (Float.isFinite(b)) {
					master = b;
				}
			} else {
				float b = lookupGainIgnoreCase(baseline.stemGains, channel);
				if (Float.isFinite(b)) {
					stems.put(channel, b);
				}
			}
		}
		mixer.restoreLogicalGainsIgnoringBackend(master, stems);
	}

	private static float lookupGainIgnoreCase(@Nullable Map<String, Float> gains, String channel) {
		if (gains == null) {
			return Float.NaN;
		}
		Float direct = gains.get(channel);
		if (direct != null) {
			return direct;
		}
		for (Map.Entry<String, Float> entry : gains.entrySet()) {
			if (entry.getKey() != null && entry.getKey().equalsIgnoreCase(channel) && entry.getValue() != null) {
				return entry.getValue();
			}
		}
		return Float.NaN;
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
				if (!ensureWeatherBaseline()) {
					return false;
				}
				boolean ok = applyClientVisualWeather(payload);
				if (ok) {
					baseline.weatherOwned = true;
				}
				return ok;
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
				// Live forward cue: update one channel without wiping siblings; Seek uses syncStateful.
				BeatBlockContext ctx = contextSource.get();
				var mixer = ctx != null ? ctx.stemMixer() : null;
				if (mixer == null || !ensureAudioBaseline(mixer)) {
					return false;
				}
				String channel = ActiveGlobalEffectState.normalizeChannel(payload.channel());
				boolean ok = mixer.setStemVolume(channel, payload.volume());
				if (ok) {
					baseline.ownedAudioChannels.add(channel);
				}
				return ok;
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
		if (EditorWeatherIsolation.isActive()) {
			EditorWeatherIsolation.setPresentation(rain ? 1.0f : 0.0f, thunder ? 1.0f : 0.0f);
			return true;
		}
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

	/** Session baseline for weather / AudioMix ownership (BB-274/275/283/287). */
	private static final class PresentationBaseline {
		boolean weatherCaptured;
		boolean weatherOwned;
		float baselineRain;
		float baselineThunder;
		int worldIdentity;
		boolean audioCaptured;
		/** StemMixer instance identity — different mixer objects never share a baseline (BB-287). */
		int mixerIdentity;
		/** Logical {@link com.beatblock.audio.StemMixer#resourceGeneration()} (BB-287). */
		long mixerGeneration = -1L;
		@Nullable Map<String, Float> stemGains;
		final Set<String> ownedAudioChannels = new LinkedHashSet<>();
		/** Soft release failed; keep logical baseline until apply succeeds or identity changes (BB-296). */
		boolean pendingAudioRelease;

		boolean audioIdentityMatches(com.beatblock.audio.StemMixer mixer) {
			return audioCaptured
				&& mixer != null
				&& mixerIdentity == System.identityHashCode(mixer)
				&& mixer.resourceGeneration() == mixerGeneration;
		}

		void discardWeather() {
			weatherCaptured = false;
			weatherOwned = false;
			baselineRain = 0f;
			baselineThunder = 0f;
			worldIdentity = 0;
		}

		void discardAudio() {
			audioCaptured = false;
			mixerIdentity = 0;
			mixerGeneration = -1L;
			stemGains = null;
			ownedAudioChannels.clear();
			pendingAudioRelease = false;
		}

		void reset() {
			discardWeather();
			discardAudio();
		}
	}
}
