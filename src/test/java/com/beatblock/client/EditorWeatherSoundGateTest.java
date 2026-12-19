package com.beatblock.client;

import net.minecraft.util.Identifier;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class EditorWeatherSoundGateTest {

	@AfterEach
	void reset() {
		EditorWeatherIsolation.resetForTest();
	}

	@Test
	void isolationBlocksVanillaThunderImpactAndRain() {
		EditorWeatherIsolation.acquireForTest(0f, 0f);
		assertTrue(EditorWeatherSoundGate.shouldBlock(id(EditorWeatherSoundGate.THUNDER)));
		assertTrue(EditorWeatherSoundGate.shouldBlock(id(EditorWeatherSoundGate.IMPACT)));
		assertTrue(EditorWeatherSoundGate.shouldBlock(id(EditorWeatherSoundGate.RAIN)));
		assertTrue(EditorWeatherSoundGate.shouldBlock(id(EditorWeatherSoundGate.RAIN_ABOVE)));
	}

	@Test
	void stormPresentationStillBlocksVanillaThunder() {
		EditorWeatherIsolation.acquireForTest(0f, 0f);
		EditorWeatherIsolation.setPresentation(1f, 1f);
		assertTrue(EditorWeatherIsolation.suppressNativeLightning());
		assertTrue(EditorWeatherSoundGate.shouldBlock(id(EditorWeatherSoundGate.THUNDER)));
	}

	@Test
	void isolationOffLeavesVanillaWeatherAudible() {
		assertFalse(EditorWeatherSoundGate.shouldBlock(id(EditorWeatherSoundGate.THUNDER)));
		assertFalse(EditorWeatherSoundGate.shouldBlock(id(EditorWeatherSoundGate.RAIN)));
	}

	@Test
	void samePathOutsideMinecraftNamespaceIsNotBlocked() {
		EditorWeatherIsolation.acquireForTest(1f, 1f);
		assertFalse(EditorWeatherSoundGate.shouldBlock(
			Identifier.of("othermod", EditorWeatherSoundGate.THUNDER)));
		assertFalse(EditorWeatherSoundGate.shouldBlock(
			Identifier.of("beatblock", EditorWeatherSoundGate.RAIN)));
		assertFalse(EditorWeatherSoundGate.isVanillaWeatherSound(
			Identifier.of("othermod", EditorWeatherSoundGate.IMPACT)));
	}

	@Test
	void nonWeatherSoundsAreNotBlocked() {
		EditorWeatherIsolation.acquireForTest(1f, 1f);
		assertFalse(EditorWeatherSoundGate.shouldBlock(Identifier.of("minecraft", "block.note_block.harp")));
		assertFalse(EditorWeatherSoundGate.shouldBlock(Identifier.of("minecraft", "entity.player.hurt")));
		assertFalse(EditorWeatherSoundGate.shouldBlock((Identifier) null));
		assertFalse(EditorWeatherSoundGate.isVanillaWeatherSound(Identifier.of("beatblock", "ui.click")));
	}

	private static Identifier id(String path) {
		return Identifier.of("minecraft", path);
	}
}
