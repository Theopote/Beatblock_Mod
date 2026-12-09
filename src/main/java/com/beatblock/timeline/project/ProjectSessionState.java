package com.beatblock.timeline.project;

import com.beatblock.timeline.Timeline;
import org.jspecify.annotations.Nullable;

import java.nio.file.Path;

/**
 * Project-level session identity and dirty tracking.
 * <p>
 * Dirty is {@code documentGeneration != savedGeneration}, not Undo stack depth.
 * Mutations bump generation via {@link com.beatblock.timeline.editing.TimelineDocumentChangeNotifier}.
 */
public final class ProjectSessionState {

	private static final ProjectSessionState INSTANCE = new ProjectSessionState();

	private final Object lock = new Object();
	private String projectId = "";
	private @Nullable Path projectPath;
	private long documentGeneration;
	private long savedGeneration;
	/** Bumped on successful New / Open so async edits cannot commit into a later session (BB-228). */
	private long sessionGeneration;

	private ProjectSessionState() {}

	public static ProjectSessionState get() {
		return INSTANCE;
	}

	/** Test-only: reset generations and identity. */
	public static void resetForTests() {
		INSTANCE.resetInternal();
	}

	private void resetInternal() {
		synchronized (lock) {
			projectId = "";
			projectPath = null;
			documentGeneration = 0;
			savedGeneration = 0;
			sessionGeneration = 0;
		}
	}

	public boolean isDirty() {
		synchronized (lock) {
			return documentGeneration != savedGeneration;
		}
	}

	public long documentGeneration() {
		synchronized (lock) {
			return documentGeneration;
		}
	}

	public long savedGeneration() {
		synchronized (lock) {
			return savedGeneration;
		}
	}

	/** Monotone project-session epoch; async callbacks must match before committing (BB-228). */
	public long sessionGeneration() {
		synchronized (lock) {
			return sessionGeneration;
		}
	}

	/** Advance session epoch after a successful New / Open document swap. */
	public long beginNewSession() {
		synchronized (lock) {
			sessionGeneration++;
			return sessionGeneration;
		}
	}

	public String projectId() {
		synchronized (lock) {
			return projectId;
		}
	}

	public @Nullable Path projectPath() {
		synchronized (lock) {
			return projectPath;
		}
	}

	/** String form for UI / metadata; empty when unset. */
	public String projectPathString() {
		synchronized (lock) {
			return projectPath != null ? projectPath.toString() : "";
		}
	}

	/** Called from {@link com.beatblock.timeline.editing.TimelineDocumentChangeNotifier}. */
	public void markDocumentEdited() {
		synchronized (lock) {
			documentGeneration++;
		}
	}

	public void markClean() {
		synchronized (lock) {
			savedGeneration = documentGeneration;
		}
	}

	public void markSaved(@Nullable Path path) {
		synchronized (lock) {
			if (path != null) {
				this.projectPath = path.toAbsolutePath().normalize();
			}
			markClean();
		}
	}

	public void markOpened(@Nullable Path path) {
		synchronized (lock) {
			if (path != null) {
				this.projectPath = path.toAbsolutePath().normalize();
			}
			markClean();
		}
	}

	public void markNewProject() {
		synchronized (lock) {
			this.projectId = java.util.UUID.randomUUID().toString();
			this.projectPath = null;
			sessionGeneration++;
			markClean();
		}
	}

	public void markNewProject(String newProjectId) {
		synchronized (lock) {
			this.projectId = newProjectId != null && !newProjectId.isBlank()
				? newProjectId.trim()
				: java.util.UUID.randomUUID().toString();
			this.projectPath = null;
			sessionGeneration++;
			markClean();
		}
	}

	public void syncIdentity(@Nullable String id, @Nullable String path) {
		synchronized (lock) {
			this.projectId = id != null ? id.trim() : "";
			if (path == null || path.isBlank()) {
				this.projectPath = null;
			} else {
				try {
					this.projectPath = Path.of(path.trim()).toAbsolutePath().normalize();
				} catch (RuntimeException ex) {
					this.projectPath = null;
				}
			}
		}
	}

	public void onProjectSaved(@Nullable String id, @Nullable String path) {
		synchronized (lock) {
			if (id != null && !id.isBlank()) {
				this.projectId = id.trim();
			}
			markSaved(path != null && !path.isBlank() ? Path.of(path) : null);
		}
	}

	public void onProjectOpened(@Nullable String id, @Nullable String path) {
		synchronized (lock) {
			if (id != null && !id.isBlank()) {
				this.projectId = id.trim();
			}
			sessionGeneration++;
			markOpened(path != null && !path.isBlank() ? Path.of(path) : null);
		}
	}

	public void onNewProject(@Nullable String newProjectId) {
		markNewProject(newProjectId != null ? newProjectId : "");
	}

	/** Align the project id at app start; save paths come only from Open / Save As. */
	public void bindFromTimeline(@Nullable Timeline timeline) {
		synchronized (lock) {
			if (timeline == null) {
				projectId = "";
				projectPath = null;
				return;
			}
			Object id = timeline.getMetadata("projectId");
			projectId = id != null ? String.valueOf(id).trim() : "";
			projectPath = null;
		}
	}
}
