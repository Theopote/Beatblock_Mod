package com.beatblock.engine;

import net.minecraft.block.Block;
import net.minecraft.block.BlockState;
import net.minecraft.block.Blocks;
import net.minecraft.registry.Registries;
import net.minecraft.util.Identifier;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Shared PLACE/BUILD block-id resolution. Blank ids intentionally default to diamond;
 * non-blank unknown ids also fall back but always warn so silent wrong-world writes are visible.
 */
public final class PlaceBlockResolver {

	private static final Logger LOGGER = LoggerFactory.getLogger(PlaceBlockResolver.class);
	public static final String DEFAULT_PLACE_BLOCK_ID = "minecraft:diamond_block";

	private PlaceBlockResolver() {}

	public static BlockState resolve(@Nullable String placeBlockId) {
		return resolve(placeBlockId, true);
	}

	public static BlockState resolve(@Nullable String placeBlockId, boolean warnOnUnknown) {
		if (placeBlockId == null || placeBlockId.isBlank()) {
			return Blocks.DIAMOND_BLOCK.getDefaultState();
		}
		String raw = placeBlockId.trim();
		try {
			Identifier id = Identifier.of(raw);
			if (!Registries.BLOCK.containsId(id)) {
				if (warnOnUnknown) {
					LOGGER.warn("BeatBlock: unknown placeBlockId \"{}\"; falling back to {}", raw, DEFAULT_PLACE_BLOCK_ID);
				}
				return Blocks.DIAMOND_BLOCK.getDefaultState();
			}
			Block block = Registries.BLOCK.get(id);
			return block.getDefaultState();
		} catch (RuntimeException ex) {
			if (warnOnUnknown) {
				LOGGER.warn("BeatBlock: invalid placeBlockId \"{}\"; falling back to {} ({})",
					raw, DEFAULT_PLACE_BLOCK_ID, ex.toString());
			}
			return Blocks.DIAMOND_BLOCK.getDefaultState();
		}
	}

	/** {@code true} when blank (intentional default) or the id is registered. */
	public static boolean isKnownOrBlank(@Nullable String placeBlockId) {
		if (placeBlockId == null || placeBlockId.isBlank()) {
			return true;
		}
		try {
			Identifier id = Identifier.of(placeBlockId.trim());
			return Registries.BLOCK.containsId(id);
		} catch (RuntimeException ex) {
			return false;
		}
	}
}
