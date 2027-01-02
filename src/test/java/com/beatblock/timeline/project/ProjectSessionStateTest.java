package com.beatblock.timeline.project;

import com.beatblock.engine.RuntimeStageObject;
import com.beatblock.engine.StageObjectSystem;
import com.beatblock.engine.layer.BuildLayer;
import com.beatblock.engine.layer.BuildLayerManager;
import com.beatblock.engine.layer.LayerVisibilityState;
import com.beatblock.timeline.Timeline;
import com.beatblock.timeline.TimelineAnimationEvent;
import com.beatblock.timeline.editing.TimelineDocumentChangeNotifier;
import net.minecraft.block.Blocks;
import net.minecraft.util.math.BlockPos;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ProjectSessionStateTest {

	@BeforeEach
	void setUp() {
		ProjectSessionState.resetForTests();
	}

	@AfterEach
	void tearDown() {
		ProjectSessionState.resetForTests();
	}

	@Test
	void bindFromTimelineDoesNotTrustEmbeddedSavePath() {
		Timeline timeline = Timeline.createDefault();
		timeline.setMetadata("projectId", "project-a");
		timeline.setMetadata("projectPath", "C:/victim.osc");

		ProjectSessionState.get().bindFromTimeline(timeline);

		assertEquals("project-a", ProjectSessionState.get().projectId());
		assertNull(ProjectSessionState.get().projectPath());
	}

	@Test
	void notifierMarksSessionDirty() {
		assertFalse(ProjectSessionState.get().isDirty());
		TimelineDocumentChangeNotifier.notifyDocumentEdited();
		assertTrue(ProjectSessionState.get().isDirty());
	}

	@Test
	void externalMonitorCannotBlockSessionUpdates() throws Exception {
		ProjectSessionState session = ProjectSessionState.get();
		ExecutorService executor = Executors.newSingleThreadExecutor();
		try {
			synchronized (session) {
				Future<?> update = executor.submit(() -> {
					session.markDocumentEdited();
					session.markClean();
				});
				update.get(1, TimeUnit.SECONDS);
			}
			assertFalse(session.isDirty());
			assertEquals(1, session.documentGeneration());
		} finally {
			executor.shutdownNow();
		}
	}

	@Test
	void saveClearsDirtyWithoutClearingUndoConcept(@TempDir Path tempDir) {
		ProjectSessionState session = ProjectSessionState.get();
		session.markDocumentEdited();
		assertTrue(session.isDirty());
		Path path = tempDir.resolve("a.osc");
		session.syncIdentity("id-1", path.toString());
		session.markSaved(path);
		assertFalse(session.isDirty());
		assertEquals("id-1", session.projectId());
		assertEquals(path.toAbsolutePath().normalize(), session.projectPath());
	}

	@Test
	void openFailureKeepsLiveTimelineUntouched(@TempDir Path tempDir) throws Exception {
		Timeline live = Timeline.createDefault();
		live.setName("ProjectA");
		live.setDurationSeconds(12);
		live.setMetadata("projectId", "A");
		live.setMetadata("projectPath", "A.osc");
		BuildLayerManager layers = new BuildLayerManager(new StageObjectSystem());

		Path corrupt = tempDir.resolve("bad.osc");
		Files.writeString(corrupt, "{ not-json");

		boolean failed = false;
		try {
			ProjectDocumentLoader.openTransactional(corrupt, live, layers);
		} catch (Exception expected) {
			failed = true;
		}
		assertTrue(failed);
		assertEquals("ProjectA", live.getName());
		assertEquals(12.0, live.getDurationSeconds(), 1e-9);
		assertEquals("A", String.valueOf(live.getMetadata("projectId")));
	}

	@Test
	void openSuccessReplacesLiveDocument(@TempDir Path tempDir) throws Exception {
		Timeline source = Timeline.createDefault();
		source.setName("ProjectB");
		source.setDurationSeconds(8);
		source.addAutoAnimationEvent(new TimelineAnimationEvent(
			"ev-b", 1.0, 1.0, "pulse", "stage", 1f, Map.of()));
		Path file = tempDir.resolve("b.osc");
		OscProjectStore.save(file, source);

		Timeline live = Timeline.createDefault();
		live.setName("ProjectA");
		BuildLayerManager layers = new BuildLayerManager(new StageObjectSystem());

		var result = ProjectDocumentLoader.openTransactional(file, live, layers);
		assertTrue(result.committed());
		assertEquals("ProjectB", live.getName());
		assertEquals(8.0, live.getDurationSeconds(), 1e-9);
		assertFalse(live.getStageEvents().isEmpty());
	}

	@Test
	void openRunsRestoreCallbackBeforeReplacingLayersAndClearsLegacyLayers(@TempDir Path tempDir) throws Exception {
		Timeline source = Timeline.createDefault();
		source.setName("LegacyProject");
		Path file = tempDir.resolve("legacy.osc");
		OscProjectStore.save(file, source);

		Timeline live = Timeline.createDefault();
		live.setName("CurrentProject");
		BuildLayerManager layers = new BuildLayerManager(new StageObjectSystem());
		BlockPos pos = new BlockPos(1, 64, 2);
		RuntimeStageObject stage = StageObjectSystem.fromBlocks("old-stage", "Old", List.of(pos));
		layers.registerRestored(new BuildLayer(
			"old-layer", "Old", stage, LayerVisibilityState.FREE_VISIBLE,
			Map.of(pos, Blocks.STONE.getDefaultState()), null));
		AtomicBoolean callbackRan = new AtomicBoolean();

		var result = ProjectDocumentLoader.openTransactional(file, live, layers, () -> {
			callbackRan.set(true);
			assertEquals("CurrentProject", live.getName());
			assertEquals("old-layer", layers.getAll().iterator().next().getId());
		});

		assertTrue(result.committed());
		assertTrue(callbackRan.get());
		assertEquals("LegacyProject", live.getName());
		assertTrue(layers.getAll().isEmpty());
	}

	@Test
	void failedRestoreCallbackRollsBackLiveDocumentAndLayers(@TempDir Path tempDir) throws Exception {
		Timeline source = Timeline.createDefault();
		source.setName("IncomingProject");
		Path file = tempDir.resolve("incoming.osc");
		OscProjectStore.save(file, source);

		Timeline live = Timeline.createDefault();
		live.setName("CurrentProject");
		BuildLayerManager layers = new BuildLayerManager(new StageObjectSystem());
		BlockPos pos = new BlockPos(1, 64, 2);
		RuntimeStageObject stage = StageObjectSystem.fromBlocks("old-stage", "Old", List.of(pos));
		layers.registerRestored(new BuildLayer(
			"old-layer", "Old", stage, LayerVisibilityState.FREE_VISIBLE, Map.of(), null));

		boolean failed = false;
		try {
			ProjectDocumentLoader.openTransactional(file, live, layers, () -> {
				throw new IllegalStateException("restore failed");
			});
		} catch (Exception expected) {
			failed = true;
		}

		assertTrue(failed);
		assertEquals("CurrentProject", live.getName());
		assertEquals("old-layer", layers.getAll().iterator().next().getId());
	}

	@Test
	void commitAndRestoreDoubleFailureIsDiagnosable(@TempDir Path tempDir) throws Exception {
		Timeline source = Timeline.createDefault();
		source.setName("IncomingProject");
		Path file = tempDir.resolve("incoming-double-failure.osc");
		OscProjectStore.save(file, source);

		AtomicBoolean failSetName = new AtomicBoolean(false);
		Timeline live = new Timeline() {
			@Override
			public void setName(String name) {
				if (failSetName.get()) {
					throw new IllegalStateException("restore boom");
				}
				super.setName(name);
			}
		};
		live.setName("CurrentProject");
		BuildLayerManager layers = new BuildLayerManager(new StageObjectSystem());

		IOException thrown = assertThrows(IOException.class, () ->
			ProjectDocumentLoader.openTransactional(file, live, layers, () -> {
				failSetName.set(true);
				throw new IllegalStateException("commit boom");
			}));

		// A13: double failure must be explicit, not buried only in suppressed.
		assertTrue(thrown.getMessage().contains("恢复"), thrown.getMessage());
		assertTrue(thrown.getSuppressed().length >= 1
			|| (thrown.getCause() != null && thrown.getCause().getSuppressed().length >= 1),
			"restore failure should remain attached as suppressed");
	}
}
