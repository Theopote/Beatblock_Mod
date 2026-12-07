package com.beatblock.timeline.command;

import org.jspecify.annotations.NonNull;

/**
 * 可与栈顶命令合并为单个 Undo 单元的命令（连续微调、同一次拖动会话等）。
 * <p>
 * <b>Absolute-state contract (Phase 1.5.1):</b>
 * <ul>
 *   <li>{@link #mergeWith} must produce a command that holds the <em>absolute</em> final
 *       document state (baseline undo state from {@code this}, execute endpoint from {@code other}).</li>
 *   <li>{@link #execute()} on the merged command is idempotent for that absolute state —
 *       it must not apply incremental deltas that double-apply relative to the still-present stack top.</li>
 *   <li>{@link #undo()} restores the pre-merge baseline captured by the first command in the chain.</li>
 *   <li>{@link #canMergeWith} must refuse cross-target merges (different timeline / id / entity).</li>
 * </ul>
 */
public interface MergeableCommand extends Command {

	long mergeWindowMs();

	/**
	 * {@code other} 是否尚未 execute；通常由 {@link CommandManager} 在入栈前调用。
	 */
	boolean canMergeWith(@NonNull Command other);

	/**
	 * 与 {@code other} 合并；保留本命令的 undo 起点与 {@code other} 的 execute 终点（绝对态）。
	 */
	@NonNull Command mergeWith(@NonNull Command other);
}
