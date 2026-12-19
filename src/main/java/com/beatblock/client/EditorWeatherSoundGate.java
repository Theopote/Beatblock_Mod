package com.beatblock.client;

import net.minecraft.client.MinecraftClient;
import net.minecraft.client.sound.SoundInstance;
import net.minecraft.client.sound.SoundManager;
import net.minecraft.sound.SoundCategory;
import net.minecraft.sound.SoundEvents;
import net.minecraft.util.Identifier;
import org.jspecify.annotations.Nullable;

/**
 * Filters vanilla weather sounds while {@link EditorWeatherIsolation} owns the editor session.
 * Match requires the {@code minecraft} namespace. A future BeatBlock cue that reuses these
 * paths must carry its own source; path equality alone is not a BeatBlock sound.
 */
public final class EditorWeatherSoundGate {

	public static final String THUNDER = "entity.lightning_bolt.thunder";
	public static final String IMPACT = "entity.lightning_bolt.impact";
	public static final String RAIN = "weather.rain";
	public static final String RAIN_ABOVE = "weather.rain.above";

	private EditorWeatherSoundGate() {}

	public static boolean isVanillaWeatherSound(@Nullable Identifier id) {
		if (id == null || !Identifier.DEFAULT_NAMESPACE.equals(id.getNamespace())) {
			return false;
		}
		String path = id.getPath();
		return THUNDER.equals(path) || IMPACT.equals(path) || RAIN.equals(path) || RAIN_ABOVE.equals(path);
	}

	/** Isolation on + vanilla weather id. Timeline storm presentation does not reopen this gate. */
	public static boolean shouldBlock(@Nullable SoundInstance sound) {
		return sound != null && shouldBlock(sound.getId());
	}

	public static boolean shouldBlock(@Nullable Identifier id) {
		return EditorWeatherIsolation.isActive() && isVanillaWeatherSound(id);
	}

	/** Stop weather sounds that started before the editor session. No-op without a client. */
	public static void stopPlayingVanillaWeather() {
		MinecraftClient client = MinecraftClient.getInstance();
		if (client == null) {
			return;
		}
		SoundManager manager = client.getSoundManager();
		if (manager == null) {
			return;
		}
		stop(manager, SoundEvents.ENTITY_LIGHTNING_BOLT_THUNDER.id());
		stop(manager, SoundEvents.ENTITY_LIGHTNING_BOLT_IMPACT.id());
		stop(manager, SoundEvents.WEATHER_RAIN.id());
		stop(manager, SoundEvents.WEATHER_RAIN_ABOVE.id());
	}

	private static void stop(SoundManager manager, Identifier id) {
		manager.stopSounds(id, SoundCategory.WEATHER);
	}
}
