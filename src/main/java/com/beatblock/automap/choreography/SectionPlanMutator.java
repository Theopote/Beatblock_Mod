package com.beatblock.automap.choreography;

import com.beatblock.automap.choreography.grammar.ChoreographyPhrase;
import com.beatblock.automap.engine.SectionType;

import java.util.ArrayList;
import java.util.List;

/**
 * Handles section-level mutations: boundary movement, section updates, time shifts,
 * section-index rebinding, and density-curve rebuilds.
 */
final class SectionPlanMutator {

	private SectionPlanMutator() {}

	static boolean canMoveBoundary(ChoreographyPlan plan, int boundaryIndex) {
		if (plan == null || boundaryIndex < 1 || boundaryIndex >= plan.sections().size()) return false;
		ChoreographyPlan.SectionPlan left = plan.sections().get(boundaryIndex - 1);
		ChoreographyPlan.SectionPlan right = plan.sections().get(boundaryIndex);
		return left.source() != SectionPlanSource.LOCKED && right.source() != SectionPlanSource.LOCKED;
	}

	static ChoreographyPlan updateSection(
		ChoreographyPlan plan,
		int sectionIndex,
		SectionType sectionType,
		String label,
		boolean locked
	) {
		if (plan == null || sectionIndex < 0 || sectionIndex >= plan.sections().size()) return plan;
		ChoreographyPlan.SectionPlan current = plan.sections().get(sectionIndex);
		SectionPlanSource source = locked ? SectionPlanSource.LOCKED : SectionPlanSource.USER_EDITED;
		List<ChoreographyPlan.SectionPlan> sections = new ArrayList<>(plan.sections());
		sections.set(sectionIndex, new ChoreographyPlan.SectionPlan(
			current.startSeconds(),
			current.endSeconds(),
			sectionType != null ? sectionType : current.sectionType(),
			label != null ? label : current.label(),
			current.confidence(),
			source
		));
		return copyPlan(
			plan,
			sections,
			plan.stageRoles(),
			plan.motionPhrases(),
			plan.cameraPhrases(),
			plan.vfxPhrases(),
			rebuildDensityCurve(sections),
			plan.sectionEdits(),
			plan.spatialMotifPhrases(),
			plan.choreographyPhrases()
		);
	}

	static ChoreographyPlan moveSectionBoundary(
		ChoreographyPlan plan,
		int boundaryIndex,
		double newTimeSeconds
	) {
		if (plan == null || boundaryIndex < 1 || boundaryIndex >= plan.sections().size()) return plan;
		if (!canMoveBoundary(plan, boundaryIndex)) return plan;
		List<ChoreographyPlan.SectionPlan> sections = new ArrayList<>(plan.sections());
		ChoreographyPlan.SectionPlan left = sections.get(boundaryIndex - 1);
		ChoreographyPlan.SectionPlan right = sections.get(boundaryIndex);
		double minTime = left.startSeconds() + ChoreographyPlanEditor.MIN_SECTION_DURATION_SECONDS;
		double maxTime = right.endSeconds() - ChoreographyPlanEditor.MIN_SECTION_DURATION_SECONDS;
		double clamped = Math.max(minTime, Math.min(maxTime, newTimeSeconds));
		sections.set(boundaryIndex - 1, new ChoreographyPlan.SectionPlan(
			left.startSeconds(),
			clamped,
			left.sectionType(),
			left.label(),
			left.confidence(),
			SectionPlanSource.USER_EDITED
		));
		sections.set(boundaryIndex, new ChoreographyPlan.SectionPlan(
			clamped,
			right.endSeconds(),
			right.sectionType(),
			right.label(),
			right.confidence(),
			SectionPlanSource.USER_EDITED
		));
		return copyPlan(
			plan,
			sections,
			plan.stageRoles(),
			rebindMotionPhrases(plan.motionPhrases(), sections),
			rebindCameraPhrases(plan.cameraPhrases(), sections),
			rebindVfxPhrases(plan.vfxPhrases(), sections),
			rebuildDensityCurve(sections),
			plan.sectionEdits(),
			rebindSpatialMotifPhrases(plan.spatialMotifPhrases(), sections),
			plan.choreographyPhrases()
		);
	}

	static ChoreographyPlan setSectionStartSeconds(
		ChoreographyPlan plan,
		int sectionIndex,
		double newStartSeconds
	) {
		if (plan == null || sectionIndex < 0 || sectionIndex >= plan.sections().size()) {
			return plan;
		}
		if (sectionIndex >= 1) {
			return moveSectionBoundary(plan, sectionIndex, newStartSeconds);
		}
		List<ChoreographyPlan.SectionPlan> sections = new ArrayList<>(plan.sections());
		ChoreographyPlan.SectionPlan first = sections.getFirst();
		if (first.source() == SectionPlanSource.LOCKED) {
			return plan;
		}
		double maxStart = first.endSeconds() - ChoreographyPlanEditor.MIN_SECTION_DURATION_SECONDS;
		double clamped = Math.max(0.0, Math.min(maxStart, newStartSeconds));
		if (Math.abs(clamped - first.startSeconds()) <= 1e-6) {
			return plan;
		}
		sections.set(0, new ChoreographyPlan.SectionPlan(
			clamped,
			first.endSeconds(),
			first.sectionType(),
			first.label(),
			first.confidence(),
			SectionPlanSource.USER_EDITED
		));
		return copyPlan(
			plan,
			sections,
			plan.stageRoles(),
			rebindMotionPhrases(plan.motionPhrases(), sections),
			rebindCameraPhrases(plan.cameraPhrases(), sections),
			rebindVfxPhrases(plan.vfxPhrases(), sections),
			rebuildDensityCurve(sections),
			plan.sectionEdits(),
			rebindSpatialMotifPhrases(plan.spatialMotifPhrases(), sections),
			plan.choreographyPhrases()
		);
	}

	static ChoreographyPlan shiftSection(ChoreographyPlan plan, int sectionIndex, double deltaSeconds) {
		if (plan == null || Math.abs(deltaSeconds) < 1e-9) return plan;
		return copyPlan(
			plan,
			plan.sections(),
			plan.stageRoles(),
			transformMotionPhrases(plan, sectionIndex, deltaSeconds),
			transformCameraPhrases(plan, sectionIndex, deltaSeconds),
			transformVfxPhrases(plan, sectionIndex, deltaSeconds),
			plan.densityCurve(),
			plan.sectionEdits(),
			transformSpatialMotifPhrases(plan, sectionIndex, deltaSeconds),
			plan.choreographyPhrases()
		);
	}

	static ChoreographyPlan rebindSectionIndices(ChoreographyPlan plan) {
		if (plan == null) return plan;
		List<ChoreographyPlan.SectionPlan> sections = plan.sections();
		return copyPlan(
			plan,
			sections,
			plan.stageRoles(),
			rebindMotionPhrases(plan.motionPhrases(), sections),
			rebindCameraPhrases(plan.cameraPhrases(), sections),
			rebindVfxPhrases(plan.vfxPhrases(), sections),
			plan.densityCurve(),
			plan.sectionEdits(),
			rebindSpatialMotifPhrases(plan.spatialMotifPhrases(), sections),
			plan.choreographyPhrases()
		);
	}

	static ChoreographyPlan copyPlan(
		ChoreographyPlan source,
		List<ChoreographyPlan.SectionPlan> sections,
		List<ChoreographyPlan.StageRoleAssignment> roles,
		List<ChoreographyPlan.MotionPhrase> motions,
		List<ChoreographyPlan.CameraPhrase> cameras,
		List<ChoreographyVfx> vfx,
		DensityCurve density,
		List<SectionEditProfile> edits,
		List<SpatialMotifPhrase> spatialMotifPhrases,
		List<ChoreographyPhrase> choreographyPhrases
	) {
		return new ChoreographyPlan(
			sections,
			roles,
			motions,
			cameras,
			vfx,
			density,
			edits,
			source.musicalStructure(),
			spatialMotifPhrases,
			choreographyPhrases,
			source.buildSequences()
		);
	}

	private static List<ChoreographyPlan.MotionPhrase> transformMotionPhrases(
		ChoreographyPlan plan,
		int sectionIndex,
		double deltaSeconds
	) {
		List<ChoreographyPlan.MotionPhrase> out = new ArrayList<>(plan.motionPhrases().size());
		for (ChoreographyPlan.MotionPhrase phrase : plan.motionPhrases()) {
			if (phrase.sectionIndex() != sectionIndex) {
				out.add(phrase);
				continue;
			}
			double time = phrase.timeSeconds() + deltaSeconds;
			out.add(new ChoreographyPlan.MotionPhrase(
				time,
				phrase.trackKey(),
				phrase.normalizedFeatureKey(),
				phrase.energy(),
				phrase.animationTypeId(),
				phrase.durationSeconds(),
				phrase.useEnergyForHeight(),
				phrase.heightMultiplier(),
				phrase.minGapSeconds(),
				resolveSectionIndex(plan.sections(), time),
				phrase.timingSnap(),
				phrase.impactMode(),
				phrase.anticipationSeconds(),
				phrase.releaseSeconds(),
				phrase.pulseMotionStyle()
			));
		}
		return out;
	}

	private static List<ChoreographyPlan.CameraPhrase> transformCameraPhrases(
		ChoreographyPlan plan,
		int sectionIndex,
		double deltaSeconds
	) {
		List<ChoreographyPlan.CameraPhrase> out = new ArrayList<>(plan.cameraPhrases().size());
		for (ChoreographyPlan.CameraPhrase phrase : plan.cameraPhrases()) {
			if (phrase.sectionIndex() != sectionIndex) {
				out.add(phrase);
				continue;
			}
			double time = phrase.timeSeconds() + deltaSeconds;
			out.add(new ChoreographyPlan.CameraPhrase(
				time,
				phrase.action(),
				resolveSectionIndex(plan.sections(), time),
				phrase.subjectKind(),
				phrase.subjectRef(),
				phrase.durationSeconds(),
				phrase.framing(),
				phrase.movement(),
				phrase.easing(),
				phrase.beatAligned(),
				phrase.timingSnap(),
				phrase.transition()
			));
		}
		return out;
	}

	private static List<ChoreographyVfx> transformVfxPhrases(
		ChoreographyPlan plan,
		int sectionIndex,
		double deltaSeconds
	) {
		List<ChoreographyVfx> out = new ArrayList<>(plan.vfxPhrases().size());
		for (ChoreographyVfx phrase : plan.vfxPhrases()) {
			if (phrase.sectionIndex() != sectionIndex) {
				out.add(phrase);
				continue;
			}
			double time = phrase.timeSeconds() + deltaSeconds;
			out.add(phrase.withTiming(time, resolveSectionIndex(plan.sections(), time)));
		}
		return out;
	}

	private static List<SpatialMotifPhrase> transformSpatialMotifPhrases(
		ChoreographyPlan plan,
		int sectionIndex,
		double deltaSeconds
	) {
		List<SpatialMotifPhrase> out = new ArrayList<>(plan.spatialMotifPhrases().size());
		for (SpatialMotifPhrase phrase : plan.spatialMotifPhrases()) {
			if (phrase.sectionIndex() != sectionIndex) {
				out.add(phrase);
				continue;
			}
			double time = phrase.timeSeconds() + deltaSeconds;
			out.add(new SpatialMotifPhrase(
				time,
				phrase.motifId(),
				phrase.participantIds(),
				phrase.axis(),
				phrase.propagationDelaySeconds(),
				phrase.primitiveId(),
				phrase.phaseMode(),
				phrase.energy(),
				phrase.durationSeconds(),
				phrase.useEnergyForHeight(),
				phrase.heightMultiplier(),
				resolveSectionIndex(plan.sections(), time),
				phrase.timingSnap()
			));
		}
		return out;
	}

	private static List<ChoreographyPlan.MotionPhrase> rebindMotionPhrases(
		List<ChoreographyPlan.MotionPhrase> phrases,
		List<ChoreographyPlan.SectionPlan> sections
	) {
		List<ChoreographyPlan.MotionPhrase> out = new ArrayList<>(phrases.size());
		for (ChoreographyPlan.MotionPhrase phrase : phrases) {
			out.add(new ChoreographyPlan.MotionPhrase(
				phrase.timeSeconds(),
				phrase.trackKey(),
				phrase.normalizedFeatureKey(),
				phrase.energy(),
				phrase.animationTypeId(),
				phrase.durationSeconds(),
				phrase.useEnergyForHeight(),
				phrase.heightMultiplier(),
				phrase.minGapSeconds(),
				resolveSectionIndex(sections, phrase.timeSeconds()),
				phrase.timingSnap(),
				phrase.impactMode(),
				phrase.anticipationSeconds(),
				phrase.releaseSeconds(),
				phrase.pulseMotionStyle()
			));
		}
		return out;
	}

	private static List<ChoreographyPlan.CameraPhrase> rebindCameraPhrases(
		List<ChoreographyPlan.CameraPhrase> phrases,
		List<ChoreographyPlan.SectionPlan> sections
	) {
		List<ChoreographyPlan.CameraPhrase> out = new ArrayList<>(phrases.size());
		for (ChoreographyPlan.CameraPhrase phrase : phrases) {
			out.add(new ChoreographyPlan.CameraPhrase(
				phrase.timeSeconds(),
				phrase.action(),
				resolveSectionIndex(sections, phrase.timeSeconds()),
				phrase.subjectKind(),
				phrase.subjectRef(),
				phrase.durationSeconds(),
				phrase.framing(),
				phrase.movement(),
				phrase.easing(),
				phrase.beatAligned(),
				phrase.timingSnap(),
				phrase.transition()
			));
		}
		return out;
	}

	private static List<ChoreographyVfx> rebindVfxPhrases(
		List<ChoreographyVfx> phrases,
		List<ChoreographyPlan.SectionPlan> sections
	) {
		List<ChoreographyVfx> out = new ArrayList<>(phrases.size());
		for (ChoreographyVfx phrase : phrases) {
			out.add(phrase.withTiming(
				phrase.timeSeconds(),
				resolveSectionIndex(sections, phrase.timeSeconds())
			));
		}
		return out;
	}

	private static List<SpatialMotifPhrase> rebindSpatialMotifPhrases(
		List<SpatialMotifPhrase> phrases,
		List<ChoreographyPlan.SectionPlan> sections
	) {
		List<SpatialMotifPhrase> out = new ArrayList<>(phrases.size());
		for (SpatialMotifPhrase phrase : phrases) {
			out.add(new SpatialMotifPhrase(
				phrase.timeSeconds(),
				phrase.motifId(),
				phrase.participantIds(),
				phrase.axis(),
				phrase.propagationDelaySeconds(),
				phrase.primitiveId(),
				phrase.phaseMode(),
				phrase.energy(),
				phrase.durationSeconds(),
				phrase.useEnergyForHeight(),
				phrase.heightMultiplier(),
				resolveSectionIndex(sections, phrase.timeSeconds()),
				phrase.timingSnap()
			));
		}
		return out;
	}

	private static int resolveSectionIndex(List<ChoreographyPlan.SectionPlan> sections, double timeSeconds) {
		for (int i = 0; i < sections.size(); i++) {
			ChoreographyPlan.SectionPlan section = sections.get(i);
			boolean withinEnd = i == sections.size() - 1
				? timeSeconds <= section.endSeconds()
				: timeSeconds < section.endSeconds();
			if (timeSeconds >= section.startSeconds() && withinEnd) {
				return i;
			}
		}
		return -1;
	}

	private static DensityCurve rebuildDensityCurve(List<ChoreographyPlan.SectionPlan> sections) {
		if (sections.isEmpty()) return DensityCurve.uniform(1.0);
		List<DensityCurve.Point> points = new ArrayList<>();
		for (ChoreographyPlan.SectionPlan section : sections) {
			double density = ChoreographyBudget.sectionVisualDensity(section.sectionType());
			points.add(new DensityCurve.Point(section.startSeconds(), density));
		}
		return DensityCurve.ofPoints(points);
	}
}
