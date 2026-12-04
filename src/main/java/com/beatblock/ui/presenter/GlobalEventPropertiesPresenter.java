package com.beatblock.ui.presenter;

import com.beatblock.automap.vfx.GlobalEffectKind;
import com.beatblock.timeline.EventType;
import com.beatblock.timeline.GlobalEventType;
import com.beatblock.timeline.Timeline;
import com.beatblock.timeline.TimelineEvent;
import com.beatblock.timeline.command.CommandManager;
import com.beatblock.timeline.editing.AnimationEventSnapshot;
import com.beatblock.timeline.editing.GlobalEventPropertiesEditor;
import com.beatblock.timeline.playback.GlobalEventPayload;
import com.beatblock.ui.i18n.BBTexts;
import com.beatblock.ui.presenter.EventPropertiesPresenter.ApplyResult;
import com.beatblock.ui.presenter.EventPropertiesPresenter.GlobalFormSnapshot;
import com.beatblock.ui.util.UiNumberFormatter;

import java.util.HashMap;
import java.util.Map;

/**
 * Specialized presenter for Global / VFX event properties.
 */
final class GlobalEventPropertiesPresenter {

	private final EventPropertiesCommitter committer;

	GlobalEventPropertiesPresenter(EventPropertiesCommitter committer) {
		this.committer = committer;
	}

	GlobalFormSnapshot buildGlobalFormSnapshot(EventPropertiesRef ref) {
		if (ref == null || ref.event() == null || ref.event().getType() != EventType.GLOBAL) {
			return new GlobalFormSnapshot("", "", 0);
		}
		var payloadForm = buildGlobalPayloadFormSnapshot(ref);
		return new GlobalFormSnapshot(
			UiNumberFormatter.format(ref.event().getTimeSeconds()),
			payloadName(payloadForm.payload()),
			Math.max(0, payloadForm.kind().ordinal())
		);
	}

	GlobalEventPropertiesEditor.PayloadFormSnapshot buildGlobalPayloadFormSnapshot(EventPropertiesRef ref) {
		if (ref == null || ref.event() == null || ref.event().getType() != EventType.GLOBAL) {
			GlobalEffectKind kind = GlobalEffectKind.SCREEN_TINT;
			return new GlobalEventPropertiesEditor.PayloadFormSnapshot("", kind.defaultPayload(""), kind);
		}
		return GlobalEventPropertiesEditor.buildPayloadFormSnapshot(
			ref.event().getTimeSeconds(),
			ref.event().getParameters()
		);
	}

	ApplyResult applyGlobalPayloadEvent(
		EventPropertiesRef ref,
		Timeline timeline,
		CommandManager commandManager,
		double timeSeconds,
		GlobalEventPayload payload
	) {
		if (commandManager == null) {
			return new ApplyResult.Err(BBTexts.get("beatblock.common.timeline_editor_not_initialized"));
		}
		if (ref == null || ref.event() == null || ref.event().getType() != EventType.GLOBAL) {
			return new ApplyResult.Err(BBTexts.get("beatblock.message.no_global_event"));
		}
		if (payload == null) {
			return new ApplyResult.Err(BBTexts.get("beatblock.vfx_creator.insert_failed"));
		}
		String rangeError = GlobalEventPropertiesEditor.validateTimeRange(
			ref.clip().getStartTimeSeconds(),
			ref.clip().getEndTimeSeconds()
		);
		if (rangeError != null) {
			return new ApplyResult.Err(rangeError);
		}
		Map<String, Double> eventTimes = collectClipEventTimes(ref);
		var result = GlobalEventPropertiesEditor.buildUpdatedSnapshot(
			timeSeconds,
			payload,
			ref.clip().getStartTimeSeconds(),
			ref.clip().getEndTimeSeconds(),
			eventTimes
		);
		if (result instanceof GlobalEventPropertiesEditor.Result.Err(String message)) {
			return new ApplyResult.Err(message);
		}
		AnimationEventSnapshot after = ((GlobalEventPropertiesEditor.Result.Ok) result).snapshot();
		AnimationEventSnapshot before = AnimationEventSnapshot.capture(
			ref.event(), ref.clip(), timeline, ref.clip().getId()
		);
		return committer.commitEventEditResult(ref, timeline, commandManager, before, after);
	}

	ApplyResult applyGlobalEvent(
		EventPropertiesRef ref,
		Timeline timeline,
		CommandManager commandManager,
		double timeSeconds,
		GlobalEventType type,
		String name
	) {
		if (commandManager == null) {
			return new ApplyResult.Err(BBTexts.get("beatblock.common.timeline_editor_not_initialized"));
		}
		if (ref == null || ref.event() == null || ref.event().getType() != EventType.GLOBAL) {
			return new ApplyResult.Err(BBTexts.get("beatblock.message.no_global_event"));
		}
		String rangeError = GlobalEventPropertiesEditor.validateTimeRange(
			ref.clip().getStartTimeSeconds(),
			ref.clip().getEndTimeSeconds()
		);
		if (rangeError != null) {
			return new ApplyResult.Err(rangeError);
		}
		Map<String, Double> eventTimes = collectClipEventTimes(ref);
		var result = GlobalEventPropertiesEditor.buildUpdatedSnapshot(
			timeSeconds,
			type,
			name,
			ref.clip().getStartTimeSeconds(),
			ref.clip().getEndTimeSeconds(),
			eventTimes
		);
		if (result instanceof GlobalEventPropertiesEditor.Result.Err(String message)) {
			return new ApplyResult.Err(message);
		}
		AnimationEventSnapshot after = ((GlobalEventPropertiesEditor.Result.Ok) result).snapshot();
		AnimationEventSnapshot before = AnimationEventSnapshot.capture(
			ref.event(), ref.clip(), timeline, ref.clip().getId()
		);
		return committer.commitEventEditResult(ref, timeline, commandManager, before, after);
	}

	private static Map<String, Double> collectClipEventTimes(EventPropertiesRef ref) {
		Map<String, Double> eventTimes = new HashMap<>();
		for (TimelineEvent clipEvent : ref.clip().getEvents()) {
			eventTimes.put(clipEvent.getId(), clipEvent.getTimeSeconds());
		}
		return eventTimes;
	}

	private static String payloadName(GlobalEventPayload payload) {
		if (payload == null) {
			return "";
		}
		return switch (payload) {
			case GlobalEventPayload.EnvironmentLighting v -> v.name();
			case GlobalEventPayload.ScreenTint v -> v.name();
			case GlobalEventPayload.Lighting v -> v.name();
			case GlobalEventPayload.EnvironmentReset v -> v.name();
			case GlobalEventPayload.LocalVisualWeather v -> v.name();
			case GlobalEventPayload.ParticleBurst v -> v.name();
			case GlobalEventPayload.ScreenFlash v -> v.name();
			case GlobalEventPayload.AudioMix v -> v.name();
			case GlobalEventPayload.Generic v -> v.name();
		};
	}
}
