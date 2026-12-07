package com.beatblock.ui.presenter;

import com.beatblock.timeline.Clip;
import com.beatblock.timeline.EventType;
import com.beatblock.timeline.Timeline;
import com.beatblock.timeline.TimelineAnimationActionMode;
import com.beatblock.timeline.TimelineEvent;
import com.beatblock.timeline.Track;
import com.beatblock.timeline.command.CommandManager;
import com.beatblock.timeline.editing.AnimationEventFormInput;
import com.beatblock.timeline.editing.TimelineDocumentChangeNotifier;
import com.beatblock.timeline.editor.SelectionState;
import com.beatblock.ui.presenter.EventPropertiesPresenter.ApplyResult;
import com.beatblock.ui.presenter.EventPropertiesPresenter.BatchAnimationEditRequest;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AnimationEventPropertiesPresenterTest {

	private Timeline timeline;
	private Track animTrack;
	private Clip clip1;
	private Clip clip2;
	private TimelineEvent ev1;
	private TimelineEvent ev2;
	private CommandManager commands;
	private AtomicInteger edits;
	private TimelineDocumentChangeNotifier.Listener editListener;
	private AnimationEventPropertiesPresenter presenter;

	@BeforeEach
	void setUp() {
		timeline = Timeline.createDefault();
		animTrack = timeline.getTrack(Timeline.TRACK_ID_ANIMATION_BLOCK);
		clip1 = new Clip("c1", 1.0, 3.0);
		ev1 = new TimelineEvent("e1", 1.0, EventType.ANIMATION, Map.of(
			"animationId", "Pulse",
			"target", "stage-a",
			"energy", 1.0f
		));
		clip1.addEvent(ev1);
		animTrack.addClip(clip1);

		clip2 = new Clip("c2", 4.0, 6.0);
		ev2 = new TimelineEvent("e2", 4.0, EventType.ANIMATION, Map.of(
			"animationId", "Pulse",
			"target", "stage-a",
			"energy", 0.5f
		));
		clip2.addEvent(ev2);
		animTrack.addClip(clip2);

		commands = new CommandManager();
		edits = new AtomicInteger();
		editListener = edits::incrementAndGet;
		TimelineDocumentChangeNotifier.addListener(editListener);
		presenter = new AnimationEventPropertiesPresenter(
			id -> "stage-a".equals(id) || "stage-b".equals(id),
			id -> true,
			() -> List.of(new EventPropertiesOption("Pulse", "Pulse"), new EventPropertiesOption("Wave", "Wave")),
			() -> List.of(new EventPropertiesOption("stage-a", "Stage A"), new EventPropertiesOption("stage-b", "Stage B")),
			new EventPropertiesCommitter(null)
		);
	}

	@AfterEach
	void tearDown() {
		TimelineDocumentChangeNotifier.removeListener(editListener);
	}

	private static AnimationEventFormInput sampleInput(String animationId, String targetId) {
		return new AnimationEventFormInput(
			1.5, 2.0, 0.8f, 0.0f,
			TimelineAnimationActionMode.ANIMATE.name(),
			animationId, targetId,
			true, "UNIFIED", 0.0,
			false, "START", "COMPLETE", "UNIFORM",
			1, 0.05, 0.02,
			false, false, 0.0,
			false, 0.25, 0.5, 0.25,
			4.0, 24.0, 1.0, 1.0,
			"", "", false
		);
	}

	@Test
	void optionSuppliersReturnAllActionsAnimationsAndTargets() {
		assertEquals(TimelineAnimationActionMode.values().length, presenter.actionOptions().size());
		assertEquals(2, presenter.animationOptions().size());
		assertEquals(2, presenter.targetOptions().size());
	}

	@Test
	void applyAnimationEventValidatesAndUpdatesSingleEvent() {
		EventPropertiesRef ref = new EventPropertiesRef(animTrack, clip1, ev1);
		ApplyResult res = presenter.applyAnimationEvent(ref, timeline, commands, sampleInput("Wave", "stage-b"), null);
		assertInstanceOf(ApplyResult.Ok.class, res);
		assertEquals(1, edits.get());
		TimelineEvent updated = clip1.getEvents().getFirst();
		assertEquals("Wave", updated.getParameters().get("animationType"));
		assertEquals("stage-b", updated.getParameters().get("targetObject"));
	}

	@Test
	void applyAnimationEventRejectsNullCommandManagerOrRef() {
		AnimationEventFormInput input = sampleInput("Pulse", "stage-a");
		EventPropertiesRef ref = new EventPropertiesRef(animTrack, clip1, ev1);
		assertInstanceOf(ApplyResult.Err.class, presenter.applyAnimationEvent(ref, timeline, null, input, null));
		assertInstanceOf(ApplyResult.Err.class, presenter.applyAnimationEvent(null, timeline, commands, input, null));
	}

	@Test
	void applyBatchAnimationEditsUpdatesMultipleSelectedEventsAtomically() {
		SelectionState selection = new SelectionState();
		selection.selectEvent("e1");
		selection.selectEvent("e2");

		BatchAnimationEditRequest req = new BatchAnimationEditRequest(
			0.9f, "Wave", null, null, null, null, null
		);

		var outcome = presenter.applyBatchAnimationEdit(timeline, selection, commands, req);
		assertTrue(outcome.success(), outcome.errorMessage());
		assertEquals(2, outcome.updatedCount());
		assertEquals(1, commands.undoCount());
		assertEquals("Wave", clip1.getEvents().getFirst().getParameters().get("animationType"));
		assertEquals("Wave", clip2.getEvents().getFirst().getParameters().get("animationType"));
	}

	@Test
	void applyBatchAnimationEditsReturnsErrorWhenNoFieldSelected() {
		SelectionState selection = new SelectionState();
		selection.selectEvent("e1");
		BatchAnimationEditRequest emptyReq = new BatchAnimationEditRequest(
			null, null, null, null, null, null, null
		);
		var outcome = presenter.applyBatchAnimationEdit(timeline, selection, commands, emptyReq);
		assertFalse(outcome.success());
		assertEquals(0, outcome.updatedCount());
	}
}
