package com.beatblock.network;

import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 专用多人服务器侧的演出批次执行与回滚协调器。
 * <p>
 * 保证：
 * <ul>
 *   <li>每个会话内 {@code batchId} 严格单调递增，防重放；</li>
 *   <li>对每个被修改坐标按「首次写入优先（first-write-wins）」捕获原始方块状态；</li>
 *   <li>收到回滚请求或触发者断线时，按逆序恢复所有已捕获的原始方块状态并释放会话内存。</li>
 * </ul>
 */
public final class ServerMutationSessionHandler {

	public record BlockKey(String dimensionId, int x, int y, int z) {}

	/** 与 {@code ServerWorld} 解耦的最小世界读写接口，便于离线单元测试与服务端适配。 */
	public interface ServerWorldAdapter {
		@Nullable String getBlockStateSpec(String dimensionId, int x, int y, int z);

		boolean setBlockStateSpec(String dimensionId, int x, int y, int z, String blockStateSpec);
	}

	@FunctionalInterface
	private interface StateReader {
		@Nullable String read(String dimensionId, int x, int y, int z);
	}

	@FunctionalInterface
	private interface StateWriter {
		boolean write(String dimensionId, int x, int y, int z, String blockStateSpec);
	}

	private static final class SessionState {
		final String ownerUuid;
		long lastBatchId = 0L;
		final Map<BlockKey, String> originalStates = new LinkedHashMap<>();

		SessionState(String ownerUuid) {
			this.ownerUuid = ownerUuid;
		}
	}

	private final ServerMutationPermissionPolicy permissionPolicy;
	private final StateReader stateReader;
	private final StateWriter stateWriter;
	private final Map<String, SessionState> sessions = new LinkedHashMap<>();

	public ServerMutationSessionHandler(
		ServerMutationPermissionPolicy permissionPolicy,
		ServerWorldAdapter worldAdapter
	) {
		this(permissionPolicy.config(), worldAdapter);
	}

	public ServerMutationSessionHandler(
		ServerMutationPermissionPolicy.Config policyConfig,
		ServerWorldAdapter worldAdapter
	) {
		this.permissionPolicy = new ServerMutationPermissionPolicy(policyConfig);
		this.stateReader = worldAdapter::getBlockStateSpec;
		this.stateWriter = worldAdapter::setBlockStateSpec;
	}

	public synchronized WorldMutationBatchCodec.AckPacket handleBatch(
		ServerMutationPermissionPolicy.PlayerIdentity player,
		WorldMutationBatchCodec.BatchPacket packet,
		long nowMs
	) {
		if (packet.sessionId().isBlank()) {
			return new WorldMutationBatchCodec.AckPacket(
				packet.sessionId(),
				packet.batchId(),
				WorldMutationBatchCodec.AckStatus.REJECTED_INVALID_BATCH,
				0,
				"Session id must not be blank"
			);
		}
		SessionState existing = sessions.get(packet.sessionId());
		if (existing != null && !existing.ownerUuid.equals(player.playerUuid())) {
			return new WorldMutationBatchCodec.AckPacket(
				packet.sessionId(),
				packet.batchId(),
				WorldMutationBatchCodec.AckStatus.REJECTED_PERMISSION,
				0,
				"Session belongs to another player"
			);
		}
		if (existing != null && packet.batchId() <= existing.lastBatchId) {
			return new WorldMutationBatchCodec.AckPacket(
				packet.sessionId(),
				packet.batchId(),
				WorldMutationBatchCodec.AckStatus.REJECTED_INVALID_BATCH,
				0,
				"Non-monotonic batchId: " + packet.batchId() + " <= " + existing.lastBatchId
			);
		}

		int currentBlocks = existing != null ? existing.originalStates.size() : 0;
		ServerMutationPermissionPolicy.Decision decision = permissionPolicy.authorize(
			player,
			packet.mutations().size(),
			currentBlocks,
			nowMs
		);
		if (!decision.allowed()) {
			return new WorldMutationBatchCodec.AckPacket(
				packet.sessionId(),
				packet.batchId(),
				decision.rejectionStatus(),
				0,
				decision.reason()
			);
		}

		SessionState session = existing != null
			? existing
			: sessions.computeIfAbsent(packet.sessionId(), ignored -> new SessionState(player.playerUuid()));
		session.lastBatchId = packet.batchId();

		int applied = 0;
		for (WorldMutationTransport.WorldMutationRecord mutation : packet.mutations()) {
			BlockKey key = new BlockKey(packet.dimensionId(), mutation.x(), mutation.y(), mutation.z());
			if (!session.originalStates.containsKey(key)) {
				String original = stateReader.read(
					packet.dimensionId(),
					mutation.x(),
					mutation.y(),
					mutation.z()
				);
				if (original == null) {
					// Chunk unloaded or dimension unavailable — skip safely
					continue;
				}
				session.originalStates.put(key, original);
			}
			if (stateWriter.write(
				packet.dimensionId(),
				mutation.x(),
				mutation.y(),
				mutation.z(),
				mutation.blockStateSpec()
			)) {
				applied++;
			}
		}

		return new WorldMutationBatchCodec.AckPacket(
			packet.sessionId(),
			packet.batchId(),
			WorldMutationBatchCodec.AckStatus.ACCEPTED,
			applied,
			""
		);
	}

	public synchronized WorldMutationBatchCodec.AckPacket handleRollback(
		ServerMutationPermissionPolicy.PlayerIdentity player,
		String sessionId
	) {
		SessionState session = sessions.get(sessionId);
		if (session == null) {
			return new WorldMutationBatchCodec.AckPacket(
				sessionId,
				0L,
				WorldMutationBatchCodec.AckStatus.ROLLED_BACK,
				0,
				"No active session"
			);
		}
		if (!session.ownerUuid.equals(player.playerUuid())
			&& player.permissionLevel() < permissionPolicy.config().minPermissionLevel()) {
			return new WorldMutationBatchCodec.AckPacket(
				sessionId,
				0L,
				WorldMutationBatchCodec.AckStatus.REJECTED_PERMISSION,
				0,
				"Not authorized to roll back another player's session"
			);
		}
		int restored = restoreAndRemoveSession(sessionId);
		return new WorldMutationBatchCodec.AckPacket(
			sessionId,
			0L,
			WorldMutationBatchCodec.AckStatus.ROLLED_BACK,
			restored,
			""
		);
	}

	/** 玩家断线时自动回滚其名下全部活跃演出会话。 */
	public synchronized int onPlayerDisconnect(String playerUuid) {
		List<String> ownedSessions = new ArrayList<>();
		for (Map.Entry<String, SessionState> entry : sessions.entrySet()) {
			if (entry.getValue().ownerUuid.equals(playerUuid)) {
				ownedSessions.add(entry.getKey());
			}
		}
		int totalRestored = 0;
		for (String sid : ownedSessions) {
			totalRestored += restoreAndRemoveSession(sid);
		}
		permissionPolicy.clearPlayer(playerUuid);
		return totalRestored;
	}

	public synchronized int activeSessionCount() {
		return sessions.size();
	}

	private int restoreAndRemoveSession(String sessionId) {
		SessionState session = sessions.remove(sessionId);
		if (session == null || session.originalStates.isEmpty()) {
			return 0;
		}
		List<Map.Entry<BlockKey, String>> entries = new ArrayList<>(session.originalStates.entrySet());
		Collections.reverse(entries);
		int restored = 0;
		for (Map.Entry<BlockKey, String> entry : entries) {
			BlockKey k = entry.getKey();
			if (stateWriter.write(k.dimensionId(), k.x(), k.y(), k.z(), entry.getValue())) {
				restored++;
			}
		}
		return restored;
	}
}
