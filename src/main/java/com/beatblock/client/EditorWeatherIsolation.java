package com.beatblock.client;

import net.minecraft.client.MinecraftClient;
import net.minecraft.client.world.ClientWorld;
import net.minecraft.world.World;
import org.jspecify.annotations.Nullable;

/**
 * Editor-session weather isolation. Native weather keeps running in the background;
 * client gradients are captured and restored without commands or save mutation.
 * <p>
 * Priority while the BeatBlock UI is open: export / timeline presentation, then default clear.
 * Native weather is shown only after {@link #release(MinecraftClient)}.
 * World identity uses the live {@link World} reference, not {@code identityHashCode}.
 */
public final class EditorWeatherIsolation {

	private static boolean active;
	private static boolean applying;
	private static @Nullable World boundWorld;
	private static float nativeRain;
	private static float nativeThunder;
	private static float visualRain;
	private static float visualThunder;

	private EditorWeatherIsolation() {}

	public static boolean isActive() {
		return active;
	}

	public static float visualRain() {
		return visualRain;
	}

	public static float visualThunder() {
		return visualThunder;
	}

	public static float nativeRain() {
		return nativeRain;
	}

	public static float nativeThunder() {
		return nativeThunder;
	}

	public static void acquire(@Nullable MinecraftClient client) {
		if (client == null || client.world == null) {
			return;
		}
		acquireWorld(client.world);
	}

	static void acquireWorld(World world) {
		if (active && boundWorld == world) {
			applyVisual(world);
			return;
		}
		if (active && boundWorld != null && boundWorld != world) {
			// Previous world is gone or replaced. Do not write its baseline onto the new world.
			active = false;
			boundWorld = null;
		}
		nativeRain = clamp(world.getRainGradient(1f));
		nativeThunder = clamp(world.getThunderGradient(1f));
		boundWorld = world;
		visualRain = 0f;
		visualThunder = 0f;
		active = true;
		applyVisual(world);
		EditorWeatherSoundGate.stopPlayingVanillaWeather();
	}

	public static void release(@Nullable MinecraftClient client) {
		World world = client != null ? client.world : null;
		releaseWorld(world);
	}

	static void releaseWorld(@Nullable World world) {
		if (!active) {
			return;
		}
		if (world != null && world == boundWorld) {
			applyRaw(world, nativeRain, nativeThunder);
		}
		active = false;
		boundWorld = null;
		visualRain = 0f;
		visualThunder = 0f;
	}

	/** Drop isolation without writing gradients (disconnect / missing world). */
	public static void abandon() {
		active = false;
		boundWorld = null;
		visualRain = 0f;
		visualThunder = 0f;
	}

	public static void setPresentation(float rain, float thunder) {
		visualRain = clamp(rain);
		visualThunder = clamp(thunder);
		MinecraftClient client = MinecraftClient.getInstance();
		if (active && client != null && client.world != null && client.world == boundWorld) {
			applyVisual(client.world);
		}
	}

	public static void setPresentationClear() {
		setPresentation(0f, 0f);
	}

	public static void tick(@Nullable MinecraftClient client) {
		if (client == null) {
			return;
		}
		boolean uiOpen = client.currentScreen instanceof BeatBlockUIScreen;
		ClientWorld world = client.world;
		if (!uiOpen || world == null) {
			if (active) {
				if (world == null) {
					abandon();
				} else {
					releaseWorld(world);
				}
			}
			return;
		}
		if (!active || boundWorld != world) {
			acquireWorld(world);
			return;
		}
		applyVisual(world);
	}

	/**
	 * @return true when the vanilla gradient write was captured as native weather and must be cancelled.
	 */
	public static boolean captureNativeRain(@Nullable World world, float rain) {
		if (!shouldCapture(world)) {
			return false;
		}
		nativeRain = clamp(rain);
		applyVisual(world);
		return true;
	}

	public static boolean captureNativeThunder(@Nullable World world, float thunder) {
		if (!shouldCapture(world)) {
			return false;
		}
		nativeThunder = clamp(thunder);
		applyVisual(world);
		return true;
	}

	/**
	 * Suppress Minecraft lightning sky flash for the whole editor session so random native
	 * storms cannot pollute show repeatability. BeatBlock presentation owns storm look.
	 */
	public static boolean suppressNativeLightning() {
		return active;
	}

	/** Test hook: reset process-wide isolation without touching a world. */
	static void resetForTest() {
		active = false;
		applying = false;
		boundWorld = null;
		nativeRain = 0f;
		nativeThunder = 0f;
		visualRain = 0f;
		visualThunder = 0f;
	}

	/** Test hook: acquire without a real World (capture/match require a live world). */
	static void acquireForTest(float rain, float thunder) {
		nativeRain = clamp(rain);
		nativeThunder = clamp(thunder);
		boundWorld = null;
		visualRain = 0f;
		visualThunder = 0f;
		active = true;
	}

	private static boolean shouldCapture(@Nullable World world) {
		return !applying
			&& active
			&& world != null
			&& world == boundWorld;
	}

	private static void applyVisual(World world) {
		applyRaw(world, visualRain, visualThunder);
	}

	private static void applyRaw(World world, float rain, float thunder) {
		applying = true;
		try {
			world.setRainGradient(rain);
			world.setThunderGradient(thunder);
		} finally {
			applying = false;
		}
	}

	private static float clamp(float value) {
		if (!Float.isFinite(value)) {
			return 0f;
		}
		return Math.max(0f, Math.min(1f, value));
	}
}
