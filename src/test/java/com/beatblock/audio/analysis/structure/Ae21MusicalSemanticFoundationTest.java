package com.beatblock.audio.analysis.structure;

import com.beatblock.audio.analysis.AudioFeatureTimeline;
import com.beatblock.audio.analysis.BeatGrid;
import com.beatblock.audio.analysis.BeatmapFeatureTimelineAdapter;
import com.beatblock.audio.analysis.DetectedBeat;
import com.beatblock.audio.analysis.EnergyFrame;
import com.beatblock.audio.analysis.FrequencyBands;
import com.beatblock.audio.analysis.WaveformExtractor;
import com.beatblock.audio.beatmap.AnchorType;
import com.beatblock.audio.beatmap.BeatEvent;
import com.beatblock.audio.beatmap.Beatmap;
import com.beatblock.audio.beatmap.BeatmapMeta;
import com.beatblock.audio.beatmap.BeatmapReader;
import com.beatblock.audio.beatmap.MusicSection;
import com.beatblock.audio.beatmap.SectionLabel;
import com.beatblock.automap.choreography.BeatmapStructureAdapter;
import com.beatblock.automap.choreography.ChoreographyPlan;
import com.beatblock.automap.choreography.MusicalStructureMapper;
import com.beatblock.automap.choreography.RepeatGroupBuilder;
import com.beatblock.automap.engine.RhythmClassifier;
import com.beatblock.automap.engine.RhythmEvent;
import com.beatblock.automap.engine.RhythmType;
import com.beatblock.automap.engine.SectionType;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * AE.2.1 Musical Semantic Foundation — BB-377…382 focused regressions.
 */
class Ae21MusicalSemanticFoundationTest {

	@Test
	void bb377CollectBeatTimesPrefersMusicalGridOverOnsets() {
		BeatGrid grid = new BeatGrid(120f, 2.0);
		List<DetectedBeat> onsets = List.of(
			new DetectedBeat(0.1, 0.9f),
			new DetectedBeat(0.2, 0.8f),
			new DetectedBeat(0.3, 0.7f),
			new DetectedBeat(0.4, 0.6f),
			new DetectedBeat(0.5, 0.9f),
			new DetectedBeat(0.6, 0.8f),
			new DetectedBeat(0.7, 0.7f),
			new DetectedBeat(0.8, 0.6f)
		);
		List<Double> times = MusicStructure.collectBeatTimes(grid, onsets, 2.0);
		assertEquals(grid.getBeatTimes(), times);
		assertEquals(5, times.size());
	}

	@Test
	void bb377BeatmapExportsMusicalBeatGridIndependentlyOfOnsets() throws Exception {
		String json = """
			{
			  "version": 1,
			  "meta": {
			    "source_file": "t.wav",
			    "duration_ms": 2000,
			    "bpm": 120,
			    "bpm_confidence": 0.9,
			    "time_signature": "4/4",
			    "sample_rate": 44100,
			    "generated_at": "t",
			    "analyzer_version": "1",
			    "beat_times_ms": [0, 500, 1000, 1500, 2000]
			  },
			  "beats": [
			    {"time_ms": 0, "band": "kick", "energy": 0.9, "anchor": "arrive",
			     "beat_index": 0, "bar_index": 0, "beat_in_bar": 0},
			    {"time_ms": 250, "band": "hihat", "energy": 0.5, "anchor": "depart",
			     "beat_index": 0, "bar_index": 0, "beat_in_bar": 0},
			    {"time_ms": 500, "band": "snare", "energy": 0.8, "anchor": "arrive",
			     "beat_index": 1, "bar_index": 0, "beat_in_bar": 1}
			  ],
			  "sections": [
			    {"start_ms": 0, "end_ms": 2000, "label": "verse", "energy_mean": 0.5}
			  ]
			}
			""";
		Beatmap beatmap = BeatmapReader.parse(json);
		assertTrue(beatmap.meta.hasMusicalBeatGrid());
		assertEquals(5, beatmap.meta.beatTimesMs().size());

		AudioFeatureTimeline timeline = BeatmapFeatureTimelineAdapter.fromBeatmap(beatmap);
		assertEquals(5, timeline.getBeatGrid().getBeatTimes().size());
		assertTrue(timeline.getBeatGrid().isFromDetectedBeats());
		assertEquals(3, timeline.getBeats().size());

		MusicStructure structure = BeatmapStructureAdapter.fromBeatmap(beatmap, timeline);
		assertEquals(List.of(0.0, 0.5, 1.0, 1.5, 2.0), structure.beatTimes());
	}

	@Test
	void bb377LegacyBeatmapFallsBackToBpmGridNotOnsetTimes() {
		Beatmap beatmap = new Beatmap(
			1,
			new BeatmapMeta("song.wav", 2000, 120, 0.9, "4/4", 44100, "t", "1", null, null, null),
			List.of(
				new BeatEvent(0, "kick", 0.9f, AnchorType.ARRIVE, 0, 0, 0),
				new BeatEvent(100, "hihat", 0.5f, AnchorType.DEPART, 0, 0, 0),
				new BeatEvent(200, "hihat", 0.5f, AnchorType.DEPART, 0, 0, 0),
				new BeatEvent(500, "snare", 0.8f, AnchorType.ARRIVE, 1, 0, 1)
			),
			List.of(new MusicSection(0, 2000, SectionLabel.VERSE, 0.5f)),
			null,
			null
		);
		MusicStructure structure = BeatmapStructureAdapter.fromBeatmap(beatmap);
		assertFalse(structure.beatTimes().contains(0.1));
		assertFalse(structure.beatTimes().contains(0.2));
		assertEquals(0.0, structure.beatTimes().getFirst(), 1e-9);
		assertEquals(0.5, structure.beatTimes().get(1), 1e-9);
	}

	@Test
	void bb378MultiBandKeepsLowAndHighAtSameMoment() {
		List<RhythmEvent> events = RhythmClassifier.classifyMulti(
			List.of(new DetectedBeat(1.0, 0.9f)),
			List.of(new FrequencyBands(1.0, 0.90f, 0.30f, 0.80f))
		);
		Set<RhythmType> types = new HashSet<>();
		for (RhythmEvent e : events) {
			types.add(e.getType());
		}
		assertTrue(types.contains(RhythmType.KICK));
		assertTrue(types.contains(RhythmType.HIHAT));
		assertFalse(types.contains(RhythmType.UNKNOWN));
	}

	@Test
	void bb378MissingBandsAreUnknownNotKick() {
		List<RhythmEvent> events = RhythmClassifier.classify(
			List.of(new DetectedBeat(1.0, 0.8f)),
			List.of()
		);
		assertEquals(1, events.size());
		assertEquals(RhythmType.UNKNOWN, events.getFirst().getType());
	}

	@Test
	void bb378NearZeroBandsAreUnknownNotKick() {
		List<RhythmEvent> events = RhythmClassifier.classify(
			List.of(new DetectedBeat(1.0, 0.8f)),
			List.of(new FrequencyBands(1.0, 0f, 0f, 0f))
		);
		assertEquals(RhythmType.UNKNOWN, events.getFirst().getType());
	}

	@Test
	void bb378BeatEventEqualityIncludesBand() {
		BeatEvent kick = new BeatEvent(1000, "kick", 0.8f, AnchorType.ARRIVE, 0, 0, 0);
		BeatEvent hat = new BeatEvent(1000, "hihat", 0.5f, AnchorType.DEPART, 0, 0, 0);
		assertNotEquals(kick, hat);
		assertEquals(2, Set.of(kick, hat).size());
	}

	@Test
	void bb379BestPriorMatchReturnsIndexAndScore() {
		List<StructureFeatureFrame> frames = List.of(
			frame(0, 0.2f, 0.8f, 0.1f, 0.1f),
			frame(1, 0.2f, 0.8f, 0.1f, 0.1f),
			frame(2, 0.8f, 0.1f, 0.1f, 0.8f),
			frame(3, 0.8f, 0.1f, 0.1f, 0.8f),
			frame(4, 0.2f, 0.8f, 0.1f, 0.1f),
			frame(5, 0.2f, 0.8f, 0.1f, 0.1f)
		);
		double[][] matrix = SelfSimilarityMatrix.compute(frames);
		SelfSimilarityMatrix.PriorMatch match = SelfSimilarityMatrix.bestPriorMatch(matrix, 4, 6);
		assertEquals(0, match.priorStartIndex());
		assertTrue(match.score() > 0.8);
	}

	@Test
	void bb379AbcAbGroupsByRealMatchNotFirstPhraseFallback() {
		// A B A C B — phrases 2→0 (A), 4→1 (B)
		List<ChoreographyPlan.MusicalPhrasePlan> phrases = List.of(
			new ChoreographyPlan.MusicalPhrasePlan(0, 2, 0, 0, 0.2, -1),
			new ChoreographyPlan.MusicalPhrasePlan(2, 4, 1, 0, 0.2, -1),
			new ChoreographyPlan.MusicalPhrasePlan(4, 6, 2, 1, 0.9, 0),
			new ChoreographyPlan.MusicalPhrasePlan(6, 8, 3, 1, 0.2, -1),
			new ChoreographyPlan.MusicalPhrasePlan(8, 10, 4, 0, 0.88, 1)
		);
		List<ChoreographyPlan.MusicalPhrasePlan> annotated = RepeatGroupBuilder.annotateRepeatAnchors(phrases);
		assertEquals(0, annotated.get(2).repeatAnchorPhraseIndex());
		assertEquals(1, annotated.get(4).repeatAnchorPhraseIndex());
		assertEquals(-1, annotated.get(3).repeatAnchorPhraseIndex());

		List<ChoreographyPlan.RepeatGroup> groups = RepeatGroupBuilder.buildFromAnnotated(annotated);
		assertEquals(2, groups.size());
	}

	@Test
	void bb379NoMatchDoesNotInventFirstPhraseAnchor() {
		List<ChoreographyPlan.MusicalPhrasePlan> phrases = List.of(
			new ChoreographyPlan.MusicalPhrasePlan(0, 2, 0, 0, 0.2, -1),
			new ChoreographyPlan.MusicalPhrasePlan(2, 4, 1, 1, 0.9, -1)
		);
		List<ChoreographyPlan.MusicalPhrasePlan> annotated = RepeatGroupBuilder.annotateRepeatAnchors(phrases);
		assertEquals(-1, annotated.get(1).repeatAnchorPhraseIndex());
	}

	@Test
	void bb380UnknownSectionNotMappedToVerse() {
		Beatmap beatmap = new Beatmap(
			1,
			new BeatmapMeta("song.wav", 8000, 120, 1.0, "4/4", 44100, "", "", null, null, null),
			List.of(),
			List.of(new MusicSection(0, 8000, SectionLabel.UNKNOWN, 0.9f)),
			null,
			null
		);
		MusicStructure structure = BeatmapStructureAdapter.fromBeatmap(beatmap);
		assertEquals(SectionType.UNKNOWN, structure.sections().getFirst().getType());
		assertEquals(0.0, structure.sections().getFirst().getConfidence(), 1e-9);
	}

	@Test
	void bb380QuietIntroDoesNotInheritEnergyAsConfidence() {
		Beatmap beatmap = new Beatmap(
			1,
			new BeatmapMeta("song.wav", 8000, 120, 1.0, "4/4", 44100, "", "", null, null, null),
			List.of(),
			List.of(new MusicSection(0, 8000, SectionLabel.INTRO, 0.15f)),
			null,
			null
		);
		MusicStructure structure = BeatmapStructureAdapter.fromBeatmap(beatmap);
		assertEquals(SectionType.INTRO, structure.sections().getFirst().getType());
		assertEquals(0.0, structure.sections().getFirst().getConfidence(), 1e-9);
	}

	@Test
	void bb381SparseEnergyDoesNotFillSilence() {
		List<EnergyFrame> frames = List.of(
			new EnergyFrame(2.0, 1.0f),
			new EnergyFrame(8.0, 1.0f)
		);
		assertEquals(0f, StructureFeatureExtractor.sampleEnergy(frames, 5.0), 1e-6f);
		assertEquals(1f, StructureFeatureExtractor.sampleEnergy(frames, 2.05), 1e-6f);
		assertEquals(0f, StructureFeatureExtractor.sampleEnergy(frames, 0.0), 1e-6f);
	}

	@Test
	void bb382HopClampedAndSampleBudgetHonored() {
		BeatGrid fast = new BeatGrid(240f, 600.0);
		AudioFeatureTimeline timeline = new AudioFeatureTimeline(
			600.0,
			List.of(),
			List.of(new EnergyFrame(0, 0.1f)),
			List.of(new FrequencyBands(0, 0.1f, 0.1f, 0.1f)),
			new WaveformExtractor.WaveformFrame[0],
			240f,
			fast
		);
		double hop = StructureFeatureExtractor.resolveHopSeconds(timeline);
		assertEquals(StructureFeatureExtractor.MIN_HOP_SECONDS, hop, 1e-9);

		List<Double> times = StructureFeatureExtractor.buildSampleTimes(600.0, hop, fast);
		assertTrue(times.size() <= StructureFeatureExtractor.MAX_STRUCTURE_SAMPLES);

		long start = System.nanoTime();
		List<StructureFeatureFrame> extracted = StructureFeatureExtractor.extract(timeline);
		long elapsedMs = (System.nanoTime() - start) / 1_000_000L;
		assertFalse(extracted.isEmpty());
		assertTrue(extracted.size() <= StructureFeatureExtractor.MAX_STRUCTURE_SAMPLES);
		// Soft sanity: extraction itself should stay interactive on synthetic sparse data.
		assertTrue(elapsedMs < 5_000, "extract took " + elapsedMs + "ms");
	}

	@Test
	void bb382NearestIndexUsesBinarySearchWindow() {
		double[] times = {0.0, 2.0, 8.0};
		assertEquals(1, StructureFeatureExtractor.nearestIndex(times, 2.1, 0.35));
		assertEquals(-1, StructureFeatureExtractor.nearestIndex(times, 5.0, 0.35));
	}

	@Test
	void phaseGMapperPropagatesMatchAnchorsIntoRepeatGroups() {
		List<MusicStructure.PhraseSpan> phrases = List.of(
			new MusicStructure.PhraseSpan(0, 4, 0, 0.2, -1),
			new MusicStructure.PhraseSpan(4, 8, 1, 0.2, -1),
			new MusicStructure.PhraseSpan(8, 12, 2, 0.85, 0)
		);
		MusicStructure structure = new MusicStructure(
			12,
			List.of(0.0, 0.5, 1.0),
			List.of(),
			phrases,
			List.of()
		);
		List<ChoreographyPlan.SectionPlan> sections = List.of(
			new ChoreographyPlan.SectionPlan(0, 12, SectionType.VERSE, "verse")
		);
		ChoreographyPlan.MusicalStructure musical = MusicalStructureMapper.fromAnalysis(structure, sections);
		assertEquals(0, musical.phrases().get(2).repeatAnchorPhraseIndex());
		assertFalse(musical.repeats().isEmpty());
		assertEquals(List.of(0.0, 0.5, 1.0), musical.beatTimes());
	}

	@Test
	void phaseGPerfSyntheticDurationsRecordable() {
		List<String> notes = new ArrayList<>();
		for (int minutes : List.of(1, 3, 5, 10)) {
			double duration = minutes * 60.0;
			BeatGrid grid = new BeatGrid(120f, duration);
			List<EnergyFrame> energy = List.of(
				new EnergyFrame(2.0, 0.9f),
				new EnergyFrame(duration - 2.0, 0.8f)
			);
			List<FrequencyBands> bands = List.of(
				new FrequencyBands(2.0, 0.8f, 0.2f, 0.1f),
				new FrequencyBands(duration - 2.0, 0.7f, 0.2f, 0.2f)
			);
			AudioFeatureTimeline timeline = new AudioFeatureTimeline(
				duration, List.of(), energy, bands,
				new WaveformExtractor.WaveformFrame[0], 120f, grid
			);
			Runtime rt = Runtime.getRuntime();
			rt.gc();
			long before = rt.totalMemory() - rt.freeMemory();
			long t0 = System.nanoTime();
			List<StructureFeatureFrame> frames = StructureFeatureExtractor.extract(timeline);
			double[][] matrix = frames.isEmpty()
				? new double[0][0]
				: SelfSimilarityMatrix.compute(frames);
			long elapsedMs = (System.nanoTime() - t0) / 1_000_000L;
			long after = rt.totalMemory() - rt.freeMemory();
			long deltaMiB = Math.max(0, (after - before) / (1024 * 1024));
			notes.add(minutes + "min samples=" + frames.size()
				+ " matrix=" + matrix.length + "x" + matrix.length
				+ " elapsedMs=" + elapsedMs
				+ " heapDeltaMiB~=" + deltaMiB);
			assertTrue(frames.size() <= StructureFeatureExtractor.MAX_STRUCTURE_SAMPLES);
		}
		assertEquals(4, notes.size());
		System.out.println("AE21_PERF " + String.join(" | ", notes));
	}

	private static StructureFeatureFrame frame(double time, float energy, float low, float mid, float high) {
		return new StructureFeatureFrame(time, energy, low, mid, high, 0.5f, 0.1f);
	}
}
