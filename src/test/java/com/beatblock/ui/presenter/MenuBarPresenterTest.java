package com.beatblock.ui.presenter;

import com.beatblock.audio.AudioLoader;
import com.beatblock.audio.AudioPathPolicy;
import com.beatblock.audio.PreparedAudio;
import com.beatblock.engine.layer.BuildLayerManager;
import com.beatblock.engine.StageObjectSystem;
import com.beatblock.timeline.Timeline;
import com.beatblock.timeline.TimelineEditor;
import com.beatblock.timeline.WaveformData;
import com.beatblock.timeline.TimelineAnimationEvent;
import com.beatblock.timeline.command.AddTimelineAnimationEventCommand;
import com.beatblock.timeline.editing.TimelineDocumentChangeNotifier;
import com.beatblock.timeline.project.OscProjectStore;
import com.beatblock.timeline.project.ProjectSessionController;
import com.beatblock.timeline.project.ProjectSessionState;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import javax.sound.sampled.AudioFormat;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.function.Supplier;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

class MenuBarPresenterTest {

	private Timeline timeline;
	private TimelineEditor editor;
	private BuildLayerManager layerManager;
	private RecordingAudioLoader audioLoader;
	private MenuBarPresenter presenter;

	@BeforeEach
	void setUp() {
		ProjectSessionState.resetForTests();
		timeline = Timeline.createDefault();
		editor = new TimelineEditor(timeline);
		layerManager = new BuildLayerManager(new StageObjectSystem());
		audioLoader = new RecordingAudioLoader();
		presenter = createPresenter(() -> timeline, () -> audioLoader);
		ProjectSessionState.get().bindFromTimeline(timeline);
		ProjectSessionState.get().markClean();
	}

	@AfterEach
	void tearDown() {
		ProjectSessionState.resetForTests();
	}

	@Test
	void importAudioRejectsEmptyPath() {
		var result = presenter.importAudio("  ");
		assertFalse(result.ok());
		assertEquals(com.beatblock.ui.i18n.BBTexts.get("beatblock.message.path_empty"), result.messageOrEmpty());
	}

	@Test
	void importAudioFailsWhenLoaderReturnsFalse() {
		audioLoader.nextResult = false;
		var result = presenter.importAudio("C:/music/bad.wav");
		assertFalse(result.ok());
		assertEquals(com.beatblock.ui.i18n.BBTexts.get("beatblock.message.import_failed"), result.messageOrEmpty());
	}

	@Test
	void importAudioFailsWhenLoaderUnavailable() {
		var missingLoader = createPresenter(() -> timeline, () -> null);
		assertFalse(missingLoader.importAudio("C:/music/test.wav").ok());
	}

	@Test
	void importAudioDelegatesToLoaderAndMarksDirty() {
		audioLoader.nextResult = true;
		assertFalse(presenter.isDirty());
		var result = presenter.importAudio("C:/music/test.wav");
		assertTrue(result.ok());
		assertEquals("C:/music/test.wav", audioLoader.lastPath);
		assertTrue(presenter.isDirty());
	}

	@Test
	void saveProjectRejectsEmptyPath() {
		assertFalse(presenter.saveProject("").ok());
		assertEquals(com.beatblock.ui.i18n.BBTexts.get("beatblock.message.path_empty"), presenter.saveProject("").messageOrEmpty());
	}

	@Test
	void saveProjectPersistsFileAndClearsDirty(@TempDir Path tempDir) throws Exception {
		Path file = tempDir.resolve("show.osc");
		TimelineDocumentChangeNotifier.notifyDocumentEdited();
		assertTrue(presenter.isDirty());
		var result = presenter.saveAs(file.toString());
		assertTrue(result.ok());
		assertTrue(Files.exists(file));
		assertEquals(file.toString(), presenter.defaultSaveProjectPath());
		assertFalse(presenter.isDirty());
	}

	@Test
	void saveWithoutPathRoutesToSaveAs() {
		assertFalse(presenter.hasProjectPath());
		var outcome = presenter.save();
		assertEquals(com.beatblock.timeline.project.ProjectSessionController.SaveRoute.NEEDS_SAVE_AS, outcome.route());
	}

	@Test
	void openProjectRejectsEmptyPath() {
		var result = presenter.openProject(" ");
		assertFalse(result.ok());
		assertEquals(com.beatblock.ui.i18n.BBTexts.get("beatblock.message.path_empty"), result.messageOrEmpty());
	}

	@Test
	void openProjectFailsWhenTimelineMissing(@TempDir Path tempDir) throws Exception {
		Path file = tempDir.resolve("demo.osc");
		OscProjectStore.save(file, timeline);
		var missingTimeline = createPresenter(() -> null, () -> audioLoader);
		assertFalse(missingTimeline.openProject(file.toString()).ok());
	}

	@Test
	void undoDelegatesToEditorPresenter() {
		editor.getCommandManager().execute(new AddTimelineAnimationEventCommand(
			timeline, Timeline.TRACK_ID_ANIMATION_AUTO,
			new TimelineAnimationEvent("ev-undo", 2.0, 1.0, "pulse", "stage", 1f, Map.of())));
		assertTrue(presenter.undoRedoState().canUndo());
		assertTrue(presenter.undo());
		assertFalse(presenter.undoRedoState().canUndo());
	}

	@Test
	void defaultSaveProjectPathIgnoresUnconfirmedMetadata() {
		timeline.setMetadata("projectPath", "D:/proj/show.osc");
		assertEquals("", presenter.defaultSaveProjectPath());
	}

	@Test
	void editViewStateIsDisabledWithoutTimelineSelection() {
		var state = presenter.editViewState();
		assertFalse(state.hasSelection());
		assertFalse(state.hasClipboard());
		assertFalse(state.canDelete());
	}

	@Test
	void openProjectClearsUndoHistory(@TempDir Path tempDir) throws Exception {
		Path file = tempDir.resolve("demo.osc");
		OscProjectStore.save(file, timeline);

		editor.getCommandManager().execute(new AddTimelineAnimationEventCommand(
			timeline, Timeline.TRACK_ID_ANIMATION_AUTO,
			new TimelineAnimationEvent("ev1", 1.0, 1.0, "build", "stage", 1f, Map.of())));
		assertTrue(presenter.undoRedoState().canUndo());

		var result = presenter.openProject(file.toString());
		assertTrue(result.ok());
		assertFalse(presenter.undoRedoState().canUndo());
		assertFalse(presenter.undoRedoState().canRedo());
		assertFalse(presenter.isDirty());
	}

	@Test
	void openProjectSoftFailsUnsafeEmbeddedAudio(@TempDir Path tempDir) throws Exception {
		Path file = tempDir.resolve("audio-failure.osc");
		Path outsideAudio = tempDir.resolveSibling("outside.wav");
		timeline.setMetadata("audioPath", outsideAudio.toString());
		OscProjectStore.save(file, timeline);

		var result = presenter.openProject(file.toString());

		assertTrue(result.ok());
		assertEquals(com.beatblock.ui.i18n.BBTexts.get(
			"beatblock.message.project_opened_audio_failed"), result.messageOrEmpty());
		assertNull(audioLoader.lastPath);
		assertNull(timeline.getMetadata("audioPath"));
		assertFalse(presenter.isDirty());
	}

	@Test
	void openProjectPreparesAudioAgainstOpenedFileParent(@TempDir Path tempDir) throws Exception {
		Path projectDir = Files.createDirectory(tempDir.resolve("opened"));
		Path file = projectDir.resolve("demo.osc");
		Files.write(projectDir.resolve("song.wav"), new byte[]{1});
		timeline.setMetadata("audioPath", "song.wav");
		OscProjectStore.save(file, timeline);

		var result = presenter.openProject(file.toString());

		assertTrue(result.ok());
		assertEquals("song.wav", audioLoader.lastPreparedPath);
		assertEquals(projectDir, audioLoader.lastPreparedRoot);
		assertEquals(1, audioLoader.commitAttempts);
	}

	@Test
	void postCommitAudioFailureRestoresDocumentSessionAndAudio(@TempDir Path tempDir) throws Exception {
		Path file = tempDir.resolve("demo.osc");
		Files.write(tempDir.resolve("song.wav"), new byte[]{1});
		timeline.setMetadata("audioPath", "song.wav");
		OscProjectStore.save(file, timeline);

		timeline.setName("PriorLiveDocument");
		timeline.setDurationSeconds(42.0);
		WaveformData priorWaveform = new WaveformData(new float[]{0.25f}, 42.0, 10);
		timeline.setWaveform(priorWaveform);
		timeline.setMetadata("projectId", "prior-id");
		timeline.setMetadata("projectPath", tempDir.resolve("prior.osc").toString());
		timeline.setMetadata("audioPath", "prior.wav");
		timeline.setMetadata("audioProjectRoot", tempDir.toString());
		ProjectSessionState.get().syncIdentity("prior-id", timeline.getMetadata("projectPath").toString());
		com.beatblock.timeline.editing.TimelineDocumentChangeNotifier.notifyDocumentEdited();
		assertTrue(presenter.isDirty());
		audioLoader.failCommit = true;

		var result = presenter.openProject(file.toString());

		assertFalse(result.ok());
		assertEquals("PriorLiveDocument", timeline.getName());
		assertEquals(42.0, timeline.getDurationSeconds(), 1e-9);
		assertSame(priorWaveform, timeline.getWaveform());
		assertEquals("prior-id", timeline.getMetadata("projectId"));
		assertEquals("prior.wav", timeline.getMetadata("audioPath"));
		assertEquals(tempDir.toString(), timeline.getMetadata("audioProjectRoot"));
		assertEquals("prior-id", ProjectSessionState.get().projectId());
		assertTrue(presenter.isDirty());
		assertTrue(audioLoader.audioRestored);
	}

	@Test
	void openCorruptProjectLeavesCurrentDocument(@TempDir Path tempDir) throws Exception {
		timeline.setName("KeepMe");
		timeline.setDurationSeconds(9);
		Path corrupt = tempDir.resolve("corrupt.osc");
		Files.writeString(corrupt, "%%%");

		var result = presenter.openProject(corrupt.toString());
		assertFalse(result.ok());
		assertEquals("KeepMe", timeline.getName());
		assertEquals(9.0, timeline.getDurationSeconds(), 1e-9);
	}

	@Test
	void newProjectResetsIdentityAndClearsDirty() {
		timeline.setMetadata("projectPath", "D:/old.osc");
		timeline.setMetadata("audioPath", "D:/old.wav");
		timeline.setName("OldShow");
		TimelineDocumentChangeNotifier.notifyDocumentEdited();
		assertTrue(presenter.isDirty());

		editor.getCommandManager().execute(new AddTimelineAnimationEventCommand(
			timeline, Timeline.TRACK_ID_ANIMATION_AUTO,
			new TimelineAnimationEvent("ev-old", 1.0, 1.0, "pulse", "stage", 1f, Map.of())));
		assertTrue(presenter.undoRedoState().canUndo());

		var result = presenter.newProject();
		assertTrue(result.ok());
		assertFalse(presenter.isDirty());
		assertFalse(presenter.undoRedoState().canUndo());
		assertEquals("", presenter.defaultSaveProjectPath());
		assertTrue(timeline.getMetadata("audioPath") == null
			|| String.valueOf(timeline.getMetadata("audioPath")).isBlank());
		Object id = timeline.getMetadata("projectId");
		assertTrue(id != null && !String.valueOf(id).isBlank());
		assertTrue(timeline.getName() == null || timeline.getName().isBlank());
		assertTrue(timeline.getStageEvents().isEmpty());
	}

	private MenuBarPresenter createPresenter(
		Supplier<Timeline> timelineSupplier,
		Supplier<AudioLoader> loaderSupplier
	) {
		TimelineEditorPresenter editorPresenter = new TimelineEditorPresenter(() -> editor, time -> {});
		RhythmDropPanelPresenter rhythmDrop = new RhythmDropPanelPresenter(
			() -> null, timelineSupplier, () -> editor, () -> null);
		TimelineToolbarActionsPresenter generatedActions = new TimelineToolbarActionsPresenter(
			timelineSupplier, () -> editor, () -> net.minecraft.util.math.Vec3d.ZERO, rhythmDrop);
		TimelineActionDispatcher actions = new TimelineActionDispatcher(
			editorPresenter, () -> editor, generatedActions);
		ProjectSessionController session = new ProjectSessionController(
			timelineSupplier,
			() -> editor,
			() -> layerManager,
			loaderSupplier,
			() -> null
		);
		return new MenuBarPresenter(editorPresenter, actions, session, loaderSupplier);
	}

	private static final class RecordingAudioLoader extends AudioLoader {
		String lastPath;
		String lastPreparedPath;
		Path lastPreparedRoot;
		boolean nextResult;
		boolean failCommit;
		boolean audioRestored;
		int commitAttempts;

		@Override
		public boolean load(String path) {
			lastPath = path;
			return nextResult;
		}

		@Override
		public PreparedProjectAudio prepareProjectAudio(String rawPath, Path projectRoot) throws IOException {
			lastPreparedPath = rawPath;
			lastPreparedRoot = projectRoot;
			Path resolved = AudioPathPolicy.resolveEmbedded(rawPath, projectRoot);
			AudioFormat format = new AudioFormat(44100.0f, 16, 1, true, false);
			PreparedAudio playback = new PreparedAudio(resolved, new byte[]{0, 0}, format, 1.0, null);
			return PreparedProjectAudio.playbackOnly(playback);
		}

		@Override
		public boolean commitPreparedProjectAudio(PreparedProjectAudio prepared) {
			commitAttempts++;
			if (failCommit) throw new IllegalStateException("forced audio commit failure");
			return true;
		}

		@Override
		public AudioSnapshot captureAudioState() {
			return new AudioSnapshot(null, 3.0, 10.0, false, false);
		}

		@Override
		public boolean restoreAudioState(AudioSnapshot snapshot) {
			audioRestored = true;
			return true;
		}

		@Override
		public boolean clearAudio() {
			return true;
		}
	}
}
