package com.beatblock.timeline.project;

import com.beatblock.automap.AutoMapConfig;
import com.beatblock.automap.AutoMapRule;
import com.beatblock.automap.choreography.BuildSequencePlan;
import com.beatblock.automap.choreography.ChoreographyPlan;
import com.beatblock.automap.choreography.ChoreographyTimingSnap;
import com.beatblock.automap.choreography.MotifAxis;
import com.beatblock.automap.choreography.MotifPhaseMode;
import com.beatblock.automap.choreography.SpatialMotifId;
import com.beatblock.automap.choreography.SpatialMotifPhrase;
import com.beatblock.automap.choreography.TimingSnapDefaults;
import com.beatblock.engine.BuildSequenceMode;
import com.beatblock.engine.influence.PulseMotionStyle;
import com.beatblock.timeline.generation.PacingMode;
import com.beatblock.timeline.impact.ImpactAnchorMode;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static com.beatblock.timeline.project.ChoreographyPlanPersistence.blankToNull;
import static com.beatblock.timeline.project.ChoreographyPlanPersistence.getBool;
import static com.beatblock.timeline.project.ChoreographyPlanPersistence.getDouble;
import static com.beatblock.timeline.project.ChoreographyPlanPersistence.getFloat;
import static com.beatblock.timeline.project.ChoreographyPlanPersistence.getInt;
import static com.beatblock.timeline.project.ChoreographyPlanPersistence.getString;
import static com.beatblock.timeline.project.ChoreographyPlanPersistence.parseTimingSnap;

/**
 * Gson codec for {@link AutoMapConfig}, stage roles, motion/spatial/camera phrases, and build sequences.
 */
final class ChoreographyPhrasesJsonCodec {

	private ChoreographyPhrasesJsonCodec() {}

	static JsonObject configToJson(AutoMapConfig config) {
		JsonObject root = new JsonObject();
		root.addProperty("defaultHeightMultiplier", config.getDefaultHeightMultiplier());
		root.addProperty("minGapSeconds", config.getMinGapSeconds());
		JsonArray rules = new JsonArray();
		for (AutoMapRule rule : config.getRules()) {
			JsonObject obj = new JsonObject();
			obj.addProperty("featureKey", rule.getFeatureKey());
			obj.addProperty("minEnergy", rule.getMinEnergy());
			obj.addProperty("animationTypeId", rule.getAnimationTypeId());
			obj.addProperty("durationSeconds", rule.getDurationSeconds());
			obj.addProperty("useEnergyForHeight", rule.isUseEnergyForHeight());
			obj.addProperty("heightMultiplier", rule.getHeightMultiplier());
			obj.addProperty("minGapSeconds", rule.getMinGapSeconds());
			if (rule.getTargetObjectId() != null) {
				obj.addProperty("targetObjectId", rule.getTargetObjectId());
			}
			rules.add(obj);
		}
		root.add("rules", rules);
		JsonObject targets = new JsonObject();
		for (Map.Entry<String, String> entry : config.getTargetByNormalizedFeature().entrySet()) {
			targets.addProperty(entry.getKey(), entry.getValue());
		}
		root.add("targetByNormalizedFeature", targets);
		return root;
	}

	static AutoMapConfig configFromJson(JsonElement element) {
		if (element == null || !element.isJsonObject()) return AutoMapConfig.createDefault();
		JsonObject root = element.getAsJsonObject();
		float defaultHeight = root.has("defaultHeightMultiplier")
			? root.get("defaultHeightMultiplier").getAsFloat() : 3f;
		double minGap = root.has("minGapSeconds") ? root.get("minGapSeconds").getAsDouble() : 0.08;
		AutoMapConfig.Builder builder = AutoMapConfig.builder()
			.defaultHeightMultiplier(defaultHeight)
			.minGapSeconds(minGap);
		if (root.has("rules") && root.get("rules").isJsonArray()) {
			JsonArray rules = root.getAsJsonArray("rules");
			for (int i = 0; i < rules.size(); i++) {
				if (!rules.get(i).isJsonObject()) continue;
				JsonObject obj = rules.get(i).getAsJsonObject();
				builder.rule(new AutoMapRule(
					getString(obj, "featureKey", "low"),
					getFloat(obj, "minEnergy", 0f),
					getString(obj, "animationTypeId", "bounce"),
					getDouble(obj, "durationSeconds", 0.5),
					getBool(obj, "useEnergyForHeight", true),
					getFloat(obj, "heightMultiplier", 3f),
					getDouble(obj, "minGapSeconds", 0.0),
					obj.has("targetObjectId") && !obj.get("targetObjectId").isJsonNull()
						? obj.get("targetObjectId").getAsString() : null
				));
			}
		}
		if (root.has("targetByNormalizedFeature") && root.get("targetByNormalizedFeature").isJsonObject()) {
			JsonObject targets = root.getAsJsonObject("targetByNormalizedFeature");
			for (String key : targets.keySet()) {
				builder.targetForFeature(key, targets.get(key).getAsString());
			}
		}
		return builder.build();
	}

	static JsonArray stageRolesToJson(List<ChoreographyPlan.StageRoleAssignment> roles) {
		JsonArray arr = new JsonArray();
		for (ChoreographyPlan.StageRoleAssignment role : roles) {
			JsonObject obj = new JsonObject();
			obj.addProperty("normalizedFeatureKey", role.normalizedFeatureKey());
			obj.addProperty("targetObjectId", role.targetObjectId());
			arr.add(obj);
		}
		return arr;
	}

	static List<ChoreographyPlan.StageRoleAssignment> stageRolesFromJson(@Nullable JsonElement element) {
		List<ChoreographyPlan.StageRoleAssignment> out = new ArrayList<>();
		if (element == null || !element.isJsonArray()) return out;
		JsonArray arr = element.getAsJsonArray();
		for (int i = 0; i < arr.size(); i++) {
			if (!arr.get(i).isJsonObject()) continue;
			JsonObject obj = arr.get(i).getAsJsonObject();
			out.add(new ChoreographyPlan.StageRoleAssignment(
				getString(obj, "normalizedFeatureKey", ""),
				getString(obj, "targetObjectId", "")
			));
		}
		return out;
	}

	static JsonArray motionPhrasesToJson(List<ChoreographyPlan.MotionPhrase> phrases) {
		JsonArray arr = new JsonArray();
		for (ChoreographyPlan.MotionPhrase phrase : phrases) {
			JsonObject obj = new JsonObject();
			obj.addProperty("timeSeconds", phrase.timeSeconds());
			obj.addProperty("trackKey", phrase.trackKey());
			obj.addProperty("normalizedFeatureKey", phrase.normalizedFeatureKey());
			obj.addProperty("energy", phrase.energy());
			obj.addProperty("animationTypeId", phrase.animationTypeId());
			obj.addProperty("durationSeconds", phrase.durationSeconds());
			obj.addProperty("useEnergyForHeight", phrase.useEnergyForHeight());
			obj.addProperty("heightMultiplier", phrase.heightMultiplier());
			if (phrase.minGapSeconds() > 0) {
				obj.addProperty("minGapSeconds", phrase.minGapSeconds());
			}
			obj.addProperty("sectionIndex", phrase.sectionIndex());
			if (phrase.timingSnap() != TimingSnapDefaults.forFeatureKey(phrase.normalizedFeatureKey())) {
				obj.addProperty("timingSnap", phrase.timingSnap().name());
			}
			ImpactAnchorMode impactMode = phrase.impactMode();
			if (impactMode != null && impactMode != ImpactAnchorMode.LEGACY_START) {
				obj.addProperty("impactMode", impactMode.name());
			}
			if (phrase.anticipationSeconds() > 0) {
				obj.addProperty("anticipationSeconds", phrase.anticipationSeconds());
			}
			if (phrase.releaseSeconds() > 0
				&& Math.abs(phrase.releaseSeconds() - phrase.durationSeconds()) > 1e-6) {
				obj.addProperty("releaseSeconds", phrase.releaseSeconds());
			}
			var pulseStyle = phrase.pulseMotionStyle();
			if (pulseStyle != null) {
				obj.addProperty("pulseMotionStyle", pulseStyle.name());
			}
			arr.add(obj);
		}
		return arr;
	}

	static List<ChoreographyPlan.MotionPhrase> motionPhrasesFromJson(@Nullable JsonElement element) {
		List<ChoreographyPlan.MotionPhrase> out = new ArrayList<>();
		if (element == null || !element.isJsonArray()) return out;
		JsonArray arr = element.getAsJsonArray();
		for (int i = 0; i < arr.size(); i++) {
			if (!arr.get(i).isJsonObject()) continue;
			JsonObject obj = arr.get(i).getAsJsonObject();
			double duration = getDouble(obj, "durationSeconds", 0.5);
			out.add(new ChoreographyPlan.MotionPhrase(
				getDouble(obj, "timeSeconds", 0.0),
				getString(obj, "trackKey", ""),
				getString(obj, "normalizedFeatureKey", "low"),
				getFloat(obj, "energy", 0f),
				getString(obj, "animationTypeId", "bounce"),
				duration,
				getBool(obj, "useEnergyForHeight", true),
				getFloat(obj, "heightMultiplier", 3f),
				getDouble(obj, "minGapSeconds", 0.0),
				getInt(obj, "sectionIndex", -1),
				parseTimingSnap(obj, getString(obj, "normalizedFeatureKey", "low")),
				parseImpactMode(obj),
				getDouble(obj, "anticipationSeconds", 0.0),
				getDouble(obj, "releaseSeconds", duration),
				parsePulseMotionStyle(obj)
			));
		}
		return out;
	}

	static JsonArray spatialMotifPhrasesToJson(List<SpatialMotifPhrase> phrases) {
		JsonArray arr = new JsonArray();
		for (SpatialMotifPhrase phrase : phrases) {
			JsonObject obj = new JsonObject();
			obj.addProperty("timeSeconds", phrase.timeSeconds());
			obj.addProperty("motifId", phrase.motifId().name());
			JsonArray participants = new JsonArray();
			for (String participantId : phrase.participantIds()) {
				participants.add(participantId);
			}
			obj.add("participantIds", participants);
			obj.addProperty("axis", phrase.axis().name());
			obj.addProperty("propagationDelaySeconds", phrase.propagationDelaySeconds());
			obj.addProperty("primitiveId", phrase.primitiveId());
			obj.addProperty("phaseMode", phrase.phaseMode().name());
			obj.addProperty("energy", phrase.energy());
			obj.addProperty("durationSeconds", phrase.durationSeconds());
			obj.addProperty("useEnergyForHeight", phrase.useEnergyForHeight());
			obj.addProperty("heightMultiplier", phrase.heightMultiplier());
			obj.addProperty("sectionIndex", phrase.sectionIndex());
			if (phrase.timingSnap() != ChoreographyTimingSnap.BAR) {
				obj.addProperty("timingSnap", phrase.timingSnap().name());
			}
			arr.add(obj);
		}
		return arr;
	}

	static List<SpatialMotifPhrase> spatialMotifPhrasesFromJson(@Nullable JsonElement element) {
		List<SpatialMotifPhrase> out = new ArrayList<>();
		if (element == null || !element.isJsonArray()) return out;
		JsonArray arr = element.getAsJsonArray();
		for (int i = 0; i < arr.size(); i++) {
			if (!arr.get(i).isJsonObject()) continue;
			JsonObject obj = arr.get(i).getAsJsonObject();
			List<String> participants = new ArrayList<>();
			if (obj.has("participantIds") && obj.get("participantIds").isJsonArray()) {
				JsonArray ids = obj.getAsJsonArray("participantIds");
				for (int j = 0; j < ids.size(); j++) {
					participants.add(ids.get(j).getAsString());
				}
			}
			out.add(new SpatialMotifPhrase(
				getDouble(obj, "timeSeconds", 0.0),
				SpatialMotifId.fromValue(getString(obj, "motifId", "CASCADE")),
				participants,
				MotifAxis.fromValue(getString(obj, "axis", "X")),
				getDouble(obj, "propagationDelaySeconds", 0.06),
				getString(obj, "primitiveId", "pulse"),
				MotifPhaseMode.fromValue(getString(obj, "phaseMode", "IN_PHASE")),
				getFloat(obj, "energy", 0.8f),
				getDouble(obj, "durationSeconds", 0.5),
				getBool(obj, "useEnergyForHeight", true),
				getFloat(obj, "heightMultiplier", 4f),
				getInt(obj, "sectionIndex", -1),
				parseTimingSnap(obj, ChoreographyTimingSnap.BAR)
			));
		}
		return out;
	}

	static JsonArray buildSequencesToJson(List<BuildSequencePlan> sequences) {
		JsonArray arr = new JsonArray();
		for (BuildSequencePlan sequence : sequences) {
			if (sequence == null || !sequence.isValid()) {
				continue;
			}
			JsonObject obj = new JsonObject();
			obj.addProperty("layerId", sequence.layerId());
			obj.addProperty("targetObjectId", sequence.targetObjectId());
			obj.addProperty("startSeconds", sequence.startSeconds());
			obj.addProperty("endSeconds", sequence.endSeconds());
			obj.addProperty("mode", sequence.mode().name());
			obj.addProperty("pacing", sequence.pacing().name());
			obj.addProperty("dissolve", sequence.dissolve());
			if (sequence.trackId() != null) {
				obj.addProperty("trackId", sequence.trackId());
			}
			obj.addProperty("sectionIndex", sequence.sectionIndex());
			arr.add(obj);
		}
		return arr;
	}

	static List<BuildSequencePlan> buildSequencesFromJson(@Nullable JsonElement element) {
		List<BuildSequencePlan> out = new ArrayList<>();
		if (element == null || !element.isJsonArray()) {
			return out;
		}
		JsonArray arr = element.getAsJsonArray();
		for (int i = 0; i < arr.size(); i++) {
			if (!arr.get(i).isJsonObject()) {
				continue;
			}
			JsonObject obj = arr.get(i).getAsJsonObject();
			out.add(new BuildSequencePlan(
				getString(obj, "layerId", ""),
				getString(obj, "targetObjectId", ""),
				getDouble(obj, "startSeconds", 0.0),
				getDouble(obj, "endSeconds", 2.0),
				BuildSequenceMode.fromValue(getString(obj, "mode", "WALL")),
				PacingMode.fromValue(getString(obj, "pacing", "FIXED_INTERVAL")),
				getBool(obj, "dissolve", false),
				obj.has("trackId") ? blankToNull(getString(obj, "trackId", "")) : null,
				getInt(obj, "sectionIndex", -1)
			));
		}
		return out;
	}

	static JsonArray cameraPhrasesToJson(List<ChoreographyPlan.CameraPhrase> phrases) {
		JsonArray arr = new JsonArray();
		for (ChoreographyPlan.CameraPhrase phrase : phrases) {
			JsonObject obj = new JsonObject();
			obj.addProperty("timeSeconds", phrase.timeSeconds());
			obj.addProperty("action", phrase.action());
			obj.addProperty("sectionIndex", phrase.sectionIndex());
			if (!phrase.subjectKind().isBlank()) obj.addProperty("subjectKind", phrase.subjectKind());
			if (!phrase.subjectRef().isBlank()) obj.addProperty("subjectRef", phrase.subjectRef());
			if (phrase.durationSeconds() != 3.0) obj.addProperty("durationSeconds", phrase.durationSeconds());
			if (!phrase.framing().isBlank()) obj.addProperty("framing", phrase.framing());
			if (!phrase.movement().isBlank()) obj.addProperty("movement", phrase.movement());
			if (!phrase.easing().isBlank()) obj.addProperty("easing", phrase.easing());
			if (phrase.beatAligned()) obj.addProperty("beatAligned", true);
			if (phrase.timingSnap() != ChoreographyTimingSnap.BAR) {
				obj.addProperty("timingSnap", phrase.timingSnap().name());
			}
			if (!phrase.transition().isBlank() && !"CUT".equals(phrase.transition())) {
				obj.addProperty("transition", phrase.transition());
			}
			arr.add(obj);
		}
		return arr;
	}

	static List<ChoreographyPlan.CameraPhrase> cameraPhrasesFromJson(@Nullable JsonElement element) {
		List<ChoreographyPlan.CameraPhrase> out = new ArrayList<>();
		if (element == null || !element.isJsonArray()) return out;
		JsonArray arr = element.getAsJsonArray();
		for (int i = 0; i < arr.size(); i++) {
			if (!arr.get(i).isJsonObject()) continue;
			JsonObject obj = arr.get(i).getAsJsonObject();
			out.add(new ChoreographyPlan.CameraPhrase(
				getDouble(obj, "timeSeconds", 0.0),
				getString(obj, "action", ""),
				getInt(obj, "sectionIndex", -1),
				getString(obj, "subjectKind", ""),
				getString(obj, "subjectRef", ""),
				getDouble(obj, "durationSeconds", 3.0),
				getString(obj, "framing", ""),
				getString(obj, "movement", ""),
				getString(obj, "easing", ""),
				getBool(obj, "beatAligned", false),
				parseTimingSnap(obj, ChoreographyTimingSnap.BAR),
				getString(obj, "transition", "")
			));
		}
		return out;
	}

	private static ImpactAnchorMode parseImpactMode(JsonObject obj) {
		String raw = getString(obj, "impactMode", "");
		if (raw == null || raw.isBlank()) return ImpactAnchorMode.LEGACY_START;
		try {
			return ImpactAnchorMode.valueOf(raw.trim());
		} catch (IllegalArgumentException ignored) {
			return ImpactAnchorMode.LEGACY_START;
		}
	}

	private static @Nullable PulseMotionStyle parsePulseMotionStyle(JsonObject obj) {
		String raw = getString(obj, "pulseMotionStyle", "");
		if (raw == null || raw.isBlank()) return null;
		try {
			return PulseMotionStyle.valueOf(raw.trim());
		} catch (IllegalArgumentException ignored) {
			return null;
		}
	}
}
