package com.beatblock.audio;

import javax.sound.sampled.AudioFormat;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Map;

/**
 * Package-local Wave B helpers so phase166 tests can load offline stems without widening
 * {@link AudioPreparationService} constructors.
 */
public final class Phase166TestStemMixers {

	private Phase166TestStemMixers() {}

	public static StemMixer offlineLoaded(Map<String, Path> stemPaths, Path stemRoot) {
		StemMixer mixer = new StemMixer(new AudioPreparationService(
			Runnable::run, Runnable::run, Phase166TestStemMixers::decodeStem));
		mixer.setUseOfflineOpenAlForTest(true);
		// Prefer relative names so prepareBlocking re-resolve matches beatmap root realpath.
		Map<String, Path> relative = new java.util.LinkedHashMap<>();
		for (Map.Entry<String, Path> entry : stemPaths.entrySet()) {
			Path p = entry.getValue();
			relative.put(entry.getKey(), p.isAbsolute() ? p.getFileName() : p);
		}
		if (!mixer.loadStems(relative, stemRoot)) {
			throw new IllegalStateException("failed to load offline reference stems under " + stemRoot);
		}
		return mixer;
	}

	private static PreparedAudio decodeStem(Path path) throws Exception {
		AudioFormat format = new AudioFormat(8000f, 16, 1, true, false);
		byte[] pcm = Files.readAllBytes(path);
		byte[] body = pcm.length > 44 && pcm[0] == 'R'
			? Arrays.copyOfRange(pcm, 44, pcm.length)
			: pcm;
		if (body.length < 2) {
			body = new byte[]{0, 0};
		}
		double duration = body.length / (format.getFrameSize() * format.getFrameRate());
		return new PreparedAudio(path, body, format, Math.max(0.05, duration), null);
	}
}
