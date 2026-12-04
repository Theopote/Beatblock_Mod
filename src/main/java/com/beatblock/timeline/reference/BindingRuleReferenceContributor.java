package com.beatblock.timeline.reference;

import com.beatblock.timeline.StageObjectReferenceService.MutationResult;
import com.beatblock.timeline.StageObjectReferenceService.ReferenceType;
import com.beatblock.timeline.StageObjectReferenceService.StageObjectReference;
import com.beatblock.timeline.Timeline;
import com.beatblock.timeline.binding.AnimationBindingEngine;
import com.beatblock.timeline.binding.AnimationBindingRule;
import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** StageObject references stored in {@link AnimationBindingRule} lists. */
public final class BindingRuleReferenceContributor implements StageObjectReferenceContributor {

	private static final Set<ReferenceType> TYPES = Set.of(ReferenceType.BINDING_RULE);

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
		if (timeline == null) return;
		for (AnimationBindingRule rule : AnimationBindingEngine.loadRules(timeline)) {
			String target = rule.targetObjectId();
			if (ReferenceContributorSupport.matchesTarget(filterIds, target)) {
				out.add(new StageObjectReference(ReferenceType.BINDING_RULE, rule.id(), target));
			}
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
		List<AnimationBindingRule> rules = AnimationBindingEngine.loadRules(timeline);
		if (rules.isEmpty()) return;
		boolean changed = false;
		List<Map<String, Object>> previousEncoded = new ArrayList<>(rules.size());
		List<AnimationBindingRule> next = new ArrayList<>(rules.size());
		for (AnimationBindingRule rule : rules) {
			previousEncoded.add(rule.toMap());
			String target = rule.targetObjectId();
			if (fromIds.contains(target)) {
				changed = true;
				String rewritten = toId != null ? toId : "";
				if (rewritten.isBlank()) {
					// Drop invalid unbound rules from the active set.
					continue;
				}
				next.add(copyRuleWithTarget(rule, rewritten));
			} else {
				next.add(rule);
			}
		}
		if (!changed) return;
		AnimationBindingEngine.saveRules(timeline, next);
		builder.setPreviousBindingRulesEncoded(previousEncoded);
	}

	@Override
	public void restore(@Nullable Timeline timeline, MutationResult result) {
		List<Map<String, Object>> previousRules = result.previousBindingRulesEncoded();
		if (timeline == null || previousRules == null) return;
		List<AnimationBindingRule> rules = new ArrayList<>(previousRules.size());
		for (Map<String, Object> encoded : previousRules) {
			AnimationBindingRule rule = AnimationBindingRule.fromMap(encoded);
			if (rule != null) {
				rules.add(rule);
			}
		}
		AnimationBindingEngine.saveRules(timeline, rules);
	}

	private static AnimationBindingRule copyRuleWithTarget(AnimationBindingRule rule, String targetObjectId) {
		return AnimationBindingRule.builder()
			.id(rule.id())
			.name(rule.name())
			.enabled(rule.enabled())
			.sourceFeatureKey(rule.sourceFeatureKey())
			.animationTypeId(rule.animationTypeId())
			.actionMode(rule.actionMode())
			.targetObjectId(targetObjectId)
			.energyThreshold(rule.energyThreshold())
			.energyScale(rule.energyScale())
			.durationSeconds(rule.durationSeconds())
			.cooldownSeconds(rule.cooldownSeconds())
			.probability(rule.probability())
			.spatialMode(rule.spatialMode())
			.sequentialDelaySeconds(rule.sequentialDelaySeconds())
			.sectionFilter(rule.sectionFilter())
			.extraParams(rule.extraParams())
			.build();
	}
}
