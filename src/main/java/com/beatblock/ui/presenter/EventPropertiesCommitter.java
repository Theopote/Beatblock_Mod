package com.beatblock.ui.presenter;

import com.beatblock.timeline.Timeline;
import com.beatblock.timeline.command.CommandManager;
import com.beatblock.timeline.editing.AnimationEventSnapshot;
import com.beatblock.timeline.editing.TimelineEventEditActions;
import com.beatblock.ui.i18n.BBTexts;
import com.beatblock.ui.presenter.EventPropertiesPresenter.ApplyResult;

/**
 * Shared command commit helper used by specialized property presenters.
 * Document notification is owned by {@link CommandManager} after successful history commits.
 */
final class EventPropertiesCommitter {

	private final Runnable afterDocumentEdit;

	EventPropertiesCommitter(Runnable afterDocumentEdit) {
		this.afterDocumentEdit = afterDocumentEdit != null ? afterDocumentEdit : () -> {};
	}

	void notifyDocumentEdited() {
		afterDocumentEdit.run();
	}

	ApplyResult commitEventEditResult(
		EventPropertiesRef ref,
		Timeline timeline,
		CommandManager commandManager,
		AnimationEventSnapshot before,
		AnimationEventSnapshot after
	) {
		if (ref == null || ref.event() == null || ref.clip() == null || ref.track() == null) {
			return new ApplyResult.Err(BBTexts.get("beatblock.message.event_edit_failed"));
		}
		boolean ok = TimelineEventEditActions.execute(
			timeline,
			commandManager,
			ref.track().getId(),
			ref.clip(),
			ref.event(),
			before,
			after
		);
		if (!ok) {
			return new ApplyResult.Err(BBTexts.get("beatblock.message.event_edit_failed"));
		}
		return new ApplyResult.Ok();
	}

	ApplyResult commitClipEdit(
		EventPropertiesRef ref,
		Timeline timeline,
		CommandManager commandManager,
		AnimationEventSnapshot before,
		AnimationEventSnapshot after
	) {
		if (ref == null || ref.clip() == null || ref.track() == null) {
			return new ApplyResult.Err(BBTexts.get("beatblock.message.no_clip"));
		}
		boolean ok = TimelineEventEditActions.executeClipOnly(
			timeline,
			commandManager,
			ref.track().getId(),
			ref.clip(),
			before,
			after
		);
		if (!ok) {
			return new ApplyResult.Err(BBTexts.get("beatblock.message.clip_edit_failed"));
		}
		return new ApplyResult.Ok();
	}
}
