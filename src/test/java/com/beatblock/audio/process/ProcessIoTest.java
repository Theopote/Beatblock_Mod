package com.beatblock.audio.process;

import com.beatblock.audio.AnalysisCancelControl;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InterruptedIOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ProcessIoTest {

	@Test
	void totalBudgetIsSharedAndOverflowKeepsBoundedTail() throws IOException {
		FakeProcess process = new FakeProcess("abc\ndef\n", "");
		ProcessIo.OutputBudget budget = new ProcessIo.OutputBudget(4);

		ProcessIo.ProcessOutputException failure = assertThrows(
			ProcessIo.ProcessOutputException.class,
			() -> ProcessIo.consumeLines(process.getInputStream(), process, budget));

		assertTrue(failure.getMessage().contains("上限"));
		assertTrue(failure.getDiagnosticTail().contains("abc\n"));
		assertTrue(failure.getDiagnosticTail().length() <= ProcessIo.MAX_DIAGNOSTIC_TAIL_CHARS);
		assertEquals(List.of("descendant", "parent"), process.events);
		assertTrue(process.allStreamsClosed());

		ProcessIo.OutputBudget shared = new ProcessIo.OutputBudget(2);
		assertEquals("a\n", ProcessIo.consumeLines(
			new ByteArrayInputStream("a\n".getBytes(StandardCharsets.UTF_8)), null, shared));
		assertThrows(ProcessIo.ProcessOutputException.class, () -> ProcessIo.consumeLines(
			new ByteArrayInputStream("b\n".getBytes(StandardCharsets.UTF_8)), null, shared));
	}

	@Test
	void overlongLineIsRejectedWithoutUnboundedAllocation() throws IOException {
		FakeProcess process = new FakeProcess("a".repeat(ProcessIo.MAX_LINE_BYTES + 1), "");
		ProcessIo.ProcessOutputException failure = assertThrows(
			ProcessIo.ProcessOutputException.class,
			() -> ProcessIo.consumeLines(process.getInputStream(), process,
				new ProcessIo.OutputBudget(ProcessIo.MAX_OUTPUT_BYTES)));

		assertTrue(failure.getMessage().contains("单行"));
		assertTrue(failure.getDiagnosticTail().length() <= ProcessIo.MAX_DIAGNOSTIC_TAIL_CHARS);
		assertEquals(List.of("descendant", "parent"), process.events);
	}

	@Test
	void analyzerProtocolOverflowAbortsProcessTree() {
		FakeProcess process = new FakeProcess("RESULT {\"bpm\":120}\n", "");
		ProcessIo.ProcessOutputException failure = assertThrows(
			ProcessIo.ProcessOutputException.class,
			() -> AnalyzerProcessIo.consumeStdout(
				process.getInputStream(), process, (step, percent) -> {},
				new ProcessIo.OutputBudget(4)));

		assertTrue(failure.getDiagnosticTail().contains("RESU"));
		assertEquals(List.of("descendant", "parent"), process.events);
		assertTrue(process.allStreamsClosed());
	}

	@Test
	@Timeout(3)
	void monotonicDeadlineAbortsAndClosesBlockedPipes() throws IOException {
		BlockingInputStream blocked = new BlockingInputStream();
		FakeProcess process = new FakeProcess(blocked, blocked);

		String output = ProcessIo.readProcessOutput(
			process, ProcessIo.Deadline.after(25, TimeUnit.MILLISECONDS), null);

		assertEquals("", output);
		assertTrue(blocked.closed);
		assertTrue(process.allStreamsClosed());
		assertEquals(List.of("descendant", "parent"), process.events);
	}

	@Test
	@Timeout(3)
	void cancellationUsesDescendantFirstAbortAndPreservesProtocol() throws Exception {
		BlockingInputStream blocked = new BlockingInputStream();
		FakeProcess process = new FakeProcess(blocked, blocked);
		AnalysisCancelControl control = new AnalysisCancelControl();
		control.attachProcess(process);
		ExecutorService executor = Executors.newSingleThreadExecutor();
		try {
			Future<String> result = executor.submit(() -> ProcessIo.readProcessOutput(
				process, ProcessIo.Deadline.after(5, TimeUnit.SECONDS), control));
			assertTrue(blocked.readStarted.await(1, TimeUnit.SECONDS));
			control.cancelRunningProcess();
			assertEquals("", result.get(1, TimeUnit.SECONDS));
			assertTrue(control.isCancelled());
			assertTrue(blocked.closed);
			assertEquals(List.of("descendant", "parent"), process.events);
		} finally {
			executor.shutdownNow();
		}
	}

	@Test
	void attachAfterCancellationStillAbortsNewProcess() {
		FakeProcess process = new FakeProcess("", "");
		AnalysisCancelControl control = new AnalysisCancelControl();
		control.cancelRunningProcess();
		control.attachProcess(process);
		assertEquals(List.of("descendant", "parent"), process.events);
		assertTrue(process.allStreamsClosed());
	}

	@Test
	void interruptedWaitIsRethrownWithInterruptFlagRestored() {
		FakeProcess process = new FakeProcess("", "");
		try {
			Thread.currentThread().interrupt();
			assertThrows(InterruptedException.class,
				() -> ProcessIo.waitProcess(process, ProcessIo.Deadline.after(1, TimeUnit.SECONDS), null));
			assertTrue(Thread.currentThread().isInterrupted());
			assertEquals(List.of("descendant", "parent"), process.events);
		} finally {
			Thread.interrupted();
		}
	}

	@Test
	void expiredDeadlineIsImmediatelyExpired() {
		assertTrue(ProcessIo.Deadline.after(0, TimeUnit.MILLISECONDS).isExpired());
		assertFalse(ProcessIo.Deadline.after(1, TimeUnit.SECONDS).isExpired());
	}

	@Test
	void diagnosticsStripTerminalControlsAndBoundTheTail() {
		String raw = "before\u001b[31mred\u001b[0m\u001b]0;title\u0007after\u0000\n"
			+ "\u001bPhidden\u001b\\done\u009b2J";
		assertEquals("beforeredafter\ndone", ProcessIo.sanitizeProcessOutput(raw));

		String longTail = "x".repeat(ProcessIo.MAX_DIAGNOSTIC_TAIL_CHARS + 10);
		String sanitized = ProcessIo.sanitizeProcessOutput(longTail);
		assertEquals(1200, sanitized.length());
		assertTrue(sanitized.endsWith("xxxx"));

		ProcessIo.ProcessOutputException failure = new ProcessIo.ProcessOutputException(
			"failed", "\u001b[31munsafe\u0000");
		assertEquals("unsafe", failure.getDiagnosticTail());
		assertFalse(failure.getMessage().contains("\u001b"));
	}

	private static final class FakeProcess extends Process {
		private final InputStream stdout;
		private final InputStream stderr;
		private final TrackingOutputStream stdin = new TrackingOutputStream();
		private final FakeProcessHandle descendant = new FakeProcessHandle(2L);
		private final List<String> events = new ArrayList<>();
		private volatile boolean destroyed;
		private boolean descendantTerminated;

		FakeProcess(String stdout, String stderr) {
			this(new TrackingInputStream(stdout), new TrackingInputStream(stderr));
		}

		FakeProcess(InputStream stdout, InputStream stderr) {
			this.stdout = stdout;
			this.stderr = stderr;
		}

		@Override public OutputStream getOutputStream() { return stdin; }
		@Override public InputStream getInputStream() { return stdout; }
		@Override public InputStream getErrorStream() { return stderr; }
		@Override public int waitFor() { return 0; }
		@Override public boolean waitFor(long timeout, TimeUnit unit) { return true; }
		@Override public int exitValue() { return 0; }
		@Override public boolean isAlive() { return !destroyed; }
		@Override public void destroy() { destroyForcibly(); }
		@Override public synchronized Process destroyForcibly() {
			if (!destroyed) {
				events.add("parent");
				destroyed = true;
			}
			return this;
		}
		@Override public Stream<ProcessHandle> descendants() { return Stream.of(descendant); }

		private synchronized void recordDescendant() {
			if (!descendantTerminated) {
				events.add("descendant");
				descendantTerminated = true;
			}
		}

		private boolean allStreamsClosed() {
			return stdin.closed && isClosed(stdout) && isClosed(stderr);
		}

		private static boolean isClosed(InputStream stream) {
			return stream instanceof TrackingInputStream tracking && tracking.closed.get()
				|| stream instanceof BlockingInputStream blocking && blocking.closed;
		}

		private final class FakeProcessHandle implements ProcessHandle {
			private final long pid;

			FakeProcessHandle(long pid) {
				this.pid = pid;
			}

			@Override public long pid() { return pid; }
			@Override public boolean isAlive() { return !destroyed; }
			@Override public Optional<ProcessHandle> parent() { return Optional.empty(); }
			@Override public Stream<ProcessHandle> children() { return Stream.empty(); }
			@Override public Stream<ProcessHandle> descendants() { return Stream.empty(); }
			@Override public Info info() { return null; }
			@Override public boolean supportsNormalTermination() { return true; }
			@Override public boolean destroy() { return destroyForcibly(); }
			@Override public boolean destroyForcibly() {
				recordDescendant();
				return true;
			}
			@Override public int compareTo(ProcessHandle other) { return Long.compare(pid, other.pid()); }
			@Override public CompletableFuture<ProcessHandle> onExit() { return CompletableFuture.completedFuture(this); }
		}
	}

	private static final class TrackingInputStream extends ByteArrayInputStream {
		private final AtomicBoolean closed = new AtomicBoolean();

		TrackingInputStream(String text) {
			this(text.getBytes(StandardCharsets.UTF_8));
		}

		TrackingInputStream(byte[] bytes) {
			super(bytes);
		}

		@Override public void close() throws IOException {
			closed.set(true);
			super.close();
		}
	}

	private static final class TrackingOutputStream extends ByteArrayOutputStream {
		private boolean closed;

		@Override public void close() throws IOException {
			closed = true;
			super.close();
		}
	}

	private static final class BlockingInputStream extends InputStream {
		private final java.util.concurrent.CountDownLatch readStarted = new java.util.concurrent.CountDownLatch(1);
		private volatile boolean closed;

		@Override public int read() throws IOException {
			synchronized (this) {
				readStarted.countDown();
				while (!closed) {
					try {
						wait();
					} catch (InterruptedException e) {
						Thread.currentThread().interrupt();
						throw new InterruptedIOException("blocked test stream interrupted");
					}
				}
				return -1;
			}
		}

		@Override public int read(byte[] buffer, int offset, int length) throws IOException {
			int value = read();
			if (value < 0) return -1;
			buffer[offset] = (byte) value;
			return 1;
		}

		@Override public void close() {
			synchronized (this) {
				closed = true;
				notifyAll();
			}
		}
	}
}
