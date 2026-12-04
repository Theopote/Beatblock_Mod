package com.beatblock.timeline.reference;

import com.beatblock.automap.engine.AutoMapSettings;
import com.beatblock.automap.engine.AutoMapSettingsStore;
import com.beatblock.timeline.StageObjectReferenceService.MutationResult;
import com.beatblock.timeline.StageObjectReferenceService.ReferenceType;
import com.beatblock.timeline.StageObjectReferenceService.StageObjectReference;
import com.beatblock.timeline.Timeline;
import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/** StageObject references stored in session-level {@link AutoMapSettings}. */
public final class AutoMapSettingsReferenceContributor implements StageObjectReferenceContributor {

	private static final Set<ReferenceType> TYPES = Set.of(ReferenceType.AUTOMAP_SETTINGS);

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
		AutoMapSettings settings = AutoMapSettingsStore.current();
		for (String target : settings.getTargetObjectIds()) {
			if (ReferenceContributorSupport.matchesTarget(filterIds, target)) {
				out.add(new StageObjectReference(ReferenceType.AUTOMAP_SETTINGS, "session", target));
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
		AutoMapSettings settings = AutoMapSettingsStore.current();
		List<String> previous = settings.getTargetObjectIds();
		boolean touched = false;
		List<String> next = new ArrayList<>();
		Set<String> seen = new LinkedHashSet<>();
		for (String id : previous) {
			if (fromIds.contains(id)) {
				touched = true;
				if (toId != null && !toId.isBlank() && seen.add(toId)) {
					next.add(toId);
				}
			} else if (seen.add(id)) {
				next.add(id);
			}
		}
		if (!touched) return;
		settings.setTargetObjectIds(next);
		builder.setPreviousAutoMapSettingsTargets(previous);
	}

	@Override
	public void restore(@Nullable Timeline timeline, MutationResult result) {
		List<String> previousTargets = result.previousAutoMapSettingsTargets();
		if (result.autoMapSettingsChanged() && previousTargets != null) {
			AutoMapSettingsStore.current().setTargetObjectIds(previousTargets);
		}
	}
}
