package com.beatblock.automap.semantic;

import com.beatblock.audio.analysis.accent.MusicalAccentEvent;
import com.beatblock.audio.analysis.accent.MusicalAccentLabel;
import com.beatblock.audio.analysis.accent.PhraseDevelopment;
import com.beatblock.automap.choreography.ChoreographyPlan;
import com.beatblock.engine.influence.PulseMotionStyle;
import com.beatblock.timeline.impact.ImpactAnchorMode;
import org.jspecify.annotations.Nullable;

import java.util.List;

/**
 * AE.2.3 / AE.2.4: map accents + phrase development + band → motion suggestion.
 * Single decision point for PlanBuilder; Compiler executes without re-decide.
 */
public final class SemanticMotionPolicy {

	private static final double ACCENT_RADIUS = 0.06;

	private SemanticMotionPolicy() {}

	public static SemanticMotionDecision decide(
		double timeSeconds,
		@Nullable String normalizedFeatureKey,
		float eventEnergy,
		ChoreographyPlan.@Nullable MusicalStructure musical,
		boolean semanticEnabled
	) {
		if (!semanticEnabled) {
			return conservativePulse(eventEnergy, PhraseDevelopment.UNKNOWN);
		}
		PhraseDevelopment development = musical != null
			? musical.developmentAt(timeSeconds)
			: PhraseDevelopment.UNKNOWN;
		if (development == PhraseDevelopment.REST) {
			return restDecision();
		}

		List<MusicalAccentEvent> near = musical != null
			? musical.accentsNear(timeSeconds, ACCENT_RADIUS)
			: List.of();
		boolean downbeat = hasLabel(near, MusicalAccentLabel.DOWNBEAT);
		boolean accent = hasLabel(near, MusicalAccentLabel.ACCENT);
		boolean phraseStart = hasLabel(near, MusicalAccentLabel.PHRASE_START);
		String band = normalizedFeatureKey != null ? normalizedFeatureKey : "low";

		String animation;
		float energyScale = clamp01(eventEnergy);
		float height = 4f;
		double anticipation = 0.25;
		double release = 0.35;
		PulseMotionStyle pulseStyle = PulseMotionStyle.SOFT;

		if (downbeat || accent) {
			animation = switch (band) {
				case "mid" -> "Pulse";
				case "high" -> "Pulse";
				default -> "RhythmDrop";
			};
			energyScale = Math.max(energyScale, 0.7f);
			height = "high".equals(band) ? 2.5f : ("mid".equals(band) ? 3.5f : 5.5f);
			anticipation = "RhythmDrop".equals(animation) ? 0.50 : 0.28;
			release = "RhythmDrop".equals(animation) ? 0.45 : 0.32;
			pulseStyle = PulseMotionStyle.PUNCH;
		} else if (phraseStart) {
			animation = "low".equals(band) ? "RhythmDrop" : "Pulse";
			energyScale = Math.max(energyScale, 0.55f);
			height = 4.5f;
			anticipation = 0.35;
			release = 0.40;
			pulseStyle = PulseMotionStyle.PUNCH;
		} else {
			animation = "Pulse";
			energyScale = Math.min(energyScale, 0.45f);
			height = "high".equals(band) ? 2f : 3f;
			anticipation = 0.18;
			release = 0.22;
			pulseStyle = PulseMotionStyle.SOFT;
		}

		return applyDevelopment(
			new SemanticMotionDecision(
				animation, energyScale, height,
				anticipation + release, anticipation, release, false, development,
				ImpactAnchorMode.MUSICAL_IMPACT, pulseStyle),
			development,
			band
		);
	}

	/** Phase D: scale a base decision when phrase is a repeat of an earlier motif. */
	public static SemanticMotionDecision withRepeatVariation(
		SemanticMotionDecision base,
		boolean isRepeat,
		boolean intensify
	) {
		if (base == null || base.skipMotion() || !isRepeat) return base;
		float energy = base.energyScale() * (intensify ? 1.15f : 0.95f);
		float height = base.heightMultiplier() * (intensify ? 1.12f : 0.92f);
		PulseMotionStyle style = intensify ? PulseMotionStyle.ELASTIC : PulseMotionStyle.SOFT;
		if (base.pulseMotionStyle() == PulseMotionStyle.PUNCH && intensify) {
			style = PulseMotionStyle.ELASTIC;
		} else if (base.pulseMotionStyle() != null && !intensify) {
			style = base.pulseMotionStyle();
		}
		return new SemanticMotionDecision(
			base.animationTypeId(),
			energy,
			height,
			base.durationSeconds(),
			base.anticipationSeconds(),
			base.releaseSeconds(),
			false,
			base.development(),
			base.impactMode(),
			style
		);
	}

	private static SemanticMotionDecision applyDevelopment(
		SemanticMotionDecision base,
		PhraseDevelopment development,
		String band
	) {
		return switch (development) {
			case BUILD_UP -> new SemanticMotionDecision(
				base.animationTypeId(),
				Math.min(1.2f, base.energyScale() * 1.1f),
				base.heightMultiplier() * 1.1f,
				base.durationSeconds(),
				base.anticipationSeconds(),
				base.releaseSeconds() * 1.05,
				false,
				development,
				ImpactAnchorMode.MUSICAL_IMPACT,
				base.pulseMotionStyle() != null ? base.pulseMotionStyle() : PulseMotionStyle.SOFT);
			case CLIMAX -> new SemanticMotionDecision(
				"low".equals(band) ? "RhythmDrop" : base.animationTypeId(),
				Math.max(base.energyScale(), 0.85f),
				Math.max(base.heightMultiplier(), 5f),
				Math.max(base.durationSeconds(), 0.95),
				Math.max(base.anticipationSeconds(), 0.45),
				Math.max(base.releaseSeconds(), 0.40),
				false,
				development,
				ImpactAnchorMode.MUSICAL_IMPACT,
				PulseMotionStyle.PUNCH);
			case RELEASE -> new SemanticMotionDecision(
				"Pulse",
				base.energyScale() * 0.65f,
				base.heightMultiplier() * 0.7f,
				Math.max(0.35, base.durationSeconds() * 0.85),
				base.anticipationSeconds() * 0.7,
				base.releaseSeconds() * 0.85,
				false,
				development,
				ImpactAnchorMode.MUSICAL_IMPACT,
				PulseMotionStyle.SOFT);
			case STEADY -> base;
			case REST -> restDecision();
			case UNKNOWN -> base;
		};
	}

	private static SemanticMotionDecision restDecision() {
		return new SemanticMotionDecision(
			"Pulse", 0f, 0f, 0.2, 0.0, 0.2, true, PhraseDevelopment.REST,
			ImpactAnchorMode.LEGACY_START, null);
	}

	private static SemanticMotionDecision conservativePulse(float energy, PhraseDevelopment development) {
		float e = clamp01(energy);
		return new SemanticMotionDecision(
			"Pulse", e, 3.5f, 0.45, 0.18, 0.27, false, development,
			ImpactAnchorMode.LEGACY_START, PulseMotionStyle.SOFT);
	}

	private static boolean hasLabel(List<MusicalAccentEvent> near, MusicalAccentLabel label) {
		if (near == null || near.isEmpty()) return false;
		for (MusicalAccentEvent event : near) {
			if (event != null && event.has(label)) return true;
		}
		return false;
	}

	private static float clamp01(float value) {
		if (!Float.isFinite(value)) return 0.35f;
		return Math.max(0f, Math.min(1f, value));
	}
}
