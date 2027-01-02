package com.beatblock.audio.analysis.structure;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class MusicStructureTest {

	@Test
	void nonFiniteDurationAndPhraseValuesNormalize() {
		MusicStructure structure = new MusicStructure(
			Double.NaN, List.of(0.5, Double.NaN, Double.POSITIVE_INFINITY, -1.0),
			null, null, null);
		assertEquals(0.0, structure.durationSeconds(), 1e-9);
		assertEquals(List.of(0.5), structure.beatTimes());

		MusicStructure.PhraseSpan phrase = new MusicStructure.PhraseSpan(
			Double.NaN, Double.POSITIVE_INFINITY, 0, Double.NaN);
		assertEquals(0.0, phrase.startSeconds(), 1e-9);
		assertEquals(0.0, phrase.endSeconds(), 1e-9);
		assertEquals(0.0, phrase.repetitionScore(), 1e-9);

		MusicStructure fallback = MusicStructure.fallback(Double.NaN);
		assertEquals(0.0, fallback.durationSeconds(), 1e-9);
		assertTrue(Double.isFinite(fallback.bars().get(0).endSeconds()));
		assertTrue(Double.isFinite(fallback.sections().get(0).getEndSeconds()));
	}
}
