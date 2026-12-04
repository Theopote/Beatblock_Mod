package com.beatblock.timeline.reference;

import com.beatblock.automap.camera.CameraSubject;
import com.beatblock.timeline.Clip;
import com.beatblock.timeline.EventType;
import com.beatblock.timeline.StageObjectReferenceService.GlobalEventPatch;
import com.beatblock.timeline.StageObjectReferenceService.MutationResult;
import com.beatblock.timeline.StageObjectReferenceService.ReferenceType;
import com.beatblock.timeline.StageObjectReferenceService.StageObjectReference;
import com.beatblock.timeline.Timeline;
import com.beatblock.timeline.TimelineEvent;
import com.beatblock.timeline.Track;
import org.jspecify.annotations.Nullable;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** StageObject references stored in {@link EventType#GLOBAL} VFX particle follow subjects. */
public final class GlobalVfxReferenceContributor implements StageObjectReferenceContributor {

	private static final Set<ReferenceType> TYPES = Set.of(ReferenceType.GLOBAL_VFX_PARTICLE);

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
		Track track = timeline.getTrack(Timeline.TRACK_ID_GLOBAL);
		if (track == null) return;
		for (Clip clip : track.getClips()) {
			if (clip == null) continue;
			for (TimelineEvent event : clip.getEvents()) {
				if (event == null || event.getType() != EventType.GLOBAL) continue;
				CameraSubject follow = ReferenceContributorSupport.parseFollowSubject(event.getParameters());
				if (follow != null
					&& ReferenceContributorSupport.isStageObjectKind(follow.kind())
					&& ReferenceContributorSupport.matchesTarget(filterIds, follow.refId())) {
					out.add(new StageObjectReference(
						ReferenceType.GLOBAL_VFX_PARTICLE,
						event.getId(),
						follow.refId()
					));
				}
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
		Track track = timeline.getTrack(Timeline.TRACK_ID_GLOBAL);
		if (track == null) return;
		for (Clip clip : track.getClips()) {
			if (clip == null) continue;
			for (TimelineEvent event : clip.getEvents()) {
				if (event == null || event.getType() != EventType.GLOBAL) continue;
				CameraSubject follow = ReferenceContributorSupport.parseFollowSubject(event.getParameters());
				if (follow == null
					|| !ReferenceContributorSupport.isStageObjectKind(follow.kind())
					|| !fromIds.contains(follow.refId())) {
					continue;
				}
				Map<String, Object> previous = new LinkedHashMap<>(event.getParameters());
				builder.addGlobalEventPatch(new GlobalEventPatch(clip.getId(), event.getId(), previous));
				event.setParameters(
					ReferenceContributorSupport.rewriteFollowSubjectParams(previous, follow, fromIds, toId)
				);
			}
		}
	}

	@Override
	public void restore(@Nullable Timeline timeline, MutationResult result) {
		if (timeline == null) return;
		Track track = timeline.getTrack(Timeline.TRACK_ID_GLOBAL);
		if (track == null) return;
		for (GlobalEventPatch patch : result.globalEventPatches()) {
			Clip clip = track.getClip(patch.clipId());
			if (clip == null) continue;
			TimelineEvent event = clip.getEvent(patch.eventId());
			if (event == null) continue;
			event.setParameters(patch.previousParameters());
		}
	}
}
