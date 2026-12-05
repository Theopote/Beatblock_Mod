package com.beatblock.network;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;

class ServerMutationSessionHandlerTest {

	private static final ServerMutationPermissionPolicy.PlayerIdentity OP_CREATIVE =
		new ServerMutationPermissionPolicy.PlayerIdentity("uuid-op", 2, true);
	private static final ServerMutationPermissionPolicy.PlayerIdentity NON_OP =
		new ServerMutationPermissionPolicy.PlayerIdentity("uuid-guest", 0, true);
	private static final ServerMutationPermissionPolicy.PlayerIdentity OP_SURVIVAL =
		new ServerMutationPermissionPolicy.PlayerIdentity("uuid-surv", 2, false);

	private static final class InMemoryWorld implements ServerMutationSessionHandler.ServerWorldAdapter {
		final Map<ServerMutationSessionHandler.BlockKey, String> blocks = new HashMap<>();

		InMemoryWorld put(int x, int y, int z, String state) {
			blocks.put(new ServerMutationSessionHandler.BlockKey("minecraft:overworld", x, y, z), state);
			return this;
		}

		String get(int x, int y, int z) {
			return blocks.get(new ServerMutationSessionHandler.BlockKey("minecraft:overworld", x, y, z));
		}

		@Override
		public String getBlockStateSpec(String dimensionId, int x, int y, int z) {
			return blocks.getOrDefault(
				new ServerMutationSessionHandler.BlockKey(dimensionId, x, y, z),
				"minecraft:air"
			);
		}

		@Override
		public boolean setBlockStateSpec(String dimensionId, int x, int y, int z, String blockStateSpec) {
			blocks.put(new ServerMutationSessionHandler.BlockKey(dimensionId, x, y, z), blockStateSpec);
			return true;
		}
	}

	@AfterEach
	void tearDown() {
		WorldMutationTransportRegistry.clearRemoteTransport();
	}

	@Test
	void deniesNonOpAndSurvivalPlayers() {
		InMemoryWorld world = new InMemoryWorld().put(0, 64, 0, "minecraft:stone");
		ServerMutationSessionHandler handler = new ServerMutationSessionHandler(
			new ServerMutationPermissionPolicy(), world
		);
		WorldMutationBatchCodec.BatchPacket batch = new WorldMutationBatchCodec.BatchPacket(
			"minecraft:overworld",
			"show-1",
			1L,
			List.of(new WorldMutationTransport.WorldMutationRecord(0, 64, 0, "minecraft:gold_block"))
		);

		var guestAck = handler.handleBatch(NON_OP, batch, 1000L);
		assertEquals(WorldMutationBatchCodec.AckStatus.REJECTED_PERMISSION, guestAck.status());
		assertEquals("minecraft:stone", world.get(0, 64, 0));

		var survAck = handler.handleBatch(OP_SURVIVAL, batch, 1000L);
		assertEquals(WorldMutationBatchCodec.AckStatus.REJECTED_PERMISSION, survAck.status());
		assertEquals("minecraft:stone", world.get(0, 64, 0));
	}

	@Test
	void capturesFirstWriteOriginalStateAndRestoresOnRollback() {
		InMemoryWorld world = new InMemoryWorld()
			.put(1, 64, 1, "minecraft:grass_block")
			.put(2, 64, 1, "minecraft:dirt");
		ServerMutationSessionHandler handler = new ServerMutationSessionHandler(
			new ServerMutationPermissionPolicy(), world
		);

		var ack1 = handler.handleBatch(OP_CREATIVE, new WorldMutationBatchCodec.BatchPacket(
			"minecraft:overworld", "show-1", 1L,
			List.of(
				new WorldMutationTransport.WorldMutationRecord(1, 64, 1, "minecraft:glowstone"),
				new WorldMutationTransport.WorldMutationRecord(2, 64, 1, "minecraft:sea_lantern")
			)
		), 1000L);
		assertEquals(WorldMutationBatchCodec.AckStatus.ACCEPTED, ack1.status());
		assertEquals(2, ack1.appliedCount());

		// Second batch overwrites (1, 64, 1) again — original snapshot must remain grass_block!
		var ack2 = handler.handleBatch(OP_CREATIVE, new WorldMutationBatchCodec.BatchPacket(
			"minecraft:overworld", "show-1", 2L,
			List.of(new WorldMutationTransport.WorldMutationRecord(1, 64, 1, "minecraft:diamond_block"))
		), 1100L);
		assertEquals(WorldMutationBatchCodec.AckStatus.ACCEPTED, ack2.status());
		assertEquals("minecraft:diamond_block", world.get(1, 64, 1));

		// Replay with non-monotonic batchId is rejected
		var replayAck = handler.handleBatch(OP_CREATIVE, new WorldMutationBatchCodec.BatchPacket(
			"minecraft:overworld", "show-1", 2L,
			List.of(new WorldMutationTransport.WorldMutationRecord(1, 64, 1, "minecraft:air"))
		), 1200L);
		assertEquals(WorldMutationBatchCodec.AckStatus.REJECTED_INVALID_BATCH, replayAck.status());

		// Rollback restores original pre-show states
		var rollbackAck = handler.handleRollback(OP_CREATIVE, "show-1");
		assertEquals(WorldMutationBatchCodec.AckStatus.ROLLED_BACK, rollbackAck.status());
		assertEquals(2, rollbackAck.appliedCount());
		assertEquals("minecraft:grass_block", world.get(1, 64, 1));
		assertEquals("minecraft:dirt", world.get(2, 64, 1));
		assertEquals(0, handler.activeSessionCount());
	}

	@Test
	void enforcesRateLimitAndAutoRollsBackOnDisconnect() {
		InMemoryWorld world = new InMemoryWorld().put(0, 64, 0, "minecraft:stone");
		ServerMutationPermissionPolicy policy = new ServerMutationPermissionPolicy(
			new ServerMutationPermissionPolicy.Config(2, true, 10, 20, 2)
		);
		ServerMutationSessionHandler handler = new ServerMutationSessionHandler(policy, world);

		var ok = handler.handleBatch(OP_CREATIVE, new WorldMutationBatchCodec.BatchPacket(
			"minecraft:overworld", "s-rate", 1L,
			List.of(
				new WorldMutationTransport.WorldMutationRecord(0, 64, 0, "minecraft:gold_block"),
				new WorldMutationTransport.WorldMutationRecord(1, 64, 0, "minecraft:gold_block")
			)
		), 5000L);
		assertEquals(WorldMutationBatchCodec.AckStatus.ACCEPTED, ok.status());

		// Exceeds 2 blocks/sec window
		var throttled = handler.handleBatch(OP_CREATIVE, new WorldMutationBatchCodec.BatchPacket(
			"minecraft:overworld", "s-rate", 2L,
			List.of(new WorldMutationTransport.WorldMutationRecord(2, 64, 0, "minecraft:gold_block"))
		), 5100L);
		assertEquals(WorldMutationBatchCodec.AckStatus.REJECTED_RATE_LIMIT, throttled.status());

		// Player disconnects -> all active sessions rolled back automatically
		int restored = handler.onPlayerDisconnect(OP_CREATIVE.playerUuid());
		assertEquals(2, restored);
		assertEquals("minecraft:stone", world.get(0, 64, 0));
		assertEquals("minecraft:air", world.get(1, 64, 0));
		assertEquals(0, handler.activeSessionCount());
	}

	@Test
	void transportRegistryPrefersIntegratedLocalAndFallsBackToRemote() {
		assertEquals(WorldMutationTransport.Mode.INTEGRATED_LOCAL, WorldMutationTransportRegistry.resolveMode(true));
		assertEquals(WorldMutationTransport.Mode.UNAVAILABLE, WorldMutationTransportRegistry.resolveMode(false));

		WorldMutationTransportRegistry.registerRemoteTransport(new WorldMutationTransport() {
			@Override
			public Mode mode() {
				return Mode.DEDICATED_CLIENT;
			}

			@Override
			public SendResult submitBatch(String d, String s, long b, List<WorldMutationRecord> m) {
				return SendResult.ok(b, m.size());
			}

			@Override
			public SendResult requestRollback(String s) {
				return SendResult.ok(0L, 0);
			}
		});

		assertEquals(WorldMutationTransport.Mode.INTEGRATED_LOCAL, WorldMutationTransportRegistry.resolveMode(true));
		assertEquals(WorldMutationTransport.Mode.DEDICATED_CLIENT, WorldMutationTransportRegistry.resolveMode(false));
	}
}
