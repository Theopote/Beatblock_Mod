package com.beatblock.util;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.io.InputStream;
import java.io.RandomAccessFile;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class BoundedJsonReaderTest {

	private static final BoundedJsonReader.Limits SMALL = new BoundedJsonReader.Limits(
		1024, 64, 1_000_000, 100_000, 100_000);

	@Test
	void exposesDocumentAndShapeLimits() {
		assertEquals(32L * 1024 * 1024, BoundedJsonReader.MAX_OSC_BYTES);
		assertEquals(16L * 1024 * 1024, BoundedJsonReader.MAX_BEATMAP_BYTES);
		assertEquals(64, BoundedJsonReader.MAX_JSON_DEPTH);
		assertEquals(1_000_000L, BoundedJsonReader.MAX_JSON_NODES);
		assertEquals(100_000, BoundedJsonReader.MAX_COLLECTION_ENTRIES);
		assertEquals(10_000_000, BoundedJsonReader.MAX_WAVEFORM_SAMPLES);
	}

	@Test
	void rejectsOversizeStringBeforeBuildingDom() {
		BoundedJsonReader.Limits limits = new BoundedJsonReader.Limits(4, 64, 100, 100, 100);
		var failure = assertThrows(BoundedJsonReader.JsonLimitException.class,
			() -> BoundedJsonReader.parseObject("{\"a\":1}", limits));
		assertTrue(failure.getMessage().contains("大小"));
	}

	@Test
	void rejectsDepthNodesAndObjectMembers() {
		var depthLimits = new BoundedJsonReader.Limits(1024, 4, 100, 100, 100);
		assertThrows(BoundedJsonReader.JsonLimitException.class,
			() -> BoundedJsonReader.parseObject("{\"a\":[[[[0]]]]}", depthLimits));

		var nodeLimits = new BoundedJsonReader.Limits(1024, 64, 4, 100, 100);
		assertThrows(BoundedJsonReader.JsonLimitException.class,
			() -> BoundedJsonReader.parseObject("{\"a\":{},\"b\":[]}", nodeLimits));
		assertDoesNotThrow(() -> BoundedJsonReader.parseObject(
			"{\"a\":{},\"b\":[]}",
			new BoundedJsonReader.Limits(1024, 64, 5, 100, 100)));

		var memberLimits = new BoundedJsonReader.Limits(1024, 64, 100, 1, 100);
		assertThrows(BoundedJsonReader.JsonLimitException.class,
			() -> BoundedJsonReader.parseObject("{\"a\":1,\"b\":2}", memberLimits));
	}

	@Test
	void distinguishesBulkPrimitiveArraysFromStructuredCollections() {
		var limits = new BoundedJsonReader.Limits(1024, 64, 100, 1, 4);
		assertEquals(4, BoundedJsonReader.parseObject("{\"a\":[0,1,2,3]}", limits)
			.getAsJsonArray("a").size());
		assertThrows(BoundedJsonReader.JsonLimitException.class,
			() -> BoundedJsonReader.parseObject("{\"a\":[0,1,2,3,4]}", limits));
		assertThrows(BoundedJsonReader.JsonLimitException.class,
			() -> BoundedJsonReader.parseObject("{\"a\":[{},{}]}", limits));
	}

	@Test
	void validateTreeEnforcesArrayBranchNodeBudgetAndStructuredCap() {
		var nodeLimits = new BoundedJsonReader.Limits(1024, 64, 3, 100, 100);
		JsonObject tooManyNodes = new JsonObject();
		JsonArray array = new JsonArray();
		array.add(new JsonObject());
		array.add(new JsonObject());
		tooManyNodes.add("a", array);
		assertThrows(BoundedJsonReader.JsonLimitException.class,
			() -> BoundedJsonReader.validateTree(tooManyNodes, nodeLimits));

		var collectionLimits = new BoundedJsonReader.Limits(1024, 64, 100, 1, 10);
		JsonObject structured = new JsonObject();
		JsonArray entries = new JsonArray();
		entries.add(new JsonObject());
		entries.add(new JsonObject());
		structured.add("a", entries);
		assertThrows(BoundedJsonReader.JsonLimitException.class,
			() -> BoundedJsonReader.validateTree(structured, collectionLimits));

		JsonObject primitive = new JsonObject();
		JsonArray primitiveEntries = new JsonArray();
		primitiveEntries.add(1);
		primitiveEntries.add(2);
		primitive.add("a", primitiveEntries);
		assertDoesNotThrow(() -> BoundedJsonReader.validateTree(primitive, collectionLimits));
	}

	@Test
	void rejectsNonRegularFileAndInvalidUtf8(@TempDir Path tempDir) throws IOException {
		Path directory = Files.createDirectory(tempDir.resolve("directory.osc"));
		assertThrows(IOException.class,
			() -> BoundedJsonReader.readObject(directory, SMALL));

		Path invalid = tempDir.resolve("invalid.osc");
		Files.write(invalid, new byte[] {'{', (byte) 0xC3, (byte) 0x28, '}'});
		assertThrows(IOException.class, () -> BoundedJsonReader.readObject(invalid, SMALL));
	}

	@Test
	void boundedStreamRejectsGrowthPastReportedSize(@TempDir Path tempDir) throws IOException {
		Path file = tempDir.resolve("growing.osc");
		Files.writeString(file, "{}", StandardCharsets.UTF_8);
		var limits = new BoundedJsonReader.Limits(2, 64, 100, 100, 100);
		assertDoesNotThrow(() -> BoundedJsonReader.readObject(file, limits));

		Files.writeString(file, "{\"a\":1}", StandardCharsets.UTF_8);
		var failure = assertThrows(IOException.class,
			() -> BoundedJsonReader.readObject(file, limits));
		assertTrue(failure.getMessage().contains("上限"));
	}

	@Test
	void rejectsMultibyteUtf8ByEncodedSize() {
		var limits = new BoundedJsonReader.Limits(9, 64, 100, 100, 100);
		assertThrows(BoundedJsonReader.JsonLimitException.class,
			() -> BoundedJsonReader.parseObject("{\"a\":\"é\"}", limits));
	}

	@Test
	void boundedStreamRejectsGrowthAfterInitialBytes() {
		InputStream growing = new InputStream() {
			private final byte[] initial = "{}".getBytes(StandardCharsets.UTF_8);
			private int index;

			@Override
			public int read() {
				if (index < initial.length) return initial[index++];
				return index++ == initial.length ? ' ' : -1;
			}
		};
		var limits = new BoundedJsonReader.Limits(2, 64, 100, 100, 100);
		assertThrows(BoundedJsonReader.JsonLimitException.class,
			() -> BoundedJsonReader.parseObject(growing, limits));
	}

	@Test
	void rejectsTrailingContentAndNonObjectRoot() {
		assertThrows(BoundedJsonReader.JsonLimitException.class,
			() -> BoundedJsonReader.parseObject("{} {}", SMALL));
		assertThrows(BoundedJsonReader.JsonLimitException.class,
			() -> BoundedJsonReader.parseObject("[]", SMALL));
	}

	@Test
	void rejectsSparseOscAndBeatmapFilesByReportedSize(@TempDir Path tempDir) throws IOException {
		Path osc = tempDir.resolve("oversized.osc");
		try (RandomAccessFile file = new RandomAccessFile(osc.toFile(), "rw")) {
			file.setLength(BoundedJsonReader.MAX_OSC_BYTES + 1);
		}
		assertThrows(IOException.class,
			() -> BoundedJsonReader.readObject(osc, BoundedJsonReader.OSC_LIMITS));

		Path beatmap = tempDir.resolve("oversized.beatmap");
		try (RandomAccessFile file = new RandomAccessFile(beatmap.toFile(), "rw")) {
			file.setLength(BoundedJsonReader.MAX_BEATMAP_BYTES + 1);
		}
		assertThrows(IOException.class,
			() -> BoundedJsonReader.readObject(beatmap, BoundedJsonReader.BEATMAP_LIMITS));
	}

	private static void assertDoesNotThrow(org.junit.jupiter.api.function.Executable executable) {
		org.junit.jupiter.api.Assertions.assertDoesNotThrow(executable);
	}
}
