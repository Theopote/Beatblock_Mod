package com.beatblock.timeline;

import com.beatblock.automap.AutoMapConfig;
import com.beatblock.automap.camera.CameraSubject;
import com.beatblock.automap.choreography.ChoreographyPlan;
import com.beatblock.timeline.reference.AnimationEventReferenceContributor;
import com.beatblock.timeline.reference.AutoMapConfigReferenceContributor;
import com.beatblock.timeline.reference.AutoMapSettingsReferenceContributor;
import com.beatblock.timeline.reference.BindingRuleReferenceContributor;
import com.beatblock.timeline.reference.CameraSegmentReferenceContributor;
import com.beatblock.timeline.reference.ChoreographyPlanReferenceContributor;
import com.beatblock.timeline.reference.GlobalVfxReferenceContributor;
import com.beatblock.timeline.reference.ReferenceMutationBuilder;
import com.beatblock.timeline.reference.StageObjectReferenceContributor;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Unified StageObject reference graph over Timeline + session AutoMap settings.
 * <p>
 * Aggregates registered {@link StageObjectReferenceContributor} plugins to perform
 * {@code find} / {@code findAllReferences} / {@code remap} (merge) / {@code clear} (delete) /
 * {@code restore} (undo) consistently across every target-bearing domain.
 * <p>
 * <b>Maintenance rule:</b> any new persisted field that stores {@code targetObjectId},
 * {@code subjectObjectId}, or a collection of StageObject target ids must be covered by
 * a {@link StageObjectReferenceContributor} registered in {@link #CONTRIBUTORS}.
 */
public final class StageObjectReferenceService {

	public enum ReferenceType {
		ANIMATION_EVENT,
		BINDING_RULE,
		STAGE_ROLE,
		GRAMMAR_TARGET,
		AUTOMAP_RULE,
		AUTOMAP_FEATURE_TARGET,
		CAMERA_PHRASE,
		VFX_TARGET,
		GLOBAL_VFX_PARTICLE,
		CAMERA_SEGMENT,
		AUTOMAP_SETTINGS
	}

	public record StageObjectReference(
		@NonNull ReferenceType type,
		@NonNull String ownerId,
		@NonNull String targetObjectId
	) {}

	public record ReferenceSummary(@NonNull List<StageObjectReference> references) {
		public ReferenceSummary {
			references = references != null ? List.copyOf(references) : List.of();
		}

		public boolean isEmpty() {
			return references.isEmpty();
		}

		public int count() {
			return references.size();
		}

		public int countOf(ReferenceType type) {
			int n = 0;
			for (StageObjectReference ref : references) {
				if (ref.type() == type) n++;
			}
			return n;
		}

		/**
		 * Counts by reference type for UI localization (callers resolve labels via BBTexts).
		 */
		public Map<ReferenceType, Integer> countsByType() {
			Map<ReferenceType, Integer> out = new EnumMap<>(ReferenceType.class);
			for (StageObjectReference ref : references) {
				out.merge(ref.type(), 1, Integer::sum);
			}
			return out;
		}
	}

	public record EventTargetPatch(
		@NonNull String trackId,
		@NonNull String clipId,
		@NonNull String eventId,
		@NonNull String previousTargetObjectId
	) {}

	public static final class CameraSegmentPatch {
		private final @NonNull String clipId;
		private final @NonNull String eventId;
		private final @NonNull Map<String, Object> previousParameters;

		public CameraSegmentPatch(
			@NonNull String clipId,
			@NonNull String eventId,
			@Nullable Map<String, Object> previousParameters
		) {
			this.clipId = clipId != null ? clipId : "";
			this.eventId = eventId != null ? eventId : "";
			this.previousParameters = previousParameters != null ? Map.copyOf(previousParameters) : Map.of();
		}

		public @NonNull String clipId() { return clipId; }
		public @NonNull String eventId() { return eventId; }
		public @NonNull Map<String, Object> previousParameters() { return Map.copyOf(previousParameters); }
	}

	public static final class GlobalEventPatch {
		private final @NonNull String clipId;
		private final @NonNull String eventId;
		private final @NonNull Map<String, Object> previousParameters;

		public GlobalEventPatch(
			@NonNull String clipId,
			@NonNull String eventId,
			@Nullable Map<String, Object> previousParameters
		) {
			this.clipId = clipId != null ? clipId : "";
			this.eventId = eventId != null ? eventId : "";
			this.previousParameters = previousParameters != null ? Map.copyOf(previousParameters) : Map.of();
		}

		public @NonNull String clipId() { return clipId; }
		public @NonNull String eventId() { return eventId; }
		public @NonNull Map<String, Object> previousParameters() { return Map.copyOf(previousParameters); }
	}

	/**
	 * Undo payload for {@link #remap} / {@link #clear}.
	 * Nullable snapshot fields mean that store was not mutated.
	 */
	public static final class MutationResult {
		private final @NonNull List<EventTargetPatch> eventPatches;
		private final @NonNull List<CameraSegmentPatch> cameraPatches;
		private final @NonNull List<GlobalEventPatch> globalEventPatches;
		private final @Nullable List<Map<String, Object>> previousBindingRulesEncoded;
		private final @Nullable ChoreographyPlan previousPlan;
		private final boolean planChanged;
		private final @Nullable AutoMapConfig previousConfig;
		private final boolean configChanged;
		private final @Nullable List<String> previousAutoMapSettingsTargets;
		private final boolean autoMapSettingsChanged;

		public MutationResult(
			@Nullable List<EventTargetPatch> eventPatches,
			@Nullable List<CameraSegmentPatch> cameraPatches,
			@Nullable List<Map<String, Object>> previousBindingRulesEncoded,
			@Nullable ChoreographyPlan previousPlan,
			boolean planChanged,
			@Nullable AutoMapConfig previousConfig,
			boolean configChanged,
			@Nullable List<String> previousAutoMapSettingsTargets,
			boolean autoMapSettingsChanged
		) {
			this(
				eventPatches,
				cameraPatches,
				List.of(),
				previousBindingRulesEncoded,
				previousPlan,
				planChanged,
				previousConfig,
				configChanged,
				previousAutoMapSettingsTargets,
				autoMapSettingsChanged
			);
		}

		public MutationResult(
			@Nullable List<EventTargetPatch> eventPatches,
			@Nullable List<CameraSegmentPatch> cameraPatches,
			@Nullable List<GlobalEventPatch> globalEventPatches,
			@Nullable List<Map<String, Object>> previousBindingRulesEncoded,
			@Nullable ChoreographyPlan previousPlan,
			boolean planChanged,
			@Nullable AutoMapConfig previousConfig,
			boolean configChanged,
			@Nullable List<String> previousAutoMapSettingsTargets,
			boolean autoMapSettingsChanged
		) {
			this.eventPatches = eventPatches != null ? List.copyOf(eventPatches) : List.of();
			this.cameraPatches = cameraPatches != null ? List.copyOf(cameraPatches) : List.of();
			this.globalEventPatches = globalEventPatches != null ? List.copyOf(globalEventPatches) : List.of();
			if (previousBindingRulesEncoded != null) {
				List<Map<String, Object>> copied = new ArrayList<>(previousBindingRulesEncoded.size());
				for (Map<String, Object> map : previousBindingRulesEncoded) {
					copied.add(map != null ? Map.copyOf(map) : Map.of());
				}
				this.previousBindingRulesEncoded = List.copyOf(copied);
			} else {
				this.previousBindingRulesEncoded = null;
			}
			this.previousPlan = previousPlan;
			this.planChanged = planChanged;
			this.previousConfig = previousConfig;
			this.configChanged = configChanged;
			this.previousAutoMapSettingsTargets = previousAutoMapSettingsTargets != null
				? List.copyOf(previousAutoMapSettingsTargets) : null;
			this.autoMapSettingsChanged = autoMapSettingsChanged;
		}

		public @NonNull List<EventTargetPatch> eventPatches() { return eventPatches; }
		public @NonNull List<CameraSegmentPatch> cameraPatches() { return cameraPatches; }
		public @NonNull List<GlobalEventPatch> globalEventPatches() { return globalEventPatches; }
		public @Nullable List<Map<String, Object>> previousBindingRulesEncoded() {
			return previousBindingRulesEncoded == null ? null : List.copyOf(previousBindingRulesEncoded);
		}
		public @Nullable ChoreographyPlan previousPlan() { return previousPlan; }
		public boolean planChanged() { return planChanged; }
		public @Nullable AutoMapConfig previousConfig() { return previousConfig; }
		public boolean configChanged() { return configChanged; }
		public @Nullable List<String> previousAutoMapSettingsTargets() {
			return previousAutoMapSettingsTargets == null ? null : List.copyOf(previousAutoMapSettingsTargets);
		}
		public boolean autoMapSettingsChanged() { return autoMapSettingsChanged; }

		public boolean isEmpty() {
			return eventPatches.isEmpty()
				&& cameraPatches.isEmpty()
				&& globalEventPatches.isEmpty()
				&& previousBindingRulesEncoded == null
				&& !planChanged
				&& !configChanged
				&& !autoMapSettingsChanged;
		}
	}

	private static final List<StageObjectReferenceContributor> CONTRIBUTORS = List.of(
		new AnimationEventReferenceContributor(),
		new BindingRuleReferenceContributor(),
		new ChoreographyPlanReferenceContributor(),
		new AutoMapConfigReferenceContributor(),
		new CameraSegmentReferenceContributor(),
		new GlobalVfxReferenceContributor(),
		new AutoMapSettingsReferenceContributor()
	);

	private StageObjectReferenceService() {}

	/** Returns the immutable ordered registry of reference contributors. */
	public static @NonNull List<StageObjectReferenceContributor> contributors() {
		return CONTRIBUTORS;
	}

	public static @NonNull ReferenceSummary find(
		@Nullable Timeline timeline,
		@Nullable Set<String> stageObjectIds
	) {
		if (stageObjectIds == null || stageObjectIds.isEmpty()) {
			return new ReferenceSummary(List.of());
		}
		Set<String> ids = Set.copyOf(stageObjectIds);
		List<StageObjectReference> refs = new ArrayList<>();
		for (StageObjectReferenceContributor contributor : CONTRIBUTORS) {
			contributor.collect(timeline, ids, refs);
		}
		return new ReferenceSummary(refs);
	}

	public static boolean hasReferences(@Nullable Timeline timeline, @Nullable Set<String> stageObjectIds) {
		return !find(timeline, stageObjectIds).isEmpty();
	}

	/** 扫描 Timeline / AutoMap / 编舞中引用的全部 StageObject id（去重）。 */
	public static Set<String> collectReferencedStageObjectIds(@Nullable Timeline timeline) {
		Set<String> ids = new LinkedHashSet<>();
		for (StageObjectReference ref : findAllReferences(timeline).references()) {
			if (ref.targetObjectId() != null && !ref.targetObjectId().isBlank()) {
				ids.add(ref.targetObjectId());
			}
		}
		return Set.copyOf(ids);
	}

	/** 返回 Timeline / AutoMap / 编舞中的全部 StageObject 引用（不按 id 过滤）。 */
	public static @NonNull ReferenceSummary findAllReferences(@Nullable Timeline timeline) {
		List<StageObjectReference> refs = new ArrayList<>();
		for (StageObjectReferenceContributor contributor : CONTRIBUTORS) {
			contributor.collect(timeline, null, refs);
		}
		return new ReferenceSummary(refs);
	}

	/**
	 * Rewrite every matching StageObject id to {@code toId} (merge path).
	 */
	public static @NonNull MutationResult remap(
		@Nullable Timeline timeline,
		@Nullable Set<String> fromIds,
		@Nullable String toId
	) {
		if (fromIds == null || fromIds.isEmpty() || toId == null || toId.isBlank()) {
			return emptyMutation();
		}
		return mutate(timeline, Set.copyOf(fromIds), toId);
	}

	/**
	 * Clear / unbind every matching StageObject id (delete path).
	 * Animation targets become unbound ({@code ""}); list memberships drop the id;
	 * camera/VFX subjects fall back to {@link CameraSubject#allStageObjects()}.
	 */
	public static @NonNull MutationResult clear(
		@Nullable Timeline timeline,
		@Nullable Set<String> stageObjectIds
	) {
		if (stageObjectIds == null || stageObjectIds.isEmpty()) {
			return emptyMutation();
		}
		return mutate(timeline, Set.copyOf(stageObjectIds), null);
	}

	public static void restore(@Nullable Timeline timeline, @Nullable MutationResult result) {
		if (result == null || result.isEmpty()) {
			return;
		}
		for (StageObjectReferenceContributor contributor : CONTRIBUTORS) {
			contributor.restore(timeline, result);
		}
	}

	private static MutationResult emptyMutation() {
		return new MutationResult(List.of(), List.of(), null, null, false, null, false, null, false);
	}

	private static MutationResult mutate(@Nullable Timeline timeline, Set<String> fromIds, @Nullable String toId) {
		ReferenceMutationBuilder builder = new ReferenceMutationBuilder();
		for (StageObjectReferenceContributor contributor : CONTRIBUTORS) {
			contributor.mutate(timeline, fromIds, toId, builder);
		}
		return builder.build();
	}
}
