package com.beatblock.timeline.project;

import com.beatblock.automap.choreography.ChoreographyPlan;
import com.beatblock.automap.choreography.DensityCurve;
import com.beatblock.automap.choreography.SectionEditProfile;
import com.beatblock.automap.choreography.SectionPlanSource;
import com.beatblock.automap.choreography.SpatialMotifId;
import com.beatblock.automap.engine.SectionType;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import static com.beatblock.timeline.project.ChoreographyPlanPersistence.getBool;
import static com.beatblock.timeline.project.ChoreographyPlanPersistence.getDouble;
import static com.beatblock.timeline.project.ChoreographyPlanPersistence.getFloat;
import static com.beatblock.timeline.project.ChoreographyPlanPersistence.getInt;
import static com.beatblock.timeline.project.ChoreographyPlanPersistence.getString;

/**
 * Gson codec for {@link ChoreographyPlan.MusicalStructure}, {@link ChoreographyPlan.SectionPlan},
 * {@link DensityCurve}, and {@link SectionEditProfile}.
 */
final class MusicalStructureJsonCodec {

	private MusicalStructureJsonCodec() {}

	static JsonObject musicalStructureToJson(ChoreographyPlan.MusicalStructure musical) {
		JsonObject root = new JsonObject();
		root.add("bars", barsToJson(musical.bars()));
		root.add("phrases", musicalPhrasesToJson(musical.phrases()));
		root.add("repeats", repeatsToJson(musical.repeats()));
		if (!musical.beatTimes().isEmpty()) {
			JsonArray beatTimes = new JsonArray();
			for (double beatTime : musical.beatTimes()) {
				beatTimes.add(beatTime);
			}
			root.add("beatTimes", beatTimes);
		}
		if (!musical.accents().isEmpty()) {
			root.add("accents", accentsToJson(musical.accents()));
		}
		if (!musical.callResponseCandidates().isEmpty()) {
			root.add("callResponseCandidates", callResponseToJson(musical.callResponseCandidates()));
		}
		return root;
	}

	static ChoreographyPlan.MusicalStructure musicalStructureFromJson(@Nullable JsonElement element) {
		if (element == null || !element.isJsonObject()) {
			return ChoreographyPlan.MusicalStructure.empty();
		}
		JsonObject root = element.getAsJsonObject();
		return new ChoreographyPlan.MusicalStructure(
			barsFromJson(root.get("bars")),
			musicalPhrasesFromJson(root.get("phrases")),
			repeatsFromJson(root.get("repeats")),
			beatTimesFromJson(root.get("beatTimes")),
			accentsFromJson(root.get("accents")),
			callResponseFromJson(root.get("callResponseCandidates"))
		);
	}

	static JsonArray sectionsToJson(List<ChoreographyPlan.SectionPlan> sections) {
		JsonArray arr = new JsonArray();
		for (ChoreographyPlan.SectionPlan section : sections) {
			JsonObject obj = new JsonObject();
			obj.addProperty("startSeconds", section.startSeconds());
			obj.addProperty("endSeconds", section.endSeconds());
			obj.addProperty("sectionType", section.sectionType().name());
			obj.addProperty("label", section.label());
			obj.addProperty("confidence", section.confidence());
			obj.addProperty("source", section.source().name());
			arr.add(obj);
		}
		return arr;
	}

	static List<ChoreographyPlan.SectionPlan> sectionsFromJson(@Nullable JsonElement element) {
		List<ChoreographyPlan.SectionPlan> out = new ArrayList<>();
		if (element == null || !element.isJsonArray()) return out;
		JsonArray arr = element.getAsJsonArray();
		for (int i = 0; i < arr.size(); i++) {
			if (!arr.get(i).isJsonObject()) continue;
			JsonObject obj = arr.get(i).getAsJsonObject();
			SectionType type;
			try {
				type = SectionType.valueOf(getString(obj, "sectionType", "VERSE"));
			} catch (IllegalArgumentException e) {
				type = SectionType.VERSE;
			}
			out.add(new ChoreographyPlan.SectionPlan(
				getDouble(obj, "startSeconds", 0.0),
				getDouble(obj, "endSeconds", 0.0),
				type,
				getString(obj, "label", ""),
				getDouble(obj, "confidence", 1.0),
				parseSectionSource(getString(obj, "source", "ANALYZED"))
			));
		}
		return out;
	}

	static JsonArray densityCurveToJson(DensityCurve curve) {
		JsonArray arr = new JsonArray();
		for (DensityCurve.Point point : curve.points()) {
			JsonObject obj = new JsonObject();
			obj.addProperty("timeSeconds", point.timeSeconds());
			obj.addProperty("density", point.density());
			arr.add(obj);
		}
		return arr;
	}

	static DensityCurve densityCurveFromJson(@Nullable JsonElement element) {
		if (element == null || !element.isJsonArray()) return DensityCurve.uniform(1.0);
		JsonArray arr = element.getAsJsonArray();
		List<DensityCurve.Point> points = new ArrayList<>();
		for (int i = 0; i < arr.size(); i++) {
			if (!arr.get(i).isJsonObject()) continue;
			JsonObject obj = arr.get(i).getAsJsonObject();
			points.add(new DensityCurve.Point(
				getDouble(obj, "timeSeconds", 0.0),
				getDouble(obj, "density", 1.0)
			));
		}
		return DensityCurve.ofPoints(points);
	}

	static JsonArray sectionEditsToJson(@Nullable List<SectionEditProfile> edits) {
		JsonArray arr = new JsonArray();
		if (edits == null) return arr;
		for (SectionEditProfile edit : edits) {
			if (edit == null) continue;
			JsonObject obj = new JsonObject();
			obj.addProperty("sectionIndex", edit.sectionIndex());
			obj.addProperty("motionEnabled", edit.motionEnabled());
			obj.addProperty("cameraEnabled", edit.cameraEnabled());
			obj.addProperty("vfxEnabled", edit.vfxEnabled());
			String motionOverride = edit.motionAnimationTypeOverride();
			if (motionOverride != null) {
				obj.addProperty("motionAnimationTypeOverride", motionOverride);
			}
			Double densityOverride = edit.densityThresholdOverride();
			if (densityOverride != null) {
				obj.addProperty("densityThresholdOverride", densityOverride);
			}
			obj.addProperty("timeOffsetSeconds", edit.timeOffsetSeconds());
			obj.addProperty("energyScale", edit.energyScale());
			if (!edit.spatialMotifEnabled()) {
				obj.addProperty("spatialMotifEnabled", false);
			}
			SpatialMotifId motifOverride = edit.spatialMotifIdOverride();
			if (motifOverride != null) {
				obj.addProperty("spatialMotifIdOverride", motifOverride.name());
			}
			Integer grammarTriggerInterval = edit.grammarTriggerIntervalOverride();
			if (grammarTriggerInterval != null) {
				obj.addProperty("grammarTriggerIntervalOverride", grammarTriggerInterval);
			}
			Double grammarStagger = edit.grammarStaggerStepOverride();
			if (grammarStagger != null) {
				obj.addProperty("grammarStaggerStepOverride", grammarStagger);
			}
			String grammarIntensity = edit.grammarIntensityCurveOverride();
			if (grammarIntensity != null) {
				obj.addProperty("grammarIntensityCurveOverride", grammarIntensity);
			}
			String grammarVariation = edit.grammarVariationOverride();
			if (grammarVariation != null) {
				obj.addProperty("grammarVariationOverride", grammarVariation);
			}
			arr.add(obj);
		}
		return arr;
	}

	static List<SectionEditProfile> sectionEditsFromJson(@Nullable JsonElement element) {
		List<SectionEditProfile> out = new ArrayList<>();
		if (element == null || !element.isJsonArray()) return out;
		JsonArray arr = element.getAsJsonArray();
		for (int i = 0; i < arr.size(); i++) {
			if (!arr.get(i).isJsonObject()) continue;
			JsonObject obj = arr.get(i).getAsJsonObject();
			Double density = obj.has("densityThresholdOverride") && !obj.get("densityThresholdOverride").isJsonNull()
				? obj.get("densityThresholdOverride").getAsDouble() : null;
			String animation = obj.has("motionAnimationTypeOverride") && !obj.get("motionAnimationTypeOverride").isJsonNull()
				? obj.get("motionAnimationTypeOverride").getAsString() : null;
			SpatialMotifId motifOverride = null;
			if (obj.has("spatialMotifIdOverride") && !obj.get("spatialMotifIdOverride").isJsonNull()) {
				motifOverride = SpatialMotifId.fromValue(obj.get("spatialMotifIdOverride").getAsString());
			}
			Integer grammarTrigger = obj.has("grammarTriggerIntervalOverride")
				&& !obj.get("grammarTriggerIntervalOverride").isJsonNull()
				? obj.get("grammarTriggerIntervalOverride").getAsInt() : null;
			Double grammarStagger = obj.has("grammarStaggerStepOverride")
				&& !obj.get("grammarStaggerStepOverride").isJsonNull()
				? obj.get("grammarStaggerStepOverride").getAsDouble() : null;
			String grammarIntensity = obj.has("grammarIntensityCurveOverride")
				&& !obj.get("grammarIntensityCurveOverride").isJsonNull()
				? obj.get("grammarIntensityCurveOverride").getAsString() : null;
			String grammarVariation = obj.has("grammarVariationOverride")
				&& !obj.get("grammarVariationOverride").isJsonNull()
				? obj.get("grammarVariationOverride").getAsString() : null;
			out.add(new SectionEditProfile(
				getInt(obj, "sectionIndex", 0),
				getBool(obj, "motionEnabled", true),
				getBool(obj, "cameraEnabled", true),
				getBool(obj, "vfxEnabled", true),
				animation,
				density,
				getDouble(obj, "timeOffsetSeconds", 0.0),
				getFloat(obj, "energyScale", 1f),
				getBool(obj, "spatialMotifEnabled", true),
				motifOverride,
				grammarTrigger,
				grammarStagger,
				grammarIntensity,
				grammarVariation
			));
		}
		return out;
	}

	private static List<Double> beatTimesFromJson(@Nullable JsonElement element) {
		if (element == null || !element.isJsonArray()) return List.of();
		JsonArray arr = element.getAsJsonArray();
		List<Double> out = new ArrayList<>(arr.size());
		for (int i = 0; i < arr.size(); i++) {
			if (!arr.get(i).isJsonPrimitive()) continue;
			out.add(arr.get(i).getAsDouble());
		}
		return out;
	}

	private static JsonArray barsToJson(List<ChoreographyPlan.BarPlan> bars) {
		JsonArray arr = new JsonArray();
		for (ChoreographyPlan.BarPlan bar : bars) {
			JsonObject obj = new JsonObject();
			obj.addProperty("startSeconds", bar.startSeconds());
			obj.addProperty("endSeconds", bar.endSeconds());
			obj.addProperty("barIndex", bar.barIndex());
			obj.addProperty("sectionIndex", bar.sectionIndex());
			arr.add(obj);
		}
		return arr;
	}

	private static List<ChoreographyPlan.BarPlan> barsFromJson(@Nullable JsonElement element) {
		List<ChoreographyPlan.BarPlan> out = new ArrayList<>();
		if (element == null || !element.isJsonArray()) return out;
		JsonArray arr = element.getAsJsonArray();
		for (int i = 0; i < arr.size(); i++) {
			if (!arr.get(i).isJsonObject()) continue;
			JsonObject obj = arr.get(i).getAsJsonObject();
			out.add(new ChoreographyPlan.BarPlan(
				getDouble(obj, "startSeconds", 0.0),
				getDouble(obj, "endSeconds", 0.0),
				getInt(obj, "barIndex", 0),
				getInt(obj, "sectionIndex", -1)
			));
		}
		return out;
	}

	private static JsonArray musicalPhrasesToJson(List<ChoreographyPlan.MusicalPhrasePlan> phrases) {
		JsonArray arr = new JsonArray();
		for (ChoreographyPlan.MusicalPhrasePlan phrase : phrases) {
			JsonObject obj = new JsonObject();
			obj.addProperty("startSeconds", phrase.startSeconds());
			obj.addProperty("endSeconds", phrase.endSeconds());
			obj.addProperty("phraseIndex", phrase.phraseIndex());
			obj.addProperty("sectionIndex", phrase.sectionIndex());
			obj.addProperty("repetitionScore", phrase.repetitionScore());
			if (phrase.repeatAnchorPhraseIndex() >= 0) {
				obj.addProperty("repeatAnchorPhraseIndex", phrase.repeatAnchorPhraseIndex());
			}
			if (phrase.development() != com.beatblock.audio.analysis.accent.PhraseDevelopment.UNKNOWN) {
				obj.addProperty("development", phrase.development().name());
			}
			arr.add(obj);
		}
		return arr;
	}

	private static List<ChoreographyPlan.MusicalPhrasePlan> musicalPhrasesFromJson(@Nullable JsonElement element) {
		List<ChoreographyPlan.MusicalPhrasePlan> out = new ArrayList<>();
		if (element == null || !element.isJsonArray()) return out;
		JsonArray arr = element.getAsJsonArray();
		for (int i = 0; i < arr.size(); i++) {
			if (!arr.get(i).isJsonObject()) continue;
			JsonObject obj = arr.get(i).getAsJsonObject();
			com.beatblock.audio.analysis.accent.PhraseDevelopment development =
				com.beatblock.audio.analysis.accent.PhraseDevelopment.UNKNOWN;
			String developmentName = getString(obj, "development", "");
			if (!developmentName.isBlank()) {
				try {
					development = com.beatblock.audio.analysis.accent.PhraseDevelopment.valueOf(developmentName);
				} catch (IllegalArgumentException ignored) {
					development = com.beatblock.audio.analysis.accent.PhraseDevelopment.UNKNOWN;
				}
			}
			out.add(new ChoreographyPlan.MusicalPhrasePlan(
				getDouble(obj, "startSeconds", 0.0),
				getDouble(obj, "endSeconds", 0.0),
				getInt(obj, "phraseIndex", 0),
				getInt(obj, "sectionIndex", -1),
				getDouble(obj, "repetitionScore", 0.0),
				getInt(obj, "repeatAnchorPhraseIndex", -1),
				development
			));
		}
		return out;
	}

	private static JsonArray accentsToJson(
		List<com.beatblock.audio.analysis.accent.MusicalAccentEvent> accents
	) {
		JsonArray arr = new JsonArray();
		for (var accent : accents) {
			JsonObject obj = new JsonObject();
			obj.addProperty("timeSeconds", accent.timeSeconds());
			obj.addProperty("strength", accent.strength());
			obj.addProperty("confidence", accent.confidence());
			obj.addProperty("source", accent.source());
			JsonArray labels = new JsonArray();
			for (var label : accent.labels()) {
				labels.add(label.name());
			}
			obj.add("labels", labels);
			arr.add(obj);
		}
		return arr;
	}

	private static List<com.beatblock.audio.analysis.accent.MusicalAccentEvent> accentsFromJson(
		@Nullable JsonElement element
	) {
		List<com.beatblock.audio.analysis.accent.MusicalAccentEvent> out = new ArrayList<>();
		if (element == null || !element.isJsonArray()) return out;
		JsonArray arr = element.getAsJsonArray();
		for (int i = 0; i < arr.size(); i++) {
			if (!arr.get(i).isJsonObject()) continue;
			JsonObject obj = arr.get(i).getAsJsonObject();
			java.util.EnumSet<com.beatblock.audio.analysis.accent.MusicalAccentLabel> labels =
				java.util.EnumSet.noneOf(com.beatblock.audio.analysis.accent.MusicalAccentLabel.class);
			if (obj.has("labels") && obj.get("labels").isJsonArray()) {
				JsonArray labelArr = obj.getAsJsonArray("labels");
				for (int j = 0; j < labelArr.size(); j++) {
					try {
						labels.add(com.beatblock.audio.analysis.accent.MusicalAccentLabel.valueOf(
							labelArr.get(j).getAsString()));
					} catch (RuntimeException ignored) {
						// skip unknown
					}
				}
			}
			if (labels.isEmpty()) continue;
			out.add(new com.beatblock.audio.analysis.accent.MusicalAccentEvent(
				getDouble(obj, "timeSeconds", 0.0),
				labels,
				getDouble(obj, "strength", 0.0),
				getString(obj, "source", ""),
				getDouble(obj, "confidence", 0.0)
			));
		}
		return out;
	}

	private static JsonArray callResponseToJson(
		List<com.beatblock.audio.analysis.accent.CallResponseCandidate> candidates
	) {
		JsonArray arr = new JsonArray();
		for (var candidate : candidates) {
			JsonObject obj = new JsonObject();
			obj.addProperty("callPhraseIndex", candidate.callPhraseIndex());
			obj.addProperty("responsePhraseIndex", candidate.responsePhraseIndex());
			obj.addProperty("score", candidate.score());
			obj.addProperty("rationale", candidate.rationale());
			arr.add(obj);
		}
		return arr;
	}

	private static List<com.beatblock.audio.analysis.accent.CallResponseCandidate> callResponseFromJson(
		@Nullable JsonElement element
	) {
		List<com.beatblock.audio.analysis.accent.CallResponseCandidate> out = new ArrayList<>();
		if (element == null || !element.isJsonArray()) return out;
		JsonArray arr = element.getAsJsonArray();
		for (int i = 0; i < arr.size(); i++) {
			if (!arr.get(i).isJsonObject()) continue;
			JsonObject obj = arr.get(i).getAsJsonObject();
			out.add(new com.beatblock.audio.analysis.accent.CallResponseCandidate(
				getInt(obj, "callPhraseIndex", 0),
				getInt(obj, "responsePhraseIndex", 0),
				getDouble(obj, "score", 0.0),
				getString(obj, "rationale", "")
			));
		}
		return out;
	}

	private static JsonArray repeatsToJson(List<ChoreographyPlan.RepeatGroup> repeats) {
		JsonArray arr = new JsonArray();
		for (ChoreographyPlan.RepeatGroup repeat : repeats) {
			JsonObject obj = new JsonObject();
			obj.addProperty("repeatGroupId", repeat.repeatGroupId());
			obj.addProperty("anchorPhraseIndex", repeat.anchorPhraseIndex());
			obj.addProperty("similarityScore", repeat.similarityScore());
			JsonArray indices = new JsonArray();
			for (int index : repeat.phraseIndices()) {
				indices.add(index);
			}
			obj.add("phraseIndices", indices);
			arr.add(obj);
		}
		return arr;
	}

	private static List<ChoreographyPlan.RepeatGroup> repeatsFromJson(@Nullable JsonElement element) {
		List<ChoreographyPlan.RepeatGroup> out = new ArrayList<>();
		if (element == null || !element.isJsonArray()) return out;
		JsonArray arr = element.getAsJsonArray();
		for (int i = 0; i < arr.size(); i++) {
			if (!arr.get(i).isJsonObject()) continue;
			JsonObject obj = arr.get(i).getAsJsonObject();
			List<Integer> indices = new ArrayList<>();
			if (obj.has("phraseIndices") && obj.get("phraseIndices").isJsonArray()) {
				JsonArray phraseIndices = obj.getAsJsonArray("phraseIndices");
				for (int j = 0; j < phraseIndices.size(); j++) {
					indices.add(phraseIndices.get(j).getAsInt());
				}
			}
			out.add(new ChoreographyPlan.RepeatGroup(
				getInt(obj, "repeatGroupId", 0),
				getInt(obj, "anchorPhraseIndex", 0),
				indices,
				getDouble(obj, "similarityScore", 0.0)
			));
		}
		return out;
	}

	private static SectionPlanSource parseSectionSource(String raw) {
		if (raw == null || raw.isBlank()) return SectionPlanSource.ANALYZED;
		try {
			return SectionPlanSource.valueOf(raw.trim().toUpperCase(Locale.ROOT));
		} catch (IllegalArgumentException ex) {
			return SectionPlanSource.ANALYZED;
		}
	}
}
