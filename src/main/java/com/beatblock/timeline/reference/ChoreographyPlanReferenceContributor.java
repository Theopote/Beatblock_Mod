package com.beatblock.timeline.reference;

import com.beatblock.automap.camera.CameraSubject;
import com.beatblock.automap.camera.CameraSubjectKind;
import com.beatblock.automap.choreography.BuildSequencePlan;
import com.beatblock.automap.choreography.ChoreographyPlan;
import com.beatblock.automap.choreography.ChoreographyPlanStore;
import com.beatblock.automap.choreography.ChoreographyVfx;
import com.beatblock.automap.choreography.grammar.ChoreographyPhrase;
import com.beatblock.automap.choreography.grammar.TargetSet;
import com.beatblock.timeline.StageObjectReferenceService.MutationResult;
import com.beatblock.timeline.StageObjectReferenceService.ReferenceType;
import com.beatblock.timeline.StageObjectReferenceService.StageObjectReference;
import com.beatblock.timeline.Timeline;
import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * StageObject references stored in {@link ChoreographyPlan}:
 * stage roles, grammar phrases, camera phrases, VFX phrases, and build sequences.
 */
public final class ChoreographyPlanReferenceContributor implements StageObjectReferenceContributor {

	private static final Set<ReferenceType> TYPES = Set.of(
		ReferenceType.STAGE_ROLE,
		ReferenceType.GRAMMAR_TARGET,
		ReferenceType.CAMERA_PHRASE,
		ReferenceType.VFX_TARGET
	);

	@Override
	public Set<ReferenceType> supportedTypes() {
		return TYPES;
	}

	@Override
	public void collect(
		@Nullable Timeline timeline,
		@Nullable Set<String> filterIds,
		List<StageObjectReference> out
	) {
		ChoreographyPlan plan = timeline != null ? ChoreographyPlanStore.loadPlan(timeline) : null;
		if (plan == null) return;
		int roleIndex = 0;
		for (ChoreographyPlan.StageRoleAssignment role : plan.stageRoles()) {
			String target = role.targetObjectId();
			if (ReferenceContributorSupport.matchesTarget(filterIds, target)) {
				out.add(new StageObjectReference(
					ReferenceType.STAGE_ROLE,
					role.normalizedFeatureKey() + "#" + roleIndex,
					target
				));
			}
			roleIndex++;
		}
		int phraseIndex = 0;
		for (ChoreographyPhrase phrase : plan.choreographyPhrases()) {
			if (phrase != null && phrase.targets() != null) {
				for (String target : phrase.targets().objectIds()) {
					if (ReferenceContributorSupport.matchesTarget(filterIds, target)) {
						out.add(new StageObjectReference(
							ReferenceType.GRAMMAR_TARGET,
							"phrase#" + phraseIndex,
							target
						));
					}
				}
			}
			phraseIndex++;
		}
		int camIndex = 0;
		for (ChoreographyPlan.CameraPhrase camera : plan.cameraPhrases()) {
			if (ReferenceContributorSupport.isStageObjectSubject(camera.subjectKind())
				&& ReferenceContributorSupport.matchesTarget(filterIds, camera.subjectRef())) {
				out.add(new StageObjectReference(
					ReferenceType.CAMERA_PHRASE,
					"camera#" + camIndex,
					camera.subjectRef()
				));
			}
			camIndex++;
		}
		int vfxIndex = 0;
		for (ChoreographyVfx vfx : plan.vfxPhrases()) {
			if (vfx instanceof ChoreographyVfx.ParticleBurst burst) {
				CameraSubject subject = burst.target();
				if (subject != null
					&& ReferenceContributorSupport.isStageObjectKind(subject.kind())
					&& ReferenceContributorSupport.matchesTarget(filterIds, subject.refId())) {
					out.add(new StageObjectReference(
						ReferenceType.VFX_TARGET,
						"vfx#" + vfxIndex,
						subject.refId()
					));
				}
			}
			vfxIndex++;
		}
	}

	@Override
	public void mutate(
		@Nullable Timeline timeline,
		Set<String> fromIds,
		@Nullable String toId,
		ReferenceMutationBuilder builder
	) {
		if (timeline == null) return;
		ChoreographyPlan plan = ChoreographyPlanStore.loadPlan(timeline);
		if (plan == null) return;

		boolean changed = false;
		List<ChoreographyPlan.StageRoleAssignment> roles = new ArrayList<>(plan.stageRoles().size());
		for (ChoreographyPlan.StageRoleAssignment role : plan.stageRoles()) {
			String target = role.targetObjectId();
			if (target != null && fromIds.contains(target)) {
				changed = true;
				if (toId != null && !toId.isBlank()) {
					roles.add(new ChoreographyPlan.StageRoleAssignment(role.normalizedFeatureKey(), toId));
				}
			} else {
				roles.add(role);
			}
		}

		List<ChoreographyPhrase> phrases = new ArrayList<>(plan.choreographyPhrases().size());
		for (ChoreographyPhrase phrase : plan.choreographyPhrases()) {
			TargetSet rewritten = rewriteTargetSet(phrase.targets(), fromIds, toId);
			if (!rewritten.equals(phrase.targets())) {
				changed = true;
				phrases.add(new ChoreographyPhrase(
					phrase.trigger(),
					rewritten,
					phrase.spatial(),
					phrase.motion(),
					phrase.timing(),
					phrase.intensity(),
					phrase.variation(),
					phrase.sectionIndex(),
					phrase.timingSnap(),
					phrase.layer()
				));
			} else {
				phrases.add(phrase);
			}
		}

		List<ChoreographyPlan.CameraPhrase> cameras = new ArrayList<>(plan.cameraPhrases().size());
		for (ChoreographyPlan.CameraPhrase camera : plan.cameraPhrases()) {
			if (ReferenceContributorSupport.isStageObjectSubject(camera.subjectKind())
				&& fromIds.contains(camera.subjectRef())) {
				changed = true;
				String replacementId = toId != null && !toId.isBlank() ? toId : "";
				boolean hasReplacement = !replacementId.isEmpty();
				cameras.add(new ChoreographyPlan.CameraPhrase(
					camera.timeSeconds(),
					camera.action(),
					camera.sectionIndex(),
					hasReplacement ? camera.subjectKind() : CameraSubjectKind.ALL_STAGE_OBJECTS.name(),
					replacementId,
					camera.durationSeconds(),
					camera.framing(),
					camera.movement(),
					camera.easing(),
					camera.beatAligned(),
					camera.timingSnap(),
					camera.transition()
				));
			} else {
				cameras.add(camera);
			}
		}

		List<ChoreographyVfx> vfxList = new ArrayList<>(plan.vfxPhrases().size());
		for (ChoreographyVfx vfx : plan.vfxPhrases()) {
			if (vfx instanceof ChoreographyVfx.ParticleBurst burst) {
				CameraSubject subject = burst.target();
				if (subject != null
					&& ReferenceContributorSupport.isStageObjectKind(subject.kind())
					&& fromIds.contains(subject.refId())) {
					changed = true;
					CameraSubject rewritten = ReferenceContributorSupport.rewriteSubject(subject, fromIds, toId);
					vfxList.add(new ChoreographyVfx.ParticleBurst(
						burst.timeSeconds(),
						burst.name(),
						burst.particleType(),
						rewritten,
						burst.count(),
						burst.spread(),
						burst.speed(),
						burst.sectionIndex()
					));
					continue;
				}
			}
			vfxList.add(vfx);
		}

		List<BuildSequencePlan> buildSequences = remapBuildSequences(plan.buildSequences(), fromIds, toId);
		if (buildSequences != plan.buildSequences()) {
			changed = true;
		}

		if (!changed) return;
		ChoreographyPlan remapped = new ChoreographyPlan(
			plan.sections(),
			roles,
			plan.motionPhrases(),
			cameras,
			vfxList,
			plan.densityCurve(),
			plan.sectionEdits(),
			plan.musicalStructure(),
			plan.spatialMotifPhrases(),
			phrases,
			buildSequences
		);
		timeline.setMetadata(ChoreographyPlanStore.KEY_PLAN, remapped);
		builder.setPreviousPlan(plan);
	}

	@Override
	public void restore(@Nullable Timeline timeline, MutationResult result) {
		if (timeline != null && result.planChanged()) {
			timeline.setMetadata(ChoreographyPlanStore.KEY_PLAN, result.previousPlan());
		}
	}

	private static List<BuildSequencePlan> remapBuildSequences(
		List<BuildSequencePlan> sequences,
		Set<String> fromIds,
		@Nullable String toId
	) {
		if (sequences == null || sequences.isEmpty()) {
			return sequences != null ? sequences : List.of();
		}
		List<BuildSequencePlan> out = new ArrayList<>(sequences.size());
		boolean changed = false;
		for (BuildSequencePlan sequence : sequences) {
			if (sequence == null) continue;
			if (!fromIds.contains(sequence.targetObjectId())) {
				out.add(sequence);
				continue;
			}
			changed = true;
			String newTarget = toId != null && !toId.isBlank() ? toId : "";
			out.add(new BuildSequencePlan(
				sequence.layerId(),
				newTarget,
				sequence.startSeconds(),
				sequence.endSeconds(),
				sequence.mode(),
				sequence.pacing(),
				sequence.dissolve(),
				sequence.trackId(),
				sequence.sectionIndex()
			));
		}
		return changed ? List.copyOf(out) : sequences;
	}

	private static TargetSet rewriteTargetSet(
		@Nullable TargetSet targets,
		Set<String> fromIds,
		@Nullable String toId
	) {
		if (targets == null || targets.isEmpty()) {
			return targets != null ? targets : TargetSet.of();
		}
		List<String> next = new ArrayList<>();
		Set<String> seen = new LinkedHashSet<>();
		boolean changed = false;
		for (String id : targets.objectIds()) {
			if (fromIds.contains(id)) {
				changed = true;
				if (toId != null && !toId.isBlank() && seen.add(toId)) {
					next.add(toId);
				}
			} else if (seen.add(id)) {
				next.add(id);
			}
		}
		return changed ? new TargetSet(next) : targets;
	}
}
