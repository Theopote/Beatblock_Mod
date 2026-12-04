package com.beatblock.ui.panels;

import org.junit.jupiter.api.Test;

import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;

class EditorNavigationCallbacksTest {

	@Test
	void emptyAndNullCallbacksDefaultToSafeNoOps() {
		EditorNavigationCallbacks empty = EditorNavigationCallbacks.empty();
		empty.onCloseRequest().run();
		empty.onOpenSmartAutoMap().run();
		empty.onGenerateRhythmDrop().run();
		empty.onResetLayout().run();
		empty.onSaveLayout().run();
		empty.onLoadLayout().run();
		empty.onOpenQuickStartWizard().run();
		empty.onOpenVideoExport().run();
		empty.onOpenEnvironmentSetup().run();
		empty.onOpenCreatorHome().run();
		empty.onApplyCreationPresetToTimeline().run();

		EditorNavigationCallbacks allNulls = new EditorNavigationCallbacks(
			null, null, null, null, null, null, null, null, null, null, null
		);
		allNulls.onCloseRequest().run();
		allNulls.onOpenVideoExport().run();
	}

	@Test
	void builderWiresAllElevenCallbacks() {
		AtomicInteger count = new AtomicInteger();
		EditorNavigationCallbacks callbacks = EditorNavigationCallbacks.builder()
			.onCloseRequest(count::incrementAndGet)
			.onOpenSmartAutoMap(count::incrementAndGet)
			.onGenerateRhythmDrop(count::incrementAndGet)
			.onResetLayout(count::incrementAndGet)
			.onSaveLayout(count::incrementAndGet)
			.onLoadLayout(count::incrementAndGet)
			.onOpenQuickStartWizard(count::incrementAndGet)
			.onOpenVideoExport(count::incrementAndGet)
			.onOpenEnvironmentSetup(count::incrementAndGet)
			.onOpenCreatorHome(count::incrementAndGet)
			.onApplyCreationPresetToTimeline(count::incrementAndGet)
			.build();

		callbacks.onCloseRequest().run();
		callbacks.onOpenSmartAutoMap().run();
		callbacks.onGenerateRhythmDrop().run();
		callbacks.onResetLayout().run();
		callbacks.onSaveLayout().run();
		callbacks.onLoadLayout().run();
		callbacks.onOpenQuickStartWizard().run();
		callbacks.onOpenVideoExport().run();
		callbacks.onOpenEnvironmentSetup().run();
		callbacks.onOpenCreatorHome().run();
		callbacks.onApplyCreationPresetToTimeline().run();

		assertEquals(11, count.get());
	}
}
