package com.beatblock.audio.playback;

import com.beatblock.ui.i18n.BBTexts;
import org.slf4j.Logger;

import javax.sound.sampled.AudioFormat;
import javax.sound.sampled.LineUnavailableException;

/**
 * LWJGL OpenAL 流式环形缓冲 PCM 播放后端（Minecraft 内 JavaSound 不可用或倍速播放时的后端）。
 * 使用 {@link OpenAlRingStream}（默认 4 × 64 KB 环形块），避免整曲一次性分配堆外直内存。
 */
public final class OpenAlMusicBackend {

	@FunctionalInterface
	public interface RecoveryHandler {
		boolean recover();
	}

	private final Logger logger;
	private final RecoveryHandler recoveryHandler;
	private final OpenAlRingStream ringStream = new OpenAlRingStream();

	private double playbackSpeed = 1.0;
	private boolean recovering;

	public OpenAlMusicBackend(Logger logger, RecoveryHandler recoveryHandler) {
		this.logger = logger;
		this.recoveryHandler = recoveryHandler;
	}

	public boolean isActive() {
		return ringStream.isActive();
	}

	public double getBytesPerSecond() {
		return ringStream.bytesPerSecond();
	}

	public double getPlaybackSpeed() {
		return playbackSpeed;
	}

	public void setPlaybackSpeed(double speed) {
		playbackSpeed = PcmSpeedResampler.clampSpeed(speed);
		applyPitch();
	}

	public void open(byte[] pcmBytes, AudioFormat pcmFmt) throws LineUnavailableException {
		close();
		try {
			ringStream.open(pcmBytes, pcmFmt, 1.0f, (float) playbackSpeed);
			double bps = ringStream.bytesPerSecond();
			logger.info(
				"BeatBlock MusicPlayer: OpenAL ring stream ready {}Hz/{}ch duration={}s ({}x{}KB)",
				(int) pcmFmt.getSampleRate(),
				pcmFmt.getChannels(),
				String.format("%.3f", bps > 0 ? pcmBytes.length / bps : 0.0),
				ringStream.ringBufferCount(),
				ringStream.chunkBytes() / 1024
			);
		} catch (LineUnavailableException e) {
			throw e;
		} catch (Throwable e) {
			close();
			throw new LineUnavailableException("OpenAL backend init failed: " + e.getMessage());
		}
	}

	public void close() {
		try {
			ringStream.close();
		} catch (Throwable e) {
			logger.debug("OpenAL ring stream cleanup failed", e);
		}
	}

	public boolean ensureReady(String loadedPath, StringBuilder lastLoadError) {
		if (!isActive()) return false;
		if (recovering) return false;
		if (isValid()) return true;
		return recover(loadedPath, lastLoadError);
	}

	public void play(boolean restartFromStart, double currentTimeSeconds) {
		if (!isActive()) return;
		applyPitch();
		try {
			ringStream.play(restartFromStart);
		} catch (Throwable e) {
			logger.debug("OpenAL play failed", e);
		}
	}

	public void pause(double currentTimeSeconds) {
		if (!isActive()) return;
		try {
			ringStream.pause();
		} catch (Throwable e) {
			logger.debug("OpenAL pause failed", e);
		}
	}

	public void stop() {
		if (!isActive()) return;
		try {
			ringStream.stop();
		} catch (Throwable e) {
			logger.debug("OpenAL stop failed", e);
		}
	}

	public void seek(double seconds, boolean wasPlaying) {
		if (!isActive()) return;
		try {
			applyPitch();
			ringStream.seek(seconds, wasPlaying);
		} catch (Throwable e) {
			logger.debug("OpenAL seek failed", e);
		}
	}

	public void poll(boolean playing) {
		if (!isActive()) return;
		try {
			ringStream.poll(playing);
		} catch (Throwable e) {
			logger.debug("OpenAL ring poll failed", e);
		}
	}

	public double positionSeconds(double fallback) {
		if (!isActive()) return fallback;
		try {
			return ringStream.positionSeconds(fallback);
		} catch (Throwable e) {
			logger.debug("OpenAL position query failed", e);
			return fallback;
		}
	}

	public void applyGain(boolean muted) {
		if (!isActive()) return;
		try {
			ringStream.setGain(muted ? 0.0f : 1.0f);
		} catch (Throwable e) {
			logger.debug("OpenAL gain update failed", e);
		}
	}

	private void applyPitch() {
		if (!isActive()) return;
		try {
			ringStream.setPitch((float) playbackSpeed);
		} catch (Throwable e) {
			logger.debug("OpenAL pitch update failed", e);
		}
	}

	public boolean syncPlayingState(boolean playing, double durationSeconds) {
		if (!isActive()) return false;
		try {
			if (playing && ringStream.hasReachedEnd(true)) {
				return durationSeconds > 0;
			}
		} catch (Throwable e) {
			logger.debug("OpenAL syncPlayingState failed", e);
		}
		return false;
	}

	public boolean isPlayingOpenAl() {
		if (!isActive()) return false;
		try {
			return ringStream.isPlayingOpenAl();
		} catch (Throwable e) {
			logger.debug("OpenAL playing-state query failed", e);
			return false;
		}
	}

	private boolean isValid() {
		if (!isActive()) return false;
		try {
			return ringStream.isValid();
		} catch (Throwable e) {
			logger.debug("OpenAL validity query failed", e);
			return false;
		}
	}

	private boolean recover(String loadedPath, StringBuilder lastLoadError) {
		if (loadedPath == null || loadedPath.isBlank()) {
			close();
			if (lastLoadError != null) {
				lastLoadError.setLength(0);
				lastLoadError.append(BBTexts.get("beatblock.audio.player.error.openal_recover_no_pcm"));
			}
			return false;
		}
		recovering = true;
		try {
			logger.warn("BeatBlock MusicPlayer: OpenAL handles became invalid, rebuilding backend path={}", loadedPath);
			return recoveryHandler.recover();
		} finally {
			recovering = false;
		}
	}
}
