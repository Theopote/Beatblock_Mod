package com.beatblock.timeline;

import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;

/**
 * 轨道：一条时间线轨道，包含多个 Clip；AUDIO 类型另有 AudioTrackData。
 */
public class Track {

	private volatile String id;
	private volatile String name;
	private volatile TrackType type;
	private volatile List<Clip> clips = List.of();
	private final Object clipsLock = new Object();
	private volatile boolean enabled = true;
	private volatile boolean muted = false;
	private volatile boolean soloed = false;
	private volatile boolean locked = false;
	private volatile @Nullable AudioTrackData audioData;

	public Track() { this("", "", TrackType.ANIMATION); }

	public Track(@Nullable String id, @Nullable String name, @Nullable TrackType type) {
		this.id = id != null ? id : "";
		this.name = name != null ? name : "";
		this.type = type != null ? type : TrackType.ANIMATION;
		if (this.type == TrackType.AUDIO) this.audioData = new AudioTrackData();
	}

	public @NonNull String getId() { return id; }
	public void setId(@Nullable String id) { this.id = id != null ? id : ""; }
	public @NonNull String getName() { return name; }
	public void setName(@Nullable String name) { this.name = name != null ? name : ""; }
	public @NonNull TrackType getType() { return type; }
	public void setType(@Nullable TrackType type) { this.type = type != null ? type : TrackType.ANIMATION; }
	public @NonNull List<Clip> getClips() { return clips; }
	public void addClip(@Nullable Clip clip) {
		if (clip == null) return;
		synchronized (clipsLock) {
			List<Clip> updated = new ArrayList<>(clips);
			updated.add(clip);
			clips = List.copyOf(updated);
		}
	}
	public boolean removeClip(@Nullable String clipId) {
		synchronized (clipsLock) {
			List<Clip> updated = new ArrayList<>();
			boolean removed = false;
			for (Clip clip : clips) {
				if (clipId != null && clipId.equals(clip.getId())) {
					removed = true;
				} else {
					updated.add(clip);
				}
			}
			if (removed) clips = List.copyOf(updated);
			return removed;
		}
	}
	public @Nullable Clip getClip(@Nullable String clipId) {
		for (Clip c : clips) if (clipId != null && clipId.equals(c.getId())) return c;
		return null;
	}
	public boolean isEnabled() { return enabled; }
	public void setEnabled(boolean enabled) { this.enabled = enabled; }
	public boolean isMuted() { return muted; }
	public void setMuted(boolean muted) { this.muted = muted; }
	public boolean isSoloed() { return soloed; }
	public void setSoloed(boolean soloed) { this.soloed = soloed; }
	public boolean isLocked() { return locked; }
	public void setLocked(boolean locked) { this.locked = locked; }
	public @Nullable AudioTrackData getAudioData() { return audioData; }
	public void setAudioData(@Nullable AudioTrackData audioData) { this.audioData = audioData; }
}
