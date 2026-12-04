package com.beatblock.timeline.reference;

import com.beatblock.automap.AutoMapConfig;
import com.beatblock.automap.choreography.ChoreographyPlan;
import com.beatblock.timeline.StageObjectReferenceService.CameraSegmentPatch;
import com.beatblock.timeline.StageObjectReferenceService.EventTargetPatch;
import com.beatblock.timeline.StageObjectReferenceService.GlobalEventPatch;
import com.beatblock.timeline.StageObjectReferenceService.MutationResult;
import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Short-lived accumulator used by {@link StageObjectReferenceContributor} instances during a single
 * {@code remap} / {@code clear} transaction to assemble an immutable {@link MutationResult}.
 */
public final class ReferenceMutationBuilder {

	private final List<EventTargetPatch> eventPatches = new ArrayList<>();
	private final List<CameraSegmentPatch> cameraPatches = new ArrayList<>();
	private final List<GlobalEventPatch> globalEventPatches = new ArrayList<>();
	private @Nullable List<Map<String, Object>> previousBindingRulesEncoded;
	private @Nullable ChoreographyPlan previousPlan;
	private boolean planChanged;
	private @Nullable AutoMapConfig previousConfig;
	private boolean configChanged;
	private @Nullable List<String> previousAutoMapSettingsTargets;
	private boolean autoMapSettingsChanged;

	public void addEventPatch(EventTargetPatch patch) {
		eventPatches.add(patch);
	}

	public void addCameraPatch(CameraSegmentPatch patch) {
		cameraPatches.add(patch);
	}

	public void addGlobalEventPatch(GlobalEventPatch patch) {
		globalEventPatches.add(patch);
	}

	public void setPreviousBindingRulesEncoded(List<Map<String, Object>> encodedRules) {
		List<Map<String, Object>> copied = new ArrayList<>(encodedRules.size());
		for (Map<String, Object> map : encodedRules) {
			copied.add(map != null ? Map.copyOf(map) : Map.of());
		}
		this.previousBindingRulesEncoded = List.copyOf(copied);
	}

	public void setPreviousPlan(@Nullable ChoreographyPlan previousPlan) {
		this.previousPlan = previousPlan;
		this.planChanged = true;
	}

	public void setPreviousConfig(@Nullable AutoMapConfig previousConfig) {
		this.previousConfig = previousConfig;
		this.configChanged = true;
	}

	public void setPreviousAutoMapSettingsTargets(List<String> previousTargets) {
		this.previousAutoMapSettingsTargets = List.copyOf(previousTargets);
		this.autoMapSettingsChanged = true;
	}

	public MutationResult build() {
		return new MutationResult(
			eventPatches,
			cameraPatches,
			globalEventPatches,
			previousBindingRulesEncoded,
			previousPlan,
			planChanged,
			previousConfig,
			configChanged,
			previousAutoMapSettingsTargets,
			autoMapSettingsChanged
		);
	}
}
