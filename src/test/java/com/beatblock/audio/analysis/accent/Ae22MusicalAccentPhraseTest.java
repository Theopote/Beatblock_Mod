package com.beatblock.audio.analysis.accent;

import com.beatblock.audio.analysis.AudioFeatureTimeline;
import com.beatblock.audio.analysis.BeatGrid;
import com.beatblock.audio.analysis.DetectedBeat;
import com.beatblock.audio.analysis.EnergyFrame;
import com.beatblock.audio.analysis.structure.BarGridBuilder;
import com.beatblock.audio.analysis.structure.MusicStructure;
import com.beatblock.automap.choreography.ChoreographyPlan;
import com.beatblock.automap.choreography.MusicalStructureMapper;
import com.beatblock.automap.engine.SectionType;
import com.beatblock.automap.engine.StructuralSection;
import com.beatblock.test.WithBeatBlockContext;
import com.beatblock.testutil.MinecraftTestBootstrap;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * AE.2.2: accent labels, phrase development, call/response, determinism.
 */
@WithBeatBlockContext
class Ae22MusicalAccentPhraseTest {

	@BeforeAll
	static void bootstrap() {
		MinecraftTestBootstrap.ensureInitialized();
	}

	@Test
	void downbeatsAndPhraseBoundsAreTagged() {
		MusicStructure structure = sampleStructure();
		List<MusicalAccentEvent> accents = MusicalAccentAnalyzer.analyze(structure, sampleTimeline());
		assertTrue(accents.stream().anyMatch(a -> a.has(MusicalAccentLabel.DOWNBEAT)));
		assertTrue(accents.stream().anyMatch(a -> a.has(MusicalAccentLabel.PHRASE_START)));
		assertTrue(accents.stream().anyMatch(a -> a.has(MusicalAccentLabel.PHRASE_END)));
		assertTrue(accents.stream().anyMatch(a -> a.has(MusicalAccentLabel.SECTION_START)));
		assertTrue(accents.stream().anyMatch(a ->
			a.has(MusicalAccentLabel.NORMAL_BEAT) && a.has(MusicalAccentLabel.DOWNBEAT)));
	}

	@Test
	void phraseDevelopmentDefaultsUnknownWithoutStrongEvidence() {
		MusicStructure.PhraseSpan phrase = new MusicStructure.PhraseSpan(0, 2, 0, 0.1, -1);
		PhraseDevelopment development = PhraseDevelopmentClassifier.classify(
			phrase, sampleStructure(), null, List.of());
		assertEquals(PhraseDevelopment.UNKNOWN, development);
	}

	@Test
	void restPhraseDetectedOnLowEnergy() {
		List<EnergyFrame> frames = new ArrayList<>();
		for (int i = 0; i < 20; i++) {
			frames.add(new EnergyFrame(i * 0.1, 0.05f));
		}
		AudioFeatureTimeline timeline = new AudioFeatureTimeline(
			4.0, List.of(), frames, List.of(),
			new com.beatblock.audio.analysis.WaveformExtractor.WaveformFrame[0], 120f,
			BeatGrid.fromMusicalBeats(120f, 4.0, List.of(0.0, 0.5, 1.0, 1.5, 2.0, 2.5, 3.0, 3.5))
		);
		MusicStructure.PhraseSpan phrase = new MusicStructure.PhraseSpan(0, 2, 0, 0.0, -1);
		assertEquals(
			PhraseDevelopment.REST,
			PhraseDevelopmentClassifier.classify(phrase, sampleStructure(), timeline, List.of())
		);
	}

	@Test
	void callResponseFromAdjacentRepeatAnchor() {
		MusicStructure structure = new MusicStructure(
			8.0,
			List.of(0.0, 0.5, 1.0, 1.5, 2.0, 2.5, 3.0, 3.5, 4.0, 4.5, 5.0, 5.5, 6.0, 6.5, 7.0, 7.5),
			BarGridBuilder.build(BeatGrid.fromMusicalBeats(120f, 8.0, List.of(0.0, 2.0, 4.0, 6.0)), 8.0),
			List.of(
				new MusicStructure.PhraseSpan(0, 2, 0, 0.2, -1),
				new MusicStructure.PhraseSpan(2, 4, 1, 0.8, 0),
				new MusicStructure.PhraseSpan(4, 6, 2, 0.3, -1),
				new MusicStructure.PhraseSpan(6, 8, 3, 0.75, 2)
			),
			List.of(new StructuralSection(0, 8, SectionType.VERSE))
		);
		List<CallResponseCandidate> candidates = CallResponseInferrer.infer(structure);
		assertFalse(candidates.isEmpty());
		assertEquals(0, candidates.getFirst().callPhraseIndex());
		assertEquals(1, candidates.getFirst().responsePhraseIndex());
	}

	@Test
	void mapperAttachesAccentsAndIsDeterministic() {
		MusicStructure structure = sampleStructure();
		AudioFeatureTimeline timeline = sampleTimeline();
		ChoreographyPlan.MusicalStructure a =
			MusicalStructureMapper.fromAnalysis(structure, List.of(), timeline);
		ChoreographyPlan.MusicalStructure b =
			MusicalStructureMapper.fromAnalysis(structure, List.of(), timeline);
		assertFalse(a.accents().isEmpty());
		assertEquals(a.accents().size(), b.accents().size());
		assertEquals(a.phrases().size(), b.phrases().size());
		assertEquals(a.accents().getFirst().timeSeconds(), b.accents().getFirst().timeSeconds(), 1e-9);
		assertTrue(a.accentsNear(0.0, 0.1).stream().anyMatch(e -> e.has(MusicalAccentLabel.DOWNBEAT)
			|| e.has(MusicalAccentLabel.SECTION_START)
			|| e.has(MusicalAccentLabel.PHRASE_START)));
	}

	@Test
	void multiLabelAccentEventAllowed() {
		MusicalAccentEvent event = new MusicalAccentEvent(
			1.0,
			EnumSet.of(MusicalAccentLabel.DOWNBEAT, MusicalAccentLabel.ACCENT, MusicalAccentLabel.NORMAL_BEAT),
			0.9,
			"test",
			0.8
		);
		assertTrue(event.has(MusicalAccentLabel.DOWNBEAT));
		assertTrue(event.has(MusicalAccentLabel.ACCENT));
		assertEquals(3, event.labels().size());
	}

	private static MusicStructure sampleStructure() {
		List<Double> beats = List.of(0.0, 0.5, 1.0, 1.5, 2.0, 2.5, 3.0, 3.5, 4.0);
		BeatGrid grid = BeatGrid.fromMusicalBeats(120f, 4.0, beats);
		return new MusicStructure(
			4.0,
			beats,
			BarGridBuilder.build(grid, 4.0),
			List.of(
				new MusicStructure.PhraseSpan(0.0, 2.0, 0, 0.2, -1),
				new MusicStructure.PhraseSpan(2.0, 4.0, 1, 0.7, 0)
			),
			List.of(
				new StructuralSection(0.0, 2.0, SectionType.VERSE),
				new StructuralSection(2.0, 4.0, SectionType.CHORUS)
			)
		);
	}

	private static AudioFeatureTimeline sampleTimeline() {
		List<EnergyFrame> frames = new ArrayList<>();
		for (int i = 0; i < 40; i++) {
			double t = i * 0.1;
			float e = (i % 10 == 0) ? 0.9f : 0.3f;
			frames.add(new EnergyFrame(t, e));
		}
		List<DetectedBeat> detected = new ArrayList<>();
		for (double t : List.of(0.0, 0.5, 1.0, 1.5, 2.0, 2.5, 3.0, 3.5, 4.0)) {
			detected.add(new DetectedBeat(t, 0.5f));
		}
		return new AudioFeatureTimeline(
			4.0,
			detected,
			frames,
			List.of(),
			new com.beatblock.audio.analysis.WaveformExtractor.WaveformFrame[0],
			120f,
			BeatGrid.fromMusicalBeats(120f, 4.0, List.of(0.0, 0.5, 1.0, 1.5, 2.0, 2.5, 3.0, 3.5, 4.0))
		);
	}
}
