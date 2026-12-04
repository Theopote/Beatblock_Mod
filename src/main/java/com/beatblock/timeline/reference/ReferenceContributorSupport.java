package com.beatblock.timeline.reference;

import com.beatblock.automap.camera.CameraSegmentSemantics;
import com.beatblock.automap.camera.CameraSubject;
import com.beatblock.automap.camera.CameraSubjectKind;
import org.jspecify.annotations.Nullable;

import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/** Shared matching and subject-rewriting helpers for {@link StageObjectReferenceContributor}s. */
final class ReferenceContributorSupport {

	private ReferenceContributorSupport() {}

	static boolean matchesTarget(@Nullable Set<String> ids, @Nullable String target) {
		if (target == null || target.isBlank()) {
			return false;
		}
		return ids == null || ids.contains(target);
	}

	static boolean isStageObjectKind(CameraSubjectKind kind) {
		return kind == CameraSubjectKind.STAGE_OBJECT || kind == CameraSubjectKind.ANIMATED_TARGET;
	}

	static boolean isStageObjectSubject(@Nullable String subjectKind) {
		if (subjectKind == null || subjectKind.isBlank()) {
			return false;
		}
		try {
			return isStageObjectKind(CameraSubjectKind.valueOf(subjectKind));
		} catch (IllegalArgumentException ex) {
			return false;
		}
	}

	static String stringParam(@Nullable Object raw) {
		if (raw == null) {
			return "";
		}
		return String.valueOf(raw).trim();
	}

	static CameraSubject rewriteSubject(CameraSubject subject, Set<String> fromIds, @Nullable String toId) {
		if (!isStageObjectKind(subject.kind()) || !fromIds.contains(subject.refId())) {
			return subject;
		}
		if (toId == null || toId.isBlank()) {
			return CameraSubject.allStageObjects();
		}
		return subject.kind() == CameraSubjectKind.ANIMATED_TARGET
			? CameraSubject.animatedTarget(toId)
			: CameraSubject.stageObject(toId);
	}

	static @Nullable CameraSubject parseFollowSubject(@Nullable Map<String, Object> params) {
		if (params == null) {
			return null;
		}
		String kindRaw = stringParam(params.get(CameraSegmentSemantics.KEY_FOLLOW_SUBJECT_KIND));
		if (kindRaw.isBlank()) {
			return null;
		}
		CameraSubjectKind kind;
		try {
			kind = CameraSubjectKind.valueOf(kindRaw.toUpperCase(Locale.ROOT));
		} catch (IllegalArgumentException ex) {
			return null;
		}
		if (!isStageObjectKind(kind)) {
			return null;
		}
		String ref = stringParam(params.get(CameraSegmentSemantics.KEY_FOLLOW_SUBJECT_REF));
		return kind == CameraSubjectKind.ANIMATED_TARGET
			? CameraSubject.animatedTarget(ref)
			: CameraSubject.stageObject(ref);
	}

	static Map<String, Object> rewriteFollowSubjectParams(
		Map<String, Object> previous,
		CameraSubject follow,
		Set<String> fromIds,
		@Nullable String toId
	) {
		CameraSubject rewritten = rewriteSubject(follow, fromIds, toId);
		Map<String, Object> next = new LinkedHashMap<>(previous);
		next.put(CameraSegmentSemantics.KEY_FOLLOW_SUBJECT_KIND, rewritten.kind().name());
		if (rewritten.refId().isBlank()) {
			next.remove(CameraSegmentSemantics.KEY_FOLLOW_SUBJECT_REF);
		} else {
			next.put(CameraSegmentSemantics.KEY_FOLLOW_SUBJECT_REF, rewritten.refId());
		}
		return next;
	}
}
