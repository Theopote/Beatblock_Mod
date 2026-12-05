package com.beatblock.util;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.google.gson.stream.JsonReader;
import com.google.gson.stream.JsonToken;

import java.io.ByteArrayOutputStream;
import java.io.FilterInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.Reader;
import java.io.StringReader;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Iterator;
import java.util.Map;
import java.util.Objects;

/**
 * Size- and shape-bounded JSON ingestion shared by project and beatmap loaders.
 *
 * <p>The streaming preflight uses Gson's token reader without building a JSON tree. It runs before
 * {@link JsonParser} can allocate a DOM, before migration/deep-copy, and before collection-sized
 * destination allocations. Structural nodes are containers and object member names; primitive array
 * items are governed by the collection/bulk-array budgets instead.</p>
 */
public final class BoundedJsonReader {

	public static final long MAX_OSC_BYTES = 32L * 1024 * 1024;
	public static final long MAX_BEATMAP_BYTES = 16L * 1024 * 1024;
	public static final int MAX_JSON_DEPTH = 64;
	public static final long MAX_JSON_NODES = 1_000_000L;
	public static final int MAX_COLLECTION_ENTRIES = 100_000;
	public static final int MAX_WAVEFORM_SAMPLES = 10_000_000;

	public static final Limits OSC_LIMITS = new Limits(
		MAX_OSC_BYTES, MAX_JSON_DEPTH, MAX_JSON_NODES, MAX_COLLECTION_ENTRIES, MAX_COLLECTION_ENTRIES);
	public static final Limits BEATMAP_LIMITS = new Limits(
		MAX_BEATMAP_BYTES, MAX_JSON_DEPTH, MAX_JSON_NODES, MAX_COLLECTION_ENTRIES, MAX_WAVEFORM_SAMPLES);

	private BoundedJsonReader() {}

	/** Checked configuration for one ingestion operation. */
	public record Limits(
		long maxBytes,
		int maxDepth,
		long maxNodes,
		int maxCollectionEntries,
		int maxBulkArrayEntries
	) {
		public Limits {
			if (maxBytes <= 0 || maxDepth <= 0 || maxNodes <= 0
				|| maxCollectionEntries <= 0 || maxBulkArrayEntries <= 0) {
				throw new IllegalArgumentException("JSON limits must all be positive");
			}
		}
	}

	/** An input exceeded a configured byte, depth, node, or collection budget. */
	public static final class JsonLimitException extends IllegalArgumentException {
		public JsonLimitException(String message) {
			super(message);
		}

		public JsonLimitException(String message, Throwable cause) {
			super(message, cause);
		}
	}

	/**
	 * Read a regular file through a byte-bounded stream, preflight its JSON shape, then parse it.
	 * File/IO failures remain {@link IOException}s; budget failures include the path and limit.
	 */
	public static JsonObject readObject(Path path, Limits limits) throws IOException {
		Objects.requireNonNull(path, "path");
		Objects.requireNonNull(limits, "limits");
		Path absolute = path.toAbsolutePath().normalize();
		if (!Files.exists(absolute)) {
			throw new IOException("JSON 文件不存在：" + absolute);
		}
		if (!Files.isRegularFile(absolute)) {
			throw new IOException("JSON 路径不是普通文件：" + absolute);
		}
		long reportedSize = Files.size(absolute);
		if (reportedSize > limits.maxBytes()) {
			throw new IOException("读取 JSON 失败 " + absolute + "：文件大小 " + reportedSize
				+ " 超过上限 " + limits.maxBytes() + " 字节");
		}

		try (InputStream raw = Files.newInputStream(absolute)) {
			return parseObject(raw, limits);
		} catch (JsonLimitException ex) {
			throw new IOException("读取 JSON 失败 " + absolute + "：" + ex.getMessage(), ex);
		}
	}

	static JsonObject parseObject(InputStream input, Limits limits) throws IOException {
		ByteArrayOutputStream bytes = new ByteArrayOutputStream();
		try (InputStream bounded = new BoundedInputStream(input, limits.maxBytes() + 1)) {
			byte[] buffer = new byte[8192];
			int read;
			long total = 0;
			while ((read = bounded.read(buffer)) != -1) {
				total += read;
				if (total > limits.maxBytes()) {
					throw limit("文件大小超过上限 " + limits.maxBytes() + " 字节");
				}
				bytes.write(buffer, 0, read);
			}
		}

		String json;
		try {
			json = StandardCharsets.UTF_8.newDecoder()
				.onMalformedInput(CodingErrorAction.REPORT)
				.onUnmappableCharacter(CodingErrorAction.REPORT)
				.decode(ByteBuffer.wrap(bytes.toByteArray()))
				.toString();
		} catch (CharacterCodingException ex) {
			throw new IOException("JSON 文件不是有效 UTF-8", ex);
		}
		return parsePreflighted(json, limits);
	}

	/** Parse a string after checking its encoded byte size and streaming JSON shape. */
	public static JsonObject parseObject(String json, Limits limits) {
		Objects.requireNonNull(json, "json");
		Objects.requireNonNull(limits, "limits");
		// UTF-8 never encodes fewer bytes than UTF-16 code units for valid Unicode. This cheap check
		// avoids allocating an encoded copy for obviously oversized caller-provided strings.
		if (json.length() > limits.maxBytes()) {
			throw limit("JSON 字符串大小超过上限 " + limits.maxBytes() + " 字节");
		}
		long encodedBytes = utf8ByteCount(json);
		if (encodedBytes > limits.maxBytes()) {
			throw limit("JSON 字符串大小 " + encodedBytes + " 超过上限 " + limits.maxBytes() + " 字节");
		}
		return parsePreflighted(json, limits);
	}

	private static long utf8ByteCount(CharSequence text) {
		long bytes = 0;
		for (int i = 0; i < text.length(); i++) {
			char value = text.charAt(i);
			if (value <= 0x7f) {
				bytes++;
			} else if (value <= 0x7ff) {
				bytes += 2;
			} else if (Character.isHighSurrogate(value)
				&& i + 1 < text.length() && Character.isLowSurrogate(text.charAt(i + 1))) {
				bytes += 4;
				i++;
			} else {
				bytes += Character.isSurrogate(value) ? 1 : 3;
			}
		}
		return bytes;
	}

	/**
	 * Validate an already-built tree without recursion or breadth-sized temporary allocations.
	 * Call this immediately before deepCopy or destination allocation for in-memory candidates.
	 */
	public static void validateTree(JsonElement root, Limits limits) {
		Objects.requireNonNull(root, "root");
		Objects.requireNonNull(limits, "limits");
		Deque<TreeFrame> stack = new ArrayDeque<>();
		long nodes = inspectTreeElement(root, 1, limits);
		checkNodeTotal(nodes, limits);
		if (!root.isJsonObject() && !root.isJsonArray()) {
			return;
		}
		stack.push(new TreeFrame(root, 1));
		while (!stack.isEmpty()) {
			TreeFrame frame = stack.peek();
			if (frame.element.isJsonArray()) {
				var array = frame.element.getAsJsonArray();
				if (frame.index >= array.size()) {
					stack.pop();
					continue;
				}
				JsonElement child = array.get(frame.index++);
				int childNodes = inspectTreeElement(child, frame.depth + 1, limits);
				nodes += childNodes;
				checkNodeTotal(nodes, limits);
				if (child.isJsonObject() || child.isJsonArray()) {
					stack.push(new TreeFrame(child, frame.depth + 1));
				}
				continue;
			}

			if (frame.entries == null) {
				frame.entries = frame.element.getAsJsonObject().entrySet().iterator();
			}
			if (!frame.entries.hasNext()) {
				stack.pop();
				continue;
			}
			JsonElement child = frame.entries.next().getValue();
			int childNodes = inspectTreeElement(child, frame.depth + 1, limits);
			nodes += childNodes;
			checkNodeTotal(nodes, limits);
			if (child.isJsonObject() || child.isJsonArray()) {
				stack.push(new TreeFrame(child, frame.depth + 1));
			}
		}
		// Primitive values are not structural nodes; their parent object/array budgets still apply.
	}

	private static void checkNodeTotal(long nodes, Limits limits) {
		if (nodes > limits.maxNodes()) {
			throw limit("JSON 结构节点 " + nodes + " 超过上限 " + limits.maxNodes());
		}
	}

	private static int inspectTreeElement(JsonElement element, int depth, Limits limits) {
		if (element == null || element.isJsonNull()) {
			return 0;
		}
		if (!element.isJsonObject() && !element.isJsonArray()) {
			return 0;
		}
		if (depth > limits.maxDepth()) {
			throw limit("JSON 深度超过上限 " + limits.maxDepth());
		}
		if (element.isJsonObject()) {
			JsonObject object = element.getAsJsonObject();
			if (object.size() > limits.maxCollectionEntries()) {
				throw limit("JSON 对象成员 " + object.size() + " 超过上限 " + limits.maxCollectionEntries());
			}
			return 1 + object.size();
		}
		var array = element.getAsJsonArray();
		if (array.size() > limits.maxBulkArrayEntries()) {
			throw limit("JSON 数组元素 " + array.size() + " 超过上限 " + limits.maxBulkArrayEntries());
		}
		if (array.size() > limits.maxCollectionEntries()) {
			for (JsonElement item : array) {
				if (item != null && (item.isJsonObject() || item.isJsonArray())) {
					throw limit("JSON 结构化数组元素 " + array.size() + " 超过上限 "
						+ limits.maxCollectionEntries());
				}
			}
		}
		return 1;
	}

	private static JsonObject parsePreflighted(String json, Limits limits) {
		preflight(json, limits);
		try {
			JsonElement parsed = JsonParser.parseString(json);
			if (!parsed.isJsonObject()) {
				throw limit("JSON 根节点必须是对象");
			}
			return parsed.getAsJsonObject();
		} catch (com.google.gson.JsonParseException ex) {
			throw new JsonLimitException("无效 JSON：" + ex.getMessage(), ex);
		}
	}

	private static void preflight(String json, Limits limits) {
		try (JsonReader reader = new JsonReader(new StringReader(json))) {
			reader.setLenient(false);
			Deque<ContainerFrame> stack = new ArrayDeque<>();
			long nodes = 0;
			boolean rootSeen = false;
			while (true) {
				JsonToken token = reader.peek();
				if (token == JsonToken.END_DOCUMENT) {
					break;
				}
				if (rootSeen && stack.isEmpty()) {
					throw limit("无效 JSON：根对象之后存在多余内容");
				}
				if (!rootSeen) {
					if (token != JsonToken.BEGIN_OBJECT) {
						throw limit("JSON 根节点必须是对象");
					}
					rootSeen = true;
				}

				switch (token) {
					case BEGIN_ARRAY -> {
						countArrayEntry(stack, false, limits);
						reader.beginArray();
						nodes = countNode(nodes, limits);
						String property = propertyForContainer(stack);
						stack.push(new ContainerFrame(ContainerKind.ARRAY, property));
						checkDepth(stack.size(), limits);
					}
					case BEGIN_OBJECT -> {
						countArrayEntry(stack, true, limits);
						reader.beginObject();
						nodes = countNode(nodes, limits);
						String property = propertyForContainer(stack);
						stack.push(new ContainerFrame(ContainerKind.OBJECT, property));
						checkDepth(stack.size(), limits);
					}
					case END_ARRAY -> {
						ContainerFrame frame = stack.peek();
						if (frame == null || frame.kind != ContainerKind.ARRAY) {
							throw limit("无效 JSON：数组结束标记不匹配");
						}
						reader.endArray();
						stack.pop();
					}
					case END_OBJECT -> {
						ContainerFrame frame = stack.peek();
						if (frame == null || frame.kind != ContainerKind.OBJECT) {
							throw limit("无效 JSON：对象结束标记不匹配");
						}
						reader.endObject();
						stack.pop();
					}
					case NAME -> {
						ContainerFrame frame = stack.peek();
						if (frame == null || frame.kind != ContainerKind.OBJECT) {
							throw limit("无效 JSON：对象外出现成员名");
						}
						frame.property = reader.nextName();
						frame.entries++;
						if (frame.entries > limits.maxCollectionEntries()) {
							throw limit("JSON 对象成员 " + frame.entries + " 超过上限 "
								+ limits.maxCollectionEntries());
						}
						nodes = countNode(nodes, limits);
					}
					default -> {
						countArrayEntry(stack, false, limits);
						reader.skipValue();
						ContainerFrame frame = stack.peek();
						if (frame != null && frame.kind == ContainerKind.OBJECT) {
							frame.property = null;
						}
					}
				}
			}
			if (!stack.isEmpty()) {
				throw limit("无效 JSON：容器未闭合");
			}
		} catch (IOException ex) {
			throw new JsonLimitException("无效 JSON：" + ex.getMessage(), ex);
		}
	}

	private static long countNode(long nodes, Limits limits) {
		nodes++;
		if (nodes > limits.maxNodes()) {
			throw limit("JSON 结构节点超过上限 " + limits.maxNodes());
		}
		return nodes;
	}

	private static void checkDepth(int depth, Limits limits) {
		if (depth > limits.maxDepth()) {
			throw limit("JSON 深度 " + depth + " 超过上限 " + limits.maxDepth());
		}
	}

	private static @org.jspecify.annotations.Nullable String propertyForContainer(Deque<ContainerFrame> stack) {
		ContainerFrame parent = stack.peek();
		if (parent == null || parent.kind != ContainerKind.OBJECT) {
			return null;
		}
		String property = parent.property;
		parent.property = null;
		return property;
	}

	private static void countArrayEntry(Deque<ContainerFrame> stack, boolean structured, Limits limits) {
		ContainerFrame frame = stack.peek();
		if (frame == null || frame.kind != ContainerKind.ARRAY) {
			return;
		}
		frame.entries++;
		frame.structuredEntries |= structured;
		if (frame.entries > limits.maxBulkArrayEntries()) {
			throw limit("JSON 数组元素 " + frame.entries + " 超过上限 " + limits.maxBulkArrayEntries());
		}
		if (frame.structuredEntries && frame.entries > limits.maxCollectionEntries()) {
			throw limit("JSON 结构化数组元素 " + frame.entries + " 超过上限 "
				+ limits.maxCollectionEntries());
		}
	}

	private static JsonLimitException limit(String message) {
		return new JsonLimitException(message);
	}

	private enum ContainerKind { ARRAY, OBJECT }

	private static final class ContainerFrame {
		private final ContainerKind kind;
		private @org.jspecify.annotations.Nullable String property;
		private int entries;
		private boolean structuredEntries;

		private ContainerFrame(ContainerKind kind, @org.jspecify.annotations.Nullable String property) {
			this.kind = kind;
			this.property = property;
		}
	}

	private static final class TreeFrame {
		private final JsonElement element;
		private final int depth;
		private int index;
		private @org.jspecify.annotations.Nullable Iterator<Map.Entry<String, JsonElement>> entries;

		private TreeFrame(JsonElement element, int depth) {
			this.element = element;
			this.depth = depth;
		}
	}

	/** Allows one byte beyond the limit so EOF can be distinguished from actual overflow. */
	private static final class BoundedInputStream extends FilterInputStream {
		private long remaining;

		private BoundedInputStream(InputStream in, long maxBytes) {
			super(in);
			this.remaining = maxBytes;
		}

		@Override
		public int read() throws IOException {
			if (remaining <= 0) {
				return -1;
			}
			int value = in.read();
			if (value >= 0) {
				remaining--;
			}
			return value;
		}

		@Override
		public int read(byte[] buffer, int offset, int length) throws IOException {
			if (remaining <= 0) {
				return -1;
			}
			int allowed = (int) Math.min(length, remaining);
			int read = in.read(buffer, offset, allowed);
			if (read > 0) {
				remaining -= read;
			}
			return read;
		}
	}
}
