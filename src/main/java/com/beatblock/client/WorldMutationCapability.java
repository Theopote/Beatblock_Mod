package com.beatblock.client;

import com.beatblock.network.WorldMutationTransport;
import com.beatblock.network.WorldMutationTransportRegistry;
import net.minecraft.world.World;
import org.jspecify.annotations.Nullable;

/**
 * Authoritative world-write capability for the current client context (Phase 0.4).
 * <p>
 * Derived from the real integrated-server write path — never from merely having a
 * remote transport registered in {@link WorldMutationTransportRegistry}.
 */
public enum WorldMutationCapability {
	/** Local integrated server can accept authoritative block writes. */
	INTEGRATED_LOCAL,
	/** No authoritative write path (remote client, no world, or server missing). */
	UNAVAILABLE,
	/**
	 * Registry reports dedicated/remote mode, but Fabric receivers are not wired.
	 * Treated as write-unavailable until Phase 9 multiplayer enablement.
	 */
	DEDICATED_UNSUPPORTED;

	/** True only when PLACE / CLEAR / BUILD / BuildLayer / export construction may write. */
	public boolean allowsAuthoritativeWrites() {
		return this == INTEGRATED_LOCAL;
	}

	/**
	 * Resolve capability from the live Minecraft client + optional reference world.
	 * Remote transport registration alone never yields {@link #INTEGRATED_LOCAL}.
	 */
	public static WorldMutationCapability resolve(@Nullable World referenceWorld) {
		if (BeatBlockAuthoritativeWorldMutator.isAuthoritativeWorldAvailable(referenceWorld)) {
			return INTEGRATED_LOCAL;
		}
		WorldMutationTransport.Mode mode = WorldMutationTransportRegistry.resolveMode(false);
		if (mode == WorldMutationTransport.Mode.DEDICATED_CLIENT
			|| WorldMutationTransportRegistry.remoteTransportOrNull() != null) {
			return DEDICATED_UNSUPPORTED;
		}
		return UNAVAILABLE;
	}
}
