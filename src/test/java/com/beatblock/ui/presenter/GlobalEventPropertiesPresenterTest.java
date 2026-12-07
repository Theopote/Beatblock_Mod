package com.beatblock.ui.presenter;

import com.beatblock.automap.vfx.GlobalEffectKind;
import com.beatblock.timeline.Clip;
import com.beatblock.timeline.EventType;
import com.beatblock.timeline.GlobalEventType;
import com.beatblock.timeline.Timeline;
import com.beatblock.timeline.TimelineEvent;
import com.beatblock.timeline.Track;
import com.beatblock.timeline.command.CommandManager;
import com.beatblock.timeline.editing.TimelineDocumentChangeNotifier;
import com.beatblock.timeline.playback.GlobalEventPayload;
import com.beatblock.ui.presenter.EventPropertiesPresenter.ApplyResult;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

class GlobalEventPropertiesPresenterTest {

	private Timeline timeline;
	private Track globalTrack;
	private Clip clip;
	private TimelineEvent globalEvent;
	private EventPropertiesRef ref;
	private CommandManager commands;
	private AtomicInteger edits;
	private TimelineDocumentChangeNotifier.Listener editListener;
	private GlobalEventPropertiesPresenter presenter;

	@BeforeEach
	void setUp() {
		timeline = Timeline.createDefault();
		globalTrack = timeline.getTrack(Timeline.TRACK_ID_GLOBAL);
		clip = new Clip("gc1", 2.0, 4.0);
		globalEvent = new TimelineEvent("ge1", 2.0, EventType.GLOBAL, Map.of(
			"globalType", "SCREEN_TINT",
			"name", "WarmGlow"
		));
		clip.addEvent(globalEvent);
		globalTrack.addClip(clip);
		ref = new EventPropertiesRef(globalTrack, clip, globalEvent);
		commands = new CommandManager();
		edits = new AtomicInteger();
		editListener = edits::incrementAndGet;
		TimelineDocumentChangeNotifier.addListener(editListener);
		presenter = new GlobalEventPropertiesPresenter(new EventPropertiesCommitter(null));
	}

	@AfterEach
	void tearDown() {
		TimelineDocumentChangeNotifier.removeListener(editListener);
	}

	@Test
	void buildGlobalFormSnapshotHandlesNullAndNonGlobalRefs() {
		var empty = presenter.buildGlobalFormSnapshot(null);
		assertEquals("", empty.time());
		assertEquals("", empty.name());

		var snapshot = presenter.buildGlobalFormSnapshot(ref);
		assertFalse(snapshot.time().isBlank());
		assertEquals("WarmGlow", snapshot.name());
	}

	@Test
	void applyGlobalPayloadEventUpdatesPayloadAndCommitsUndo() {
		GlobalEventPayload payload = GlobalEffectKind.SCREEN_FLASH.defaultPayload("DropFlash");
		ApplyResult res = presenter.applyGlobalPayloadEvent(ref, timeline, commands, 2.5, payload);
		assertInstanceOf(ApplyResult.Ok.class, res);
		assertEquals(1, edits.get());
		assertEquals(1, commands.undoCount());
		assertEquals("DropFlash", clip.getEvents().getFirst().getParameters().get("name"));

		commands.undo();
		assertEquals("WarmGlow", clip.getEvents().getFirst().getParameters().get("name"));
	}

	@Test
	void applyGlobalPayloadEventRejectsMissingDependencies() {
		GlobalEventPayload payload = GlobalEffectKind.SCREEN_TINT.defaultPayload("Tint");
		assertInstanceOf(ApplyResult.Err.class,
			presenter.applyGlobalPayloadEvent(ref, timeline, null, 2.0, payload));
		assertInstanceOf(ApplyResult.Err.class,
			presenter.applyGlobalPayloadEvent(null, timeline, commands, 2.0, payload));
		assertInstanceOf(ApplyResult.Err.class,
			presenter.applyGlobalPayloadEvent(ref, timeline, commands, 2.0, null));
		assertEquals(0, edits.get());
	}

	@Test
	void applyGlobalEventUpdatesLegacyGlobalTypeAndName() {
		ApplyResult res = presenter.applyGlobalEvent(ref, timeline, commands, 3.0, GlobalEventType.SPECIAL, "CueA");
		assertInstanceOf(ApplyResult.Ok.class, res);
		assertEquals(1, edits.get());
		assertTrue(commands.canUndo());
		assertEquals("CueA", clip.getEvents().getFirst().getParameters().get("name"));
		assertEquals("SPECIAL", clip.getEvents().getFirst().getParameters().get("type"));
	}
}
