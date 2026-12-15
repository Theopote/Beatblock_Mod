package com.beatblock.audio.beatmap;

import com.beatblock.util.BoundedJsonReader;
import com.google.gson.*;
import org.jspecify.annotations.Nullable;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * BeatmapReader
 * ─────────────────────────────────────────────────────────────────────────────
 * 将 .beatmap JSON 文件反序列化为 {@link Beatmap} 对象。
 *
 * <p>使用 Gson 手动解析（避免引入 Jackson 增加 mod 体积）。
 * 只读，不做任何写入操作。</p>
 *
 * <h3>版本兼容</h3>
 * <ul>
 *   <li>version == 1：完整支持</li>
 *   <li>version 未来增加字段：用 {@code getAsXxx} 的 null 检查容错</li>
 *   <li>version 不匹配：抛出 {@link BeatmapVersionException}</li>
 * </ul>
 */
public final class BeatmapReader {

	private static final int SUPPORTED_VERSION = 1;
	private static final int MAX_STEMS = 64;
	private static final int MAX_SAMPLES_PER_SECOND = 1_000_000;
	private static final BoundedJsonReader.Limits INGESTION_LIMITS = BoundedJsonReader.BEATMAP_LIMITS;

	private BeatmapReader() {}

	// ── 公共 API ────────────────────────────────────────────────────────────

	/**
	 * 从文件路径读取并解析 beatmap。
	 *
	 * @param path .beatmap 文件路径
	 * @return 解析后的 Beatmap 对象
	 * @throws IOException              文件读取失败
	 * @throws BeatmapParseException    JSON 格式错误
	 * @throws BeatmapVersionException  版本不兼容
	 */
	public static Beatmap read(Path path)
		throws IOException, BeatmapParseException, BeatmapVersionException {
		JsonObject root = BoundedJsonReader.readObject(path, INGESTION_LIMITS);
		Beatmap beatmap;
		try {
			beatmap = deserialize(root);
		} catch (BeatmapVersionException | BeatmapParseException e) {
			throw e;
		} catch (RuntimeException e) {
			throw new BeatmapParseException("解析失败：" + e.getMessage(), e);
		}
		beatmap.beatmapFilePath = path.toAbsolutePath().normalize();
		return beatmap;
	}

	/**
	 * 从 JSON 字符串解析（便于单元测试）。
	 */
	public static Beatmap parse(String json)
		throws BeatmapParseException, BeatmapVersionException {
		try {
			JsonObject root = BoundedJsonReader.parseObject(json, INGESTION_LIMITS);
			return deserialize(root);
		} catch (JsonParseException e) {
			throw new BeatmapParseException("JSON 格式错误：" + e.getMessage(), e);
		} catch (BeatmapVersionException | BeatmapParseException e) {
			throw e;
		} catch (Exception e) {
			throw new BeatmapParseException("解析失败：" + e.getMessage(), e);
		}
	}

	// ── 反序列化逻辑 ─────────────────────────────────────────────────────────

	private static Beatmap deserialize(JsonObject root)
		throws BeatmapVersionException, BeatmapParseException {

		// ── 版本检查 ────────────────────────────────────────────────────────
		int version = root.get("version").getAsInt();
		if (version != SUPPORTED_VERSION) {
			throw new BeatmapVersionException(version, SUPPORTED_VERSION);
		}

		// ── meta ────────────────────────────────────────────────────────────
		JsonObject metaObject = requireObject(root, "meta");
		BeatmapMeta meta = parseMeta(metaObject);

		// ── beats ────────────────────────────────────────────────────────────
		List<BeatEvent> beats = parseBeats(requireCollectionArray(root, "beats"));

		// ── sections ─────────────────────────────────────────────────────────
		List<MusicSection> sections = parseSections(requireCollectionArray(root, "sections"));

		// Validate every waveform dimension and the aggregate sample budget before allocating any
		// float[]. This also bounds stem count independently of the generic object-member budget.
		WaveformBudget waveformBudget = new WaveformBudget(BoundedJsonReader.MAX_WAVEFORM_SAMPLES);
		JsonElement waveformElement = root.get("waveform_preview");
		JsonElement stemWaveformsElement = root.get("stem_waveforms");
		if (waveformElement != null && !waveformElement.isJsonNull()) {
			validateWaveform(waveformElement, waveformBudget, "waveform_preview");
		}
		JsonObject stemWaveformsObject = null;
		if (stemWaveformsElement != null && !stemWaveformsElement.isJsonNull()) {
			stemWaveformsObject = requireObjectElement(stemWaveformsElement, "stem_waveforms");
			if (stemWaveformsObject.size() > MAX_STEMS) {
				throw new BeatmapParseException("stem_waveforms 数量 " + stemWaveformsObject.size()
					+ " 超过上限 " + MAX_STEMS, null);
			}
			for (var entry : stemWaveformsObject.entrySet()) {
				if (!entry.getValue().isJsonNull()) {
					validateWaveform(entry.getValue(), waveformBudget, "stem_waveforms." + entry.getKey());
				}
			}
		}

		WaveformPreview waveform = waveformElement != null && !waveformElement.isJsonNull()
			? parseValidatedWaveform(waveformElement.getAsJsonObject())
			: null;
		Map<String, WaveformPreview> stemWaveforms = null;
		if (stemWaveformsObject != null) {
			stemWaveforms = new HashMap<>(Math.min(stemWaveformsObject.size(), 16));
			for (var entry : stemWaveformsObject.entrySet()) {
				if (!entry.getValue().isJsonNull()) {
					stemWaveforms.put(entry.getKey(), parseValidatedWaveform(entry.getValue().getAsJsonObject()));
				}
			}
		}

		return new Beatmap(version, meta, beats, sections, waveform, stemWaveforms);
	}

	private static BeatmapMeta parseMeta(JsonObject m) throws BeatmapParseException {
		String style = m.has("style") && !m.get("style").isJsonNull()
			? m.get("style").getAsString() : null;
		String separationMode = m.has("separation_mode") && !m.get("separation_mode").isJsonNull()
			? m.get("separation_mode").getAsString() : null;
		Map<String, String> stems = null;
		if (m.has("stems") && m.get("stems").isJsonObject()) {
			JsonObject stemObject = m.getAsJsonObject("stems");
			if (stemObject.size() > MAX_STEMS) {
				throw new BeatmapParseException("meta.stems 数量 " + stemObject.size()
					+ " 超过上限 " + MAX_STEMS, null);
			}
			stems = new HashMap<>(Math.min(stemObject.size(), 16));
			for (var entry : stemObject.entrySet()) {
				if (!entry.getValue().isJsonNull()) {
					stems.put(entry.getKey(), entry.getValue().getAsString());
				}
			}
		}
		List<Long> beatTimesMs = parseBeatTimesMs(m);
		return new BeatmapMeta(
			getString(m, "source_file", "unknown"),
			getLong(m, "duration_ms", 0),
			getDouble(m, "bpm", 120.0),
			getDouble(m, "bpm_confidence", 1.0),
			getString(m, "time_signature", "4/4"),
			getInt(m, "sample_rate", 44100),
			getString(m, "generated_at", ""),
			getString(m, "analyzer_version", ""),
			style,
			separationMode,
			stems,
			beatTimesMs
		);
	}

	private static List<Long> parseBeatTimesMs(JsonObject m) {
		if (!m.has("beat_times_ms") || m.get("beat_times_ms").isJsonNull()) {
			return List.of();
		}
		if (!m.get("beat_times_ms").isJsonArray()) {
			return List.of();
		}
		JsonArray arr = m.getAsJsonArray("beat_times_ms");
		List<Long> out = new ArrayList<>(arr.size());
		for (JsonElement el : arr) {
			if (el == null || el.isJsonNull()) continue;
			try {
				long ms = el.getAsLong();
				if (ms >= 0) out.add(ms);
			} catch (RuntimeException ignored) {
				// skip non-numeric entries
			}
		}
		return out;
	}

	private static List<BeatEvent> parseBeats(JsonArray arr) throws BeatmapParseException {
		List<BeatEvent> list = new ArrayList<>(arr.size());
		for (JsonElement el : arr) {
			JsonObject o = el.getAsJsonObject();
			try {
				// band 字段现在是开放字符串键（"kick"/"snare"/"hihat"或旧的"low"/"mid"/"high"）
				String bandKey = getString(o, "band", "low");
				list.add(new BeatEvent(
					getLong(o, "time_ms", 0),
					bandKey,
					(float) getDouble(o, "energy", 0.5),
					AnchorType.fromJson(getString(o, "anchor", "arrive")),
					getInt(o, "beat_index", 0),
					getInt(o, "bar_index", 0),
					getInt(o, "beat_in_bar", 0)
				));
			} catch (IllegalArgumentException e) {
				throw new BeatmapParseException("beats 字段解析失败：" + e.getMessage(), e);
			}
		}
		return list;
	}

	private static List<MusicSection> parseSections(JsonArray arr) {
		List<MusicSection> list = new ArrayList<>(arr.size());
		for (JsonElement el : arr) {
			JsonObject o = el.getAsJsonObject();
			list.add(new MusicSection(
				getLong(o, "start_ms", 0),
				getLong(o, "end_ms", 0),
				SectionLabel.fromJson(getString(o, "label", "unknown")),
				(float) getDouble(o, "energy_mean", 0.5)
			));
		}
		return list;
	}

	static WaveformPreview parseWaveform(JsonObject object, WaveformBudget budget) throws BeatmapParseException {
		validateWaveform(object, budget, "waveform_preview");
		return parseValidatedWaveform(object);
	}

	private static WaveformPreview parseValidatedWaveform(JsonObject object) {
		JsonArray dataArr = object.getAsJsonArray("data");
		float[] data = new float[dataArr.size()];
		for (int i = 0; i < dataArr.size(); i++) {
			data[i] = dataArr.get(i).getAsFloat();
		}
		return new WaveformPreview(getInt(object, "samples_per_second", 100), data);
	}

	private static void validateWaveform(
		JsonElement element,
		WaveformBudget budget,
		String label
	) throws BeatmapParseException {
		JsonObject object = requireObjectElement(element, label);
		int samplesPerSecond = getInt(object, "samples_per_second", 100);
		if (samplesPerSecond <= 0 || samplesPerSecond > MAX_SAMPLES_PER_SECOND) {
			throw new BeatmapParseException(label + ".samples_per_second 必须在 1.."
				+ MAX_SAMPLES_PER_SECOND + " 之间", null);
		}
		JsonElement dataElement = object.get("data");
		if (dataElement == null || !dataElement.isJsonArray()) {
			throw new BeatmapParseException(label + ".data 必须是数组", null);
		}
		JsonArray data = dataElement.getAsJsonArray();
		if (data.size() > budget.remainingSamples) {
			throw new BeatmapParseException(label + ".data 样本数 " + data.size()
				+ " 超过剩余波形样本上限 " + budget.remainingSamples, null);
		}
		for (JsonElement sample : data) {
			if (sample == null || !sample.isJsonPrimitive()
				|| !sample.getAsJsonPrimitive().isNumber()) {
				throw new BeatmapParseException(label + ".data 包含非数值样本", null);
			}
			try {
				if (!Float.isFinite(sample.getAsFloat())) {
					throw new BeatmapParseException(label + ".data 包含非有限数值样本", null);
				}
			} catch (RuntimeException ex) {
				throw new BeatmapParseException(label + ".data 包含非数值样本", ex);
			}
		}
		budget.remainingSamples -= data.size();
	}

	static final class WaveformBudget {
		private long remainingSamples;

		WaveformBudget(long maxSamples) {
			if (maxSamples < 0) {
				throw new IllegalArgumentException("maxSamples must not be negative");
			}
			this.remainingSamples = maxSamples;
		}
	}

	private static JsonObject requireObject(JsonObject root, String key) throws BeatmapParseException {
		JsonElement element = root.get(key);
		return requireObjectElement(element, key);
	}

	private static JsonObject requireObjectElement(JsonElement element, String label)
		throws BeatmapParseException {
		if (element == null || !element.isJsonObject()) {
			throw new BeatmapParseException(label + " 必须是对象", null);
		}
		return element.getAsJsonObject();
	}

	private static JsonArray requireCollectionArray(JsonObject root, String key)
		throws BeatmapParseException {
		JsonElement element = root.get(key);
		if (element == null || !element.isJsonArray()) {
			throw new BeatmapParseException(key + " 必须是数组", null);
		}
		JsonArray array = element.getAsJsonArray();
		if (array.size() > INGESTION_LIMITS.maxCollectionEntries()) {
			throw new BeatmapParseException(key + " 元素数量 " + array.size() + " 超过上限 "
				+ INGESTION_LIMITS.maxCollectionEntries(), null);
		}
		return array;
	}

	// ── JSON 字段安全读取工具 ─────────────────────────────────────────────────

	private static String getString(JsonObject o, String key, String def) {
		return o.has(key) && !o.get(key).isJsonNull() ? o.get(key).getAsString() : def;
	}

	private static int getInt(JsonObject o, String key, int def) {
		return o.has(key) && !o.get(key).isJsonNull() ? o.get(key).getAsInt() : def;
	}

	private static long getLong(JsonObject o, String key, long def) {
		return o.has(key) && !o.get(key).isJsonNull() ? o.get(key).getAsLong() : def;
	}

	private static double getDouble(JsonObject o, String key, double def) {
		return o.has(key) && !o.get(key).isJsonNull() ? o.get(key).getAsDouble() : def;
	}

	// ── 异常类型 ──────────────────────────────────────────────────────────────

	public static final class BeatmapParseException extends Exception {
		public BeatmapParseException(String msg, @Nullable Throwable cause) { super(msg, cause); }
	}

	public static final class BeatmapVersionException extends Exception {
		public final int found;
		public final int expected;
		public BeatmapVersionException(int found, int expected) {
			super(String.format("Beatmap 版本不兼容：文件版本 %d，支持版本 %d", found, expected));
			this.found    = found;
			this.expected = expected;
		}
	}
}

