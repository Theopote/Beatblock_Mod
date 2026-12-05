package com.beatblock.network;

import org.jspecify.annotations.Nullable;

/**
 * 当前客户端活跃 {@link WorldMutationTransport} 注册表。
 * <p>
 * 单人模式默认无远程覆盖（由 {@code BeatBlockAuthoritativeWorldMutator} 走本地集成服务端零开销快路径）；
 * 当客户端接入启用了 BeatBlock 服务端协议的专用多人服时，网络握手完成后可注册远程传输实现，断开连接时重置。
 */
public final class WorldMutationTransportRegistry {

	private static volatile @Nullable WorldMutationTransport remoteTransport;

	private WorldMutationTransportRegistry() {}

	public static void registerRemoteTransport(@Nullable WorldMutationTransport transport) {
		remoteTransport = transport;
	}

	public static void clearRemoteTransport() {
		remoteTransport = null;
	}

	public static @Nullable WorldMutationTransport remoteTransportOrNull() {
		return remoteTransport;
	}

	public static WorldMutationTransport.Mode resolveMode(boolean hasIntegratedServer) {
		if (hasIntegratedServer) {
			return WorldMutationTransport.Mode.INTEGRATED_LOCAL;
		}
		WorldMutationTransport remote = remoteTransport;
		return remote != null ? remote.mode() : WorldMutationTransport.Mode.UNAVAILABLE;
	}
}
