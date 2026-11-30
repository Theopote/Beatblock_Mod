package com.beatblock.engine.layer;

import net.minecraft.nbt.NbtCompound;
import net.minecraft.nbt.NbtIo;
import net.minecraft.nbt.NbtSizeTracker;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.Base64;

/** Bounded, version-independent persistence for hidden block-entity snapshots. */
public final class BlockEntitySnapshotCodec {

	private static final int MAX_NBT_BYTES = 1_048_576;
	private static final int MAX_ENCODED_CHARS = 1_398_104;

	private BlockEntitySnapshotCodec() {}

	public static String encode(NbtCompound nbt) throws IOException {
		if (nbt == null) return "";
		ByteArrayOutputStream output = new ByteArrayOutputStream();
		NbtIo.writeCompressed(nbt, output);
		if (output.size() > MAX_NBT_BYTES) {
			throw new IOException("Block-entity snapshot is too large");
		}
		String encoded = Base64.getEncoder().encodeToString(output.toByteArray());
		if (encoded.length() > MAX_ENCODED_CHARS) {
			throw new IOException("Block-entity snapshot is too large");
		}
		return encoded;
	}

	public static NbtCompound decode(String encoded) throws IOException {
		if (encoded == null || encoded.isBlank()) {
			throw new IOException("Empty block-entity snapshot");
		}
		if (encoded.length() > MAX_ENCODED_CHARS) {
			throw new IOException("Block-entity snapshot is too large");
		}
		byte[] bytes;
		try {
			bytes = Base64.getDecoder().decode(encoded);
		} catch (IllegalArgumentException ex) {
			throw new IOException("Invalid block-entity snapshot encoding", ex);
		}
		if (bytes.length > MAX_NBT_BYTES) {
			throw new IOException("Block-entity snapshot is too large");
		}
		try (ByteArrayInputStream input = new ByteArrayInputStream(bytes)) {
			NbtCompound nbt = NbtIo.readCompressed(input, NbtSizeTracker.of(MAX_NBT_BYTES));
			if (nbt == null) {
				throw new IOException("Invalid block-entity snapshot");
			}
			return nbt;
		}
	}
}
