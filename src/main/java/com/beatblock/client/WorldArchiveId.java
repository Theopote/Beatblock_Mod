package com.beatblock.client;

import org.jspecify.annotations.Nullable;

import java.nio.file.Path;
import java.util.Objects;
import java.util.UUID;

/**
 * Stable same-process identity for a Minecraft save / archive.
 * Not durable across JVM restarts — crash recovery is explicitly unsupported (Phase 0.3.4).
 */
public final class WorldArchiveId {

	private final String token;

	private WorldArchiveId(String token) {
		this.token = Objects.requireNonNull(token, "token");
	}

	/** Prefer save-root path; otherwise mint a once-per-join UUID that is never reused. */
	public static WorldArchiveId ofSaveRoot(@Nullable Path worldRoot) {
		if (worldRoot != null) {
			try {
				return new WorldArchiveId("path:" + worldRoot.toAbsolutePath().normalize());
			} catch (RuntimeException ignored) {
				// Fall through to ephemeral id.
			}
		}
		return ephemeral();
	}

	public static WorldArchiveId ephemeral() {
		return new WorldArchiveId("ephemeral:" + UUID.randomUUID());
	}

	public static WorldArchiveId ofToken(String token) {
		if (token == null || token.isBlank()) {
			return ephemeral();
		}
		return new WorldArchiveId(token);
	}

	public String token() {
		return token;
	}

	/** True when identity was minted without a reliable save-root path (BB-062). */
	public boolean isEphemeral() {
		return token.startsWith("ephemeral:");
	}

	@Override
	public boolean equals(Object o) {
		if (this == o) return true;
		if (!(o instanceof WorldArchiveId other)) return false;
		return token.equals(other.token);
	}

	@Override
	public int hashCode() {
		return token.hashCode();
	}

	@Override
	public String toString() {
		return token;
	}
}
