package com.beatblock.ui.presenter;

import com.beatblock.timeline.TimelineEditor;
import com.beatblock.timeline.command.CommandManager;
import com.beatblock.timeline.rendering.TimelineToolbarState;
import com.beatblock.ui.i18n.BBTexts;
import com.beatblock.ui.notification.ToastNotificationSystem;
import org.jspecify.annotations.Nullable;

import java.util.function.Supplier;

/**
 * 时间线编辑器命令：撤销/重做、播放头跳转、循环区设置。
 */
public final class TimelineEditorPresenter {

	public record UndoRedoViewState(
		boolean canUndo,
		boolean canRedo,
		boolean historyCorrupt,
		@Nullable String historyCorruptReason
	) {
		public UndoRedoViewState(boolean canUndo, boolean canRedo) {
			this(canUndo, canRedo, false, null);
		}
	}

	@FunctionalInterface
	public interface MusicSeek {
		void seekToSeconds(double seconds);
	}

	private final Supplier<TimelineEditor> timelineEditor;
	private final MusicSeek musicSeek;
	private boolean historyCorruptToastShown;

	public TimelineEditorPresenter(Supplier<TimelineEditor> timelineEditor, MusicSeek musicSeek) {
		this.timelineEditor = timelineEditor;
		this.musicSeek = musicSeek;
	}

	public UndoRedoViewState undoRedoState() {
		CommandManager commands = commandManager();
		if (commands == null) {
			return new UndoRedoViewState(false, false);
		}
		notifyHistoryCorruptIfNeeded(commands);
		return new UndoRedoViewState(
			commands.canUndo(),
			commands.canRedo(),
			commands.isHistoryCorrupt(),
			commands.historyCorruptReason()
		);
	}

	public boolean undo() {
		CommandManager commands = commandManager();
		if (commands == null) {
			return false;
		}
		if (commands.isHistoryCorrupt()) {
			notifyHistoryCorruptIfNeeded(commands);
			return false;
		}
		if (!commands.canUndo()) {
			return false;
		}
		commands.undo();
		notifyHistoryCorruptIfNeeded(commands);
		return !commands.isHistoryCorrupt();
	}

	public boolean redo() {
		CommandManager commands = commandManager();
		if (commands == null) {
			return false;
		}
		if (commands.isHistoryCorrupt()) {
			notifyHistoryCorruptIfNeeded(commands);
			return false;
		}
		if (!commands.canRedo()) {
			return false;
		}
		commands.redo();
		notifyHistoryCorruptIfNeeded(commands);
		return !commands.isHistoryCorrupt();
	}

	public boolean seekPlayback(double timeSeconds) {
		TimelineEditor editor = timelineEditor.get();
		if (editor == null) {
			return false;
		}
		double time = Math.max(0.0, timeSeconds);
		editor.getPlaybackSession().seek(time);
		// musicSeek 钩子保留：session 已写音频；若注入了额外 seek 回调则再通知一次
		if (musicSeek != null) {
			musicSeek.seekToSeconds(time);
		}
		return true;
	}

	public boolean setLoopIn(double timeSeconds) {
		TimelineToolbarState toolbarState = toolbarState();
		if (toolbarState == null) {
			return false;
		}
		double time = Math.max(0.0, timeSeconds);
		toolbarState.setLoopInSeconds(time);
		if (toolbarState.getLoopOutSeconds() <= time) {
			toolbarState.setLoopOutSeconds(time + 0.1);
		}
		toolbarState.setLoop(true);
		return true;
	}

	public boolean setLoopOut(double timeSeconds) {
		TimelineToolbarState toolbarState = toolbarState();
		if (toolbarState == null) {
			return false;
		}
		double loopIn = toolbarState.getLoopInSeconds();
		toolbarState.setLoopOutSeconds(Math.max(timeSeconds, loopIn + 0.1));
		toolbarState.setLoop(true);
		return true;
	}

	public boolean applyLoopRange(double startSeconds, double endSeconds, boolean seekToStart) {
		TimelineToolbarState toolbarState = toolbarState();
		if (toolbarState == null) {
			return false;
		}
		double start = Math.min(startSeconds, endSeconds);
		double end = Math.max(startSeconds, endSeconds);
		if (end <= start) {
			return false;
		}
		toolbarState.setLoopInSeconds(start);
		toolbarState.setLoopOutSeconds(end);
		toolbarState.setLoop(true);
		if (seekToStart) {
			seekPlayback(start);
		}
		return true;
	}

	private void notifyHistoryCorruptIfNeeded(CommandManager commands) {
		if (commands == null || !commands.isHistoryCorrupt()) {
			historyCorruptToastShown = false;
			return;
		}
		if (historyCorruptToastShown) {
			return;
		}
		historyCorruptToastShown = true;
		String reason = commands.historyCorruptReason();
		String message = reason != null && !reason.isBlank()
			? BBTexts.get("beatblock.edit.history_corrupt_with_reason", reason)
			: BBTexts.get("beatblock.edit.history_corrupt");
		ToastNotificationSystem.showError(message);
	}

	private CommandManager commandManager() {
		TimelineEditor editor = timelineEditor.get();
		return editor != null ? editor.getCommandManager() : null;
	}

	private TimelineToolbarState toolbarState() {
		TimelineEditor editor = timelineEditor.get();
		return editor != null ? editor.getToolbarState() : null;
	}

	public TimelineEditor editorOrNull() {
		return timelineEditor.get();
	}
}
