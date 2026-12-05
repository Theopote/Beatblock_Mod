package com.beatblock.network;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class WorldMutationBatchCodecTest {

	@Test
	void roundTripSmallBatchWithoutCompression() throws IOException {
		List<WorldMutationTransport.WorldMutationRecord> records = List.of(
			new WorldMutationTransport.WorldMutationRecord(10, 64, -5, "minecraft:stone"),
			new WorldMutationTransport.WorldMutationRecord(11, 64, -5, "minecraft:oak_planks"),
			new WorldMutationTransport.WorldMutationRecord(10, 65, -4, "minecraft:stone")
		);
		WorldMutationBatchCodec.BatchPacket input = new WorldMutationBatchCodec.BatchPacket(
			"minecraft:overworld",
			"session-1",
			42L,
			records
		);

		byte[] encoded = WorldMutationBatchCodec.encodeBatch(input);
		WorldMutationBatchCodec.BatchPacket decoded = WorldMutationBatchCodec.decodeBatch(encoded);

		assertEquals(input.dimensionId(), decoded.dimensionId());
		assertEquals(input.sessionId(), decoded.sessionId());
		assertEquals(input.batchId(), decoded.batchId());
		assertEquals(records, decoded.mutations());
	}

	@Test
	void largeBatchUsesPaletteAndGzipCompressionEffectively() throws IOException {
		List<WorldMutationTransport.WorldMutationRecord> records = new ArrayList<>();
		for (int x = 0; x < 20; x++) {
			for (int z = 0; z < 25; z++) {
				String state = (x + z) % 2 == 0 ? "minecraft:sea_lantern" : "minecraft:quartz_block";
				records.add(new WorldMutationTransport.WorldMutationRecord(100 + x, 70, -200 + z, state));
			}
		}
		WorldMutationBatchCodec.BatchPacket input = new WorldMutationBatchCodec.BatchPacket(
			"minecraft:overworld",
			"stage-show-01",
			7L,
			records
		);

		byte[] encoded = WorldMutationBatchCodec.encodeBatch(input);
		// 500 blocks with repeating states should compress well below 2 KB
		assertTrue(encoded.length < 2048, "Expected compressed payload < 2048 bytes, got " + encoded.length);
		assertEquals(1, encoded[1], "Expected GZIP flag on large repeating batch");

		WorldMutationBatchCodec.BatchPacket decoded = WorldMutationBatchCodec.decodeBatch(encoded);
		assertEquals(records, decoded.mutations());
	}

	@Test
	void rejectsBatchExceedingMaxSize() {
		List<WorldMutationTransport.WorldMutationRecord> oversized = new ArrayList<>();
		for (int i = 0; i <= WorldMutationBatchCodec.MAX_BATCH_SIZE; i++) {
			oversized.add(new WorldMutationTransport.WorldMutationRecord(i, 64, 0, "minecraft:air"));
		}
		WorldMutationBatchCodec.BatchPacket packet = new WorldMutationBatchCodec.BatchPacket(
			"minecraft:overworld", "s", 1L, oversized
		);
		assertThrows(IllegalArgumentException.class, () -> WorldMutationBatchCodec.encodeBatch(packet));
	}

	@Test
	void rejectsCorruptOrUnsupportedProtocolVersion() {
		assertThrows(IOException.class, () -> WorldMutationBatchCodec.decodeBatch(new byte[]{99, 0, 0, 0, 0, 0}));
		assertThrows(IOException.class, () -> WorldMutationBatchCodec.decodeBatch(new byte[]{1, 0}));
	}

	@Test
	void ackRoundTripPreservesAllFields() throws IOException {
		WorldMutationBatchCodec.AckPacket ack = new WorldMutationBatchCodec.AckPacket(
			"session-9",
			128L,
			WorldMutationBatchCodec.AckStatus.ACCEPTED,
			256,
			"ok"
		);
		byte[] encoded = WorldMutationBatchCodec.encodeAck(ack);
		WorldMutationBatchCodec.AckPacket decoded = WorldMutationBatchCodec.decodeAck(encoded);
		assertEquals(ack, decoded);
	}
}
