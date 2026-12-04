package com.beatblock.ui.notification;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Field;
import java.util.Deque;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ToastNotificationSystemTest {

	@BeforeEach
	void setUp() {
		ToastNotificationSystem.clear();
	}

	@AfterEach
	void tearDown() {
		ToastNotificationSystem.clear();
	}

	@Test
	void showEnqueuesToastsAndCapsVisibleQueueAtFour() throws Exception {
		ToastNotificationSystem.showSuccess("m1");
		ToastNotificationSystem.showWarning("m2");
		ToastNotificationSystem.showError("m3");
		ToastNotificationSystem.show("m4", true);
		ToastNotificationSystem.show("m5", false, 500L);

		Deque<ToastNotificationSystem.Toast> queue = activeToasts();
		assertEquals(4, queue.size());
		assertEquals("m5", queue.peekFirst().message());
		assertEquals(ToastNotificationSystem.Kind.ERROR, queue.peekFirst().kind());
		assertEquals("m2", queue.peekLast().message());
	}

	@Test
	void blankOrNullMessagesAreIgnoredAndClearEmptiesQueue() throws Exception {
		ToastNotificationSystem.showSuccess(null);
		ToastNotificationSystem.showWarning("   ");
		ToastNotificationSystem.showError("");
		assertTrue(activeToasts().isEmpty());

		ToastNotificationSystem.showSuccess("ok");
		assertEquals(1, activeToasts().size());
		ToastNotificationSystem.clear();
		assertTrue(activeToasts().isEmpty());
	}

	@SuppressWarnings("unchecked")
	private static Deque<ToastNotificationSystem.Toast> activeToasts() throws Exception {
		Field f = ToastNotificationSystem.class.getDeclaredField("toasts");
		f.setAccessible(true);
		return (Deque<ToastNotificationSystem.Toast>) f.get(null);
	}
}
