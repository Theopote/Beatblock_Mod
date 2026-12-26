package com.beatblock.audio.process;

import com.beatblock.audio.AnalysisCancelControl;

import java.util.function.Consumer;
import java.io.BufferedReader;
import java.io.Closeable;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.PushbackReader;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicLong;
import java.util.stream.Stream;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * 外部进程 stdout/stderr 读取与输出裁剪。
 * <p>
 * 音频分析任务在单线程 executor 上串行调度，任何阻塞 IO 都可能导致取消后的任务
 * 长时间占用工作线程。因此本类提供可中断、可超时的读取/等待方法，并允许调用方
 * 在取消信号到达时尽早返回。
 */
public final class ProcessIo {

	private static final Logger LOGGER = LoggerFactory.getLogger(ProcessIo.class);

	public static final int MAX_LINE_BYTES = 64 * 1024;
	public static final int MAX_OUTPUT_BYTES = 1024 * 1024;
	public static final int MAX_DIAGNOSTIC_TAIL_CHARS = 16 * 1024;
	private static final long TERMINATION_GRACE_SECONDS = 1;

	private ProcessIo() {}

	/** Monotonic deadline shared by dependency checks, install, analysis, and output draining. */
	public static final class Deadline {
		private final long deadlineNanos;

		private Deadline(long deadlineNanos) {
			this.deadlineNanos = deadlineNanos;
		}

		public static Deadline after(long timeout, TimeUnit unit) {
			if (timeout < 0) {
				throw new IllegalArgumentException("timeout must not be negative");
			}
			return new Deadline(System.nanoTime() + unit.toNanos(timeout));
		}

		public long remainingNanos() {
			return Math.max(0L, deadlineNanos - System.nanoTime());
		}

		public long remainingMillis() {
			return TimeUnit.NANOSECONDS.toMillis(remainingNanos());
		}

		public boolean isExpired() {
			return remainingNanos() == 0;
		}
	}

	/** Shared byte budget for stdout and stderr consumers running concurrently. */
	public static final class OutputBudget {
		private final long maxBytes;
		private final AtomicLong used = new AtomicLong();

		public OutputBudget(long maxBytes) {
			if (maxBytes <= 0) {
				throw new IllegalArgumentException("maxBytes must be positive");
			}
			this.maxBytes = maxBytes;
		}

		public long maxBytes() {
			return maxBytes;
		}

		void consume(long bytes) throws ProcessOutputException {
			long current = used.get();
			while (true) {
				long next = current + bytes;
				if (next > maxBytes) {
					throw new ProcessOutputException("进程输出超过上限 " + maxBytes + " 字节", "");
				}
				if (used.compareAndSet(current, next)) {
					return;
				}
				current = used.get();
			}
		}
	}

	/** Output overflow with a bounded diagnostic tail suitable for user-facing errors. */
	public static final class ProcessOutputException extends IOException {
		private final String diagnosticTail;

		public ProcessOutputException(String message, String diagnosticTail) {
			super(withDiagnosticTail(message, sanitizeProcessOutput(diagnosticTail)));
			this.diagnosticTail = sanitizeProcessOutput(diagnosticTail);
		}

		private static String withDiagnosticTail(String message, String safeTail) {
			return message + (safeTail.isEmpty() ? "" : "\n" + safeTail);
		}

		public String getDiagnosticTail() {
			return diagnosticTail;
		}
	}

	/** Best-effort stream close while aborting a blocked process read. */
	public static void closeQuietly(Closeable stream) {
		if (stream == null) {
			return;
		}
		try {
			stream.close();
		} catch (IOException closeFailure) {
			LOGGER.trace("Failed to close process stream during cancel", closeFailure);
		}
	}

	public static String readProcessOutput(Process process) throws IOException {
		return readProcessOutput(process, Deadline.after(5, TimeUnit.MINUTES), null);
	}

	/** 在指定时限内读取进程合并后的 stdout/stderr（要求进程已 redirectErrorStream(true)）。 */
	public static String readProcessOutput(Process process, long timeout, TimeUnit unit) throws IOException {
		return readProcessOutput(process, timeout, unit, null);
	}

	/** 在指定时限内读取进程输出，并响应外部取消信号。 */
	public static String readProcessOutput(
		Process process,
		long timeout,
		TimeUnit unit,
		AnalysisCancelControl control
	) throws IOException {
		return readProcessOutput(process, Deadline.after(timeout, unit), control);
	}

	/** Read merged output under one caller-owned monotonic deadline. */
	public static String readProcessOutput(
		Process process,
		Deadline deadline,
		AnalysisCancelControl control
	) throws IOException {
		return readProcessOutput(process, deadline, control, line -> {});
	}

	/** Calls onLine on the reader thread, under the same output limits as diagnostic capture. */
	public static String readProcessOutput(
		Process process, Deadline deadline, AnalysisCancelControl control, Consumer<String> onLine
	) throws IOException {
		FutureTask<String> task = new FutureTask<>(() -> consumeLines(
			process.getInputStream(), process, new OutputBudget(MAX_OUTPUT_BYTES), onLine));
		Thread reader = new Thread(task, "beatblock-process-io-reader");
		reader.setDaemon(true);
		reader.start();
		try {
			while (!task.isDone()) {
				if (control != null && control.isCancelled()) {
					abortProcess(process);
					task.cancel(true);
					reader.interrupt();
					return "";
				}
				if (Thread.currentThread().isInterrupted()) {
					abortProcess(process);
					task.cancel(true);
					reader.interrupt();
					return "";
				}
				long remaining = deadline.remainingNanos();
				if (remaining <= 0) {
					abortProcess(process);
					task.cancel(true);
					reader.interrupt();
					return "";
				}
				try {
					return task.get(Math.min(TimeUnit.MILLISECONDS.toNanos(100), remaining), TimeUnit.NANOSECONDS);
				} catch (TimeoutException ignored) {
					// Poll cancellation, interruption, and the monotonic deadline again.
				}
			}
			return task.get();
		} catch (InterruptedException e) {
			abortProcess(process);
			task.cancel(true);
			reader.interrupt();
			Thread.currentThread().interrupt();
			return "";
		} catch (ExecutionException e) {
			Throwable cause = e.getCause();
			if (cause instanceof ProcessOutputException outputFailure) {
				// consumeLines already aborted the process tree and closed its streams.
				throw outputFailure;
			}
			abortProcess(process);
			if (cause instanceof IOException io) {
				throw io;
			}
			throw new IOException(cause);
		}
	}

	public static int waitProcess(Process process) {
		try {
			return waitProcess(process, Deadline.after(5, TimeUnit.MINUTES), null);
		} catch (InterruptedException e) {
			Thread.currentThread().interrupt();
			abortProcess(process);
			return -1;
		}
	}

	public static int waitProcess(Process process, long timeout, TimeUnit unit) throws InterruptedException {
		return waitProcess(process, timeout, unit, null);
	}

	/** Wait in short monotonic slices so cancellation and deadlines remain responsive. */
	public static int waitProcess(
		Process process,
		long timeout,
		TimeUnit unit,
		AnalysisCancelControl control
	) throws InterruptedException {
		return waitProcess(process, Deadline.after(timeout, unit), control);
	}

	public static int waitProcess(
		Process process,
		Deadline deadline,
		AnalysisCancelControl control
	) throws InterruptedException {
		while (true) {
			if (control != null && control.isCancelled()) {
				abortProcess(process);
				return -1;
			}
			if (Thread.currentThread().isInterrupted()) {
				abortProcess(process);
				throw new InterruptedException("Process wait interrupted");
			}
			long remaining = deadline.remainingNanos();
			if (remaining <= 0) {
				abortProcess(process);
				try {
					return process.waitFor(TERMINATION_GRACE_SECONDS, TimeUnit.SECONDS)
						? process.exitValue()
						: -1;
				} catch (InterruptedException e) {
					Thread.currentThread().interrupt();
					throw e;
				}
			}
			long slice = Math.min(TimeUnit.MILLISECONDS.toNanos(100), remaining);
			if (process.waitFor(slice, TimeUnit.NANOSECONDS)) {
				if (control != null && control.isCancelled()) {
					abortProcess(process);
					return -1;
				}
				return process.exitValue();
			}
		}
	}

	public static int waitProcessCancellable(
		Process process,
		long timeout,
		TimeUnit unit,
		AnalysisCancelControl control
	) {
		try {
			return waitProcess(process, timeout, unit, control);
		} catch (InterruptedException e) {
			Thread.currentThread().interrupt();
			abortProcess(process);
			return -1;
		}
	}

	public static int waitProcessCancellable(
		Process process,
		Deadline deadline,
		AnalysisCancelControl control
	) {
		try {
			return waitProcess(process, deadline, control);
		} catch (InterruptedException e) {
			Thread.currentThread().interrupt();
			abortProcess(process);
			return -1;
		}
	}

	/** Terminate every descendant before terminating the parent process. */
	public static void terminateProcess(Process process) {
		if (process == null) {
			return;
		}
		try (Stream<ProcessHandle> descendants = process.descendants()) {
			descendants.forEach(descendant -> {
				try {
					descendant.destroyForcibly();
				} catch (RuntimeException failure) {
					LOGGER.debug("Failed to terminate descendant process {}", descendant.pid(), failure);
				}
			});
		} catch (RuntimeException failure) {
			LOGGER.debug("Failed to enumerate descendant processes", failure);
		}
		try {
			process.destroyForcibly();
		} catch (RuntimeException failure) {
			LOGGER.debug("Failed to terminate parent process", failure);
		}
	}

	/** Terminate the process tree, then close all pipes to unblock reader threads. */
	public static void abortProcess(Process process) {
		if (process == null) {
			return;
		}
		terminateProcess(process);
		closeQuietly(process.getInputStream());
		closeQuietly(process.getErrorStream());
		closeQuietly(process.getOutputStream());
	}

	public static String sanitizeProcessOutput(String raw) {
		if (raw == null) return "";
		int start = Math.max(0, raw.length() - MAX_DIAGNOSTIC_TAIL_CHARS);
		String text = raw.substring(start);
		StringBuilder safe = new StringBuilder(text.length());
		EscapeState state = EscapeState.NORMAL;
		for (int i = 0; i < text.length(); i++) {
			char ch = text.charAt(i);
			switch (state) {
				case NORMAL -> {
					if (ch == '\u001b') {
						state = EscapeState.ESCAPE;
					} else if (ch == '\u009b') {
						state = EscapeState.CSI;
					} else if (ch == '\u009d') {
						state = EscapeState.OSC;
					} else if (ch == '\u0090' || ch == '\u0098'
						|| ch == '\u009e' || ch == '\u009f') {
						state = EscapeState.CONTROL_STRING;
					} else if (!Character.isISOControl(ch)
						|| ch == '\n' || ch == '\r' || ch == '\t') {
						safe.append(ch);
					}
				}
				case ESCAPE -> {
					if (ch == '[') {
						state = EscapeState.CSI;
					} else if (ch == ']') {
						state = EscapeState.OSC;
					} else if (ch == 'P' || ch == 'X' || ch == '^' || ch == '_') {
						state = EscapeState.CONTROL_STRING;
					} else if (ch >= 0x20 && ch <= 0x2f) {
						state = EscapeState.ESCAPE_INTERMEDIATE;
					} else {
						state = EscapeState.NORMAL;
					}
				}
				case ESCAPE_INTERMEDIATE -> {
					if (ch >= 0x30 && ch <= 0x7e) {
						state = EscapeState.NORMAL;
					}
				}
				case CSI -> {
					if ((ch >= 0x40 && ch <= 0x7e) || ch == '\u009c') {
						state = EscapeState.NORMAL;
					}
				}
				case OSC -> {
					if (ch == '\u0007' || ch == '\u009c') {
						state = EscapeState.NORMAL;
					} else if (ch == '\u001b') {
						state = EscapeState.OSC_ESCAPE;
					}
				}
				case OSC_ESCAPE -> {
					state = ch == '\\' ? EscapeState.NORMAL : EscapeState.OSC;
				}
				case CONTROL_STRING -> {
					if (ch == '\u001b') {
						state = EscapeState.CONTROL_STRING_ESCAPE;
					} else if (ch == '\u009c') {
						state = EscapeState.NORMAL;
					}
				}
				case CONTROL_STRING_ESCAPE -> {
					state = ch == '\\' ? EscapeState.NORMAL : EscapeState.CONTROL_STRING;
				}
			}
		}
		String result = safe.toString().trim();
		if (result.length() <= 1200) return result;
		return result.substring(result.length() - 1200);
	}

	private enum EscapeState {
		NORMAL,
		ESCAPE,
		ESCAPE_INTERMEDIATE,
		CSI,
		OSC,
		OSC_ESCAPE,
		CONTROL_STRING,
		CONTROL_STRING_ESCAPE
	}

	/** Bounded diagnostic-tail consumer with a one-MiB default total byte budget. */
	public static String consumeLines(InputStream input) throws IOException {
		return consumeLines(input, null, new OutputBudget(MAX_OUTPUT_BYTES));
	}

	public static String consumeLines(InputStream input, Process process, OutputBudget budget) throws IOException {
		return consumeLines(input, process, budget, line -> {});
	}

	private static String consumeLines(
		InputStream input, Process process, OutputBudget budget, Consumer<String> onLine
	) throws IOException {
		BoundedOutput output = new BoundedOutput();
		try (LineReader reader = new LineReader(input)) {
			String line;
			while ((line = reader.readLine(budget, output)) != null) {
				output.append(line).append("\n");
				onLine.accept(line);
			}
			return output.text();
		} catch (ProcessOutputException ex) {
			abortProcess(process);
			throw ex;
		}
	}

	public static String rootMessage(Throwable t) {
		Throwable root = t;
		while (root.getCause() != null && root.getCause() != root) {
			root = root.getCause();
		}
		if (root.getMessage() != null && !root.getMessage().isBlank()) {
			return root.getMessage();
		}
		return root.getClass().getSimpleName();
	}

	/** Stores only the diagnostic tail while the byte budget counts the entire stream. */
	static final class BoundedOutput {
		private final StringBuilder tail = new StringBuilder();

		BoundedOutput append(CharSequence text) {
			if (text == null || text.isEmpty()) {
				return this;
			}
			int start = Math.max(0, text.length() - MAX_DIAGNOSTIC_TAIL_CHARS);
			tail.append(text, start, text.length());
			if (tail.length() > MAX_DIAGNOSTIC_TAIL_CHARS) {
				tail.delete(0, tail.length() - MAX_DIAGNOSTIC_TAIL_CHARS);
			}
			return this;
		}

		String text() {
			return tail.toString();
		}
	}

	/** Reads lines without allowing readLine() or InputStreamReader to allocate an unbounded string. */
	static final class LineReader implements AutoCloseable {
		private final PushbackReader reader;

		LineReader(InputStream input) {
			this.reader = new PushbackReader(
				new BufferedReader(new InputStreamReader(input, StandardCharsets.UTF_8)), 1);
		}

		String readLine(OutputBudget budget, BoundedOutput diagnostic) throws IOException {
			StringBuilder line = new StringBuilder(256);
			long lineBytes = 0;
			boolean sawAny = false;
			while (true) {
				int ch = reader.read();
				if (ch < 0) {
					return sawAny ? line.toString() : null;
				}
				sawAny = true;
				if (ch == '\n') {
					consume(1, line, diagnostic, budget);
					return line.toString();
				}
				if (ch == '\r') {
					consume(1, line, diagnostic, budget);
					int next = reader.read();
					if (next == '\n') {
						consume(1, line, diagnostic, budget);
					} else if (next >= 0) {
						reader.unread(next);
					}
					return line.toString();
				}

				int utf8Bytes;
				if (Character.isHighSurrogate((char) ch)) {
					int next = reader.read();
					if (next >= 0 && Character.isLowSurrogate((char) next)) {
						line.append((char) ch).append((char) next);
						utf8Bytes = 4;
					} else {
						if (next >= 0) {
							reader.unread(next);
						}
						line.append((char) ch);
						utf8Bytes = 3;
					}
				} else {
					line.append((char) ch);
					utf8Bytes = ch <= 0x7f ? 1 : (ch <= 0x7ff ? 2 : 3);
				}
				if (lineBytes + utf8Bytes > MAX_LINE_BYTES) {
					fail("进程单行输出超过上限 " + MAX_LINE_BYTES + " 字节", line, diagnostic);
				}
				lineBytes += utf8Bytes;
				consume(utf8Bytes, line, diagnostic, budget);
			}
		}

		private static void consume(
			long bytes,
			StringBuilder line,
			BoundedOutput diagnostic,
			OutputBudget budget
		) throws ProcessOutputException {
			try {
				budget.consume(bytes);
			} catch (ProcessOutputException ex) {
				fail(ex.getMessage(), line, diagnostic);
			}
		}

		private static void fail(
			String message,
			StringBuilder line,
			BoundedOutput diagnostic
		) throws ProcessOutputException {
			diagnostic.append(line);
			throw new ProcessOutputException(message, diagnostic.text());
		}

		@Override
		public void close() throws IOException {
			reader.close();
		}
	}
}
