package com.beatblock.ui.presenter;

import com.beatblock.timeline.Clip;
import com.beatblock.timeline.EventType;
import com.beatblock.timeline.Timeline;
import com.beatblock.timeline.TimelineEditor;
import com.beatblock.timeline.TimelineEvent;
import com.beatblock.timeline.Track;
import com.beatblock.timeline.playback.PerformanceCheckController;
import com.beatblock.timeline.playback.TimelineDiagnostic;
import com.beatblock.timeline.playback.TimelineDiagnosticSeverity;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ValidatorJumpNavigationTest {

	private Timeline timeline;
	private TimelineEditor editor;
	private TimelineTransportPresenter transport;

	@BeforeEach
	void setUp() {
		PerformanceCheckController.clear();
		timeline = Timeline.createDefault();
		timeline.setDurationSeconds(60.0);
		editor = new TimelineEditor(timeline);
		transport = new TimelineTransportPresenter(
			() -> editor,
			() -> timeline,
			() -> null,
			() -> null,
			new TimelineTransportPresenter.TimelineDriveControl() {}
		);
	}

	@AfterEach
	void tearDown() {
		PerformanceCheckController.clear();
	}

	@Test
	void jumpToGlobalEventResolvesTimeSelectsTrackClipAndEvent() {
		Track globalTrack = timeline.getTrack(Timeline.TRACK_ID_GLOBAL);
		Clip clip = new Clip("gc-jump", 12.0, 16.0);
		TimelineEvent globalEv = new TimelineEvent("ge-jump", 14.5, EventType.GLOBAL, Map.of("name", "Flash"));
		clip.addEvent(globalEv);
		globalTrack.addClip(clip);

		TimelineDiagnostic diag = new TimelineDiagnostic(
			"invalid_global_payload",
			TimelineDiagnosticSeverity.WARNING,
			"Bad global payload",
			"ge-jump",
			Double.NaN,
			null
		);
		PerformanceCheckController.requestJumpTo(diag);
		assertTrue(PerformanceCheckController.hasPendingJump());

		transport.consumePerformanceCheckJump(editor);
		assertFalse(PerformanceCheckController.hasPendingJump());
		assertEquals(14.5, editor.getPlaybackSession().currentTimeSeconds(), 1e-6);
		assertTrue(editor.getSelectionState().isEventSelected("ge-jump"));
		assertTrue(editor.getSelectionState().getSelectedClips().contains("gc-jump"));
		assertTrue(editor.getSelectionState().getSelectedTracks().contains(Timeline.TRACK_ID_GLOBAL));
	}

	@Test
	void jumpWithTrackHintOnlySeeksAndSelectsTargetTrack() {
		TimelineDiagnostic diag = new TimelineDiagnostic(
			"camera_warning",
			TimelineDiagnosticSeverity.WARNING,
			"Camera clip warning",
			null,
			8.25,
			Timeline.TRACK_ID_CAMERA
		);
		PerformanceCheckController.requestJumpTo(diag);
		transport.consumePerformanceCheckJump(editor);

		assertEquals(8.25, editor.getPlaybackSession().currentTimeSeconds(), 1e-6);
		assertTrue(editor.getSelectionState().getSelectedTracks().contains(Timeline.TRACK_ID_CAMERA));
		assertTrue(editor.getSelectionState().getSelectedEvents().isEmpty());
	}
}
