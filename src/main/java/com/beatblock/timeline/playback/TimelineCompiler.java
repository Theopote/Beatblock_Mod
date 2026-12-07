package com.beatblock.timeline.playback;

import com.beatblock.engine.BlockAnimationEngine;
import com.beatblock.engine.layer.BuildLayerManager;
import com.beatblock.timeline.ReferenceBeatResolver;
import com.beatblock.timeline.Timeline;
import com.beatblock.timeline.TimelineAnimationEvent;
import com.beatblock.timeline.generation.StepBurstEventFactory;
import org.jspecify.annotations.Nullable;

import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Compiles an editable {@link Timeline} into an immutable {@link CompiledTimelineSnapshot}
 * by orchestrating {@link StageEventCompiler}, {@link CameraTrackCompiler}, and {@link GlobalTrackCompiler}.
 */
public final class TimelineCompiler {

	/** Bumped when compile output semantics change (e.g. STEP freeze into BURST). */
	public static final int COMPILER_VERSION = 2;

	private static final TimelineCompileStats COMPILE_STATS = new TimelineCompileStats();

	record SkipSelection(
		Set<Integer> sourceIndexes,
		Set<String> eventIds,
		Map<Integer, TimelineSourceLocation> locationsByIndex
	) {
		static SkipSelection empty() {
			return new SkipSelection(Set.of(), Set.of(), Map.of());
		}
	}

	private TimelineCompiler() {}

	/** Returns the process-wide compile latency and preview cache hit-rate tracker. */
	public static TimelineCompileStats compileStats() {
		return COMPILE_STATS;
	}

	public static CompiledTimelineSnapshot compile(@Nullable Timeline document) {
		return compile(document, null, null);
	}

	public static CompiledTimelineSnapshot compile(
		@Nullable Timeline document,
		@Nullable BlockAnimationEngine engine
	) {
		return compile(document, engine, engine != null ? engine.getBuildLayerManager() : null);
	}

	/**
	 * Full compile with optional engine (stage/preset resolve) and layer manager (build layers).
	 * Always runs {@link TimelineValidator} and attaches the report to the snapshot.
	 * <p>
	 * Without an engine, unresolved {@code STEP} events may remain in the snapshot
	 * (inspection / static compile). Prefer {@link #compileForPlayback} for Preview / Play / Export.
	 */
	public static CompiledTimelineSnapshot compile(
		@Nullable Timeline document,
		@Nullable BlockAnimationEngine engine,
		@Nullable BuildLayerManager layerManager
	) {
		return compile(document, engine, layerManager, CompilePolicy.STRICT).snapshot();
	}

	/**
	 * Executable playback compile: freezes unresolved STEP when {@code engine} is present,
	 * then rejects any snapshot that still contains STEP.
	 * <p>
	 * Prefer a non-null engine for Preview / Play / Export so STEP can expand. Static
	 * {@link #compile(Timeline)} without engine remains for inspection only.
	 */
	public static CompiledTimelineSnapshot compileForPlayback(
		@Nullable Timeline document,
		@Nullable BlockAnimationEngine engine,
		@Nullable BuildLayerManager layerManager
	) {
		return compileForPlayback(document, engine, layerManager, CompilePolicy.STRICT).snapshot();
	}

	/**
	 * @see #compileForPlayback(Timeline, BlockAnimationEngine, BuildLayerManager)
	 */
	public static CompileResult compileForPlayback(
		@Nullable Timeline document,
		@Nullable BlockAnimationEngine engine,
		@Nullable BuildLayerManager layerManager,
		CompilePolicy policy
	) {
		CompileResult result = compile(document, engine, layerManager, policy);
		requireNoUnresolvedStep(result.snapshot());
		return result;
	}

	/**
	 * Rejects a snapshot that still contains unresolved STEP (must not be loaded for playback).
	 */
	public static void requireNoUnresolvedStep(@Nullable CompiledTimelineSnapshot snapshot) {
		if (snapshot == null) {
			return;
		}
		for (TimelineAnimationEvent event : snapshot.stageEvents()) {
			if (event != null && StepBurstEventFactory.isStepDispatch(event)) {
				throw new IllegalStateException(
					"Unresolved STEP in compiled program (eventId=" + event.getEventId()
						+ "); use TimelineCompiler.compileForPlayback with stage context");
			}
		}
	}

	public static CompileResult compile(
		@Nullable Timeline document,
		@Nullable BlockAnimationEngine engine,
		@Nullable BuildLayerManager layerManager,
		CompilePolicy policy
	) {
		if (policy == null) {
			throw new IllegalArgumentException("policy must not be null");
		}
		if (document == null) {
			return new CompileResult(
				CompiledTimelineSnapshot.empty(),
				TimelineValidator.validate(null, engine, layerManager),
				List.of()
			);
		}

		long startNanos = System.nanoTime();
		TimelineValidationReport report = TimelineValidator.validate(document, engine, layerManager);
		if (report.hasFatalErrors() || (policy == CompilePolicy.STRICT && report.hasErrors())) {
			throw new TimelineCompilationException(report);
		}

		SkipSelection skipSelection = degradableEvents(report, policy);
		StageEventCompiler.StageSelectionResult selected =
			StageEventCompiler.selectAndCopyStageEvents(document, skipSelection);

		double bpm = document.getBpm() > 0 ? document.getBpm() : 120.0;
		double duration = Math.max(0, document.getDurationSeconds());
		double[] referenceBeats = ReferenceBeatResolver.resolveBeatTimesSeconds(document);
		CompiledCameraTrack cameraTrack =
			CameraTrackCompiler.compile(document.getTrack(Timeline.TRACK_ID_CAMERA), skipSelection.eventIds());
		List<TimelineAnimationEvent> events = StageEventCompiler.expandUnresolvedStepEvents(
			selected.events(), engine, cameraTrack, bpm, referenceBeats
		);

		List<CompiledBuildLayer> buildLayers = StageEventCompiler.compileBuildLayers(layerManager);
		CompiledTimelineSnapshot snapshot = new CompiledTimelineSnapshot(
			events,
			StageEventCompiler.compileStageEvents(events, engine, layerManager, buildLayers, policy),
			cameraTrack,
			buildLayers,
			GlobalTrackCompiler.compileMarkers(document),
			GlobalTrackCompiler.compileGlobalEvents(document),
			GlobalTrackCompiler.compileAudio(document),
			referenceBeats,
			bpm,
			duration,
			shouldRestoreWorldMutations(document),
			document.getDocumentGeneration(),
			report
		);
		String sourceFingerprint = CompiledProgramFingerprint.compute(snapshot);
		CompileDependencyStamp stamp = CompileDependencyStamp.capture(
			document, engine, layerManager, COMPILER_VERSION);
		snapshot.attachMetadata(new CompiledProgramMetadata(
			COMPILER_VERSION,
			stamp.projectId(),
			document.getDocumentGeneration(),
			sourceFingerprint,
			presetCatalogFingerprint(engine),
			stamp
		));
		COMPILE_STATS.recordCompile(
			System.nanoTime() - startNanos,
			document.getDocumentGeneration(),
			events.size()
		);
		return new CompileResult(snapshot, report, selected.skippedEventIds(), selected.skippedLocations());
	}

	private static String presetCatalogFingerprint(@Nullable BlockAnimationEngine engine) {
		if (engine == null) return "";
		String ids = String.join("\n", engine.getAnimationLibrary().getAll().keySet().stream().sorted().toList());
		try {
			byte[] bytes = java.security.MessageDigest.getInstance("SHA-256")
				.digest(ids.getBytes(java.nio.charset.StandardCharsets.UTF_8));
			return java.util.HexFormat.of().formatHex(bytes);
		} catch (java.security.NoSuchAlgorithmException impossible) {
			throw new IllegalStateException(impossible);
		}
	}

	private static SkipSelection degradableEvents(TimelineValidationReport report, CompilePolicy policy) {
		if (policy != CompilePolicy.SKIP_INVALID_EVENTS) return SkipSelection.empty();
		Set<Integer> sourceIndexes = new HashSet<>();
		Set<String> eventIds = new HashSet<>();
		Map<Integer, TimelineSourceLocation> locationsByIndex = new LinkedHashMap<>();
		for (TimelineDiagnostic diagnostic : report.problems()) {
			String rule = diagnostic.ruleId();
			if (!isDegradableRule(rule)) continue;
			TimelineSourceLocation location = diagnostic.sourceLocation();
			if (location != null && Timeline.isAnimationEventsTrackId(location.trackId())) {
				sourceIndexes.add(location.sourceIndex());
				locationsByIndex.putIfAbsent(location.sourceIndex(), location);
			}
			if (diagnostic.eventId() != null) eventIds.add(diagnostic.eventId());
		}
		return new SkipSelection(sourceIndexes, eventIds, locationsByIndex);
	}

	private static boolean isDegradableRule(String rule) {
		return TimelineValidator.RULE_UNBOUND_TARGET.equals(rule)
			|| TimelineValidator.RULE_MISSING_STAGE_OBJECT.equals(rule)
			|| TimelineValidator.RULE_MISSING_ANIMATION_PRESET.equals(rule)
			|| TimelineValidator.RULE_MISSING_BUILD_LAYER.equals(rule)
			|| TimelineValidator.RULE_NON_POSITIVE_EVENT_DURATION.equals(rule)
			|| TimelineValidator.RULE_MISSING_CAMERA_SUBJECT.equals(rule)
			|| TimelineValidator.RULE_MISSING_CAMERA_LOOK_AT.equals(rule)
			|| TimelineValidator.RULE_MISSING_CAMERA_BUILD_LAYER.equals(rule)
			|| TimelineValidator.RULE_INVALID_CAMERA_FRAMING.equals(rule)
			|| TimelineValidator.RULE_UNSUPPORTED_CAMERA_TRANSITION.equals(rule);
	}

	private static boolean shouldRestoreWorldMutations(Timeline timeline) {
		Object raw = timeline.getMetadata("timelineActionRollbackMode");
		if (raw == null) {
			return true;
		}
		String mode = String.valueOf(raw).trim().toLowerCase(java.util.Locale.ROOT);
		return !"persistent".equals(mode) && !"performance".equals(mode);
	}
}
