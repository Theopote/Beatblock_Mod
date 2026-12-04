package com.beatblock.timeline.reference;

import com.beatblock.timeline.StageObjectReferenceService.MutationResult;
import com.beatblock.timeline.StageObjectReferenceService.ReferenceType;
import com.beatblock.timeline.StageObjectReferenceService.StageObjectReference;
import com.beatblock.timeline.Timeline;
import org.jspecify.annotations.Nullable;

import java.util.List;
import java.util.Set;

/**
 * Plugin contract for a single StageObject reference domain (e.g. animation events,
 * binding rules, choreography plans, camera segments, global VFX, or AutoMap settings).
 * <p>
 * Every {@link ReferenceType} must be owned by exactly one registered contributor so that
 * {@code find} / {@code findAllReferences} / {@code remap} / {@code clear} / {@code restore}
 * remain permanently in sync whenever a new target-bearing field is introduced.
 */
public interface StageObjectReferenceContributor {

	/** Reference types owned by this contributor. */
	Set<ReferenceType> supportedTypes();

	/**
	 * Collect references from this domain. When {@code filterIds} is {@code null}, collect all.
	 */
	void collect(
		@Nullable Timeline timeline,
		@Nullable Set<String> filterIds,
		List<StageObjectReference> out
	);

	/**
	 * Rewrite matching StageObject ids to {@code toId}, or clear/unbind them when {@code toId == null},
	 * recording undo snapshots into {@code builder}.
	 */
	void mutate(
		@Nullable Timeline timeline,
		Set<String> fromIds,
		@Nullable String toId,
		ReferenceMutationBuilder builder
	);

	/**
	 * Undo a prior {@link #mutate} using the snapshots stored in {@code result}.
	 */
	void restore(@Nullable Timeline timeline, MutationResult result);
}
