package com.beatblock.network;

import org.jspecify.annotations.Nullable;

import java.util.List;

/**
 * 权威世界方块变更的传输抽象（M7-4）。
 * <p>
 * 单人模式走本地集成服务端零开销快路径（{@link Mode#INTEGRATED_LOCAL}）；
 * 专用多人服务器客户端通过 Fabric Networking C2S/S2C 通道（{@link Mode#DEDICATED_CLIENT}）
 * 提交经服务端权限校验与压缩的批次变更，并支持演出结束或断线时的确定性回滚。
 */
public interface WorldMutationTransport {

	enum Mode {
		/** 单人集成服务端直写（零网络序列化开销）。 */
		INTEGRATED_LOCAL,
		/** 专用多人服务器客户端（经 C2S/S2C 协议同步）。 */
		DEDICATED_CLIENT,
		/** 当前无可用权威通道。 */
		UNAVAILABLE
	}

	/**
	 * 与 Minecraft 运行时解耦的轻量方块变更记录（可跨线程、可网络序列化、可纯 Java 单测）。
	 */
	record WorldMutationRecord(int x, int y, int z, String blockStateSpec) {
		public WorldMutationRecord {
			blockStateSpec = blockStateSpec != null ? blockStateSpec.trim() : "minecraft:air";
			if (blockStateSpec.isEmpty()) {
				blockStateSpec = "minecraft:air";
			}
		}
	}

	record SendResult(boolean accepted, String reason, long batchId, int mutationCount) {
		public static SendResult ok(long batchId, int mutationCount) {
			return new SendResult(true, "", batchId, mutationCount);
		}

		public static SendResult rejected(long batchId, String reason) {
			return new SendResult(false, reason != null ? reason : "rejected", batchId, 0);
		}
	}

	Mode mode();

	SendResult submitBatch(
		String dimensionId,
		String sessionId,
		long batchId,
		List<WorldMutationRecord> mutations
	);

	SendResult requestRollback(String sessionId);

	/** 无可用权威世界时的空实现。 */
	WorldMutationTransport UNAVAILABLE_TRANSPORT = new WorldMutationTransport() {
		@Override
		public Mode mode() {
			return Mode.UNAVAILABLE;
		}

		@Override
		public SendResult submitBatch(
			String dimensionId,
			String sessionId,
			long batchId,
			List<WorldMutationRecord> mutations
		) {
			return SendResult.rejected(batchId, "No authoritative world transport available");
		}

		@Override
		public SendResult requestRollback(@Nullable String sessionId) {
			return SendResult.rejected(0L, "No authoritative world transport available");
		}
	};
}
