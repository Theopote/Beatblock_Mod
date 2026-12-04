package com.beatblock.ui.presenter;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PresenterResultTest {

	@Test
	void successNormalizesNullMessageAndReportsOk() {
		PresenterResult ok = PresenterResult.success("Done");
		assertTrue(ok.ok());
		assertEquals("Done", ok.messageOrEmpty());

		PresenterResult nullMsg = PresenterResult.success(null);
		assertTrue(nullMsg.ok());
		assertEquals("", nullMsg.messageOrEmpty());

		PresenterResult silent = PresenterResult.Success.silent();
		assertTrue(silent.ok());
		assertEquals("", silent.messageOrEmpty());
	}

	@Test
	void failureNormalizesNullMessageAndReportsNotOk() {
		PresenterResult err = PresenterResult.failure("Boom");
		assertFalse(err.ok());
		assertEquals("Boom", err.messageOrEmpty());

		PresenterResult nullErr = PresenterResult.failure(null);
		assertFalse(nullErr.ok());
		assertEquals("", nullErr.messageOrEmpty());
	}
}
