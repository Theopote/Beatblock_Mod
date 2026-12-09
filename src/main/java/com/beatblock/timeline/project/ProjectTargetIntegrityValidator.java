package com.beatblock.timeline.project;

import com.beatblock.engine.StageObjectSystem;
import com.beatblock.engine.layer.BuildLayerBindingSupport;
import com.beatblock.engine.layer.BuildLayerBindingSupport.BindingIssue;
import com.beatblock.timeline.StageObjectReferenceService;
import com.beatblock.timeline.Timeline;

import org.jspecify.annotations.Nullable;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * 工程打开后校验 Timeline / AutoMap / 编舞等对 StageObject 的引用是否可解析，
 * 并汇总 BuildLayer 绑定诊断（BB-209）。
 */
public final class ProjectTargetIntegrityValidator {

	public record Report(
		Set<String> missingStageObjectIds,
		StageObjectReferenceService.ReferenceSummary danglingReferences,
		List<BindingIssue> bindingIssues
	) {
		public Report {
			missingStageObjectIds = missingStageObjectIds != null
				? Set.copyOf(missingStageObjectIds) : Set.of();
			bindingIssues = bindingIssues != null ? List.copyOf(bindingIssues) : List.of();
		}

		public Report(
			Set<String> missingStageObjectIds,
			StageObjectReferenceService.ReferenceSummary danglingReferences
		) {
			this(missingStageObjectIds, danglingReferences, List.of());
		}

		public boolean hasBrokenReferences() {
			return !missingStageObjectIds.isEmpty();
		}

		public boolean hasBindingIssues() {
			return bindingIssues != null && !bindingIssues.isEmpty();
		}

		public int danglingReferenceCount() {
			return danglingReferences != null ? danglingReferences.count() : 0;
		}

		public int bindingIssueCount() {
			return bindingIssues != null ? bindingIssues.size() : 0;
		}

		public static Report clean() {
			return new Report(Set.of(), new StageObjectReferenceService.ReferenceSummary(List.of()), List.of());
		}

		public Report withBindingIssues(@Nullable List<BindingIssue> issues) {
			return new Report(
				missingStageObjectIds,
				danglingReferences,
				issues != null ? issues : List.of()
			);
		}
	}

	private ProjectTargetIntegrityValidator() {}

	public static Report validate(
		@Nullable Timeline timeline,
		@Nullable StageObjectSystem stageObjectSystem
	) {
		return validate(timeline, stageObjectSystem, List.of());
	}

	public static Report validate(
		@Nullable Timeline timeline,
		@Nullable StageObjectSystem stageObjectSystem,
		@Nullable List<BindingIssue> bindingIssues
	) {
		List<BindingIssue> issues = bindingIssues != null ? bindingIssues : List.of();
		if (timeline == null || stageObjectSystem == null) {
			return new Report(Set.of(), new StageObjectReferenceService.ReferenceSummary(List.of()), issues);
		}
		Set<String> referenced = StageObjectReferenceService.collectReferencedStageObjectIds(timeline);
		Set<String> missing = new LinkedHashSet<>();
		for (String id : referenced) {
			if (id != null && !id.isBlank() && stageObjectSystem.get(id) == null) {
				missing.add(id);
			}
		}
		if (missing.isEmpty()) {
			return new Report(Set.of(), new StageObjectReferenceService.ReferenceSummary(List.of()), issues);
		}
		StageObjectReferenceService.ReferenceSummary dangling =
			StageObjectReferenceService.find(timeline, missing);
		return new Report(missing, dangling, issues);
	}
}
