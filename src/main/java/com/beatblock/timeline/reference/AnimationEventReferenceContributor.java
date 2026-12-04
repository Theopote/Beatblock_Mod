package com.beatblock.timeline.reference;

import com.beatblock.timeline.Clip;
import com.beatblock.timeline.EventType;
import com.beatblock.timeline.StageObjectReferenceService.EventTargetPatch;
import com.beatblock.timeline.StageObjectReferenceService.MutationResult;
import com.beatblock.timeline.StageObjectReferenceService.ReferenceType;
import com.beatblock.timeline.StageObjectReferenceService.StageObjectReference;
import com.beatblock.timeline.Timeline;
import com.beatblock.timeline.TimelineEvent;
import com.beatblock.timeline.Track;
import org.jspecify.annotations.Nullable;

import java.util.List;
import java.util.Set;

/** StageObject references stored in {@link EventType#ANIMATION} timeline events. */
public final class AnimationEventReferenceContributor implements StageObjectReferenceContributor {

	private static final Set<ReferenceType> TYPES = Set.of(ReferenceType.ANIMATION_EVENT);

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
		for (Track track : timeline.getTracks()) {
			if (track == null || !Timeline.isAnimationEventsTrackId(track.getId())) continue;
			for (Clip clip : track.getClips()) {
				if (clip == null) continue;
				for (TimelineEvent event : clip.getEvents()) {
					if (event == null || event.getType() != EventType.ANIMATION) continue;
					String target = ReferenceContributorSupport.stringParam(event.getParameter("targetObject"));
					if (ReferenceContributorSupport.matchesTarget(filterIds, target)) {
						out.add(new StageObjectReference(ReferenceType.ANIMATION_EVENT, event.getId(), target));
					}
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
		boolean anyChanged = false;
		for (Track track : timeline.getTracks()) {
			if (track == null || !Timeline.isAnimationEventsTrackId(track.getId())) continue;
			boolean trackDirty = false;
			for (Clip clip : track.getClips()) {
				if (clip == null) continue;
				for (TimelineEvent event : clip.getEvents()) {
					if (event == null || event.getType() != EventType.ANIMATION) continue;
					String previous = ReferenceContributorSupport.stringParam(event.getParameter("targetObject"));
					if (!fromIds.contains(previous)) continue;
					builder.addEventPatch(new EventTargetPatch(track.getId(), clip.getId(), event.getId(), previous));
					event.setParameter("targetObject", toId != null ? toId : "");
					trackDirty = true;
					anyChanged = true;
				}
			}
			if (trackDirty) {
				timeline.markAnimationEventsDirty(track.getId());
			}
		}
		if (anyChanged) {
			timeline.markAnimationEventsDirty();
		}
	}

	@Override
	public void restore(@Nullable Timeline timeline, MutationResult result) {
		if (timeline == null) return;
		for (EventTargetPatch patch : result.eventPatches()) {
			Track track = timeline.getTrack(patch.trackId());
			if (track == null) continue;
			Clip clip = track.getClip(patch.clipId());
			if (clip == null) continue;
			TimelineEvent event = clip.getEvent(patch.eventId());
			if (event == null) continue;
			event.setParameter("targetObject", patch.previousTargetObjectId());
			timeline.markAnimationEventsDirty(patch.trackId());
		}
	}
}
