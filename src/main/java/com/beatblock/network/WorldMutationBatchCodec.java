package com.beatblock.network;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.GZIPInputStream;
import java.util.zip.GZIPOutputStream;

/**
 * 批量方块变更（C2S）与回执（S2C）的紧凑二进制编解码器。
 * <p>
 * 编码策略：
 * <ol>
 *   <li>方状态字符串去重为调色板（Palette），每个方块仅写调色板索引；</li>
 *   <li>坐标相对首方块锚点（anchor）做差值编码；</li>
 *   <li>体量超过 {@link #COMPRESSION_THRESHOLD_BYTES} 时启用 GZIP 压缩，并在解码端强制校验
 *       {@link #MAX_BATCH_SIZE} 与 {@link #MAX_DECOMPRESSED_BYTES} 防护解压炸弹。</li>
 * </ol>
 */
public final class WorldMutationBatchCodec {

	public static final int PROTOCOL_VERSION = 1;
	public static final int MAX_BATCH_SIZE = 4096;
	public static final int COMPRESSION_THRESHOLD_BYTES = 128;
	public static final int MAX_DECOMPRESSED_BYTES = 262_144;

	public static final String CHANNEL_BATCH_C2S = "beatblock:world_mutation_batch_c2s";
	public static final String CHANNEL_ROLLBACK_C2S = "beatblock:world_mutation_rollback_c2s";
	public static final String CHANNEL_ACK_S2C = "beatblock:world_mutation_ack_s2c";

	private static final byte FLAG_RAW = 0;
	private static final byte FLAG_GZIP = 1;

	public record BatchPacket(
		String dimensionId,
		String sessionId,
		long batchId,
		List<WorldMutationTransport.WorldMutationRecord> mutations
	) {
		public BatchPacket {
			dimensionId = dimensionId != null ? dimensionId : "minecraft:overworld";
			sessionId = sessionId != null ? sessionId : "";
			mutations = mutations != null ? List.copyOf(mutations) : List.of();
		}
	}

	public enum AckStatus {
		ACCEPTED,
		REJECTED_PERMISSION,
		REJECTED_RATE_LIMIT,
		REJECTED_INVALID_BATCH,
		ROLLED_BACK
	}

	public record AckPacket(
		String sessionId,
		long batchId,
		AckStatus status,
		int appliedCount,
		String message
	) {
		public AckPacket {
			sessionId = sessionId != null ? sessionId : "";
			status = status != null ? status : AckStatus.REJECTED_INVALID_BATCH;
			message = message != null ? message : "";
		}
	}

	private WorldMutationBatchCodec() {}

	public static byte[] encodeBatch(BatchPacket packet) throws IOException {
		if (packet.mutations().size() > MAX_BATCH_SIZE) {
			throw new IllegalArgumentException(
				"Batch size " + packet.mutations().size() + " exceeds max " + MAX_BATCH_SIZE
			);
		}
		byte[] rawBody = encodeBatchBody(packet);
		ByteArrayOutputStream frame = new ByteArrayOutputStream(rawBody.length + 8);
		try (DataOutputStream out = new DataOutputStream(frame)) {
			out.writeByte(PROTOCOL_VERSION);
			if (rawBody.length >= COMPRESSION_THRESHOLD_BYTES) {
				byte[] compressed = gzip(rawBody);
				if (compressed.length < rawBody.length) {
					out.writeByte(FLAG_GZIP);
					out.writeInt(compressed.length);
					out.write(compressed);
					return frame.toByteArray();
				}
			}
			out.writeByte(FLAG_RAW);
			out.writeInt(rawBody.length);
			out.write(rawBody);
		}
		return frame.toByteArray();
	}

	public static BatchPacket decodeBatch(byte[] encoded) throws IOException {
		if (encoded == null || encoded.length < 6) {
			throw new IOException("Truncated batch frame");
		}
		try (DataInputStream in = new DataInputStream(new ByteArrayInputStream(encoded))) {
			int version = in.readUnsignedByte();
			if (version != PROTOCOL_VERSION) {
				throw new IOException("Unsupported protocol version: " + version);
			}
			byte flag = in.readByte();
			int bodyLen = in.readInt();
			if (bodyLen < 0 || bodyLen > MAX_DECOMPRESSED_BYTES) {
				throw new IOException("Invalid body length: " + bodyLen);
			}
			byte[] payload = in.readNBytes(bodyLen);
			if (payload.length != bodyLen) {
				throw new IOException("Truncated batch body");
			}
			byte[] rawBody = switch (flag) {
				case FLAG_RAW -> payload;
				case FLAG_GZIP -> gunzipBounded(payload, MAX_DECOMPRESSED_BYTES);
				default -> throw new IOException("Unknown compression flag: " + flag);
			};
			return decodeBatchBody(rawBody);
		}
	}

	public static byte[] encodeAck(AckPacket ack) throws IOException {
		ByteArrayOutputStream outBytes = new ByteArrayOutputStream(64);
		try (DataOutputStream out = new DataOutputStream(outBytes)) {
			out.writeByte(PROTOCOL_VERSION);
			writeUtf(out, ack.sessionId());
			out.writeLong(ack.batchId());
			out.writeByte(ack.status().ordinal());
			out.writeInt(ack.appliedCount());
			writeUtf(out, ack.message());
		}
		return outBytes.toByteArray();
	}

	public static AckPacket decodeAck(byte[] encoded) throws IOException {
		if (encoded == null || encoded.length < 2) {
			throw new IOException("Truncated ack frame");
		}
		try (DataInputStream in = new DataInputStream(new ByteArrayInputStream(encoded))) {
			int version = in.readUnsignedByte();
			if (version != PROTOCOL_VERSION) {
				throw new IOException("Unsupported protocol version: " + version);
			}
			String sessionId = readUtf(in);
			long batchId = in.readLong();
			int statusOrd = in.readUnsignedByte();
			AckStatus[] values = AckStatus.values();
			if (statusOrd >= values.length) {
				throw new IOException("Unknown ack status ordinal: " + statusOrd);
			}
			int appliedCount = in.readInt();
			String message = readUtf(in);
			return new AckPacket(sessionId, batchId, values[statusOrd], appliedCount, message);
		}
	}

	private static byte[] encodeBatchBody(BatchPacket packet) throws IOException {
		List<WorldMutationTransport.WorldMutationRecord> mutations = packet.mutations();
		Map<String, Integer> paletteIndex = new LinkedHashMap<>();
		List<String> palette = new ArrayList<>();
		for (WorldMutationTransport.WorldMutationRecord m : mutations) {
			paletteIndex.computeIfAbsent(m.blockStateSpec(), spec -> {
				int idx = palette.size();
				palette.add(spec);
				return idx;
			});
		}

		ByteArrayOutputStream baos = new ByteArrayOutputStream(64 + mutations.size() * 14);
		try (DataOutputStream out = new DataOutputStream(baos)) {
			writeUtf(out, packet.dimensionId());
			writeUtf(out, packet.sessionId());
			out.writeLong(packet.batchId());

			out.writeInt(palette.size());
			for (String spec : palette) {
				writeUtf(out, spec);
			}

			out.writeInt(mutations.size());
			if (!mutations.isEmpty()) {
				WorldMutationTransport.WorldMutationRecord first = mutations.get(0);
				int anchorX = first.x();
				int anchorY = first.y();
				int anchorZ = first.z();
				out.writeInt(anchorX);
				out.writeInt(anchorY);
				out.writeInt(anchorZ);
				for (WorldMutationTransport.WorldMutationRecord m : mutations) {
					writeVarInt(out, m.x() - anchorX);
					writeVarInt(out, m.y() - anchorY);
					writeVarInt(out, m.z() - anchorZ);
					Integer idx = paletteIndex.get(m.blockStateSpec());
					writeVarInt(out, idx != null ? idx : 0);
				}
			}
		}
		return baos.toByteArray();
	}

	private static BatchPacket decodeBatchBody(byte[] rawBody) throws IOException {
		try (DataInputStream in = new DataInputStream(new ByteArrayInputStream(rawBody))) {
			String dimensionId = readUtf(in);
			String sessionId = readUtf(in);
			long batchId = in.readLong();

			int paletteSize = in.readInt();
			if (paletteSize < 0 || paletteSize > MAX_BATCH_SIZE) {
				throw new IOException("Invalid palette size: " + paletteSize);
			}
			List<String> palette = new ArrayList<>(paletteSize);
			for (int i = 0; i < paletteSize; i++) {
				palette.add(readUtf(in));
			}

			int count = in.readInt();
			if (count < 0 || count > MAX_BATCH_SIZE) {
				throw new IOException("Invalid mutation count: " + count);
			}
			List<WorldMutationTransport.WorldMutationRecord> mutations = new ArrayList<>(count);
			if (count > 0) {
				int anchorX = in.readInt();
				int anchorY = in.readInt();
				int anchorZ = in.readInt();
				for (int i = 0; i < count; i++) {
					int x = anchorX + readVarInt(in);
					int y = anchorY + readVarInt(in);
					int z = anchorZ + readVarInt(in);
					int idx = readVarInt(in);
					if (idx < 0 || idx >= palette.size()) {
						throw new IOException("Palette index out of bounds: " + idx);
					}
					mutations.add(new WorldMutationTransport.WorldMutationRecord(x, y, z, palette.get(idx)));
				}
			}
			return new BatchPacket(dimensionId, sessionId, batchId, mutations);
		}
	}

	private static void writeUtf(DataOutputStream out, String value) throws IOException {
		byte[] bytes = value.getBytes(StandardCharsets.UTF_8);
		writeVarInt(out, bytes.length);
		out.write(bytes);
	}

	private static String readUtf(DataInputStream in) throws IOException {
		int len = readVarInt(in);
		if (len < 0 || len > 16_384) {
			throw new IOException("Invalid UTF string length: " + len);
		}
		byte[] bytes = in.readNBytes(len);
		if (bytes.length != len) {
			throw new IOException("Truncated UTF string");
		}
		return new String(bytes, StandardCharsets.UTF_8);
	}

	private static void writeVarInt(DataOutputStream out, int value) throws IOException {
		// ZigZag encode so small negative deltas stay 1-2 bytes
		int zigzag = (value << 1) ^ (value >> 31);
		while ((zigzag & ~0x7F) != 0) {
			out.writeByte((zigzag & 0x7F) | 0x80);
			zigzag >>>= 7;
		}
		out.writeByte(zigzag);
	}

	private static int readVarInt(DataInputStream in) throws IOException {
		int result = 0;
		int shift = 0;
		while (true) {
			if (shift >= 35) {
				throw new IOException("VarInt too long");
			}
			int b = in.readUnsignedByte();
			result |= (b & 0x7F) << shift;
			if ((b & 0x80) == 0) {
				return (result >>> 1) ^ -(result & 1);
			}
			shift += 7;
		}
	}

	private static byte[] gzip(byte[] raw) throws IOException {
		ByteArrayOutputStream baos = new ByteArrayOutputStream(raw.length / 2);
		try (GZIPOutputStream gz = new GZIPOutputStream(baos)) {
			gz.write(raw);
		}
		return baos.toByteArray();
	}

	private static byte[] gunzipBounded(byte[] compressed, int maxBytes) throws IOException {
		ByteArrayOutputStream baos = new ByteArrayOutputStream(Math.min(compressed.length * 2, maxBytes));
		byte[] buf = new byte[4096];
		int total = 0;
		try (GZIPInputStream gz = new GZIPInputStream(new ByteArrayInputStream(compressed))) {
			int read;
			while ((read = gz.read(buf)) != -1) {
				total += read;
				if (total > maxBytes) {
					throw new IOException("Decompressed payload exceeds limit " + maxBytes);
				}
				baos.write(buf, 0, read);
			}
		}
		return baos.toByteArray();
	}
}
