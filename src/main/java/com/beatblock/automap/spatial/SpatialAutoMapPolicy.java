package com.beatblock.automap.spatial;

import com.beatblock.audio.analysis.accent.MusicalAccentLabel;
import com.beatblock.audio.analysis.accent.PhraseDevelopment;
import com.beatblock.automap.choreography.MotifAxis;
import com.beatblock.automap.choreography.SpatialMotifId;
import com.beatblock.automap.choreography.grammar.SpatialPatternSpec;
import com.beatblock.timeline.binding.SpatialDispatchMode;
import com.beatblock.timeline.payload.SpatialParams;
import org.jspecify.annotations.Nullable;

/**
 * AE.3.4: AutoMap spatial suggestions (mode / reverse / duration) for PlanBuilder.
 * Manual / Locked authoring still wins outside this helper.
 */
public final class SpatialAutoMapPolicy {

	private SpatialAutoMapPolicy() {}

	public record Suggestion(
		SpatialParams spatial,
		double localMotionSeconds,
		String reason
	) {}

	/**
	 * Suggest intra-object / phrase spatial params from accent strength + phrase development.
	 */
	public static Suggestion suggest(
		boolean strongAccent,
		boolean downbeat,
		@Nullable PhraseDevelopment development,
		float energy
	) {
		PhraseDevelopment dev = development != null ? development : PhraseDevelopment.UNKNOWN;
		if (dev == PhraseDevelopment.REST) {
			return new Suggestion(SpatialParams.DEFAULT, 0.0, "rest-blank");
		}
		if (dev == PhraseDevelopment.CLIMAX) {
			return new Suggestion(
				new SpatialParams(false, SpatialDispatchMode.ALL, -1.0, false, -1.0, ImpactAlign.FIRST),
				0.55,
				"climax-tutti"
			);
		}
		if (dev == PhraseDevelopment.BUILD_UP) {
			double span = Math.min(1.6, 0.7 + Math.max(0f, energy) * 0.9);
			return new Suggestion(
				new SpatialParams(false, SpatialDispatchMode.RADIAL, -1.0, false, span, ImpactAlign.FIRST),
				0.45,
				"build-expand"
			);
		}
		if (dev == PhraseDevelopment.RELEASE) {
			return new Suggestion(
				new SpatialParams(false, SpatialDispatchMode.RADIAL, -1.0, true, 0.6, ImpactAlign.LAST),
				0.35,
				"release-converge"
			);
		}
		if (downbeat || strongAccent) {
			SpatialDispatchMode mode = energy >= 0.75f
				? SpatialDispatchMode.RADIAL
				: SpatialDispatchMode.SEQUENTIAL;
			return new Suggestion(
				new SpatialParams(false, mode, -1.0, false, 0.85, ImpactAlign.FIRST),
				0.40,
				"accent-wave"
			);
		}
		// Ordinary beat: small Pulse, no wide group span.
		return new Suggestion(
			new SpatialParams(false, SpatialDispatchMode.ALL, -1.0, false, -1.0, ImpactAlign.FIRST),
			0.28,
			"beat-local-pulse"
		);
	}

	/**
	 * Map {@link SpatialParams} mode/reverse onto multi-target {@link SpatialPatternSpec}.
	 */
	public static SpatialPatternSpec toSpatialPattern(@Nullable SpatialParams spatial) {
		if (spatial == null) {
			return SpatialPatternSpec.leftToRight();
		}
		boolean reverse = spatial.reverse();
		return switch (spatial.mode()) {
			case ALL -> SpatialPatternSpec.of(SpatialMotifId.EXPLODE, MotifAxis.RADIAL);
			case RADIAL -> reverse
				? SpatialPatternSpec.of(SpatialMotifId.CONVERGE, MotifAxis.RADIAL)
				: SpatialPatternSpec.of(SpatialMotifId.DIVERGE, MotifAxis.RADIAL);
			case SPIRAL -> SpatialPatternSpec.of(SpatialMotifId.SPIRAL, MotifAxis.RADIAL);
			case ALTERNATE, MIRROR -> SpatialPatternSpec.of(SpatialMotifId.ALTERNATE, MotifAxis.X);
			case RANDOM -> SpatialPatternSpec.of(SpatialMotifId.WAVE, MotifAxis.X);
			case SEQUENTIAL -> reverse
				? SpatialPatternSpec.rightToLeft()
				: SpatialPatternSpec.leftToRight();
		};
	}

	public static boolean isStrongAccent(@Nullable Iterable<MusicalAccentLabel> labels) {
		if (labels == null) return false;
		for (MusicalAccentLabel label : labels) {
			if (label == MusicalAccentLabel.ACCENT || label == MusicalAccentLabel.DOWNBEAT) {
				return true;
			}
		}
		return false;
	}
}
