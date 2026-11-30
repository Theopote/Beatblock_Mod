package com.beatblock.engine.layer;

import com.beatblock.testutil.MinecraftTestBootstrap;
import net.minecraft.nbt.NbtCompound;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.io.IOException;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class BlockEntitySnapshotCodecTest {

	@BeforeAll
	static void bootstrapMinecraft() {
		MinecraftTestBootstrap.ensureInitialized();
	}

	@Test
	void roundTripsNestedNbt() throws IOException {
		NbtCompound original = new NbtCompound();
		original.putString("CustomName", "Container");
		NbtCompound items = new NbtCompound();
		items.putInt("Count", 12);
		original.put("Items", items);

		NbtCompound decoded = BlockEntitySnapshotCodec.decode(BlockEntitySnapshotCodec.encode(original));

		assertEquals("Container", decoded.getString("CustomName").orElseThrow());
		assertEquals(12, decoded.getCompound("Items").orElseThrow().getInt("Count").orElseThrow());
	}

	@Test
	void rejectsOversizedEncodedSnapshot() {
		assertThrows(IOException.class, () -> BlockEntitySnapshotCodec.decode("A".repeat(1_398_105)));
	}

	@Test
	void rejectsMalformedSnapshot() {
		assertThrows(IOException.class, () -> BlockEntitySnapshotCodec.decode("not base64!"));
	}
}
