package com.beatblock.automap.spatial;

import com.beatblock.timeline.binding.SpatialDispatchMode;
import com.beatblock.timeline.payload.SpatialParams;
import org.jspecify.annotations.Nullable;

/**
 * AE.3.3 Phase D: eight spatial motion presets (SpatialParams + existing animation ids only).
 */
public enum SpatialMotionPresets {
	GRAVITY_WAVE(
		"beatblock.event.spatial.preset.gravity_wave",
		"Pulse",
		new SpatialParams(false, SpatialDispatchMode.SEQUENTIAL, -1.0, false, 1.2, ImpactAlign.FIRST)
	),
	SHOCKWAVE(
		"beatblock.event.spatial.preset.shockwave",
		"Pulse",
		new SpatialParams(false, SpatialDispatchMode.RADIAL, -1.0, false, 0.9, ImpactAlign.FIRST)
	),
	CONVERGENCE(
		"beatblock.event.spatial.preset.convergence",
		"Pulse",
		new SpatialParams(false, SpatialDispatchMode.RADIAL, -1.0, true, 1.0, ImpactAlign.LAST)
	),
	BREATHING_FIELD(
		"beatblock.event.spatial.preset.breathing_field",
		"Pulse",
		new SpatialParams(false, SpatialDispatchMode.ALL, -1.0, false, -1.0, ImpactAlign.FIRST)
	),
	MIRROR_BOUNCE(
		"beatblock.event.spatial.preset.mirror_bounce",
		"Pulse",
		new SpatialParams(false, SpatialDispatchMode.SEQUENTIAL, -1.0, true, 0.8, ImpactAlign.MID)
	),
	RHYTHM_DIALOGUE(
		"beatblock.event.spatial.preset.rhythm_dialogue",
		"RhythmDrop",
		new SpatialParams(false, SpatialDispatchMode.SEQUENTIAL, 0.12, false, -1.0, ImpactAlign.FIRST)
	),
	SPIRAL_RISE(
		"beatblock.event.spatial.preset.spiral_rise",
		"Pulse",
		new SpatialParams(false, SpatialDispatchMode.SPIRAL, -1.0, false, 1.4, ImpactAlign.FIRST)
	),
	DISTRIBUTED_SPARK(
		"beatblock.event.spatial.preset.distributed_spark",
		"Pulse",
		new SpatialParams(false, SpatialDispatchMode.RANDOM, -1.0, false, 1.0, ImpactAlign.MID)
	);

	private final String labelKey;
	private final String animationTypeId;
	private final SpatialParams spatial;

	SpatialMotionPresets(String labelKey, String animationTypeId, SpatialParams spatial) {
		this.labelKey = labelKey;
		this.animationTypeId = animationTypeId;
		this.spatial = spatial;
	}

	public String labelKey() {
		return labelKey;
	}

	public String animationTypeId() {
		return animationTypeId;
	}

	public SpatialParams spatial() {
		return spatial;
	}

	public static SpatialMotionPresets @Nullable [] all() {
		return values();
	}
}
