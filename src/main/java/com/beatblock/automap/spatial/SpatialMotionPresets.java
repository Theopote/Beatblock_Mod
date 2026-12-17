package com.beatblock.automap.spatial;

import com.beatblock.engine.influence.PulseMotionStyle;
import com.beatblock.timeline.binding.SpatialDispatchMode;
import com.beatblock.timeline.impact.ImpactAnchorMode;
import com.beatblock.timeline.payload.SpatialParams;
import org.jspecify.annotations.Nullable;

import java.util.HashMap;
import java.util.Map;

/**
 * AE.3.4: eight spatial motion presets with distinct animation + propagation + pulse style.
 */
public enum SpatialMotionPresets {
	GRAVITY_WAVE(
		"beatblock.event.spatial.preset.gravity_wave",
		"RhythmDrop",
		new SpatialParams(false, SpatialDispatchMode.SEQUENTIAL, -1.0, false, 1.2, ImpactAlign.FIRST),
		null,
		ImpactAnchorMode.MUSICAL_IMPACT,
		0.45
	),
	SHOCKWAVE(
		"beatblock.event.spatial.preset.shockwave",
		"Pulse",
		new SpatialParams(false, SpatialDispatchMode.RADIAL, -1.0, false, 0.9, ImpactAlign.FIRST),
		PulseMotionStyle.PUNCH,
		ImpactAnchorMode.MUSICAL_IMPACT,
		0.28
	),
	CONVERGENCE(
		"beatblock.event.spatial.preset.convergence",
		"Pulse",
		new SpatialParams(false, SpatialDispatchMode.RADIAL, -1.0, true, 1.0, ImpactAlign.LAST),
		PulseMotionStyle.PUNCH,
		ImpactAnchorMode.MUSICAL_IMPACT,
		0.30
	),
	BREATHING_FIELD(
		"beatblock.event.spatial.preset.breathing_field",
		"Pulse",
		new SpatialParams(false, SpatialDispatchMode.ALL, -1.0, false, -1.0, ImpactAlign.FIRST),
		PulseMotionStyle.SOFT,
		ImpactAnchorMode.MUSICAL_IMPACT,
		0.22
	),
	MIRROR_BOUNCE(
		"beatblock.event.spatial.preset.mirror_bounce",
		"Pulse",
		new SpatialParams(false, SpatialDispatchMode.MIRROR, -1.0, false, 0.8, ImpactAlign.MID),
		PulseMotionStyle.ELASTIC,
		ImpactAnchorMode.MUSICAL_IMPACT,
		0.28
	),
	RHYTHM_DIALOGUE(
		"beatblock.event.spatial.preset.rhythm_dialogue",
		"RhythmDrop",
		new SpatialParams(false, SpatialDispatchMode.ALTERNATE, -1.0, false, 0.6, ImpactAlign.FIRST),
		null,
		ImpactAnchorMode.MUSICAL_IMPACT,
		0.40
	),
	SPIRAL_RISE(
		"beatblock.event.spatial.preset.spiral_rise",
		"SpiralLift",
		new SpatialParams(false, SpatialDispatchMode.SPIRAL, -1.0, false, 1.4, ImpactAlign.FIRST),
		null,
		ImpactAnchorMode.LEGACY_START,
		0.0
	),
	DISTRIBUTED_SPARK(
		"beatblock.event.spatial.preset.distributed_spark",
		"Pulse",
		new SpatialParams(false, SpatialDispatchMode.RANDOM, -1.0, false, 1.0, ImpactAlign.MID),
		PulseMotionStyle.PUNCH,
		ImpactAnchorMode.MUSICAL_IMPACT,
		0.25
	);

	private final String labelKey;
	private final String animationTypeId;
	private final SpatialParams spatial;
	private final @Nullable PulseMotionStyle pulseStyle;
	private final ImpactAnchorMode impactMode;
	private final double anticipationSeconds;

	SpatialMotionPresets(
		String labelKey,
		String animationTypeId,
		SpatialParams spatial,
		@Nullable PulseMotionStyle pulseStyle,
		ImpactAnchorMode impactMode,
		double anticipationSeconds
	) {
		this.labelKey = labelKey;
		this.animationTypeId = animationTypeId;
		this.spatial = spatial;
		this.pulseStyle = pulseStyle;
		this.impactMode = impactMode != null ? impactMode : ImpactAnchorMode.LEGACY_START;
		this.anticipationSeconds = Math.max(0.0, anticipationSeconds);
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

	public @Nullable PulseMotionStyle pulseStyle() {
		return pulseStyle;
	}

	public ImpactAnchorMode impactMode() {
		return impactMode;
	}

	public double anticipationSeconds() {
		return anticipationSeconds;
	}

	/** Extra parameter keys beyond SpatialParams (pulse style / impact). */
	public Map<String, Object> extraParams() {
		Map<String, Object> out = new HashMap<>();
		if (pulseStyle != null) {
			out.put(PulseMotionStyle.KEY, pulseStyle.name());
		}
		if (impactMode == ImpactAnchorMode.MUSICAL_IMPACT) {
			out.put("impactMode", ImpactAnchorMode.MUSICAL_IMPACT.name());
			if (anticipationSeconds > 0.0) {
				out.put("impactOffsetSeconds", anticipationSeconds);
			}
		}
		return out;
	}

	public static SpatialMotionPresets @Nullable [] all() {
		return values();
	}
}
