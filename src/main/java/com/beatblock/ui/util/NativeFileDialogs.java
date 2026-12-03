package com.beatblock.ui.util;

import com.beatblock.client.export.ClientThreadExecutor;
import com.beatblock.ui.i18n.BBTexts;
import org.jspecify.annotations.Nullable;
import org.lwjgl.PointerBuffer;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.util.tinyfd.TinyFileDialogs;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.awt.Desktop;
import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;

/**
 * Unified asynchronous, non-blocking cross-platform native file dialog service.
 * <p>
 * Runs LWJGL {@link TinyFileDialogs} on a dedicated background daemon thread (never blocking the
 * Minecraft/ImGui render loop and avoiding AWT/Swing macOS main-thread deadlocks), and marshals
 * results back to the client thread via {@link ClientThreadExecutor}.
 */
public final class NativeFileDialogs {

	private static final Logger LOGGER = LoggerFactory.getLogger(NativeFileDialogs.class);

	private static final List<String> AUDIO_PATTERNS = List.of("*.wav", "*.mp3", "*.ogg", "*.flac");
	private static final List<String> PROJECT_PATTERNS = List.of("*.osc");
	private static final List<String> VIDEO_PATTERNS = List.of("*.mp4");

	public enum DialogKind {
		OPEN_FILE,
		SAVE_FILE
	}

	public record Request(
		DialogKind kind,
		String title,
		@Nullable String initialPath,
		List<String> filterPatterns,
		String filterDescription
	) {
		public Request {
			kind = kind != null ? kind : DialogKind.OPEN_FILE;
			title = title != null ? title : "";
			filterPatterns = filterPatterns != null ? List.copyOf(filterPatterns) : List.of();
			filterDescription = filterDescription != null ? filterDescription : "";
		}
	}

	@FunctionalInterface
	public interface DialogRunner {
		@Nullable String run(Request request) throws Exception;
	}

	private static final AtomicBoolean DIALOG_IN_FLIGHT = new AtomicBoolean(false);
	private static volatile DialogRunner activeRunner = NativeFileDialogs::runTinyFd;
	private static volatile Consumer<Runnable> workerExecutor = task -> {
		Thread t = new Thread(task, "BeatBlock-FileDialog");
		t.setDaemon(true);
		t.start();
	};
	private static volatile Consumer<Runnable> callbackDispatcher = ClientThreadExecutor::run;

	private NativeFileDialogs() {}

	public static boolean isDialogOpen() {
		return DIALOG_IN_FLIGHT.get();
	}

	public static boolean openAudioFileAsync(
		@Nullable String initialPath,
		Consumer<String> onSelected,
		@Nullable Consumer<String> onError
	) {
		return openAsync(
			new Request(
				DialogKind.OPEN_FILE,
				BBTexts.get("beatblock.audio.picker.title"),
				initialPath,
				AUDIO_PATTERNS,
				BBTexts.get("beatblock.audio.picker.filter")
			),
			onSelected,
			onError
		);
	}

	public static boolean openProjectFileAsync(
		@Nullable String initialPath,
		Consumer<String> onSelected,
		@Nullable Consumer<String> onError
	) {
		return openAsync(
			new Request(
				DialogKind.OPEN_FILE,
				BBTexts.get("beatblock.dialog.open_project"),
				initialPath,
				PROJECT_PATTERNS,
				BBTexts.get("beatblock.file_dialog.project_filter")
			),
			onSelected,
			onError
		);
	}

	public static boolean saveProjectFileAsync(
		@Nullable String initialPath,
		Consumer<String> onSelected,
		@Nullable Consumer<String> onError
	) {
		return openAsync(
			new Request(
				DialogKind.SAVE_FILE,
				BBTexts.get("beatblock.dialog.save_project"),
				initialPath,
				PROJECT_PATTERNS,
				BBTexts.get("beatblock.file_dialog.project_filter")
			),
			path -> onSelected.accept(ensureExtension(path, ".osc")),
			onError
		);
	}

	public static boolean saveVideoFileAsync(
		@Nullable String initialPath,
		Consumer<String> onSelected,
		@Nullable Consumer<String> onError
	) {
		return openAsync(
			new Request(
				DialogKind.SAVE_FILE,
				BBTexts.get("beatblock.export.title"),
				initialPath,
				VIDEO_PATTERNS,
				BBTexts.get("beatblock.file_dialog.video_filter")
			),
			path -> onSelected.accept(ensureExtension(path, ".mp4")),
			onError
		);
	}

	/**
	 * Opens a native file dialog asynchronously if none is currently active.
	 *
	 * @return {@code true} if the dialog request was accepted; {@code false} if a dialog is already open
	 */
	public static boolean openAsync(
		Request request,
		Consumer<String> onSelected,
		@Nullable Consumer<String> onError
	) {
		if (request == null || onSelected == null) {
			return false;
		}
		if (!DIALOG_IN_FLIGHT.compareAndSet(false, true)) {
			return false;
		}
		DialogRunner runner = activeRunner;
		Consumer<Runnable> dispatcher = callbackDispatcher;
		try {
			workerExecutor.accept(() -> {
				String chosen = null;
				String errorMessage = null;
				try {
					chosen = runner.run(request);
				} catch (Throwable err) {
					LOGGER.warn("Native file dialog failed for kind={}: {}", request.kind(), err.toString());
					errorMessage = BBTexts.get(
						"beatblock.audio.picker.open_failed",
						err.getMessage() != null && !err.getMessage().isBlank()
							? err.getMessage()
							: err.getClass().getSimpleName()
					);
				} finally {
					DIALOG_IN_FLIGHT.set(false);
				}

				final String finalChosen = chosen != null ? chosen.trim() : "";
				final String finalError = errorMessage;
				dispatcher.accept(() -> {
					if (finalError != null) {
						if (onError != null) {
							onError.accept(finalError);
						}
						return;
					}
					if (!finalChosen.isEmpty()) {
						onSelected.accept(finalChosen);
					}
				});
			});
			return true;
		} catch (Throwable submitError) {
			DIALOG_IN_FLIGHT.set(false);
			LOGGER.warn("Failed to submit native file dialog task", submitError);
			return false;
		}
	}

	/**
	 * Opens the containing folder of {@code path} (or {@code path} itself if it is a directory)
	 * in the OS file explorer on a background thread.
	 */
	public static boolean openContainingFolderAsync(@Nullable Path path) {
		if (path == null) {
			return false;
		}
		Path targetDir = Files.isDirectory(path) ? path : path.getParent();
		if (targetDir == null) {
			return false;
		}
		Path normalized = targetDir.toAbsolutePath().normalize();
		if (!Files.exists(normalized)) {
			return false;
		}
		workerExecutor.accept(() -> openFolderBlocking(normalized));
		return true;
	}

	static String ensureExtension(String rawPath, String extension) {
		if (rawPath == null || rawPath.isBlank() || extension == null || extension.isBlank()) {
			return rawPath != null ? rawPath : "";
		}
		String trimmed = rawPath.trim();
		String normalizedExt = extension.startsWith(".") ? extension : "." + extension;
		if (trimmed.toLowerCase(Locale.ROOT).endsWith(normalizedExt.toLowerCase(Locale.ROOT))) {
			return trimmed;
		}
		return trimmed + normalizedExt;
	}

	static @Nullable String normalizeInitialPath(@Nullable String initialPath, DialogKind kind) {
		if (initialPath == null || initialPath.isBlank()) {
			return null;
		}
		String trimmed = initialPath.trim();
		File file = new File(trimmed);
		if (file.isDirectory()) {
			String abs = file.getAbsolutePath();
			return abs.endsWith(File.separator) ? abs : abs + File.separator;
		}
		if (kind == DialogKind.OPEN_FILE && !file.exists()) {
			File parent = file.getParentFile();
			if (parent != null && parent.isDirectory()) {
				String abs = parent.getAbsolutePath();
				return abs.endsWith(File.separator) ? abs : abs + File.separator;
			}
			return null;
		}
		return file.getAbsolutePath();
	}

	private static @Nullable String runTinyFd(Request request) {
		String defaultPath = normalizeInitialPath(request.initialPath(), request.kind());
		try (MemoryStack stack = MemoryStack.stackPush()) {
			PointerBuffer filters = null;
			if (!request.filterPatterns().isEmpty()) {
				filters = stack.mallocPointer(request.filterPatterns().size());
				for (String pattern : request.filterPatterns()) {
					filters.put(stack.UTF8(pattern));
				}
				filters.flip();
			}
			String filterDesc = request.filterDescription().isBlank() ? null : request.filterDescription();
			if (request.kind() == DialogKind.SAVE_FILE) {
				return TinyFileDialogs.tinyfd_saveFileDialog(
					request.title(),
					defaultPath,
					filters,
					filterDesc
				);
			}
			return TinyFileDialogs.tinyfd_openFileDialog(
				request.title(),
				defaultPath,
				filters,
				filterDesc,
				false
			);
		}
	}

	private static void openFolderBlocking(Path directory) {
		try {
			if (Desktop.isDesktopSupported()) {
				Desktop desktop = Desktop.getDesktop();
				if (desktop.isSupported(Desktop.Action.OPEN)) {
					desktop.open(directory.toFile());
					return;
				}
			}
		} catch (Throwable desktopErr) {
			LOGGER.debug("AWT Desktop.open failed for {}, trying OS command fallback", directory, desktopErr);
		}
		String os = System.getProperty("os.name", "").toLowerCase(Locale.ROOT);
		List<String> cmd;
		if (os.contains("win")) {
			cmd = List.of("explorer.exe", directory.toString());
		} else if (os.contains("mac")) {
			cmd = List.of("open", directory.toString());
		} else {
			cmd = List.of("xdg-open", directory.toString());
		}
		try {
			new ProcessBuilder(cmd).start();
		} catch (IOException ioErr) {
			LOGGER.warn("Failed to open folder {}: {}", directory, ioErr.getMessage());
		}
	}

	/** Package-private test hooks for deterministic unit tests without launching OS dialogs. */
	static void setExecutorsForTests(
		DialogRunner runner,
		Consumer<Runnable> worker,
		Consumer<Runnable> dispatcher
	) {
		activeRunner = runner != null ? runner : NativeFileDialogs::runTinyFd;
		workerExecutor = worker != null ? worker : Runnable::run;
		callbackDispatcher = dispatcher != null ? dispatcher : Runnable::run;
		DIALOG_IN_FLIGHT.set(false);
	}

	static void resetForTests() {
		activeRunner = NativeFileDialogs::runTinyFd;
		workerExecutor = task -> {
			Thread t = new Thread(task, "BeatBlock-FileDialog");
			t.setDaemon(true);
			t.start();
		};
		callbackDispatcher = ClientThreadExecutor::run;
		DIALOG_IN_FLIGHT.set(false);
	}
}
