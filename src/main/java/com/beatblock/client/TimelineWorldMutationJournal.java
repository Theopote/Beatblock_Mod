package com.beatblock.client;

import com.beatblock.engine.BlockControlExecutor;
import net.minecraft.block.BlockState;
import net.minecraft.nbt.NbtCompound;
import net.minecraft.registry.RegistryKey;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.World;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/** Server-thread journal shared by every authoritative timeline world mutation. */
public final class TimelineWorldMutationJournal {

	private static final Logger LOGGER = LoggerFactory.getLogger(TimelineWorldMutationJournal.class);

	public interface WorldAccess {
		RegistryKey<World> dimension();

		boolean isChunkLoaded(BlockPos pos);

		BlockState getBlockState(BlockPos pos);

		@Nullable NbtCompound captureBlockEntityNbt(BlockPos pos);

		boolean writeBlockState(BlockPos pos, BlockState state);

		boolean restoreBlockEntityNbt(BlockPos pos, NbtCompound nbt);
	}

	public record OriginalState(BlockState state, @Nullable NbtCompound blockEntityNbt) {
		public OriginalState {
			blockEntityNbt = blockEntityNbt != null ? blockEntityNbt.copy() : null;
		}

		public @Nullable NbtCompound blockEntityNbt() {
			return blockEntityNbt != null ? blockEntityNbt.copy() : null;
		}
	}

	private record Key(RegistryKey<World> dimension, BlockPos pos) {}
	private record Entry(OriginalState original) {}

	private final Map<Key, Entry> entries = new LinkedHashMap<>();
	private final Map<Key, BlockControlExecutor.BlockMutation> pending = new LinkedHashMap<>();
	private final Set<Key> restoreRequested = new LinkedHashSet<>();
	private boolean restoring;
	/** World/playback session this journal is bound to; 0 = unbound. */
	private long worldSessionId;
	/** Immutable archive identity; set on bind and never rebound to a different archive while non-empty. */
	private @Nullable WorldArchiveId archiveId;
	private JournalRecoveryPolicy recoveryPolicy = JournalRecoveryPolicy.FOLLOW_TIMELINE;
	/** Optional owner tag for BuildLayer vs Timeline journal isolation. */
	private @Nullable String ownerTag;

	private enum ApplyOneResult {
		APPLIED,
		ALREADY_SATISFIED,
		DEFERRED,
		FAILED
	}

	/** Legacy bind — tests / empty journals only. Prefer {@link #bindWorldSession(long, WorldArchiveId)}. */
	public synchronized void bindWorldSession(long sessionId) {
		bindWorldSession(sessionId, archiveId != null ? archiveId : WorldArchiveId.ephemeral());
	}

	/**
	 * Bind to a world session and archive. Non-empty journals refuse a different archive (BB-053).
	 *
	 * @return false when rebind was rejected
	 */
	public synchronized boolean bindWorldSession(long sessionId, WorldArchiveId newArchiveId) {
		Objects.requireNonNull(newArchiveId, "newArchiveId");
		if (!isEmpty() || hasPendingRestores()) {
			if (archiveId != null && !archiveId.equals(newArchiveId)) {
				LOGGER.warn(
					"BeatBlock: refused journal rebind across archives (size={} from={} to={})",
					size(), archiveId, newArchiveId);
				return false;
			}
		}
		this.worldSessionId = sessionId;
		this.archiveId = newArchiveId;
		return true;
	}

	public synchronized void unbindWorldSession() {
		this.worldSessionId = 0L;
		// Keep archiveId so quarantined recovery retains original archive ownership.
	}

	public synchronized void clearArchiveBinding() {
		this.archiveId = null;
		this.worldSessionId = 0L;
		this.recoveryPolicy = JournalRecoveryPolicy.FOLLOW_TIMELINE;
	}

	public synchronized long worldSessionId() {
		return worldSessionId;
	}

	public synchronized @Nullable WorldArchiveId archiveId() {
		return archiveId;
	}

	public synchronized boolean belongsToArchive(@Nullable WorldArchiveId other) {
		return archiveId != null && other != null && archiveId.equals(other);
	}

	public synchronized JournalRecoveryPolicy recoveryPolicy() {
		return recoveryPolicy;
	}

	public synchronized void setRecoveryPolicy(JournalRecoveryPolicy policy) {
		if (policy == null) {
			return;
		}
		// MUST_RESTORE is sticky until discard / clearArchiveBinding.
		if (this.recoveryPolicy == JournalRecoveryPolicy.MUST_RESTORE
			&& policy == JournalRecoveryPolicy.FOLLOW_TIMELINE) {
			return;
		}
		this.recoveryPolicy = policy;
	}

	public synchronized boolean mustRestore() {
		return recoveryPolicy == JournalRecoveryPolicy.MUST_RESTORE;
	}

	public synchronized boolean isBoundTo(long sessionId) {
		return worldSessionId != 0L && worldSessionId == sessionId;
	}

	/**
	 * Bound journals require an exact match. Unbound journals only accept sessionId==0
	 * (unit tests / pre-JOIN); production world sessions reject unbound writes (BB-044).
	 */
	public synchronized boolean acceptsWorldSession(long sessionId) {
		if (worldSessionId == 0L) {
			return sessionId == 0L;
		}
		return worldSessionId == sessionId;
	}

	/** Active path also requires matching archive when both sides are known. */
	public synchronized boolean acceptsWorld(@Nullable WorldArchiveId currentArchive, long sessionId) {
		if (!acceptsWorldSession(sessionId)) {
			return false;
		}
		if (archiveId == null || currentArchive == null) {
			return true;
		}
		return archiveId.equals(currentArchive);
	}

	public synchronized void setOwnerTag(@Nullable String ownerTag) {
		this.ownerTag = ownerTag;
	}

	public synchronized @Nullable String ownerTag() {
		return ownerTag;
	}

	/** @return number of newly applied mutations (excludes deferred / already-satisfied). */
	public synchronized int apply(WorldAccess world, List<BlockControlExecutor.BlockMutation> mutations) {
		return applyWithReceipt(world, mutations).applied();
	}

	public synchronized MutationReceipt applyWithReceipt(
		WorldAccess world,
		List<BlockControlExecutor.BlockMutation> mutations
	) {
		if (world == null || mutations == null || mutations.isEmpty()) {
			return MutationReceipt.noOp();
		}
		// Full-stage journal rejects new performance mutations while restoring.
		// Restore/retry paths use restoreLoaded / restorePositions / retry instead.
		if (restoring) {
			return MutationReceipt.cancelled(mutations.size());
		}
		int applied = 0;
		int alreadySatisfied = 0;
		int deferred = 0;
		int failed = 0;
		for (BlockControlExecutor.BlockMutation mutation : mutations) {
			switch (applyOne(world, mutation)) {
				case APPLIED -> applied++;
				case ALREADY_SATISFIED -> alreadySatisfied++;
				case DEFERRED -> deferred++;
				case FAILED -> failed++;
			}
		}
		return MutationReceipt.fromCounts(mutations.size(), applied, alreadySatisfied, deferred, failed);
	}

	private ApplyOneResult applyOne(WorldAccess world, BlockControlExecutor.BlockMutation mutation) {
		if (mutation == null || mutation.pos() == null || mutation.toState() == null) {
			return ApplyOneResult.FAILED;
		}
		BlockPos pos = mutation.pos().toImmutable();
		Key key = new Key(world.dimension(), pos);
		if (!world.isChunkLoaded(pos)) {
			pending.put(key, new BlockControlExecutor.BlockMutation(pos, mutation.fromState(), mutation.toState()));
			return ApplyOneResult.DEFERRED;
		}
		if (restoring && entries.containsKey(key)) {
			return ApplyOneResult.FAILED;
		}
		restoreRequested.remove(key);
		BlockState current = world.getBlockState(pos);
		Entry existing = entries.get(key);
		if (current.equals(mutation.toState())) {
			pending.remove(key);
			return ApplyOneResult.ALREADY_SATISFIED;
		}
		Entry entry = existing != null
			? existing
			: new Entry(new OriginalState(current, world.captureBlockEntityNbt(pos)));
		entries.put(key, entry);
		if (!world.writeBlockState(pos, mutation.toState())) {
			pending.put(key, new BlockControlExecutor.BlockMutation(pos, current, mutation.toState()));
			return ApplyOneResult.FAILED;
		}
		pending.remove(key);
		return ApplyOneResult.APPLIED;
	}

	public synchronized int retry(WorldAccess world) {
		if (world == null) return 0;
		int restored = 0;
		if (restoring) {
			restored = restoreLoaded(world);
		}
		restored += restoreRequested(world);
		List<BlockControlExecutor.BlockMutation> due = new ArrayList<>();
		for (Map.Entry<Key, BlockControlExecutor.BlockMutation> item : pending.entrySet()) {
			if (item.getKey().dimension().equals(world.dimension())
				&& !restoreRequested.contains(item.getKey())) {
				due.add(item.getValue());
			}
		}
		int applied = 0;
		for (BlockControlExecutor.BlockMutation mutation : due) {
			if (applyOne(world, mutation) == ApplyOneResult.APPLIED) {
				applied++;
			}
		}
		return restored + applied;
	}

	public synchronized void beginRestore() {
		pending.clear();
		restoreRequested.clear();
		// Invariant: no original snapshots ⇒ not in full-stage restore mode (BB-046).
		restoring = !entries.isEmpty();
	}

	/**
	 * Quarantine / re-adopt: drop cancelled performance pending, keep OriginalState + NBT,
	 * enter restore mode with sticky MUST_RESTORE (BB-062).
	 */
	public synchronized void prepareQuarantinedRecovery() {
		pending.clear();
		restoreRequested.clear();
		restoring = !entries.isEmpty();
		recoveryPolicy = JournalRecoveryPolicy.MUST_RESTORE;
	}

	/** True when journal still has deferred performance writes (not restore-only residue). */
	public synchronized boolean hasPendingMutations() {
		return !pending.isEmpty();
	}

	/** True while full-stage restore mode is active. */
	public synchronized boolean isRestoring() {
		return restoring;
	}

	public synchronized int restoreLoaded(WorldAccess world) {
		if (world == null || !restoring) return 0;
		int restored = restoreEntries(world, entries.keySet());
		if (entries.isEmpty()) {
			restoring = false;
		}
		return restored;
	}

	public synchronized int restorePositions(WorldAccess world, Collection<BlockPos> positions) {
		if (world == null || positions == null || positions.isEmpty()) return 0;
		Set<Key> keys = new LinkedHashSet<>();
		for (BlockPos pos : positions) {
			if (pos != null) keys.add(new Key(world.dimension(), pos.toImmutable()));
		}
		pending.keySet().removeAll(keys);
		return restoreEntries(world, keys);
	}

	private int restoreEntries(WorldAccess world, Collection<Key> keys) {
		int restored = 0;
		for (Key key : List.copyOf(keys)) {
			if (!key.dimension().equals(world.dimension())) continue;
			Entry entry = entries.get(key);
			if (entry == null) {
				restoreRequested.remove(key);
				continue;
			}
			BlockPos pos = key.pos();
			if (!world.isChunkLoaded(pos)) {
				restoreRequested.add(key);
				continue;
			}
			OriginalState original = entry.original();
			boolean stateRestored = world.getBlockState(pos).equals(original.state())
				|| world.writeBlockState(pos, original.state());
			boolean nbtRestored = stateRestored && (original.blockEntityNbt() == null
				|| world.restoreBlockEntityNbt(pos, original.blockEntityNbt()));
			if (stateRestored && nbtRestored) {
				entries.remove(key);
				restoreRequested.remove(key);
				restored++;
			} else {
				restoreRequested.add(key);
			}
		}
		return restored;
	}

	private int restoreRequested(WorldAccess world) {
		if (restoreRequested.isEmpty()) return 0;
		return restoreEntries(world, List.copyOf(restoreRequested));
	}

	public synchronized boolean hasLoadedRestores(WorldAccess world) {
		if (world == null) return false;
		for (Key key : restoreRequested) {
			if (key.dimension().equals(world.dimension()) && world.isChunkLoaded(key.pos())) {
				return true;
			}
		}
		return restoring && entries.keySet().stream()
			.anyMatch(key -> key.dimension().equals(world.dimension()) && world.isChunkLoaded(key.pos()));
	}

	public synchronized boolean tracksPosition(RegistryKey<World> dimension, BlockPos pos) {
		if (dimension == null || pos == null) return false;
		Key key = new Key(dimension, pos.toImmutable());
		return entries.containsKey(key) || pending.containsKey(key);
	}

	public synchronized @Nullable OriginalState originalStateFor(RegistryKey<World> dimension, BlockPos pos) {
		if (dimension == null || pos == null) return null;
		Entry entry = entries.get(new Key(dimension, pos.toImmutable()));
		return entry != null ? new OriginalState(entry.original().state(), entry.original().blockEntityNbt()) : null;
	}

	public synchronized boolean needsRetry() {
		return !pending.isEmpty() || !restoreRequested.isEmpty() || restoring && !entries.isEmpty();
	}

	public synchronized boolean hasPendingRestores() {
		return (restoring || !restoreRequested.isEmpty()) && !entries.isEmpty();
	}

	public synchronized boolean isEmpty() {
		return entries.isEmpty() && pending.isEmpty();
	}

	public synchronized int size() {
		return entries.size() + pending.size();
	}

	public synchronized Set<RegistryKey<World>> dimensions() {
		Set<RegistryKey<World>> dimensions = new java.util.LinkedHashSet<>();
		for (Key key : entries.keySet()) dimensions.add(key.dimension());
		for (Key key : pending.keySet()) dimensions.add(key.dimension());
		return Collections.unmodifiableSet(dimensions);
	}

	public synchronized void discard() {
		entries.clear();
		pending.clear();
		restoreRequested.clear();
		restoring = false;
		recoveryPolicy = JournalRecoveryPolicy.FOLLOW_TIMELINE;
	}

	/** Discard recovery data and unbind world session (DISCONNECT / world leave). */
	public synchronized void discardAndUnbind() {
		discard();
		clearArchiveBinding();
	}
}
