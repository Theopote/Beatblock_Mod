package com.beatblock.ui.preferences;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ShortcutChordTest {

	@Test
	void parseAcceptsDefaultChordsForAllShortcutIds() {
		for (BeatBlockShortcutId id : BeatBlockShortcutId.values()) {
			ShortcutChord chord = ShortcutChord.parse(id.defaultChord());
			assertNotNull(chord, "Default chord should parse for " + id);
			assertEquals(id.defaultChord(), chord.normalize());
		}
	}

	@Test
	void parseNormalizesCaseOrderAndWhitespace() {
		ShortcutChord chord = ShortcutChord.parse("  shift + ctrl + alt + s ");
		assertNotNull(chord);
		assertEquals("Ctrl+Shift+Alt+S", chord.normalize());
		assertTrue(chord.ctrl());
		assertTrue(chord.shift());
		assertTrue(chord.alt());
	}

	@Test
	void parseRejectsBlankDuplicateOrUnknownTokens() {
		assertNull(ShortcutChord.parse(null));
		assertNull(ShortcutChord.parse(""));
		assertNull(ShortcutChord.parse("   "));
		assertNull(ShortcutChord.parse("Ctrl+"));
		assertNull(ShortcutChord.parse("Ctrl+Alt+Shift"));
		assertNull(ShortcutChord.parse("Ctrl+F12"));
		assertNull(ShortcutChord.parse("Ctrl+K"));
	}
}
