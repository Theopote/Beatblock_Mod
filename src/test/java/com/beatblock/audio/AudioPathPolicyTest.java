package com.beatblock.audio;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

class AudioPathPolicyTest {

	@TempDir
	Path temp;

	@Test
	void plainPathsAndFileUrisResolveToRealLocalFiles() throws Exception {
		Path audio = Files.write(temp.resolve("audio file.wav"), new byte[]{1, 2, 3});

		assertSameAudioFile(audio, AudioPathPolicy.resolveImport(audio.toString()));
		assertSameAudioFile(audio, AudioPathPolicy.parseLocalPath(audio.toUri().toString()));
		assertSameAudioFile(audio, AudioPathPolicy.resolveImport(audio.toUri().toString()));
	}

	@Test
	void explicitImportsMayLiveOutsideProjectRoots() throws Exception {
		Path project = Files.createDirectory(temp.resolve("project"));
		Path external = Files.write(temp.resolve("external.wav"), new byte[]{1});

		assertSameAudioFile(external, AudioPathPolicy.resolveImport(external.toString()));
		assertThrows(IOException.class, () -> AudioPathPolicy.resolveEmbedded(external.toString(), project));
	}

	@Test
	void embeddedAudioUsesOwningRootAndRequiresRegularContainedFile() throws Exception {
		Path project = Files.createDirectory(temp.resolve("project"));
		Path musicDir = Files.createDirectory(project.resolve("music"));
		Path audio = Files.write(musicDir.resolve("song.wav"), new byte[0]);

		assertSameAudioFile(audio, AudioPathPolicy.resolveEmbedded("music/song.wav", project));
		assertSameAudioFile(audio, AudioPathPolicy.resolveEmbedded(audio.toString(), project));
		assertThrows(IOException.class, () -> AudioPathPolicy.resolveEmbedded("../outside.wav", project));
		assertThrows(IOException.class, () -> AudioPathPolicy.resolveEmbedded("missing.wav", project));
		assertThrows(IOException.class, () -> AudioPathPolicy.resolveEmbedded("music", project));
	}

	@Test
	void embeddedAbsoluteRealPathReResolvesAgainstLexicalRoot() throws Exception {
		// StemMixer validate → prepare double-resolve: first pass returns toRealPath(),
		// second pass must still accept it when root is the pre-realpath lexical form
		// (/var vs /private/var on macOS, 8.3 vs long path on Windows).
		Path project = Files.createDirectory(temp.resolve("project"));
		Path audio = Files.write(project.resolve("song.wav"), new byte[]{1});
		Path realAudio = AudioPathPolicy.resolveEmbedded("song.wav", project);
		assertSameAudioFile(audio, AudioPathPolicy.resolveEmbedded(realAudio.toString(), project));
	}

	@Test
	void stemsMustBeRelativeAndContained() throws Exception {
		Path beatmapRoot = Files.createDirectory(temp.resolve("beatmap"));
		Path stem = Files.write(beatmapRoot.resolve("drums.wav"), new byte[]{1});

		assertSameAudioFile(stem, AudioPathPolicy.resolveStem("drums.wav", beatmapRoot));
		assertThrows(IOException.class, () -> AudioPathPolicy.resolveStem(stem.toString(), beatmapRoot));
		assertThrows(IOException.class, () -> AudioPathPolicy.resolveStem("../drums.wav", beatmapRoot));
		assertThrows(IOException.class, () -> AudioPathPolicy.resolveStem("sub/../../drums.wav", beatmapRoot));
	}

	@Test
	void rejectsUncSmbRemoteSchemesAndUnsafeFileUris() {
		String[] rejected = {
			"\\\\server\\share\\audio.wav",
			"//server/share/audio.wav",
			"smb://server/share/audio.wav",
			"https://example.com/audio.wav",
			"file://server/share/audio.wav",
			"file:///tmp/audio.wav?query=1",
			"file:///tmp/audio.wav#fragment",
			"file:relative.wav"
		};
		for (String value : rejected) {
			assertThrows(IOException.class, () -> AudioPathPolicy.resolveImport(value), value);
		}
	}

	@Test
	void escapingSymlinkIsRejectedWhenLinksAreSupported() throws Exception {
		Path project = Files.createDirectory(temp.resolve("project"));
		Path outside = Files.write(temp.resolve("outside.wav"), new byte[]{1});
		Path link = project.resolve("linked.wav");
		try {
			Files.createSymbolicLink(link, outside);
		} catch (UnsupportedOperationException | IOException | SecurityException ex) {
			assumeTrue(false, "symbolic links are unavailable: " + ex.getMessage());
			return;
		}

		assertThrows(IOException.class, () -> AudioPathPolicy.resolveEmbedded("linked.wav", project));
		assertThrows(IOException.class, () -> AudioPathPolicy.resolveStem("linked.wav", project));
		assertTrue(Files.isSymbolicLink(link));
	}

	@Test
	void unicodeAndSpacedNamesShareIdentityAcrossPlainPathAndFileUri() throws Exception {
		Path audio = Files.write(temp.resolve("演出 demo 音频.wav"), new byte[]{9, 8, 7});
		Path fromPlain = AudioPathPolicy.resolveImport(audio.toString());
		Path fromUri = AudioPathPolicy.resolveImport(audio.toUri().toString());

		assertTrue(AudioPathPolicy.sameFile(audio, fromPlain));
		assertTrue(AudioPathPolicy.sameFile(fromPlain, fromUri));
		assertTrue(AudioPathPolicy.sameFile(audio, fromUri));
	}

	@Test
	void sameFileIsFalseForDistinctRegularFiles() throws Exception {
		Path a = Files.write(temp.resolve("a.wav"), new byte[]{1});
		Path b = Files.write(temp.resolve("b.wav"), new byte[]{2});
		assertFalse(AudioPathPolicy.sameFile(a, b));
		assertFalse(AudioPathPolicy.sameFile(a, null));
		assertFalse(AudioPathPolicy.sameFile(null, b));
	}

	private static void assertSameAudioFile(Path expected, Path actual) throws IOException {
		if (AudioPathPolicy.sameFile(expected, actual) || Files.isSameFile(expected, actual)) {
			return;
		}
		String expectedReal;
		String actualReal;
		try {
			expectedReal = expected.toRealPath().toString();
		} catch (IOException ex) {
			expectedReal = "unresolvable:" + ex.getMessage();
		}
		try {
			actualReal = actual.toRealPath().toString();
		} catch (IOException ex) {
			actualReal = "unresolvable:" + ex.getMessage();
		}
		throw new AssertionError(
			"expected same file identity:\n  expected=" + expected + "\n  actual=" + actual
				+ "\n  expectedReal=" + expectedReal + "\n  actualReal=" + actualReal
		);
	}
}
