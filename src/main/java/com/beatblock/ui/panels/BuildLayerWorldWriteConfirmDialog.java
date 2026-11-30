package com.beatblock.ui.panels;

import com.beatblock.engine.layer.BuildLayerWorldWritePlan;
import com.beatblock.ui.i18n.BBTexts;
import imgui.ImGui;
import org.jspecify.annotations.Nullable;

/** Confirmation gate for automatic world writes loaded from a project. */
public final class BuildLayerWorldWriteConfirmDialog {

	private static final String POPUP_ID = "##BuildLayerWorldWriteConfirm";

	private boolean openRequested;
	private @Nullable BuildLayerWorldWritePlan plan;
	private @Nullable Runnable onConfirm;
	private @Nullable Runnable onCancel;

	public void request(
		BuildLayerWorldWritePlan plan,
		Runnable onConfirm,
		Runnable onCancel
	) {
		if (plan == null || onConfirm == null || onCancel == null) {
			return;
		}
		this.plan = plan;
		this.onConfirm = onConfirm;
		this.onCancel = onCancel;
		this.openRequested = true;
	}

	public void render() {
		if (openRequested) {
			ImGui.openPopup(POPUP_ID);
			openRequested = false;
		}
		if (!ImGui.beginPopupModal(POPUP_ID)) {
			return;
		}

		BuildLayerWorldWritePlan current = plan;
		ImGui.text(BBTexts.get("beatblock.dialog.world_write.title"));
		ImGui.separator();
		if (current == null) {
			clear();
			ImGui.closeCurrentPopup();
			ImGui.endPopup();
			return;
		}
		if (current.rejection() != BuildLayerWorldWritePlan.Rejection.NONE) {
			int limit = current.rejection() == BuildLayerWorldWritePlan.Rejection.TOO_MANY_CHUNKS
				? BuildLayerWorldWritePlan.MAX_CHUNKS
				: BuildLayerWorldWritePlan.MAX_BLOCKS;
			ImGui.textWrapped(BBTexts.get(rejectionKey(current.rejection()), limit));
			if (ImGui.button(BBTexts.get("beatblock.common.cancel") + "##worldWriteReject")) {
				runCancel();
				ImGui.closeCurrentPopup();
			}
			ImGui.endPopup();
			return;
		}

		ImGui.textWrapped(BBTexts.get("beatblock.dialog.world_write.warning"));
		ImGui.spacing();
		ImGui.text(BBTexts.get("beatblock.dialog.world_write.scope",
			current.dimension().getValue(),
			current.layerCount(),
			current.blockCount(),
			current.chunkCount()));
		if (current.minimum() != null && current.maximum() != null) {
			ImGui.text(BBTexts.get("beatblock.dialog.world_write.bounds",
				current.minimum().getX(), current.minimum().getY(), current.minimum().getZ(),
				current.maximum().getX(), current.maximum().getY(), current.maximum().getZ()));
		}
		ImGui.textWrapped(BBTexts.get("beatblock.dialog.world_write.note"));
		ImGui.spacing();

		if (ImGui.button(BBTexts.get("beatblock.common.confirm") + "##worldWriteConfirm", 150f, 0f)) {
			if (onConfirm != null) {
				onConfirm.run();
			}
			clear();
			ImGui.closeCurrentPopup();
		}
		ImGui.sameLine();
		if (ImGui.button(BBTexts.get("beatblock.common.cancel") + "##worldWriteCancel", 120f, 0f)) {
			runCancel();
			ImGui.closeCurrentPopup();
		}
		ImGui.endPopup();
	}

	private void runCancel() {
		if (onCancel != null) {
			onCancel.run();
		}
		clear();
	}

	private void clear() {
		plan = null;
		onConfirm = null;
		onCancel = null;
	}

	private static String rejectionKey(BuildLayerWorldWritePlan.Rejection rejection) {
		return switch (rejection) {
			case TOO_MANY_BLOCKS -> "beatblock.message.world_write_too_many_blocks";
			case TOO_MANY_CHUNKS -> "beatblock.message.world_write_too_many_chunks";
			case OUTSIDE_ALLOWED_REGION -> "beatblock.message.world_write_outside_region";
			case NONE -> "beatblock.message.world_write_scope_changed";
		};
	}
}
