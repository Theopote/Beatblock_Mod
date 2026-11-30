package com.beatblock.audio;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

class AudioPathPolicyTest {

	@TempDir
	Path temp;

	@Test
	void plainPathsAndFileUrisResolveToRealLocalFiles() throws Exception {
		Path audio = Files.write(temp.resolve("audio file.wav"), new byte[]{1, 2, 3});

		assertEquals(audio, AudioPathPolicy.resolveImport(audio.toString()));
		assertEquals(audio, AudioPathPolicy.parseLocalPath(audio.toUri().toString()));
		assertEquals(audio, AudioPathPolicy.resolveImport(audio.toUri().toString()));
	}

	@Test
	void explicitImportsMayLiveOutsideProjectRoots() throws Exception {
		Path project = Files.createDirectory(temp.resolve("project"));
		Path external = Files.write(temp.resolve("external.wav"), new byte[]{1});

		assertEquals(external, AudioPathPolicy.resolveImport(external.toString()));
		assertThrows(IOException.class, () -> AudioPathPolicy.resolveEmbedded(external.toString(), project));
	}

	@Test
	void embeddedAudioUsesOwningRootAndRequiresRegularContainedFile() throws Exception {
		Path project = Files.createDirectory(temp.resolve("project"));
		Path musicDir = Files.createDirectory(project.resolve("music"));
		Path audio = Files.write(musicDir.resolve("song.wav"), new byte[0]);

		assertEquals(audio, AudioPathPolicy.resolveEmbedded("music/song.wav", project));
		assertEquals(audio, AudioPathPolicy.resolveEmbedded(audio.toString(), project));
		assertThrows(IOException.class, () -> AudioPathPolicy.resolveEmbedded("../outside.wav", project));
		assertThrows(IOException.class, () -> AudioPathPolicy.resolveEmbedded("missing.wav", project));
		assertThrows(IOException.class, () -> AudioPathPolicy.resolveEmbedded("music", project));
	}

	@Test
	void stemsMustBeRelativeAndContained() throws Exception {
		Path beatmapRoot = Files.createDirectory(temp.resolve("beatmap"));
		Path stem = Files.write(beatmapRoot.resolve("drums.wav"), new byte[]{1});

		assertEquals(stem, AudioPathPolicy.resolveStem("drums.wav", beatmapRoot));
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
}
