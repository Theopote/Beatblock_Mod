package com.beatblock.network;

import java.util.HashMap;
import java.util.Map;

/**
 * 专用多人服务器侧的权限与速率校验策略。
 * <p>
 * 校验项：
 * <ol>
 *   <li>玩家 OP 权限等级（默认 ≥ 2）与可选创造模式要求；</li>
 *   <li>单批方块变更上限（默认 4,096）与单会话累计变更上限（默认 65,536）；</li>
 *   <li>按玩家维度的滑动窗口速率限制（默认 16,384 blocks/s），防止恶意客户端洪水攻击。</li>
 * </ol>
 */
public final class ServerMutationPermissionPolicy {

	public record Config(
		int minPermissionLevel,
		boolean requireCreativeMode,
		int maxBlocksPerBatch,
		int maxBlocksPerSession,
		int maxBlocksPerSecond
	) {
		public static final Config DEFAULT = new Config(2, true, 4096, 65_536, 16_384);
	}

	public record PlayerIdentity(
		String playerUuid,
		int permissionLevel,
		boolean creativeMode
	) {}

	public record Decision(
		boolean allowed,
		WorldMutationBatchCodec.AckStatus rejectionStatus,
		String reason
	) {
		public static Decision allow() {
			return new Decision(true, WorldMutationBatchCodec.AckStatus.ACCEPTED, "");
		}

		public static Decision deny(WorldMutationBatchCodec.AckStatus status, String reason) {
			return new Decision(false, status, reason);
		}
	}

	private static final class WindowState {
		long windowStartMs;
		int blocksInWindow;
	}

	private final Config config;
	private final Map<String, WindowState> rateWindows = new HashMap<>();

	public ServerMutationPermissionPolicy() {
		this(Config.DEFAULT);
	}

	public ServerMutationPermissionPolicy(Config config) {
		this.config = config != null ? config : Config.DEFAULT;
	}

	public Config config() {
		return config;
	}

	public synchronized Decision authorize(
		PlayerIdentity player,
		int batchSize,
		int currentSessionBlockCount,
		long nowMs
	) {
		if (player.permissionLevel() < config.minPermissionLevel()) {
			return Decision.deny(
				WorldMutationBatchCodec.AckStatus.REJECTED_PERMISSION,
				"Insufficient permission level: " + player.permissionLevel() + " < " + config.minPermissionLevel()
			);
		}
		if (config.requireCreativeMode() && !player.creativeMode()) {
			return Decision.deny(
				WorldMutationBatchCodec.AckStatus.REJECTED_PERMISSION,
				"Creative mode is required for authoritative performance playback"
			);
		}
		if (batchSize < 0 || batchSize > config.maxBlocksPerBatch()) {
			return Decision.deny(
				WorldMutationBatchCodec.AckStatus.REJECTED_INVALID_BATCH,
				"Batch size " + batchSize + " exceeds limit " + config.maxBlocksPerBatch()
			);
		}
		if (currentSessionBlockCount + batchSize > config.maxBlocksPerSession()) {
			return Decision.deny(
				WorldMutationBatchCodec.AckStatus.REJECTED_RATE_LIMIT,
				"Session block budget exceeded (" + config.maxBlocksPerSession() + ")"
			);
		}
		WindowState win = rateWindows.computeIfAbsent(player.playerUuid(), ignored -> {
			WindowState s = new WindowState();
			s.windowStartMs = nowMs;
			return s;
		});
		if (nowMs - win.windowStartMs >= 1000L) {
			win.windowStartMs = nowMs;
			win.blocksInWindow = 0;
		}
		if (win.blocksInWindow + batchSize > config.maxBlocksPerSecond()) {
			return Decision.deny(
				WorldMutationBatchCodec.AckStatus.REJECTED_RATE_LIMIT,
				"Rate limit exceeded (" + config.maxBlocksPerSecond() + " blocks/s)"
			);
		}
		win.blocksInWindow += batchSize;
		return Decision.allow();
	}

	public synchronized void clearPlayer(String playerUuid) {
		rateWindows.remove(playerUuid);
	}
}
