package com.beatblock.engine;

import com.beatblock.engine.influence.BlockInfluencePreset;
import com.beatblock.engine.influence.BlockInfluencePresets;
import org.jspecify.annotations.Nullable;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 动画模板库：由 {@link BlockInfluencePresets} 内置 preset 注册。
 */
public final class AnimationLibrary {

	private final Map<String, AnimationDefinition> animations = new LinkedHashMap<>();
	private final java.util.concurrent.atomic.AtomicLong catalogRevision = new java.util.concurrent.atomic.AtomicLong();

	public AnimationLibrary() {
		registerBuiltIns();
	}

	private void registerBuiltIns() {
		for (BlockInfluencePreset preset : BlockInfluencePresets.getAll().values()) {
			register(new AnimationDefinition(preset));
		}
	}

	public void register(AnimationDefinition definition) {
		if (definition != null) {
			animations.put(definition.getId(), definition);
			catalogRevision.incrementAndGet();
		}
	}

	/** Monotone catalog revision for compile dependency freshness. */
	public long getCatalogRevision() {
		return catalogRevision.get();
	}

	public @Nullable AnimationDefinition get(String id) {
		return animations.get(id);
	}

	public Map<String, AnimationDefinition> getAll() {
		return Collections.unmodifiableMap(animations);
	}
}
