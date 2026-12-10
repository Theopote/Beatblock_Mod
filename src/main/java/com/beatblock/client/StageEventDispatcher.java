package com.beatblock.client;

import com.beatblock.engine.ScrubPreviewOverlay;
import com.beatblock.engine.WorldMutationSink;
import com.beatblock.runtime.BeatBlockContext;
import com.beatblock.timeline.TimelineAnimationActionMode;
import com.beatblock.timeline.TimelineAnimationEvent;
import com.beatblock.timeline.playback.CompiledStageEvent;
import com.beatblock.timeline.playback.StageDispatchOutcome;
import com.beatblock.timeline.playback.StageEventEligibility;
import net.minecraft.client.MinecraftClient;
import net.minecraft.world.World;
import org.jspecify.annotations.Nullable;

import java.util.Locale;
import java.util.function.BooleanSupplier;

/**
 * Dispatches compiled stage actions (ANIMATE / BUILD / PLACE / CLEAR) onto the animation engine.
 * Keeps mutation sink / action reporting callbacks on the host ({@link BeatBlockClientDriver}).
 */
public final class StageEventDispatcher {

	public interface Host {
		BeatBlockContext ctx();

		@Nullable CompiledStageEvent resolveCompiled(TimelineAnimationEvent event);

		void recordActionReport(
			TimelineAnimationEvent event,
			int mutationCount,
			String status,
			String detail
		);

		WorldMutationSink worldMutationSink(World world, boolean exportIsolated);

		default @Nullable World clientWorld() {
			MinecraftClient mc = MinecraftClient.getInstance();
			return mc != null ? mc.world : null;
		}
	}
	private final Host host;
	private final BooleanSupplier exportIsolated;

	public StageEventDispatcher(Host host, BooleanSupplier exportIsolated) {
		this.host = host;
		this.exportIsolated = exportIsolated != null ? exportIsolated : () -> false;
	}

	/**
	 * Dispatch a stage event and report whether it was scheduled / submitted (BB-246).
	 */
	public StageDispatchOutcome apply(
		TimelineAnimationEvent event,
		@Nullable CompiledStageEvent compiledHint,
		boolean previewOnly,
		double[] referenceBeats,
		double bpm
	) {
		var engine = host.ctx().blockAnimationEngine();
		if (event == null || engine == null) {
			return StageDispatchOutcome.IGNORED;
		}
		var compiled = compiledHint != null ? compiledHint : host.resolveCompiled(event);
		TimelineAnimationEvent effectiveEvent = compiled != null && compiled.event() != null
			? compiled.event()
			: event;
		if (!StageEventEligibility.isEligible(effectiveEvent)) {
			host.recordActionReport(effectiveEvent, 0, "SKIPPED", "energy-below-threshold");
			return StageDispatchOutcome.SKIPPED_ENERGY;
		}

			TimelineAnimationActionMode actionMode = effectiveEvent.getActionMode();
			if (actionMode == TimelineAnimationActionMode.ANIMATE) {
				int instances = compiled != null
					? engine.scheduleTimelineEvent(compiled, referenceBeats, bpm)
					: engine.scheduleTimelineEvent(effectiveEvent, referenceBeats, bpm);
				if (instances <= 0) {
					host.recordActionReport(effectiveEvent, 0, "SKIPPED", "animate-no-instances");
					return StageDispatchOutcome.SKIPPED;
				}
				host.recordActionReport(effectiveEvent, instances, "ANIMATE", "scheduled-" + instances);
				return StageDispatchOutcome.DISPATCHED;
			}

		if (actionMode == TimelineAnimationActionMode.BUILD) {
			if (!previewOnly) {
				World buildWorld = host.clientWorld();
				WorldMutationCapability capability = WorldMutationCapability.resolve(buildWorld);
				if (!capability.allowsAuthoritativeWrites()) {
					host.recordActionReport(effectiveEvent, 0, "UNSUPPORTED",
						capability == WorldMutationCapability.DEDICATED_UNSUPPORTED
							? "dedicated-unsupported"
							: "authoritative-unavailable");
					AuthoritativeConstructionGate.notifyUnsupportedOnce();
					return StageDispatchOutcome.UNSUPPORTED;
				}
			}
			var inst = compiled != null
				? engine.getBuildSequencer().schedule(compiled, referenceBeats, bpm)
				: engine.getBuildSequencer().schedule(effectiveEvent, referenceBeats, bpm);
			if (inst != null) {
				String detail = previewOnly
					? "preview-scheduled-" + inst.getTotalBlocks() + "-blocks"
					: "scheduled-" + inst.getTotalBlocks() + "-blocks";
				host.recordActionReport(effectiveEvent, inst.getTotalBlocks(), "BUILD", detail);
				return StageDispatchOutcome.DISPATCHED;
			}
			host.recordActionReport(effectiveEvent, 0, "SKIPPED", "build-no-target");
			return StageDispatchOutcome.SKIPPED;
		}

		World world = host.clientWorld();
		if (!previewOnly) {
			WorldMutationCapability capability = WorldMutationCapability.resolve(world);
			if (!capability.allowsAuthoritativeWrites()) {
				host.recordActionReport(effectiveEvent, 0, "UNSUPPORTED",
					capability == WorldMutationCapability.DEDICATED_UNSUPPORTED
						? "dedicated-unsupported"
						: "authoritative-unavailable");
				AuthoritativeConstructionGate.notifyUnsupportedOnce();
				return StageDispatchOutcome.UNSUPPORTED;
			}
		}
		if (world == null) {
			host.recordActionReport(effectiveEvent, 0, "SKIPPED", "no-world");
			return StageDispatchOutcome.SKIPPED;
		}
		var plan = compiled != null
			? engine.getBlockControlExecutor().plan(world, compiled)
			: engine.planControl(effectiveEvent, world);
			var mutations = plan.allMutations();
			if (mutations.isEmpty()) {
				if (plan.skipReason() == com.beatblock.engine.BlockControlExecutor.ControlSkipReason.NO_STATE_CHANGE) {
					host.recordActionReport(effectiveEvent, 0, "ALREADY_SATISFIED", "no-state-change");
					return StageDispatchOutcome.ALREADY_SATISFIED;
				}
				String detail = plan.skipReason() != null
					? "skip-" + plan.skipReason().name().toLowerCase(Locale.ROOT)
					: "skip-no-change";
				host.recordActionReport(effectiveEvent, 0, "SKIPPED", detail);
				return StageDispatchOutcome.SKIPPED;
			}
		if (previewOnly) {
			ScrubPreviewOverlay.applyMutations(engine.getAnimationPlayer(), mutations);
			host.recordActionReport(effectiveEvent, mutations.size(), "PREVIEW", "overlay");
			return StageDispatchOutcome.DISPATCHED;
		}
		boolean export = exportIsolated.getAsBoolean();
		engine.applyControlMutations(mutations, host.worldMutationSink(world, export));
		String detail = plan.pendingMutations().isEmpty()
			? "ok"
			: "queued-unloaded-" + plan.pendingMutations().size();
		// Soft async path: submit only. Export/strict path upgrades via receipts (BB-073).
		host.recordActionReport(effectiveEvent, mutations.size(),
			export ? "APPLIED" : "SUBMITTED", detail);
		return StageDispatchOutcome.DISPATCHED;
	}
}
