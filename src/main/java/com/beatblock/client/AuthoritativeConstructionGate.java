package com.beatblock.client;

import com.beatblock.ui.i18n.BBTexts;
import com.beatblock.ui.notification.ToastNotificationSystem;
import net.minecraft.world.World;
import org.jspecify.annotations.Nullable;

import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Phase 0.4 capability gate helpers: toast dedupe + join/leave reset.
 */
public final class AuthoritativeConstructionGate {

	private static final AtomicBoolean TOASTED_UNSUPPORTED = new AtomicBoolean(false);
	private static volatile WorldMutationCapability lastCapability = WorldMutationCapability.UNAVAILABLE;

	private AuthoritativeConstructionGate() {}

	public static WorldMutationCapability current(@Nullable World world) {
		WorldMutationCapability capability = WorldMutationCapability.resolve(world);
		lastCapability = capability;
		return capability;
	}

	public static WorldMutationCapability lastKnown() {
		return lastCapability;
	}

	public static boolean allowsAuthoritativeWrites(@Nullable World world) {
		return current(world).allowsAuthoritativeWrites();
	}

	/** World join/leave: recompute and allow one new toast if construction is unavailable. */
	public static void onWorldSessionChanged(@Nullable World world) {
		TOASTED_UNSUPPORTED.set(false);
		current(world);
	}

	/** One short toast per world session when authoritative construction is attempted while unavailable. */
	public static void notifyUnsupportedOnce() {
		if (!TOASTED_UNSUPPORTED.compareAndSet(false, true)) {
			return;
		}
		ToastNotificationSystem.showError(BBTexts.get("beatblock.world.mutation.unavailable"));
	}
}
