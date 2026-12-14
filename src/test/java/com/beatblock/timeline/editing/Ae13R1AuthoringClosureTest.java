package com.beatblock.timeline.editing;

import com.beatblock.timeline.Clip;
import com.beatblock.timeline.EventType;
import com.beatblock.timeline.Timeline;
import com.beatblock.timeline.TimelineAnimationActionMode;
import com.beatblock.timeline.TimelineAnimationEvent;
import com.beatblock.timeline.TimelineEvent;
import com.beatblock.timeline.TimelineOperations;
import com.beatblock.timeline.command.CommandManager;
import com.beatblock.timeline.command.UpdateAnimationEventCommand;
import com.beatblock.timeline.editor.HitResult;
import com.beatblock.timeline.editor.HitType;
import com.beatblock.timeline.editor.InteractionState;
import com.beatblock.timeline.editor.TimelineViewState;
import com.beatblock.timeline.impact.ImpactAnchorConfig;
import com.beatblock.timeline.impact.ImpactAnchorMode;
import com.beatblock.timeline.impact.ImpactAnchorTiming;
import com.beatblock.timeline.interaction.AnimationEventBarHitTest;
import com.beatblock.timeline.interaction.DragController;
import com.beatblock.timeline.interaction.ImpactMarkerDragHandler;
import com.beatblock.timeline.interaction.ImpactMarkerDragSession;
import com.beatblock.timeline.rendering.TimelineToolbarState;
import com.beatblock.timeline.rendering.TimelineTrackListState;
import com.beatblock.ui.presenter.EventPropertiesOption;
import com.beatblock.ui.presenter.EventPropertiesPresenter;
import com.beatblock.ui.presenter.EventPropertiesPresenter.ApplyResult;
import com.beatblock.ui.presenter.EventPropertiesRef;
import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * AE.1.3 R1 forced Presenter / Interaction / Command coverage (BB-351–356).
 */
class Ae13R1AuthoringClosureTest {

	@Test
	void bounceIntentNoneDoesNotRewriteHighPrecisionTimes() {
		Timeline timeline = Timeline.createDefault();
		Clip clip = TimelineOperations.addClip(timeline, Timeline.TRACK_ID_ANIMATION_BLOCK, 0.0, 10.0);
		Map<String, Object> params = ImpactAnchorConfig.withMusicalImpact(
			new HashMap<>(Map.of(
				"animationType", "RhythmDrop",
				"durationSeconds", 1.23456789,
				"targetObject", "stage-a",
				"energy", 0.75,
				"meteorHeight", 6.0
			)),
			"RhythmDrop",
			1.23456789,
			0.123456789
		);
		TimelineEvent event = TimelineOperations.addEvent(clip, 2.34567891, EventType.ANIMATION, params);
		CommandManager commands = new CommandManager();
		EventPropertiesPresenter presenter = presenter();

		AnimationEventFormInput input = formInput(
			2.35, 1.23, 0.75f, "RhythmDrop", "stage-a");
		var impact = new ImpactAnchorEventParamsEditor.FormInput(
			ImpactAnchorMode.MUSICAL_IMPACT.name(),
			"2.47",
			"0.12",
			"1.11",
			ImpactAnchorEventParamsEditor.EditIntent.NONE
		);
		var motion = new MotionQualityEventParamsEditor.FormInput(
			"6.00", "0.40", "2.50", "0.20", "PUNCH");

		ApplyResult result = presenter.applyAnimationEvent(
			new EventPropertiesRef(timeline.getTrack(Timeline.TRACK_ID_ANIMATION_BLOCK), clip, event),
			timeline,
			commands,
			input,
			null,
			impact,
			motion
		);
		assertInstanceOf(ApplyResult.Ok.class, result);
		assertEquals(2.34567891, event.getTimeSeconds(), 0.0);
		assertEquals(1.23456789, ((Number) event.getParameters().get("durationSeconds")).doubleValue(), 0.0);
		assertEquals(
			0.123456789,
			ImpactAnchorTiming.normalizedOffsetSeconds(event.getParameters(), 1.23456789),
			0.0);
		assertEquals(0.40, ((Number) event.getParameters().get("dropBounceAmount")).doubleValue(), 1e-9);
	}

	@Test
	void anticipationIntentWritesPayloadDurationMatchingStageEvents() {
		Timeline timeline = Timeline.createDefault();
		Clip clip = TimelineOperations.addClip(timeline, Timeline.TRACK_ID_ANIMATION_BLOCK, 0.0, 10.0);
		Map<String, Object> params = ImpactAnchorConfig.withMusicalImpact(
			new HashMap<>(Map.of(
				"animationType", "Pulse",
				"durationSeconds", 2.0,
				"targetObject", "stage-a",
				"energy", 1.0
			)),
			"Pulse",
			2.0,
			0.8
		);
		TimelineEvent event = TimelineOperations.addEvent(clip, 1.0, EventType.ANIMATION, params);
		CommandManager commands = new CommandManager();
		EventPropertiesPresenter presenter = presenter();

		double impact = 1.8;
		var impactInput = new ImpactAnchorEventParamsEditor.FormInput(
			ImpactAnchorMode.MUSICAL_IMPACT.name(),
			"1.80",
			"0.3",
			"1.20",
			ImpactAnchorEventParamsEditor.EditIntent.CHANGE_ANTICIPATION
		);
		ApplyResult result = presenter.applyAnimationEvent(
			new EventPropertiesRef(timeline.getTrack(Timeline.TRACK_ID_ANIMATION_BLOCK), clip, event),
			timeline,
			commands,
			formInput(1.0, 2.0, 1.0f, "Pulse", "stage-a"),
			null,
			impactInput,
			null
		);
		assertInstanceOf(ApplyResult.Ok.class, result);
		assertEquals(impact - 0.3, event.getTimeSeconds(), 1e-9);
		double duration = ((Number) event.getParameters().get("durationSeconds")).doubleValue();
		assertEquals(2.0 - (0.8 - 0.3), duration, 1e-9);

		timeline.markAnimationEventsDirty(Timeline.TRACK_ID_ANIMATION_BLOCK);
		TimelineAnimationEvent stage = timeline.getStageEvents().stream()
			.filter(e -> event.getId().equals(e.getEventId()))
			.findFirst()
			.orElseThrow();
		assertEquals(duration, stage.getDurationSeconds(), 1e-9);
		assertEquals(event.getTimeSeconds(), stage.getTimeSeconds(), 1e-9);
	}

	@Test
	void legacyToMusicalAppliesDefaultOffset() {
		Timeline timeline = Timeline.createDefault();
		Clip clip = TimelineOperations.addClip(timeline, Timeline.TRACK_ID_ANIMATION_BLOCK, 0.0, 10.0);
		Map<String, Object> params = new HashMap<>(Map.of(
			"animationType", "Pulse",
			"durationSeconds", 2.0,
			"targetObject", "stage-a",
			"energy", 1.0
		));
		ImpactAnchorConfig.withLegacyStart(params);
		TimelineEvent event = TimelineOperations.addEvent(clip, 1.0, EventType.ANIMATION, params);
		CommandManager commands = new CommandManager();

		ApplyResult result = presenter().applyAnimationEvent(
			new EventPropertiesRef(timeline.getTrack(Timeline.TRACK_ID_ANIMATION_BLOCK), clip, event),
			timeline,
			commands,
			formInput(1.0, 2.0, 1.0f, "Pulse", "stage-a"),
			null,
			new ImpactAnchorEventParamsEditor.FormInput(
				ImpactAnchorMode.MUSICAL_IMPACT.name(),
				"1.00",
				"0.00",
				"2.00",
				ImpactAnchorEventParamsEditor.EditIntent.CHANGE_ANCHOR_MODE
			),
			null
		);
		assertInstanceOf(ApplyResult.Ok.class, result);
		assertEquals(ImpactAnchorMode.MUSICAL_IMPACT, ImpactAnchorTiming.modeOf(event.getParameters()));
		assertEquals(1.0, ImpactAnchorTiming.normalizedOffsetSeconds(event.getParameters(), 2.0), 1e-9);
	}

	@Test
	void markerDragPreviewDoesNotMutateDocumentUntilCommit() {
		Timeline timeline = Timeline.createDefault();
		Clip clip = TimelineOperations.addClip(timeline, Timeline.TRACK_ID_ANIMATION_BLOCK, 0.0, 10.0);
		Map<String, Object> params = ImpactAnchorConfig.withMusicalImpact(
			new HashMap<>(Map.of(
				"animationType", "Pulse",
				"durationSeconds", 2.0,
				"targetObject", "obj",
				"energy", 1.0
			)),
			"Pulse",
			2.0,
			0.5
		);
		TimelineEvent event = TimelineOperations.addEvent(clip, 1.0, EventType.ANIMATION, params);
		double originalOffset = ImpactAnchorTiming.normalizedOffsetSeconds(event.getParameters(), 2.0);

		InteractionState interaction = new InteractionState();
		TimelineViewState view = new TimelineViewState();
		view.setZoom(100f);
		TimelineToolbarState toolbar = new TimelineToolbarState();
		toolbar.setSnapToGrid(false);
		toolbar.setSnapToBeat(false);
		toolbar.setMagnetSnap(false);

		HitResult hit = HitResult.impactMarker(
			Timeline.TRACK_ID_ANIMATION_BLOCK, clip.getId(), event.getId(), 1.5);
		ImpactMarkerDragSession session = ImpactMarkerDragHandler.tryBeginFromHit(
			timeline, hit, interaction, new TimelineTrackListState(), 150f, 10f);
		assertNotNull(session);

		var layout = new com.beatblock.timeline.rendering.TimelineLayout();
		layout.contentLeft = 0f;
		ImpactMarkerDragHandler.applyDuringDrag(
			timeline, session, view, layout, toolbar, interaction, 180f);

		assertEquals(
			originalOffset,
			ImpactAnchorTiming.normalizedOffsetSeconds(event.getParameters(), 2.0),
			0.0);
		assertTrue(interaction.isImpactMarkerPreviewActive());
		// mx=180, zoom=100 → time 1.80; marker preview must move from 1.5
		assertEquals(1.80, session.previewImpactSeconds(), 1e-3);
	}

	@Test
	void executeHonorsWasAppliedForNoOp() {
		Timeline timeline = Timeline.createDefault();
		Clip clip = TimelineOperations.addClip(timeline, Timeline.TRACK_ID_ANIMATION_BLOCK, 0.0, 5.0);
		TimelineEvent event = TimelineOperations.addEvent(
			clip, 1.0, EventType.ANIMATION, Map.of("animationType", "Pulse", "durationSeconds", 1.0));
		AnimationEventSnapshot snap = AnimationEventSnapshot.capture(event, clip);
		CommandManager commands = new CommandManager();
		boolean applied = TimelineEventEditActions.execute(
			timeline, commands,
			Timeline.TRACK_ID_ANIMATION_BLOCK, clip.getId(), event.getId(),
			snap, snap);
		assertFalse(applied);
		assertFalse(commands.canUndo());
	}

	@Test
	void zeroAnticipationPrefersMarkerOverLeftTrim() {
		Timeline timeline = Timeline.createDefault();
		Clip clip = TimelineOperations.addClip(timeline, Timeline.TRACK_ID_ANIMATION_BLOCK, 0.0, 10.0);
		Map<String, Object> params = ImpactAnchorConfig.withMusicalImpact(
			new HashMap<>(Map.of(
				"animationType", "Pulse",
				"durationSeconds", 0.2,
				"targetObject", "obj",
				"energy", 1.0
			)),
			"Pulse",
			0.2,
			0.0
		);
		TimelineEvent event = TimelineOperations.addEvent(clip, 1.0, EventType.ANIMATION, params);
		TimelineViewState view = new TimelineViewState();
		view.setZoom(100f);
		float x0 = view.timeToScreen(1.0);
		HitResult hit = AnimationEventBarHitTest.hit(
			timeline, Timeline.TRACK_ID_ANIMATION_BLOCK, x0, view);
		// BB-359: Zero Anticipation — Impact on left edge stays reachable as marker.
		assertEquals(HitType.IMPACT_MARKER, hit.getHitType());
		assertEquals(event.getId(), hit.getEventId());
	}

	@Test
	void midOffsetLeftEdgeStillHitsTrim() {
		Timeline timeline = Timeline.createDefault();
		Clip clip = TimelineOperations.addClip(timeline, Timeline.TRACK_ID_ANIMATION_BLOCK, 0.0, 10.0);
		Map<String, Object> params = ImpactAnchorConfig.withMusicalImpact(
			new HashMap<>(Map.of(
				"animationType", "Pulse",
				"durationSeconds", 1.0,
				"targetObject", "obj",
				"energy", 1.0
			)),
			"Pulse",
			1.0,
			0.5
		);
		TimelineEvent event = TimelineOperations.addEvent(clip, 1.0, EventType.ANIMATION, params);
		TimelineViewState view = new TimelineViewState();
		view.setZoom(100f);
		float x0 = view.timeToScreen(1.0);
		HitResult hit = AnimationEventBarHitTest.hit(
			timeline, Timeline.TRACK_ID_ANIMATION_BLOCK, x0, view);
		assertEquals(HitType.ANIMATION_TRIM_LEFT, hit.getHitType());
		assertEquals(event.getId(), hit.getEventId());
	}

	@Test
	void leftTrimKeepsImpactAndEnd() {
		Map<String, Object> base = ImpactAnchorConfig.withMusicalImpact(
			new HashMap<>(), "RhythmDrop", 2.0, 0.8);
		double start = 1.0;
		double impact = 1.8;
		double end = 3.0;
		var result = MusicalAnimationBarTrim.trimLeft(base, "RhythmDrop", start, 2.0, 1.5);
		assertInstanceOf(MusicalAnimationBarTrim.Result.Ok.class, result);
		var ok = (MusicalAnimationBarTrim.Result.Ok) result;
		assertEquals(1.5, ok.timeSeconds(), 1e-9);
		assertEquals(end, ok.timeSeconds() + ok.durationSeconds(), 1e-9);
		assertEquals(
			impact,
			ok.timeSeconds() + ImpactAnchorTiming.normalizedOffsetSeconds(ok.parameters(), ok.durationSeconds()),
			1e-9);
	}

	@Test
	void rightTrimRejectsTrueZeroRelease() {
		Map<String, Object> base = ImpactAnchorConfig.withMusicalImpact(
			new HashMap<>(), "Pulse", 1.0, 0.5);
		var result = MusicalAnimationBarTrim.trimRight(base, "Pulse", 0.0, 1.0, 0.5);
		assertInstanceOf(MusicalAnimationBarTrim.Result.Err.class, result);
	}

	@Test
	void musicalSnapRefuseClearsGuides() {
		Timeline timeline = Timeline.createDefault();
		timeline.setMetadata("bpm", 60.0);
		Clip clip = TimelineOperations.addClip(timeline, Timeline.TRACK_ID_ANIMATION_AUTO, 0.0, 10.0);
		Map<String, Object> params = ImpactAnchorConfig.withMusicalImpact(
			new HashMap<>(Map.of(
				"animationType", "RhythmDrop",
				"durationSeconds", 1.0,
				"targetObject", "obj",
				"energy", 1.0
			)),
			"RhythmDrop",
			1.0,
			0.8
		);
		TimelineEvent event = TimelineOperations.addEvent(clip, 0.05, EventType.ANIMATION, params);
		TimelineToolbarState toolbar = new TimelineToolbarState();
		toolbar.setSnapToGrid(false);
		toolbar.setSnapToBeat(true);
		toolbar.setMagnetSnap(false);
		InteractionState interaction = new InteractionState();
		interaction.setAlignmentGuideTimes(new double[] { 0.0 });

		DragController.dragEvent(
			timeline,
			Timeline.TRACK_ID_ANIMATION_AUTO,
			clip.getId(),
			event.getId(),
			0.05,
			toolbar,
			new TimelineViewState(),
			interaction
		);
		assertEquals(0, interaction.getAlignmentGuideTimes().length);
	}

	@Test
	void motionRejectsNonFiniteHeight() {
		Map<String, Object> params = ImpactAnchorConfig.withMusicalImpact(
			new HashMap<>(Map.of("animationType", "RhythmDrop", "durationSeconds", 1.0)),
			"RhythmDrop",
			1.0,
			0.4
		);
		var result = MotionQualityEventParamsEditor.merge(
			params,
			"RhythmDrop",
			new MotionQualityEventParamsEditor.FormInput("NaN", "0.2", "2.0", "0.1", "PUNCH")
		);
		assertInstanceOf(MotionQualityEventParamsEditor.MergeResult.Err.class, result);
	}

	@Test
	void updateAnimationEventCommandUndoRestoresImpactFields() {
		Timeline timeline = Timeline.createDefault();
		Clip clip = TimelineOperations.addClip(timeline, Timeline.TRACK_ID_ANIMATION_BLOCK, 0.0, 10.0);
		Map<String, Object> beforeParams = ImpactAnchorConfig.withMusicalImpact(
			new HashMap<>(Map.of(
				"animationType", "Pulse",
				"durationSeconds", 1.0,
				"targetObject", "obj",
				"energy", 1.0
			)),
			"Pulse",
			1.0,
			0.4
		);
		TimelineEvent event = TimelineOperations.addEvent(clip, 1.0, EventType.ANIMATION, beforeParams);
		AnimationEventSnapshot before = AnimationEventSnapshot.capture(event, clip);
		Map<String, Object> afterParams = new HashMap<>(beforeParams);
		ImpactAnchorTiming.writeInto(afterParams, "Pulse", 1.0, ImpactAnchorMode.MUSICAL_IMPACT, 0.6);
		afterParams.put("durationSeconds", 1.0);
		AnimationEventSnapshot after = new AnimationEventSnapshot(
			1.0, afterParams, clip.getStartTimeSeconds(), clip.getEndTimeSeconds());

		CommandManager commands = new CommandManager();
		assertTrue(commands.execute(new UpdateAnimationEventCommand(
			timeline, Timeline.TRACK_ID_ANIMATION_BLOCK, clip.getId(), event.getId(), before, after)));
		assertEquals(0.6, ImpactAnchorTiming.normalizedOffsetSeconds(event.getParameters(), 1.0), 1e-9);
		commands.undo();
		assertEquals(0.4, ImpactAnchorTiming.normalizedOffsetSeconds(event.getParameters(), 1.0), 1e-9);
	}

	private static EventPropertiesPresenter presenter() {
		return new EventPropertiesPresenter(
			id -> true,
			id -> true,
			() -> List.of(new EventPropertiesOption("Pulse", "Pulse"), new EventPropertiesOption("RhythmDrop", "RhythmDrop")),
			() -> List.of(new EventPropertiesOption("stage-a", "Stage A")),
			() -> null
		);
	}

	private static AnimationEventFormInput formInput(
		double time,
		double duration,
		float energy,
		String animationId,
		String target
	) {
		return new AnimationEventFormInput(
			time, duration, energy, 0.0f,
			TimelineAnimationActionMode.ANIMATE.name(),
			animationId, target,
			true, "UNIFIED", 0.0,
			false, "START", "COMPLETE", "UNIFORM",
			1, 0.05, 0.02,
			false, false, 0.0,
			false, 0.25, 0.5, 0.25,
			4.0, 24.0, 1.0, 1.0,
			"", "", false
		);
	}
}
