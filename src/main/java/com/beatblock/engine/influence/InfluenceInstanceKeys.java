package com.beatblock.engine.influence;

import com.beatblock.engine.EngineAnimationInstance;

/**
 * Stable identity for influence / Impact tracker state (BB-334).
 * Includes timeline {@code eventId} so same target+start+preset events do not collide.
 */
public final class InfluenceInstanceKeys {

	private InfluenceInstanceKeys() {}

	public static String key(EngineAnimationInstance instance) {
		if (instance == null || instance.getTarget() == null || instance.getDefinition() == null) {
			return "unknown";
		}
		String eventPart = instance.getEventId() != null && !instance.getEventId().isBlank()
			? instance.getEventId()
			: ("anon@" + Double.doubleToLongBits(instance.getStartTimeSeconds()));
		return eventPart
			+ "|" + instance.getTarget().getId()
			+ "@" + instance.getStartTimeSeconds()
			+ "#" + instance.getDefinition().getId();
	}
}
