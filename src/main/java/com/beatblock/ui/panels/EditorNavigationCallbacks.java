package com.beatblock.ui.panels;

import org.jspecify.annotations.Nullable;

/**
 * Aggregates top-level editor navigation and layout callbacks passed into {@link MenuBarPanel},
 * replacing its legacy 13-parameter constructor.
 */
public record EditorNavigationCallbacks(
	Runnable onCloseRequest,
	Runnable onOpenSmartAutoMap,
	Runnable onGenerateRhythmDrop,
	Runnable onResetLayout,
	Runnable onSaveLayout,
	Runnable onLoadLayout,
	Runnable onOpenQuickStartWizard,
	Runnable onOpenVideoExport,
	Runnable onOpenEnvironmentSetup,
	Runnable onOpenCreatorHome,
	Runnable onApplyCreationPresetToTimeline
) {
	private static final Runnable NO_OP = () -> {};

	public EditorNavigationCallbacks {
		onCloseRequest = nonNull(onCloseRequest);
		onOpenSmartAutoMap = nonNull(onOpenSmartAutoMap);
		onGenerateRhythmDrop = nonNull(onGenerateRhythmDrop);
		onResetLayout = nonNull(onResetLayout);
		onSaveLayout = nonNull(onSaveLayout);
		onLoadLayout = nonNull(onLoadLayout);
		onOpenQuickStartWizard = nonNull(onOpenQuickStartWizard);
		onOpenVideoExport = nonNull(onOpenVideoExport);
		onOpenEnvironmentSetup = nonNull(onOpenEnvironmentSetup);
		onOpenCreatorHome = nonNull(onOpenCreatorHome);
		onApplyCreationPresetToTimeline = nonNull(onApplyCreationPresetToTimeline);
	}

	public static EditorNavigationCallbacks empty() {
		return builder().build();
	}

	public static Builder builder() {
		return new Builder();
	}

	private static Runnable nonNull(@Nullable Runnable r) {
		return r != null ? r : NO_OP;
	}

	public static final class Builder {
		private Runnable onCloseRequest = NO_OP;
		private Runnable onOpenSmartAutoMap = NO_OP;
		private Runnable onGenerateRhythmDrop = NO_OP;
		private Runnable onResetLayout = NO_OP;
		private Runnable onSaveLayout = NO_OP;
		private Runnable onLoadLayout = NO_OP;
		private Runnable onOpenQuickStartWizard = NO_OP;
		private Runnable onOpenVideoExport = NO_OP;
		private Runnable onOpenEnvironmentSetup = NO_OP;
		private Runnable onOpenCreatorHome = NO_OP;
		private Runnable onApplyCreationPresetToTimeline = NO_OP;

		public Builder onCloseRequest(@Nullable Runnable value) { this.onCloseRequest = nonNull(value); return this; }
		public Builder onOpenSmartAutoMap(@Nullable Runnable value) { this.onOpenSmartAutoMap = nonNull(value); return this; }
		public Builder onGenerateRhythmDrop(@Nullable Runnable value) { this.onGenerateRhythmDrop = nonNull(value); return this; }
		public Builder onResetLayout(@Nullable Runnable value) { this.onResetLayout = nonNull(value); return this; }
		public Builder onSaveLayout(@Nullable Runnable value) { this.onSaveLayout = nonNull(value); return this; }
		public Builder onLoadLayout(@Nullable Runnable value) { this.onLoadLayout = nonNull(value); return this; }
		public Builder onOpenQuickStartWizard(@Nullable Runnable value) { this.onOpenQuickStartWizard = nonNull(value); return this; }
		public Builder onOpenVideoExport(@Nullable Runnable value) { this.onOpenVideoExport = nonNull(value); return this; }
		public Builder onOpenEnvironmentSetup(@Nullable Runnable value) { this.onOpenEnvironmentSetup = nonNull(value); return this; }
		public Builder onOpenCreatorHome(@Nullable Runnable value) { this.onOpenCreatorHome = nonNull(value); return this; }
		public Builder onApplyCreationPresetToTimeline(@Nullable Runnable value) { this.onApplyCreationPresetToTimeline = nonNull(value); return this; }

		public EditorNavigationCallbacks build() {
			return new EditorNavigationCallbacks(
				onCloseRequest,
				onOpenSmartAutoMap,
				onGenerateRhythmDrop,
				onResetLayout,
				onSaveLayout,
				onLoadLayout,
				onOpenQuickStartWizard,
				onOpenVideoExport,
				onOpenEnvironmentSetup,
				onOpenCreatorHome,
				onApplyCreationPresetToTimeline
			);
		}
	}
}
