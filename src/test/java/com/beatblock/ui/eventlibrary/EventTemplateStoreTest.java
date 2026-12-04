package com.beatblock.ui.eventlibrary;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class EventTemplateStoreTest {

	@TempDir
	Path tempDir;

	@BeforeEach
	void setUp() {
		System.setProperty("beatblock.test.configDir", tempDir.toString());
		EventTemplateStore.resetForTests();
	}

	@AfterEach
	void tearDown() {
		EventTemplateStore.resetForTests();
		System.clearProperty("beatblock.test.configDir");
	}

	@Test
	void addRenameReplaceAndRemovePersistCleanly() {
		assertEquals(EventTemplateStore.StoreState.READY, EventTemplateStore.state());
		assertTrue(EventTemplateStore.isReady());

		EventTemplate t1 = new EventTemplate("tpl-1", "Original", "Pulse", 1.5, 0.8f, Map.of("amp", 1.0));
		assertTrue(EventTemplateStore.add(t1));
		assertEquals(1, EventTemplateStore.all().size());
		assertTrue(EventTemplateStore.find("tpl-1").isPresent());

		assertTrue(EventTemplateStore.rename("tpl-1", "Renamed"));
		assertEquals("Renamed", EventTemplateStore.find("tpl-1").orElseThrow().name());
		assertFalse(EventTemplateStore.rename("tpl-1", "   "));

		EventTemplate replacement = new EventTemplate("ignored", "IgnoredName", "Wave", 2.0, 1.0f, Map.of("speed", 2.0));
		assertTrue(EventTemplateStore.replaceContent("tpl-1", replacement));
		EventTemplate updated = EventTemplateStore.find("tpl-1").orElseThrow();
		assertEquals("Renamed", updated.name());
		assertEquals("Wave", updated.animationTypeId());

		EventTemplateStore.resetForTests();
		assertEquals("Wave", EventTemplateStore.find("tpl-1").orElseThrow().animationTypeId());

		assertTrue(EventTemplateStore.remove("tpl-1"));
		assertTrue(EventTemplateStore.all().isEmpty());
	}

	@Test
	void corruptFileEntersLoadErrorAndRefusesMutations() throws Exception {
		Files.writeString(tempDir.resolve("event_templates.json"), "{ not valid json", StandardCharsets.UTF_8);
		EventTemplateStore.resetForTests();

		assertEquals(EventTemplateStore.StoreState.LOAD_ERROR, EventTemplateStore.state());
		assertFalse(EventTemplateStore.isReady());
		assertFalse(EventTemplateStore.loadErrorDetail().isBlank());
		assertFalse(EventTemplateStore.add(new EventTemplate("t2", "X", "Pulse", 1.0, 1f, Map.of())));
		assertFalse(EventTemplateStore.remove("t2"));
	}
}
