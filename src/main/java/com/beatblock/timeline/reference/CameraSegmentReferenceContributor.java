package com.beatblock.timeline.reference;

import com.beatblock.automap.camera.CameraSegmentSemantics;
import com.beatblock.automap.camera.CameraSubject;
import com.beatblock.timeline.Clip;
import com.beatblock.timeline.EventType;
import com.beatblock.timeline.StageObjectReferenceService.CameraSegmentPatch;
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

/** StageObject references stored in {@link EventType#CAMERA_SEGMENT} follow subjects. */
public final class CameraSegmentReferenceContributor implements StageObjectReferenceContributor {

	private static final Set<ReferenceType> TYPES = Set.of(ReferenceType.CAMERA_SEGMENT);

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
		Track track = timeline.getTrack(Timeline.TRACK_ID_CAMERA);
		if (track == null) return;
		for (Clip clip : track.getClips()) {
			if (clip == null) continue;
			for (TimelineEvent event : clip.getEvents()) {
				if (event == null || event.getType() != EventType.CAMERA_SEGMENT) continue;
				CameraSubject follow = CameraSegmentSemantics.followSubjectFrom(event.getParameters());
				if (follow != null
					&& ReferenceContributorSupport.isStageObjectKind(follow.kind())
					&& ReferenceContributorSupport.matchesTarget(filterIds, follow.refId())) {
					out.add(new StageObjectReference(
						ReferenceType.CAMERA_SEGMENT,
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
		Track track = timeline.getTrack(Timeline.TRACK_ID_CAMERA);
		if (track == null) return;
		for (Clip clip : track.getClips()) {
			if (clip == null) continue;
			for (TimelineEvent event : clip.getEvents()) {
				if (event == null || event.getType() != EventType.CAMERA_SEGMENT) continue;
				CameraSubject follow = CameraSegmentSemantics.followSubjectFrom(event.getParameters());
				if (follow == null
					|| !ReferenceContributorSupport.isStageObjectKind(follow.kind())
					|| !fromIds.contains(follow.refId())) {
					continue;
				}
				Map<String, Object> previous = new LinkedHashMap<>(event.getParameters());
				builder.addCameraPatch(new CameraSegmentPatch(clip.getId(), event.getId(), previous));
				event.setParameters(
					ReferenceContributorSupport.rewriteFollowSubjectParams(previous, follow, fromIds, toId)
				);
			}
		}
	}

	@Override
	public void restore(@Nullable Timeline timeline, MutationResult result) {
		if (timeline == null) return;
		Track track = timeline.getTrack(Timeline.TRACK_ID_CAMERA);
		if (track == null) return;
		for (CameraSegmentPatch patch : result.cameraPatches()) {
			Clip clip = track.getClip(patch.clipId());
			if (clip == null) continue;
			TimelineEvent event = clip.getEvent(patch.eventId());
			if (event == null) continue;
			event.setParameters(patch.previousParameters());
		}
	}
}
