package com.beatblock.timeline.reference;

import com.beatblock.automap.AutoMapConfig;
import com.beatblock.automap.AutoMapRule;
import com.beatblock.automap.choreography.ChoreographyPlanStore;
import com.beatblock.timeline.StageObjectReferenceService.MutationResult;
import com.beatblock.timeline.StageObjectReferenceService.ReferenceType;
import com.beatblock.timeline.StageObjectReferenceService.StageObjectReference;
import com.beatblock.timeline.Timeline;
import org.jspecify.annotations.Nullable;

import java.util.List;
import java.util.Map;
import java.util.Set;

/** StageObject references stored in {@link AutoMapConfig} rules and feature target mappings. */
public final class AutoMapConfigReferenceContributor implements StageObjectReferenceContributor {

	private static final Set<ReferenceType> TYPES = Set.of(
		ReferenceType.AUTOMAP_RULE,
		ReferenceType.AUTOMAP_FEATURE_TARGET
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
		AutoMapConfig config = timeline != null ? ChoreographyPlanStore.loadConfig(timeline) : null;
		if (config == null) return;
		int ruleIndex = 0;
		for (AutoMapRule rule : config.getRules()) {
			String target = rule.getTargetObjectId();
			if (target != null && ReferenceContributorSupport.matchesTarget(filterIds, target)) {
				out.add(new StageObjectReference(
					ReferenceType.AUTOMAP_RULE,
					rule.getFeatureKey() + "#" + ruleIndex,
					target
				));
			}
			ruleIndex++;
		}
		for (Map.Entry<String, String> entry : config.getTargetByNormalizedFeature().entrySet()) {
			if (ReferenceContributorSupport.matchesTarget(filterIds, entry.getValue())) {
				out.add(new StageObjectReference(
					ReferenceType.AUTOMAP_FEATURE_TARGET,
					entry.getKey(),
					entry.getValue()
				));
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
		AutoMapConfig config = ChoreographyPlanStore.loadConfig(timeline);
		if (config == null) return;

		boolean changed = false;
		AutoMapConfig.Builder nextConfig = AutoMapConfig.builder()
			.defaultHeightMultiplier(config.getDefaultHeightMultiplier())
			.minGapSeconds(config.getMinGapSeconds());
		for (AutoMapRule rule : config.getRules()) {
			String target = rule.getTargetObjectId();
			if (target != null && fromIds.contains(target)) {
				changed = true;
				String rewritten = toId != null && !toId.isBlank() ? toId : null;
				nextConfig.rule(new AutoMapRule(
					rule.getFeatureKey(),
					rule.getMinEnergy(),
					rule.getAnimationTypeId(),
					rule.getDurationSeconds(),
					rule.isUseEnergyForHeight(),
					rule.getHeightMultiplier(),
					rule.getMinGapSeconds(),
					rewritten,
					rule.getTimingSnap()
				));
			} else {
				nextConfig.rule(rule);
			}
		}
		for (Map.Entry<String, String> entry : config.getTargetByNormalizedFeature().entrySet()) {
			if (fromIds.contains(entry.getValue())) {
				changed = true;
				if (toId != null && !toId.isBlank()) {
					nextConfig.targetForFeature(entry.getKey(), toId);
				}
			} else {
				nextConfig.targetForFeature(entry.getKey(), entry.getValue());
			}
		}
		if (!changed) return;
		timeline.setMetadata(ChoreographyPlanStore.KEY_CONFIG, nextConfig.build());
		builder.setPreviousConfig(config);
	}

	@Override
	public void restore(@Nullable Timeline timeline, MutationResult result) {
		if (timeline != null && result.configChanged()) {
			timeline.setMetadata(ChoreographyPlanStore.KEY_CONFIG, result.previousConfig());
		}
	}
}
