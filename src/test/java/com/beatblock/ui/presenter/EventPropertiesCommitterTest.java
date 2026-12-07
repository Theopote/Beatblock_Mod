package com.beatblock.ui.presenter;

import com.beatblock.timeline.Clip;
import com.beatblock.timeline.EventType;
import com.beatblock.timeline.Timeline;
import com.beatblock.timeline.TimelineEvent;
import com.beatblock.timeline.Track;
import com.beatblock.timeline.command.CommandManager;
import com.beatblock.timeline.editing.AnimationEventSnapshot;
import com.beatblock.timeline.editing.TimelineDocumentChangeNotifier;
import com.beatblock.ui.presenter.EventPropertiesPresenter.ApplyResult;
import org.junit.jupiter.api.Test;

import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;

class EventPropertiesCommitterTest {

	@Test
	void commitEventEditNotifiesCallbackAndExecutesCommand() {
		Timeline timeline = Timeline.createDefault();
		Track track = timeline.getTrack(Timeline.TRACK_ID_ANIMATION_BLOCK);
		Clip clip = new Clip("c1", 1.0, 3.0);
		TimelineEvent event = new TimelineEvent("e1", 1.0, EventType.ANIMATION, Map.of("animationId", "Pulse"));
		clip.addEvent(event);
		track.addClip(clip);

		CommandManager commands = new CommandManager();
		AtomicInteger notifications = new AtomicInteger();
		TimelineDocumentChangeNotifier.Listener listener = notifications::incrementAndGet;
		TimelineDocumentChangeNotifier.addListener(listener);
		EventPropertiesCommitter committer = new EventPropertiesCommitter(null);
		EventPropertiesRef ref = new EventPropertiesRef(track, clip, event);

		AnimationEventSnapshot before = AnimationEventSnapshot.capture(event, clip, timeline, clip.getId());
		AnimationEventSnapshot after = new AnimationEventSnapshot(
			1.5, Map.of("animationId", "Wave"), 1.5, 3.5
		);

		try {
			ApplyResult res = committer.commitEventEditResult(ref, timeline, commands, before, after);
			assertInstanceOf(ApplyResult.Ok.class, res);
			assertEquals(1, notifications.get(), "CommandManager commit notifies document listeners");
			assertEquals(1, commands.undoCount());
			assertEquals("Wave", event.getParameters().get("animationId"));
		} finally {
			TimelineDocumentChangeNotifier.removeListener(listener);
		}
	}

	@Test
	void commitRejectsNullReferencesWithoutNotifying() {
		Timeline timeline = Timeline.createDefault();
		CommandManager commands = new CommandManager();
		AtomicInteger notifications = new AtomicInteger();
		EventPropertiesCommitter committer = new EventPropertiesCommitter(notifications::incrementAndGet);

		assertInstanceOf(ApplyResult.Err.class,
			committer.commitEventEditResult(null, timeline, commands, null, null));
		assertInstanceOf(ApplyResult.Err.class,
			committer.commitClipEdit(null, timeline, commands, null, null));
		assertEquals(0, notifications.get());
	}

	@Test
	void nullCallbackIsSafeNoOp() {
		EventPropertiesCommitter committer = new EventPropertiesCommitter(null);
		committer.notifyDocumentEdited();
	}
}
