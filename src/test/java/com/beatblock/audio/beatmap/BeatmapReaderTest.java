package com.beatblock.audio.beatmap;

import com.beatblock.util.BoundedJsonReader;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class BeatmapReaderTest {

	private static final String MINIMAL_BEATMAP = """
		{
		  "version": 1,
		  "meta": {
		    "source_file": "test.wav",
		    "duration_ms": 60000,
		    "bpm": 128,
		    "bpm_confidence": 0.95,
		    "time_signature": "4/4",
		    "sample_rate": 44100,
		    "generated_at": "2024-01-01",
		    "analyzer_version": "1.0"
		  },
		  "beats": [
		    {
		      "time_ms": 500,
		      "band": "kick",
		      "energy": 0.8,
		      "anchor": "arrive",
		      "beat_index": 0,
		      "bar_index": 0,
		      "beat_in_bar": 0
		    }
		  ],
		  "sections": [
		    {
		      "start_ms": 0,
		      "end_ms": 30000,
		      "label": "intro",
		      "energy_mean": 0.35
		    }
		  ],
		  "waveform_preview": {
		    "samples_per_second": 10,
		    "data": [0.1, 0.5, 0.2]
		  }
		}
		""";

	@Test
	void parseMinimalBeatmapJson() throws Exception {
		Beatmap beatmap = BeatmapReader.parse(MINIMAL_BEATMAP);

		assertEquals(1, beatmap.version);
		assertEquals("test.wav", beatmap.meta.sourceFile());
		assertEquals(128.0, beatmap.meta.bpm(), 1e-9);
		assertEquals(1, beatmap.beats.size());
		assertEquals("kick", beatmap.beats.getFirst().bandKey());
		assertEquals(1, beatmap.sections.size());
		assertEquals(SectionLabel.INTRO, beatmap.sections.getFirst().label());
		assertNotNull(beatmap.waveformPreview);
		assertEquals(3, beatmap.waveformPreview.data().length);
	}

	@Test
	void rejectsUnsupportedVersion() {
		String json = MINIMAL_BEATMAP.replace("\"version\": 1", "\"version\": 99");
		BeatmapReader.BeatmapVersionException ex = assertThrows(
			BeatmapReader.BeatmapVersionException.class,
			() -> BeatmapReader.parse(json)
		);
		assertEquals(99, ex.found);
		assertEquals(1, ex.expected);
	}

	@Test
	void rejectsInvalidJson() {
		assertThrows(BeatmapReader.BeatmapParseException.class,
			() -> BeatmapReader.parse("{not json"));
	}

	@Test
	void unknownSectionLabelMapsToUnknown() throws Exception {
		String json = MINIMAL_BEATMAP.replace("\"intro\"", "\"mystery_part\"");
		Beatmap beatmap = BeatmapReader.parse(json);
		assertEquals(SectionLabel.UNKNOWN, beatmap.sections.getFirst().label());
	}

	@Test
	void invalidAnchorThrowsParseException() {
		String json = MINIMAL_BEATMAP.replace("\"arrive\"", "\"invalid_anchor\"");
		BeatmapReader.BeatmapParseException ex = assertThrows(
			BeatmapReader.BeatmapParseException.class,
			() -> BeatmapReader.parse(json)
		);
		assertTrue(ex.getMessage().contains("beats"));
	}

	@Test
	void parsesStemWaveformsWhenPresent() throws Exception {
		String json = MINIMAL_BEATMAP.replace(
			"\"waveform_preview\"",
			"\"stem_waveforms\": {\"drums\": {\"samples_per_second\": 5, \"data\": [0.3, 0.7]}}, \"waveform_preview\""
		);
		Beatmap beatmap = BeatmapReader.parse(json);
		assertEquals(1, beatmap.stemWaveforms.size());
		assertEquals(2, beatmap.stemWaveforms.get("drums").data().length);
	}

	@Test
	void rejectsOversizedBeatmapFileByReportedSize(@TempDir Path tempDir) throws IOException {
		Path file = tempDir.resolve("oversized.beatmap");
		try (RandomAccessFile output = new RandomAccessFile(file.toFile(), "rw")) {
			output.setLength(BoundedJsonReader.MAX_BEATMAP_BYTES + 1);
		}
		assertThrows(IOException.class, () -> BeatmapReader.read(file));
	}

	@Test
	void rejectsTooManyDeclaredAndWaveformStems() {
		JsonObject root = JsonParser.parseString(MINIMAL_BEATMAP).getAsJsonObject();
		JsonObject stems = new JsonObject();
		JsonObject waveforms = new JsonObject();
		for (int i = 0; i < 65; i++) {
			stems.addProperty("stem-" + i, "stem-" + i);
			waveforms.add("stem-" + i, new JsonObject());
		}
		root.getAsJsonObject("meta").add("stems", stems);
		var declaredFailure = assertThrows(BeatmapReader.BeatmapParseException.class,
			() -> BeatmapReader.parse(root.toString()));
		assertTrue(declaredFailure.getMessage().contains("stem"));

		JsonObject waveformRoot = JsonParser.parseString(MINIMAL_BEATMAP).getAsJsonObject();
		waveformRoot.add("stem_waveforms", waveforms);
		var waveformFailure = assertThrows(BeatmapReader.BeatmapParseException.class,
			() -> BeatmapReader.parse(waveformRoot.toString()));
		assertTrue(waveformFailure.getMessage().contains("stem_waveforms"));
	}

	@Test
	void validatesWaveformDimensionsBeforeAllocation() {
		JsonObject waveform = waveform(100_000, 100_000);
		assertThrows(BeatmapReader.BeatmapParseException.class,
			() -> BeatmapReader.parseWaveform(waveform, new BeatmapReader.WaveformBudget(99_999)));
		assertThrows(BeatmapReader.BeatmapParseException.class,
			() -> BeatmapReader.parseWaveform(waveform(0, 1), new BeatmapReader.WaveformBudget(10)));
		assertThrows(BeatmapReader.BeatmapParseException.class,
			() -> BeatmapReader.parseWaveform(waveform(1_000_001, 1), new BeatmapReader.WaveformBudget(10)));
		JsonObject invalidData = waveform(10, 1);
		invalidData.add("data", new JsonObject());
		assertThrows(BeatmapReader.BeatmapParseException.class,
			() -> BeatmapReader.parseWaveform(invalidData, new BeatmapReader.WaveformBudget(10)));
	}

	@Test
	void waveformBudgetIsAggregateAndRejectsNonNumericOrNonFiniteSamples() throws Exception {
		JsonObject first = waveform(10, 2);
		JsonObject second = waveform(10, 2);
		BeatmapReader.WaveformBudget budget = new BeatmapReader.WaveformBudget(3);
		assertEquals(2, BeatmapReader.parseWaveform(first, budget).data().length);
		assertThrows(BeatmapReader.BeatmapParseException.class,
			() -> BeatmapReader.parseWaveform(second, budget));

		JsonObject nonNumeric = waveform(10, 1);
		nonNumeric.getAsJsonArray("data").add("0.5");
		assertThrows(BeatmapReader.BeatmapParseException.class,
			() -> BeatmapReader.parseWaveform(nonNumeric, new BeatmapReader.WaveformBudget(10)));

		JsonObject nonFinite = waveform(10, 1);
		nonFinite.getAsJsonArray("data").add(Float.NaN);
		assertThrows(BeatmapReader.BeatmapParseException.class,
			() -> BeatmapReader.parseWaveform(nonFinite, new BeatmapReader.WaveformBudget(10)));
	}

	@Test
	void rejectsStructuredBeatCollectionAboveStreamingCap() {
		String json = "{\"version\":1,\"meta\":{},\"beats\":["
			+ "{".repeat(100_001) + "}".repeat(100_001)
			+ "],\"sections\":[]}";
		assertThrows(BeatmapReader.BeatmapParseException.class, () -> BeatmapReader.parse(json));
	}

	private static JsonObject waveform(int samplesPerSecond, int sampleCount) {
		JsonObject waveform = new JsonObject();
		waveform.addProperty("samples_per_second", samplesPerSecond);
		JsonArray data = new JsonArray();
		for (int i = 0; i < sampleCount; i++) {
			data.add(0.25f);
		}
		waveform.add("data", data);
		return waveform;
	}
}
