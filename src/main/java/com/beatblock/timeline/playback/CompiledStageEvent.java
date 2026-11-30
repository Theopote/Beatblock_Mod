package com.beatblock.timeline.playback;

import com.beatblock.engine.AnimationDefinition;
import com.beatblock.timeline.TimelineAnimationEvent;
import net.minecraft.util.math.BlockPos;
import org.jspecify.annotations.Nullable;

import java.util.List;

/** A timeline event with playback-catalog references and dispatch data resolved at compile time. */
public record CompiledStageEvent(
	TimelineAnimationEvent event,
	@Nullable AnimationDefinition animationDefinition,
	@Nullable CompiledStageTarget target,
	long stableSequence,
	@Nullable CompiledBuildLayer buildLayer,
	List<BlockPos> orderedBlocks
) {
	public CompiledStageEvent(
		TimelineAnimationEvent event,
		@Nullable AnimationDefinition animationDefinition,
		@Nullable CompiledStageTarget target
	) {
		this(event, animationDefinition, target, 0L);
	}

	public CompiledStageEvent(
		TimelineAnimationEvent event,
		@Nullable AnimationDefinition animationDefinition,
		@Nullable CompiledStageTarget target,
		long stableSequence
	) {
		this(event, animationDefinition, target, stableSequence, null, List.of());
	}

	public CompiledStageEvent {
		orderedBlocks = orderedBlocks != null ? List.copyOf(orderedBlocks) : List.of();
	}

	public PlaybackSemantics semantics() {
		if (event == null) {
			return PlaybackSemantics.TRANSIENT;
		}
		PlaybackSemantics explicit = PlaybackSemantics.fromValue(
			event.getPayload().extensions().get("playbackSemantics")).orElse(null);
		if (explicit != null) {
			return explicit;
		}
		if (animationDefinition != null) {
			PlaybackSemantics presetDefault = animationDefinition.getPlaybackSemantics().orElse(null);
			if (presetDefault != null) {
				return presetDefault;
			}
		}
		var mode = event.getActionMode();
		if (mode == com.beatblock.timeline.TimelineAnimationActionMode.PLACE
			|| mode == com.beatblock.timeline.TimelineAnimationActionMode.CLEAR) {
			return PlaybackSemantics.IDEMPOTENT;
		} else if (mode == com.beatblock.timeline.TimelineAnimationActionMode.BUILD) {
			return PlaybackSemantics.STATEFUL;
		} else {
			return PlaybackSemantics.TRANSIENT;
		}
	}
}
