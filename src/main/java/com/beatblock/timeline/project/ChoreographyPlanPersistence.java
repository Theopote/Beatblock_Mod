package com.beatblock.timeline.project;

import com.beatblock.automap.AutoMapConfig;
import com.beatblock.automap.choreography.ChoreographyPlan;
import com.beatblock.automap.choreography.ChoreographyPlanStore;
import com.beatblock.automap.choreography.ChoreographyTimingSnap;
import com.beatblock.automap.choreography.ChoreographyVfxPersistence;
import com.beatblock.automap.choreography.TimingSnapDefaults;
import com.beatblock.automap.choreography.grammar.ChoreographyPhrasePersistence;
import com.beatblock.timeline.Timeline;
import com.beatblock.util.BoundedJsonReader;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import org.jspecify.annotations.Nullable;

import java.util.Locale;

/**
 * 编舞计划与 AutoMap 配置 ↔ .osc JSON 持久化门面：
 * 委托 {@link MusicalStructureJsonCodec} 与 {@link ChoreographyPhrasesJsonCodec}。
 */
public final class ChoreographyPlanPersistence {

	private ChoreographyPlanPersistence() {}

	public static @Nullable JsonObject toJson(Timeline timeline) {
		ChoreographyPlan plan = ChoreographyPlanStore.loadPlan(timeline);
		AutoMapConfig config = ChoreographyPlanStore.loadConfig(timeline);
		if (plan == null && config == null) return null;
		JsonObject root = new JsonObject();
		if (plan != null) root.add("plan", planToJson(plan));
		if (config != null) root.add("config", ChoreographyPhrasesJsonCodec.configToJson(config));
		return root;
	}

	public static void loadInto(Timeline timeline, @Nullable JsonElement element) {
		if (timeline == null) return;
		JsonObject root = element != null && element.isJsonObject()
			? element.getAsJsonObject()
			: new JsonObject();
		if (element != null && element.isJsonObject()) {
			BoundedJsonReader.validateTree(root, BoundedJsonReader.OSC_LIMITS);
		}
		JsonElement planElement = root.get("plan");
		JsonElement configElement = root.get("config");
		ChoreographyPlan plan = planElement != null && !planElement.isJsonNull()
			? planFromJson(planElement)
			: null;
		AutoMapConfig config = configElement != null && !configElement.isJsonNull()
			? ChoreographyPhrasesJsonCodec.configFromJson(configElement)
			: null;
		// Always save, including nulls: sparse projects must not retain a previous plan/config.
		ChoreographyPlanStore.save(timeline, plan, config);
	}

	private static JsonObject planToJson(ChoreographyPlan plan) {
		JsonObject root = new JsonObject();
		root.addProperty("structureVersion", 2);
		root.add("sections", MusicalStructureJsonCodec.sectionsToJson(plan.sections()));
		root.add("stageRoles", ChoreographyPhrasesJsonCodec.stageRolesToJson(plan.stageRoles()));
		root.add("motionPhrases", ChoreographyPhrasesJsonCodec.motionPhrasesToJson(plan.motionPhrases()));
		root.add("spatialMotifPhrases", ChoreographyPhrasesJsonCodec.spatialMotifPhrasesToJson(plan.spatialMotifPhrases()));
		if (!plan.choreographyPhrases().isEmpty()) {
			root.add("choreographyPhrases", ChoreographyPhrasePersistence.toJson(plan.choreographyPhrases()));
		}
		root.add("cameraPhrases", ChoreographyPhrasesJsonCodec.cameraPhrasesToJson(plan.cameraPhrases()));
		root.add("vfxPhrases", ChoreographyVfxPersistence.toJson(plan.vfxPhrases()));
		root.add("densityCurve", MusicalStructureJsonCodec.densityCurveToJson(plan.densityCurve()));
		root.add("sectionEdits", MusicalStructureJsonCodec.sectionEditsToJson(plan.sectionEdits()));
		if (!plan.musicalStructure().isEmpty()) {
			root.add("musicalStructure", MusicalStructureJsonCodec.musicalStructureToJson(plan.musicalStructure()));
		}
		if (!plan.buildSequences().isEmpty()) {
			root.add("buildSequences", ChoreographyPhrasesJsonCodec.buildSequencesToJson(plan.buildSequences()));
		}
		return root;
	}

	private static ChoreographyPlan planFromJson(JsonElement element) {
		if (element == null || !element.isJsonObject()) return ChoreographyPlan.empty();
		JsonObject root = element.getAsJsonObject();
		return new ChoreographyPlan(
			MusicalStructureJsonCodec.sectionsFromJson(root.get("sections")),
			ChoreographyPhrasesJsonCodec.stageRolesFromJson(root.get("stageRoles")),
			ChoreographyPhrasesJsonCodec.motionPhrasesFromJson(root.get("motionPhrases")),
			ChoreographyPhrasesJsonCodec.cameraPhrasesFromJson(root.get("cameraPhrases")),
			ChoreographyVfxPersistence.fromJson(root.get("vfxPhrases")),
			MusicalStructureJsonCodec.densityCurveFromJson(root.get("densityCurve")),
			MusicalStructureJsonCodec.sectionEditsFromJson(root.get("sectionEdits")),
			MusicalStructureJsonCodec.musicalStructureFromJson(root.get("musicalStructure")),
			ChoreographyPhrasesJsonCodec.spatialMotifPhrasesFromJson(root.get("spatialMotifPhrases")),
			ChoreographyPhrasePersistence.fromJson(root.get("choreographyPhrases")),
			ChoreographyPhrasesJsonCodec.buildSequencesFromJson(root.get("buildSequences"))
		);
	}

	static ChoreographyTimingSnap parseTimingSnap(JsonObject obj, String featureKey) {
		return parseTimingSnap(obj, TimingSnapDefaults.forFeatureKey(featureKey));
	}

	static ChoreographyTimingSnap parseTimingSnap(JsonObject obj, ChoreographyTimingSnap fallback) {
		if (obj == null || !obj.has("timingSnap") || obj.get("timingSnap").isJsonNull()) {
			return fallback;
		}
		try {
			return ChoreographyTimingSnap.valueOf(obj.get("timingSnap").getAsString().trim().toUpperCase(Locale.ROOT));
		} catch (IllegalArgumentException ex) {
			return fallback;
		}
	}

	static String getString(JsonObject obj, String key, String def) {
		if (obj == null || !obj.has(key) || obj.get(key).isJsonNull()) return def;
		return obj.get(key).getAsString();
	}

	static double getDouble(JsonObject obj, String key, double def) {
		if (obj == null || !obj.has(key) || obj.get(key).isJsonNull()) return def;
		return obj.get(key).getAsDouble();
	}

	static float getFloat(JsonObject obj, String key, float def) {
		if (obj == null || !obj.has(key) || obj.get(key).isJsonNull()) return def;
		return obj.get(key).getAsFloat();
	}

	static int getInt(JsonObject obj, String key, int def) {
		if (obj == null || !obj.has(key) || obj.get(key).isJsonNull()) return def;
		return obj.get(key).getAsInt();
	}

	static boolean getBool(JsonObject obj, String key, boolean def) {
		if (obj == null || !obj.has(key) || obj.get(key).isJsonNull()) return def;
		return obj.get(key).getAsBoolean();
	}

	static @Nullable String blankToNull(@Nullable String value) {
		if (value == null || value.isBlank()) {
			return null;
		}
		return value;
	}
}
