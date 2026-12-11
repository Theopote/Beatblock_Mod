package com.beatblock.audio.analysis;

import com.beatblock.audio.beatmap.Beatmap;
import com.beatblock.audio.beatmap.BeatEvent;
import com.beatblock.audio.beatmap.MusicSection;
import com.beatblock.automap.choreography.ChoreographyPlanSeeder;
import com.beatblock.timeline.*;
import com.beatblock.timeline.marker.MarkerAnalysisMerger;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;

/**
 * Audio Analysis Engine 门面：加载 → 解码 → 波形/FFT/能量/节拍/BPM → 生成 FeatureTimeline，并可写入 Timeline。
 * 决定「什么时候动」，与 Block Animation Engine 配合实现踩点可视化。
 */
public final class AudioAnalysisEngine {

	private static final Logger LOGGER = LoggerFactory.getLogger(AudioAnalysisEngine.class);

	private final FFTAnalyzer fftAnalyzer = new FFTAnalyzer();
	private final EnergyAnalyzer energyAnalyzer = new EnergyAnalyzer();
	private final BeatDetector beatDetector = new BeatDetector();

	private @Nullable AudioBuffer lastBuffer;
	private @Nullable AudioFeatureTimeline lastFeatureTimeline;

	/**
	 * 会话级缓存：key = "绝对路径:mtime(ms)"，避免同一文件在一个 JVM 生命周期内重复解码分析。
	 */
	private final ConcurrentMap<String, AudioFeatureTimeline> featureCache = new ConcurrentHashMap<>();

	/**
	 * 从文件路径加载并完整分析，得到 AudioFeatureTimeline；失败返回 null。
	 * 命中会话缓存时直接返回缓存结果，无需重新解码。
	 */
	public @Nullable AudioFeatureTimeline analyze(@Nullable Path path) {
		if (path == null) return null;
		String cacheKey = buildFeatureCacheKey(path);
		if (cacheKey != null) {
			AudioFeatureTimeline cached = featureCache.get(cacheKey);
			if (cached != null) {
				LOGGER.debug("BeatBlock AudioAnalysis: session cache hit path={}", path);
				lastFeatureTimeline = cached;
				return cached;
			}
		}
		AudioBuffer buffer = AudioDecoder.load(path);
		AudioFeatureTimeline result = analyzeBuffer(buffer);
		if (result != null && cacheKey != null) {
			featureCache.put(cacheKey, result);
		}
		return result;
	}

	/**
	 * 构建缓存 key（绝对路径 + ":" + mtime毫秒）。文件不存在或IO异常时返回 null。
	 */
	private @Nullable String buildFeatureCacheKey(@Nullable Path path) {
		if (path == null) {
			return null;
		}
		try {
			Path abs = path.toAbsolutePath().normalize();
			long mtime = Files.getLastModifiedTime(abs).toMillis();
			return abs.toString().toLowerCase() + ":" + mtime;
		} catch (IOException e) {
			return null;
		}
	}

	/**
	 * 从已有 AudioBuffer 做完整分析（波形、FFT 频段、能量、节拍、BPM、BeatGrid）。
	 */
	public @Nullable AudioFeatureTimeline analyzeBuffer(@Nullable AudioBuffer buffer) {
		if (buffer == null || buffer.getLength() < FFTAnalyzer.FFT_SIZE) {
			lastBuffer = null;
			lastFeatureTimeline = null;
			return null;
		}
		lastBuffer = buffer;
		double duration = buffer.getDurationSeconds();

		WaveformExtractor.WaveformFrame[] waveformFrames = WaveformExtractor.extract(buffer);
		FFTAnalyzer.FFTAnalysisResult fftResult = fftAnalyzer.analyze(buffer);
		List<FrequencyBands> bands = fftResult.getBands();
		List<EnergyFrame> energyFrames = energyAnalyzer.analyze(buffer);
		List<DetectedBeat> beats = beatDetector.detect(buffer);
		BPMDetector.BPMEstimate bpmEstimate = BPMDetector.estimateBPMWithConfidence(beats);
		float bpm = bpmEstimate.getBpm();
		BeatGrid beatGrid = new BeatGrid(bpm, duration);

		lastFeatureTimeline = new AudioFeatureTimeline(
			duration, beats, energyFrames, bands, waveformFrames, bpm, beatGrid
		);
		LOGGER.info("BeatBlock AudioAnalysis: duration={}s, beats={}, bpm={}, confidence={}, bands={}",
			duration, beats.size(), bpm, bpmEstimate.getConfidence(), bands.size());
		return lastFeatureTimeline;
	}

	private void fillTimelineInternal(Timeline timeline, AudioFeatureTimeline ft, int sampleRate) {
        timeline.setDurationSeconds(ft.getDurationSeconds());

		// 波形：转为 Timeline 的 WaveformData（peaks 归一化）
		WaveformExtractor.WaveformFrame[] wf = ft.getWaveformFrames();
		if (wf.length > 0) {
			float[] peaks = new float[wf.length];
			float maxPeak = 0;
			for (int i = 0; i < wf.length; i++) {
				peaks[i] = wf[i].peak;
				if (peaks[i] > maxPeak) maxPeak = peaks[i];
			}
			if (maxPeak > 1e-6f) {
				for (int i = 0; i < peaks.length; i++) peaks[i] /= maxPeak;
			}
			int sr = sampleRate > 0 ? sampleRate : (lastBuffer != null ? lastBuffer.getSampleRate() : 44100);
			timeline.setWaveform(new WaveformData(peaks, ft.getDurationSeconds(), sr));
		}

		// FFT → low/mid/high 特征参考轨
		List<FrequencyBands> bandFrames = ft.getBands();
		float maxAbsSum = 0f;
		for (FrequencyBands b : bandFrames) {
			float s = b.getLow() + b.getMid() + b.getHigh();
			if (s > maxAbsSum) maxAbsSum = s;
		}
		float absFloor = maxAbsSum * 0.05f;
		timeline.clearFeatureTracks();
		populateFeatureTracksFromBands(timeline, bandFrames, absFloor);

		timeline.sortAll();

		timeline.setMetadata("bpm", ft.getBpm());
		timeline.setMetadata("beatCount", ft.getBeats().size());
	}

	/**
	 * 将上次分析得到的 FeatureTimeline 写入 Timeline：波形、频段事件、metadata（bpm/beats）。
	 */
	public void fillTimeline(Timeline timeline) {
		if (lastFeatureTimeline == null) return;
		fillTimelineInternal(timeline, lastFeatureTimeline, lastBuffer != null ? lastBuffer.getSampleRate() : 44100);
	}

	/**
	 * 使用指定的分析结果写入 Timeline，仅影响音频相关数据。
	 */
	public void fillTimelineFromFeature(Timeline timeline, AudioFeatureTimeline feature, int sampleRate) {
		fillTimelineInternal(timeline, feature, sampleRate);
	}

	/**
	 * 使用 .beatmap JSON（Python 预处理产物）直接填充时间线。
	 * 运行时无需重新读取/分析音频文件。
	 *
	 * <p>BeatEvent.bandKey 写入 Timeline.featureTracks（开放键）。</p>
	 */
	public void fillTimelineFromBeatmap(Timeline timeline, Beatmap beatmap) {
		fillTimelineFromBeatmap(timeline, beatmap, null);
	}

	/**
	 * 与 {@link #fillTimelineFromBeatmap(Timeline, Beatmap)} 相同，并可附带 FeatureTimeline
	 * 以优先用 {@link com.beatblock.automap.engine.MusicStructureAnalyzer} 推导 Phrase。
	 */
	public void fillTimelineFromBeatmap(
		Timeline timeline,
		Beatmap beatmap,
		@Nullable AudioFeatureTimeline features
	) {
		if (timeline == null || beatmap == null) return;

		// Never silently shrink an existing timeline (hand-edited ranges / clips may extend past audio).
		double beatmapDuration = Math.max(0.0, beatmap.meta.durationMs() / 1000.0);
		timeline.setDurationSeconds(Math.max(timeline.getDurationSeconds(), beatmapDuration));

		if (beatmap.waveformPreview != null && beatmap.waveformPreview.data() != null) {
			float[] peaks = beatmap.waveformPreview.data().clone();
			float max = 0f;
			for (float peak : peaks) {
				if (peak > max) max = peak;
			}
			if (max > 1e-6f && max != 1f) {
				for (int i = 0; i < peaks.length; i++) peaks[i] /= max;
			}
			timeline.setWaveform(new WaveformData(
				peaks,
				Math.max(beatmapDuration, 1e-6),
				beatmap.meta.sampleRate()
			));
		}

		timeline.clearFeatureTracks();
		for (BeatEvent e : beatmap.beats) {
			double timeSec = e.timeMs() / 1000.0;
			float  energy  = Math.max(0f, Math.min(1f, e.energy()));
			String key     = e.bandKey();

			// 写入开放特征轨道（新路径，renderers 按 TrackRegistry 动态渲染）
			timeline.addFeatureEvent(key, localizedFeatureLabel(key), new FeatureEvent(timeSec, energy));
		}

		List<MarkerAnalysisMerger.AnalyzedSection> analyzedSections = new ArrayList<>();
		for (MusicSection section : beatmap.sections) {
			double sectionStartSec = Math.max(0.0, section.startMs() / 1000.0);
			String name = "SECTION " + section.label().name();
			analyzedSections.add(new MarkerAnalysisMerger.AnalyzedSection(sectionStartSec, name));
		}
		timeline.setMarkers(MarkerAnalysisMerger.merge(timeline.getMarkers(), analyzedSections));

		timeline.setMetadata("bpm", beatmap.meta.bpm());
		timeline.setMetadata("beatCount", beatmap.beats.size());
		timeline.setMetadata("sectionCount", beatmap.sections.size());
		timeline.setMetadata("sourceFile", beatmap.meta.sourceFile());
		if (beatmap.meta.separationMode() != null) {
			timeline.setMetadata("separationMode", beatmap.meta.separationMode());
		} else {
			timeline.setMetadata("separationMode", null);
		}

		// Replace stem previews entirely so basic↔demucs re-imports do not leave stale stems.
		timeline.clearStemWaveforms();
		if (!beatmap.stemWaveforms.isEmpty()) {
			for (var entry : beatmap.stemWaveforms.entrySet()) {
				com.beatblock.audio.beatmap.WaveformPreview wp = entry.getValue();
				if (wp != null && wp.data() != null) {
					float[] peaks = wp.data().clone();
					float max = 0f;
					for (float p : peaks) if (p > max) max = p;
					if (max > 1e-6f && max != 1f) {
						for (int i = 0; i < peaks.length; i++) peaks[i] /= max;
					}
					timeline.setStemWaveform(entry.getKey(), new WaveformData(
						peaks, Math.max(beatmapDuration, 1e-6), beatmap.meta.sampleRate()
					));
				}
			}
		}

		timeline.sortAll();
		ChoreographyPlanSeeder.seedFromBeatmap(timeline, beatmap, features);
	}

	/**
	 * 将 FFT 频段数据桥接为 FeatureTrack（low/mid/high），
	 * 在 Python/Demucs 未运行时为绑定规则提供 fallback 数据源。
	 * 只对主导频段中属于局部峰值的帧生成事件，避免过度密集。
	 */
	private void populateFeatureTracksFromBands(Timeline timeline, List<FrequencyBands> bandFrames, float absFloor) {
		if (timeline == null || bandFrames == null || bandFrames.size() < 3) return;

		for (int i = 1; i < bandFrames.size() - 1; i++) {
			FrequencyBands prev = bandFrames.get(i - 1);
			FrequencyBands cur  = bandFrames.get(i);
			FrequencyBands next = bandFrames.get(i + 1);

			float low = cur.getLow(), mid = cur.getMid(), high = cur.getHigh();
			float sum = low + mid + high;
			if (sum < 1e-10f || sum < absFloor) continue;

			double t = cur.getTimeSeconds();

			// low → "low" (对应 kick fallback), 局部峰值检测
			if (low >= prev.getLow() && low >= next.getLow() && low / sum > 0.35f) {
				timeline.addFeatureEvent("low", localizedFeatureLabel("low"),
					new FeatureEvent(t, Math.min(1f, low / sum * 2f)));
			}
			// mid → "mid" (对应 snare fallback)
			if (mid >= prev.getMid() && mid >= next.getMid() && mid / sum > 0.30f) {
				timeline.addFeatureEvent("mid", localizedFeatureLabel("mid"),
					new FeatureEvent(t, Math.min(1f, mid / sum * 2f)));
			}
			// high → "high" (对应 hihat fallback)
			if (high >= prev.getHigh() && high >= next.getHigh() && high / sum > 0.25f) {
				timeline.addFeatureEvent("high", localizedFeatureLabel("high"),
					new FeatureEvent(t, Math.min(1f, high / sum * 2f)));
			}
		}
		LOGGER.info("BeatBlock AudioAnalysis: populated low/mid/high feature tracks from FFT");
	}

	/** 已知 key 的中文显示名称（未知 key 直接返回 key）。 */
	private static String localizedFeatureLabel(String key) {
		return switch (key.toLowerCase()) {
			case "kick"       -> "底鼓";
			case "snare"      -> "军鼓";
			case "snare_hi"   -> "高军鼓";
			case "hihat", "hat" -> "踩镲";
			case "hihat_open" -> "开镲";
			case "bass"       -> "贝斯";
			case "vocals"     -> "人声";
			case "other"      -> "其他";
			case "drums"      -> "鼓组";
			case "low"        -> "低频";
			case "mid"        -> "中频";
			case "high"       -> "高频";
			default           -> key;
		};
	}

	public @Nullable AudioFeatureTimeline getLastFeatureTimeline() {
		return lastFeatureTimeline;
	}

	/** 绑定最近特征时间线（测试或从外部缓存回放）。 */
	public void bindLastFeatureTimeline(@Nullable AudioFeatureTimeline timeline) {
		this.lastFeatureTimeline = timeline;
	}

	public @Nullable AudioBuffer getLastBuffer() {
		return lastBuffer;
	}
}
