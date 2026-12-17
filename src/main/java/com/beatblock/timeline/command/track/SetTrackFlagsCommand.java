package com.beatblock.timeline.command.track;

import com.beatblock.timeline.Timeline;
import com.beatblock.timeline.Track;
import com.beatblock.timeline.command.Command;
import org.jspecify.annotations.Nullable;

/** EE.1: mute / solo / lock / enabled with compile invalidation where needed. */
public final class SetTrackFlagsCommand implements Command {

	public record Flags(boolean enabled, boolean muted, boolean soloed, boolean locked) {}

	private final Timeline timeline;
	private final String trackId;
	private final Flags flags;
	private @Nullable Flags previous;

	public SetTrackFlagsCommand(Timeline timeline, String trackId, Flags flags) {
		this.timeline = timeline;
		this.trackId = trackId;
		this.flags = flags;
	}

	@Override
	public void execute() {
		if (timeline == null) return;
		Track track = timeline.getTrack(trackId);
		if (track == null) return;
		previous = new Flags(track.isEnabled(), track.isMuted(), track.isSoloed(), track.isLocked());
		apply(track, flags);
		invalidateIfNeeded(track, previous, flags);
	}

	@Override
	public void undo() {
		if (timeline == null || previous == null) return;
		Track track = timeline.getTrack(trackId);
		if (track == null) return;
		Flags current = new Flags(track.isEnabled(), track.isMuted(), track.isSoloed(), track.isLocked());
		apply(track, previous);
		invalidateIfNeeded(track, current, previous);
		previous = null;
	}

	private void apply(Track track, Flags f) {
		track.setEnabled(f.enabled());
		track.setMuted(f.muted());
		track.setSoloed(f.soloed());
		track.setLocked(f.locked());
	}

	private void invalidateIfNeeded(Track track, Flags before, Flags after) {
		if (before.enabled() != after.enabled() || before.muted() != after.muted()) {
			timeline.markAnimationEventsDirty(track.getId());
		}
		timeline.bumpDocumentGeneration();
	}
}