package com.beatblock.audio;

import com.beatblock.BeatBlock;
import com.beatblock.audio.analysis.AudioAnalysisEngine;
import com.beatblock.audio.analysis.AudioBuffer;
import com.beatblock.audio.analysis.AudioDecoder;
import com.beatblock.audio.assets.AudioAsset;
import com.beatblock.audio.assets.AudioAssetManager;
import com.beatblock.runtime.BeatBlockContext;
import com.beatblock.timeline.FeatureEvent;
import com.beatblock.timeline.FeatureTrack;
import com.beatblock.timeline.Timeline;
import com.beatblock.timeline.TimelineEditor;
import com.beatblock.timeline.WaveformData;
import com.beatblock.timeline.rendering.TimelineAudioBindingSupport;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.function.Supplier;

/**
 * 负责加载音频资源（WAV 路径），解码后分析波形与频段并写入 Timeline，同时更新 MusicPlayer 时长。
 */
public class AudioLoader {

	private static final Logger LOGGER = LoggerFactory.getLogger(AudioLoader.class);

	/** Fully prepared project audio; no filesystem work remains during commit. */
	public record PreparedProjectAudio(
		String path,
		@Nullable PreparedAudio playback,
		DecodedAudio analysisAudio,
		AnalysisSnapshot analysis,
		@Nullable String requestRawPath,
		@Nullable Path requestProjectRoot
	) {
		public Path canonicalPath() {
			return Path.of(path);
		}

		/** Prepared playback with no analysis payload, useful for non-file/test sources. */
		public static PreparedProjectAudio playbackOnly(PreparedAudio playback) {
			DecodedAudio analysisAudio = playback.toDecodedAudio();
			return new PreparedProjectAudio(
				playback.path().toString(),
				playback,
				analysisAudio,
				new AnalysisSnapshot(analysisAudio.getDurationSeconds(), null, Map.of(), null, null),
				playback.path().toString(),
				null
			);
		}
	}

	/** Live audio state captured before a transactional project switch. */
	public record AudioSnapshot(
		@Nullable PreparedAudio audio,
		double currentTimeSeconds,
		double durationSeconds,
		boolean playing,
		boolean muted,
		@Nullable String requestRawPath,
		@Nullable Path requestProjectRoot
	) {
		public AudioSnapshot(
			@Nullable PreparedAudio audio,
			double currentTimeSeconds,
			double durationSeconds,
			boolean playing,
			boolean muted
		) {
			this(audio, currentTimeSeconds, durationSeconds, playing, muted, null, null);
		}
	}

	private record AnalysisSnapshot(
		double durationSeconds,
		@Nullable WaveformData waveform,
		Map<String, FeatureTrack> featureTracks,
		@Nullable Object bpm,
		@Nullable Object beatCount
	) {}

	private final Supplier<BeatBlockContext> contextSource;
	private @Nullable String loadedPath;

	public AudioLoader() {
		this(BeatBlock::getContext);
	}

	AudioLoader(Supplier<BeatBlockContext> contextSource) {
		this.contextSource = contextSource != null ? contextSource : BeatBlock::getContext;
	}

	private BeatBlockContext ctx() {
		return contextSource.get();
	}

	/**
	 * 当前是否已加载指定资源。
	 */
	public boolean isLoaded(@Nullable String pathOrId) {
		return pathOrId != null && pathOrId.equals(loadedPath);
	}

	/**
	 * Decode and analyze project-embedded audio without mutating the live document.
	 * Policy failures are distinguished by {@link AudioPathPolicy.PolicyException};
	 * missing files and decoder/backend failures remain hard preparation failures.
	 */
	public PreparedProjectAudio prepareProjectAudio(@Nullable String rawPath, @Nullable Path projectRoot)
		throws IOException {
		BeatBlockContext context = ctx();
		MusicPlayer player = context != null ? context.musicPlayer() : null;
		PreparedAudio playback = player != null ? player.prepareAudioBlocking(rawPath, projectRoot) : null;
		DecodedAudio analysisAudio = playback != null
			? playback.toDecodedAudio()
			: WavDecoder.loadFromPath(AudioPathPolicy.resolveEmbedded(rawPath, projectRoot).toString());
		if (analysisAudio == null || analysisAudio.getSampleCount() == 0) {
			throw new IOException("音频解码结果为空");
		}
		AnalysisSnapshot analysis = analyzeOffDocument(analysisAudio);
		String path = playback != null ? playback.path().toString() : AudioPathPolicy.resolveEmbedded(rawPath, projectRoot).toString();
		return new PreparedProjectAudio(path, playback, analysisAudio, analysis, rawPath, projectRoot);
	}

	/** Commit previously prepared project audio on the client thread. */
	public boolean commitPreparedProjectAudio(@Nullable PreparedProjectAudio prepared) {
		if (prepared == null) return false;
		MusicPlayer player = ctx().musicPlayer();
		if (prepared.playback() != null) {
			if (player == null || !player.commitPreparedAudio(
				prepared.playback(),
				prepared.requestRawPath(),
				prepared.requestProjectRoot()
			)) {
				throw new IllegalStateException(player != null
					? player.getLastLoadError()
					: "MusicPlayer 不可用");
			}
		}
		Timeline timeline = ctx().timeline();
		if (timeline != null) {
			applyAnalysisFeatures(timeline, prepared.analysis());
			applyImportDurationPolicy(timeline, prepared.analysis().durationSeconds());
		}
		loadedPath = prepared.path();
		LOGGER.info("BeatBlock: 已准备并绑定工程音频 {} ({}s)", prepared.path(), prepared.analysisAudio().getDurationSeconds());
		return true;
	}

	public @Nullable PreparedAudio capturePreparedAudio() {
		BeatBlockContext context = contextSource.get();
		MusicPlayer player = context != null ? context.musicPlayer() : null;
		return player != null ? player.getPreparedAudio() : null;
	}

	public @Nullable AudioSnapshot captureAudioState() {
		BeatBlockContext context = contextSource.get();
		MusicPlayer player = context != null ? context.musicPlayer() : null;
		if (player == null) return null;
		return new AudioSnapshot(
			player.getPreparedAudio(),
			player.getCurrentTimeSeconds(),
			player.getDurationSeconds(),
			player.isPlaying(),
			player.isMuted(),
			player.getBoundRequestRawPath(),
			player.getBoundRequestProjectRoot()
		);
	}

	public boolean restoreAudioState(@Nullable AudioSnapshot snapshot) {
		if (snapshot == null) return true;
		BeatBlockContext context = contextSource.get();
		MusicPlayer player = context != null ? context.musicPlayer() : null;
		PreparedAudio audio = snapshot.audio();
		if (player == null) return audio == null;
		if (audio == null) {
			player.clearAudio();
			loadedPath = null;
		} else if (!player.commitPreparedAudio(
			audio,
			snapshot.requestRawPath(),
			snapshot.requestProjectRoot()
		)) {
			return false;
		} else {
			loadedPath = audio.path().toString();
		}
		player.setDurationSeconds(snapshot.durationSeconds());
		player.setCurrentTimeSeconds(snapshot.currentTimeSeconds());
		player.setMuted(snapshot.muted());
		if (snapshot.playing() && audio != null) player.play();
		return true;
	}

	/** Clear only live audio; the caller owns document metadata cleanup. */
	public boolean clearAudio() {
		BeatBlockContext context = contextSource.get();
		MusicPlayer player = context != null ? context.musicPlayer() : null;
		if (player == null) return false;
		player.clearAudio();
		loadedPath = null;
		return true;
	}

	public boolean restorePreparedAudio(@Nullable PreparedAudio audio) {
		BeatBlockContext context = contextSource.get();
		MusicPlayer player = context != null ? context.musicPlayer() : null;
		if (player == null) return audio == null;
		if (audio == null) {
			player.clearAudio();
			loadedPath = null;
			return true;
		}
		if (!player.commitPreparedAudio(audio)) return false;
		loadedPath = audio.path().toString();
		return true;
	}

	/**
	 * Load an explicit user import. Local files outside the project are allowed, but
	 * UNC/SMB, remote schemes and malformed file URIs are rejected before any read.
	 */
	public boolean load(@Nullable String pathOrId) {
		if (pathOrId == null || pathOrId.isBlank()) return false;
		try {
			Path resolved = AudioPathPolicy.resolveImport(pathOrId);
			MusicPlayer player = ctx().musicPlayer();
			PreparedAudio playback = player != null ? player.prepareAudioBlocking(resolved.toString(), null) : null;
			DecodedAudio audio = playback != null
				? playback.toDecodedAudio()
				: WavDecoder.loadFromPath(resolved.toString());
			if (audio == null || audio.getSampleCount() == 0) return false;
			AnalysisSnapshot analysis = analyzeOffDocument(audio);
			if (playback != null && (player == null || !player.commitPreparedAudio(playback, pathOrId, null))) {
				return false;
			}

			Timeline timeline = ctx().timeline();
			if (timeline != null) {
				timeline.setMetadata("audioPath", resolved.toString());
				timeline.setMetadata(AudioPathPolicy.EXPLICIT_AUDIO_IMPORT_METADATA, true);
				Object existingProjectPath = timeline.getMetadata("projectPath");
				if (existingProjectPath == null || String.valueOf(existingProjectPath).isBlank()) {
					timeline.setMetadata("projectPath", resolved.toString());
				}
				// BB-388: features always; duration never truncates authored shows.
				applyAnalysisFeatures(timeline, analysis);
				applyImportDurationPolicy(timeline, analysis.durationSeconds());
				AudioAsset asset = AudioAssetManager.getInstance().addFromPath(resolved.toString());
				if (asset != null) {
					if (asset.getDurationSeconds() <= 0 && analysis.durationSeconds() > 0) {
						asset.setDurationSeconds(analysis.durationSeconds());
					}
					TimelineAudioBindingSupport.ensureMainAudioClip(
						timeline, asset, resolved.toString(), true);
				} else {
					TimelineAudioBindingSupport.ensureLegacyRootAudioClip(
						timeline, null, resolved.toString(), true, analysis.durationSeconds());
				}
			}
			var editor = ctx().timelineEditor();
			if (editor != null) {
				editor.syncClockDuration();
			}
			loadedPath = resolved.toString();
			LOGGER.info("BeatBlock: 已导入音乐 {} ({}s)", resolved, audio.getDurationSeconds());
			return true;
		} catch (Exception ex) {
			LOGGER.warn("BeatBlock: 音频导入失败 path={} reason={}", pathOrId, ex.toString());
			return false;
		}
	}

	/**
	 * 从已解码的音频填充时间线（用于测试或非文件来源）。
	 */
	public void loadFromDecoded(@Nullable DecodedAudio audio) {
		if (audio == null) return;
		AnalysisSnapshot analysis = analyzeOffDocument(audio);
		Timeline timeline = ctx().timeline();
		if (timeline != null) {
			timeline.setMetadata("audioPath", "(decoded)");
			timeline.setMetadata("projectId", "decoded");
			timeline.setMetadata(AudioPathPolicy.EXPLICIT_AUDIO_IMPORT_METADATA, null);
			applyAnalysisFeatures(timeline, analysis);
			applyImportDurationPolicy(timeline, analysis.durationSeconds());
		}
		var musicPlayer = ctx().musicPlayer();
		if (musicPlayer != null) {
			musicPlayer.clearAudio();
			musicPlayer.setDurationSeconds(Math.max(
				musicPlayer.getDurationSeconds(),
				audio.getDurationSeconds()));
			musicPlayer.setCurrentTimeSeconds(0);
		}
		var editor = ctx().timelineEditor();
		if (editor != null) {
			editor.syncClockDuration();
		}
		loadedPath = "(decoded)";
	}

	/**
	 * 卸载资源（仅清除加载标记，不清空 Timeline）。
	 */
	public void unload(@Nullable String pathOrId) {
		if (pathOrId != null && pathOrId.equals(loadedPath)) {
			loadedPath = null;
		}
	}

	private AnalysisSnapshot analyzeOffDocument(DecodedAudio audio) {
		Timeline scratch = Timeline.createDefault();
		AudioAnalysisEngine engine = ctx().audioAnalysisEngine();
		if (engine != null) {
			AudioBuffer buffer = AudioDecoder.fromDecodedAudio(audio);
			if (buffer != null && engine.analyzeBuffer(buffer) != null) {
				engine.fillTimeline(scratch);
			} else {
				AudioAnalyzer.analyzeAndFillTimeline(audio, scratch);
			}
		} else {
			AudioAnalyzer.analyzeAndFillTimeline(audio, scratch);
		}
		Map<String, FeatureTrack> tracks = new LinkedHashMap<>();
		for (Map.Entry<String, FeatureTrack> entry : scratch.getFeatureTracks().entrySet()) {
			FeatureTrack copy = new FeatureTrack(entry.getKey(), entry.getValue().getLabel());
			for (FeatureEvent event : entry.getValue().getEvents()) {
				copy.addEvent(new FeatureEvent(event.getTimeSeconds(), event.getEnergy()));
			}
			tracks.put(entry.getKey(), copy);
		}
		return new AnalysisSnapshot(
			scratch.getDurationSeconds(),
			scratch.getWaveform(),
			tracks,
			scratch.getMetadata("bpm"),
			scratch.getMetadata("beatCount")
		);
	}

	/** Waveform / features / BPM only — does not change project duration (BB-388). */
	private void applyAnalysisFeatures(Timeline timeline, AnalysisSnapshot analysis) {
		timeline.setWaveform(analysis.waveform());
		timeline.clearFeatureTracks();
		for (FeatureTrack track : analysis.featureTracks().values()) {
			for (FeatureEvent event : track.getEvents()) {
				timeline.addFeatureEvent(track.getKey(), track.getLabel(),
					new FeatureEvent(event.getTimeSeconds(), event.getEnergy()));
			}
		}
		if (analysis.bpm() != null) timeline.setMetadata("bpm", analysis.bpm());
		if (analysis.beatCount() != null) timeline.setMetadata("beatCount", analysis.beatCount());
		timeline.sortAll();
	}

	/**
	 * BB-388 duration policy:
	 * empty / new document → adopt media length;
	 * authored show (animation events present) → never shrink below existing duration.
	 */
	static void applyImportDurationPolicy(Timeline timeline, double mediaDurationSeconds) {
		if (timeline == null) return;
		double media = Math.max(0.1, mediaDurationSeconds);
		if (hasAuthoredTimelineContent(timeline)) {
			timeline.setDurationSeconds(Math.max(timeline.getDurationSeconds(), media));
		} else {
			timeline.setDurationSeconds(media);
		}
	}

	static boolean hasAuthoredTimelineContent(@Nullable Timeline timeline) {
		if (timeline == null) return false;
		if (!timeline.getAutoAnimationEvents().isEmpty()) return true;
		for (var track : timeline.getTracks()) {
			if (track == null || Timeline.TRACK_ID_AUDIO.equals(track.getId())) continue;
			if (!track.getClips().isEmpty()) return true;
			if (!timeline.getAnimationEvents(track.getId()).isEmpty()) return true;
		}
		return false;
	}
}
